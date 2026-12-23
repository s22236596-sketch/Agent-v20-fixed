package com.test.agent;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;

import com.test.agent.core.Action;
import com.test.agent.core.CommandRouter;
import com.test.agent.core.CapabilityPolicy;
import com.test.agent.core.Contacts;
import com.test.agent.core.FollowUp;
import com.test.agent.core.MemoryRules;
import com.test.agent.core.PromptKit;
import com.test.agent.core.SearchPolicy;
import com.test.agent.core.Understand;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The one brain of the app. Lives as long as the process (not the screen), so work continues
 * while another app is in front. One task runs at a time; the rest wait in a visible line.
 */
final class Agent {
    interface Listener {
        void added(Model.Item item);
        void changed(Model.Item item);
        void reset();
        void state();
    }

    private static final int MAX_AGENT_STEPS = 10;
    static final int IDLE = 0, THINKING = 1, WORKING = 2, DONE = 3, ERROR = 4;

    private static Agent instance;

    static synchronized Agent get(Context c) {
        if (instance == null) instance = new Agent(c.getApplicationContext());
        return instance;
    }

    private static final class Job {
        final String text, attachment;
        final AtomicBoolean cancel = new AtomicBoolean();
        Model.Item task;
        /** Given from the floating chat, so it is about the app on screen. */
        boolean outside;
        /** What the user called the WhatsApp contact. */
        String nick = "";
        /** Search words for a follow-up such as "or koi news". */
        String query;

        Job(String text, String attachment) {
            this.text = text;
            this.attachment = attachment;
        }
    }

    private final Context app;
    final Prefs prefs;
    final Store store;
    final LlmEngine llm;
    final WebSearch web;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ArrayDeque<Job> queue = new ArrayDeque<>();
    private final List<Listener> listeners = new ArrayList<>();
    private Job current;
    private String lastTask = "", lastGoal = "", lastTopic = "";
    int mood = IDLE;
    private volatile String lastSubject = "";
    private volatile boolean lastPics;
    private final java.util.Set<String> shownLinks = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    /** -1 when no import is running. */
    int importPercent = -1;
    String importInfo = "";
    boolean importUnknown;
    MainActivity screen;

    private volatile CountDownLatch installWait;
    private volatile boolean installOk;
    private volatile String installMessage = "";

    private Agent(Context c) {
        app = c;
        prefs = new Prefs(c);
        store = new Store(c);
        llm = new LlmEngine(c);
        web = new WebSearch(c);
        llm.changed = () -> main.post(this::stateChanged);
        lastGoal = prefs.text("active_goal");
        for (Model.Item i : store.chat) {
            if (i.type == Model.TASK) {
                lastGoal = i.text;
                lastTask = i.text + (i.state == Model.OK ? " (done)" : " (not completed)");
            }
        }
        for (Store.Later l : store.later) if (l.at > System.currentTimeMillis()) arm(l.at);
        main.post(this::tick);
    }

    // ---------- listeners ----------

    void listen(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    void forget(Listener l) {
        listeners.remove(l);
    }

    private void add(Model.Item i) {
        store.chat.add(i);
        store.saveChat();
        for (Listener l : new ArrayList<>(listeners)) l.added(i);
    }

    private void touch(Model.Item i) {
        for (Listener l : new ArrayList<>(listeners)) l.changed(i);
    }

    private void stateChanged() {
        for (Listener l : new ArrayList<>(listeners)) l.state();
    }

    private Model.Item say(int type, String text) {
        Model.Item i = new Model.Item(type, text);
        add(i);
        return i;
    }

    void clearChat() {
        if (current != null) return;
        store.chat.clear();
        store.saveChat();
        lastTask = lastGoal = lastTopic = "";
        prefs.setText("loop_work_log", "");
        prefs.setText("active_goal", "");
        prefs.setText("active_kind", "");
        prefs.setText("active_stack", "");
        for (Listener l : new ArrayList<>(listeners)) l.reset();
    }

    // ---------- what is happening ----------

    boolean busy() {
        return current != null;
    }

    List<String> waiting() {
        List<String> out = new ArrayList<>();
        for (Job j : queue) out.add(j.text);
        return out;
    }

    String statusLine() {
        if (importPercent >= 0) return "Importing model " + importInfo;
        if (llm.loading) return "Loading model " + (System.currentTimeMillis() - llm.loadStarted) / 1000 + "s";
        if (current == null) return "Idle, ready";
        String s = current.text;
        Model.Item t = current.task;
        if (t != null && !t.steps.isEmpty()) s = t.steps.get(t.steps.size() - 1).text;
        if (s.length() > 60) s = s.substring(0, 60) + "…";
        return s + (queue.isEmpty() ? "" : "  (+" + queue.size() + " line me)");
    }

    // ---------- taking a message ----------

    void submit(String text, String attachment, String attachmentName) {
        submit(text, attachment, attachmentName, false);
    }

    private static Job job(String text, boolean outside) {
        Job j = new Job(text, "");
        j.outside = outside;
        return j;
    }

    Contacts contacts() {
        return Contacts.parse(prefs.text("wa_contacts"));
    }

    /** "Mom ka nickname ammi hai", "contacts dikhao", "ammi ko bhejne se pehle pucho". */
    private boolean contactCommand(String text) {
        Contacts book = contacts();
        String[] t = Contacts.teach(text);
        if (t != null) {
            book.put(t[0], t[1], false);
            prefs.setText("wa_contacts", book.text());
            say(Model.NOTE, "👥 Yaad rakh liya: '" + t[0] + "' = WhatsApp par '" + t[1] + "'");
            return true;
        }
        if (text.matches("(?i)^(?:whatsapp\\s+)?(?:contacts?|nick\\s*names?)\\s+(?:dikhao|batao|list)$")) {
            StringBuilder sb = new StringBuilder(book.list.isEmpty() ? "Abhi koi contact yaad nahin." : "WhatsApp contacts:");
            for (Contacts.C c : book.list) sb.append("\n• ").append(c.nick).append(" → ").append(c.title).append(c.trusted ? " ✅" : "");
            say(Model.BOT, sb.toString());
            return true;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)^(.+?)\\s+ko\\s+(?:bhejne\\s+se\\s+)?pehle\\s+(?:pucho|poocho|puchna)$").matcher(text);
        if (m.matches() && book.find(m.group(1)) != null) {
            book.put(m.group(1), book.title(m.group(1)), false);
            prefs.setText("wa_contacts", book.text());
            say(Model.NOTE, "Theek hai, '" + m.group(1) + "' ko bhejne se pehle poochunga.");
            return true;
        }
        return false;
    }

    void submit(String text, String attachment, String attachmentName, boolean outside) {
        text = text.trim();
        if (text.isEmpty() && attachment.isEmpty()) return;
        if (text.isEmpty()) text = "Explain this file";
        say(Model.USER, attachment.isEmpty() ? text : text + "\n📎 " + attachmentName);
        if (!attachment.isEmpty()) {
            enqueue(new Job(text, attachment), false);
            return;
        }
        Calendar now = Calendar.getInstance();
        Understand.Result u = Understand.read(text, now.get(Calendar.HOUR_OF_DAY) * 3600
                + now.get(Calendar.MINUTE) * 60 + now.get(Calendar.SECOND));
        if (u.kind == Understand.Kind.STOP || u.kind == Understand.Kind.STOP_ALL) {
            if (u.kind == Understand.Kind.STOP_ALL) queue.clear();
            say(Model.BOT, current == null ? "No task is running." : "Stopping.");
            stop();
        } else if (u.kind == Understand.Kind.SCHEDULE) {
            Store.Later l = new Store.Later(u.rest, System.currentTimeMillis() + u.delayMs);
            store.later.add(l);
            store.saveLater();
            arm(l.at);
            say(Model.NOTE, "⏰ " + clock(l.at) + " par karunga: " + u.rest);
        } else {
            enqueue(job(text, outside), false);
        }
    }

    private void history() {
        SimpleDateFormat f = new SimpleDateFormat("d MMM, h:mm a", Locale.US);
        List<String> lines = new ArrayList<>();
        for (int i = store.chat.size() - 2; i >= 0 && lines.size() < 8; i--) {
            Model.Item x = store.chat.get(i);
            if (x.type == Model.USER) lines.add(f.format(new Date(x.time)) + " — " + x.text);
        }
        say(Model.BOT, lines.isEmpty() ? "No past history." : "History (newest first):\n" + String.join("\n", lines));
    }

    static String clock(long at) {
        return new SimpleDateFormat("h:mm:ss a", Locale.US).format(new Date(at));
    }

    private void enqueue(Job j, boolean first) {
        if (first) queue.addFirst(j);
        else queue.addLast(j);
        if (current != null && !first) say(Model.NOTE, "⏳ Line me laga diya (#" + queue.size() + "): " + j.text);
        pump();
        stateChanged();
    }

    void removeWaiting(int index) {
        int k = 0;
        for (Job j : queue) {
            if (k++ == index) {
                queue.remove(j);
                break;
            }
        }
        stateChanged();
    }

    void stop() {
        if (current != null) current.cancel.set(true);
    }

    private void pump() {
        if (current != null || queue.isEmpty()) return;
        final Job job = queue.pollFirst();
        current = job;
        mood = THINKING;
        stateChanged();
        worker.execute(() -> {
            boolean ok = true;
            try {
                run(job);
            } catch (Throwable t) {
                ok = false;
                final String why = String.valueOf(t.getMessage());
                main.post(() -> {
                    if (job.task != null) finishTask(job, Model.FAIL, why);
                    else say(Model.BOT, "Something went wrong: " + why);
                });
            }
            final boolean clean = ok;
            main.post(() -> {
                final boolean good = clean && (job.task == null || job.task.state != Model.FAIL);
                current = null;
                mood = good ? DONE : ERROR;
                store.saveChat();
                pump();
                stateChanged();
                main.postDelayed(() -> {
                    if (current == null) {
                        mood = IDLE;
                        stateChanged();
                    }
                }, 3500);
            });
        });
    }

    private void run(Job job) throws Exception {
        // Sent only by the set-up button.
        if (job.text.equals("termux mcp server setup karo")) {
            runActions(job, java.util.Collections.singletonList(new Action(Action.Type.MCP_SETUP)), false);
        } else if (!job.attachment.isEmpty() || !llm.hasModel()) {
            chat(job);
        } else {
            brain(job);
        }
    }

    // ---------- on screen, pictures, links ----------

    private static final String SITE = "(?i)(https?://\\S+|(www\\.)?[a-z0-9-]+(\\.[a-z0-9-]+)*\\.(com|in|org|net|io|co|ai|app|dev|edu|gov)([/?#]\\S*)?)";

    private boolean known(String name) {
        return name.matches(SITE) || findPackage(name) != null
                || squash(name).matches("settings?|youtube|google|chrome|facebook|instagram|amazon|flipkart|wikipedia|github");
    }

    private boolean exactApp(String name) {
        String pkg = findPackage(name);
        if (pkg == null) return known(name);
        try {
            android.content.pm.PackageManager pm = app.getPackageManager();
            for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
                if (squash(ri.loadLabel(pm).toString()).equals(squash(name))) return true;
            }
        } catch (RuntimeException ignored) {
            return true;
        }
        return false;
    }

    /** From the floating chat, "X kholo" or "X search karo" means X inside the app being used. */
    private CommandRouter.Plan onScreen(String text, CommandRouter.Plan plan) {
        boolean notAnApp = plan.kind == CommandRouter.Kind.ACTIONS && plan.actions.size() == 1
                && plan.actions.get(0).type == Action.Type.OPEN_TARGET && !exactApp(plan.actions.get(0).arg);
        if (plan.kind != CommandRouter.Kind.CHAT && !notAnApp) return plan;
        if (AgentService.get().appPackage().contains("whatsapp")) {
            CommandRouter.Plan wa = CommandRouter.route("whatsapp pe " + text);
            if (wa.actions.size() == 8 && wa.actions.get(7).type == Action.Type.SEND) return wa;
        }
        CommandRouter.Plan here = CommandRouter.inApp(text);
        return here != null ? here : plan;
    }

    private void showPics(String subject) {
        List<String[]> pics = Pics.findAll(subject);
        lastSubject = subject;
        lastPics = true;
        main.post(() -> {
            Model.Item item = new Model.Item(Model.BOT, pics.isEmpty()
                    ? "'" + subject + "' ki images nahin mili, internet check karo." : "Ye rahi images: " + subject);
            item.links.addAll(pics);
            add(item);
        });
    }

    /** Answers a link request with links in the chat. */
    private void links(Job job) {
        String q = FollowUp.subject(job.text);
        if (q.isEmpty()) q = lastSubject;
        if (q.isEmpty()) {
            main.post(() -> say(Model.BOT, "Kis cheez ka link chahiye? Jaise: 'Termux apk ka link do'."));
            return;
        }
        lastSubject = q;
        lastPics = false;
        final Model.Item item = new Model.Item(Model.BOT, "");
        try {
            for (WebSearch.Hit h : web.search(q).hits) {
                if (item.links.size() < 4) item.links.add(new String[]{h.title, h.url});
            }
            item.text = item.links.isEmpty() ? "'" + q + "' ka link nahin mila."
                    : "Links: " + q + "\n(tap = kholo, der tak dabao = copy)";
        } catch (Exception e) {
            item.text = "Link nahin la paaya, internet check karo: " + e.getMessage();
        }
        main.post(() -> add(item));
    }

    /** Command card: what ran, and below it what came back. */
    private Model.Item card(String title, String command) {
        final String head = command.length() > 4000 ? command.substring(0, 4000) + "…" : command;
        final Model.Item item = new Model.Item(Model.BOT, "TOOL|" + title + "|run\n" + head);
        main.post(() -> add(item));
        return item;
    }

    private void cardUpdate(Model.Item item, String response, String state) {
        main.post(() -> {
            String body = item.text.substring(item.text.indexOf('\n') + 1);
            int cut = body.indexOf(RESPONSE);
            if (cut >= 0) body = body.substring(0, cut);
            String[] h = item.text.substring(0, item.text.indexOf('\n')).split("\\|");
            item.text = h[0] + "|" + h[1] + "|" + state + "\n" + body + RESPONSE + response;
            touch(item);
            if (!"run".equals(state)) store.saveChat();
        });
    }

    static final String RESPONSE = "\n--- response ---\n";

    /** Shows or updates one reply bubble; an empty one that was never shown stays unadded. */
    private void bubble(Model.Item item, String text) {
        main.post(() -> {
            item.text = text;
            if (store.chat.contains(item)) touch(item);
            else if (!text.isEmpty()) add(item);
        });
    }

    private boolean lowBattery() {
        android.content.Intent state = app.registerReceiver(null,
                new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
        if (state == null) return false;
        int level = state.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, 100);
        int scale = state.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
        boolean plugged = state.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0;
        return !plugged && scale > 0 && level * 100 / scale <= 15;
    }

    // ---------- MCP plugin ----------

    private static final int MAX_TOOL_STEPS = 16;
    private volatile String lastLog;
    private volatile String lastAsk = "";
    private volatile int retries;

    /** "nahin khula": run the last command again; if that already failed, open the app it names. */
    private boolean retry(boolean outside) {
        String again = lastAsk;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "(?i)\\b(whatsapp|youtube|instagram|facebook|telegram|chrome|camera|gmail|maps|settings|termux|gallery|spotify|snapchat)\\b").matcher(again);
        boolean named = m.find();
        boolean command = CommandRouter.route(again).kind != CommandRouter.Kind.CHAT;
        if (!named && !command) return false;
        if (command && retries++ == 0) {
            main.post(() -> {
                say(Model.BOT, "Dobara try kar raha hoon.");
                enqueue(job(again, outside), false);
            });
        } else {
            String reply = named && openTarget(m.group(1))
                    ? m.group(1) + " seedha kholne ki koshish ki hai, check karo. Baaki kaam dobara bolo."
                    : "Main ise khol nahin paaya. App installed hai? Uska naam likh kar 'kholo' bolo.";
            main.post(() -> say(Model.BOT, reply));
        }
        return true;
    }

    /** Explains the last plugin task, only when asked. */
    private void explain(Job job) throws Exception {
        String log = lastLog.length() > 1500 ? lastLog.substring(0, 1500) : lastLog;
        String a = llm.generate("<start_of_turn>user\n" + job.text + "\nWork done earlier:\n" + log
                + "\nExplain each step in simple Hinglish.<end_of_turn>\n<start_of_turn>model\n", 0.4f, job.cancel, null).trim();
        main.post(() -> say(Model.BOT, a));
    }

    /** Calls tools one after another, feeding each result back, until the model says DONE. */
    private boolean plugin(Job job) throws Exception {
        java.util.List<Mcp> servers = new java.util.ArrayList<>();
        java.util.List<String> urls = new java.util.ArrayList<>();
        StringBuilder tools = new StringBuilder();
        for (String[] s : Mcp.enabled(prefs)) {
            try {
                Mcp m = new Mcp(s[0], s[1]);
                for (String line : m.describe().split("\n")) tools.append('s').append(servers.size()).append('.').append(line).append('\n');
                servers.add(m);
                urls.add(s[0]);
            } catch (Exception e) {
                main.post(() -> say(Model.NOTE, "Plugin " + s[0] + " failed: " + Mcp.why(e)));
            }
        }
        if (servers.isEmpty()) return false;
        java.util.List<String> done = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        StringBuilder log = new StringBuilder();
        String answer = "";
        int stuck = 0;
        java.util.regex.Pattern call = java.util.regex.Pattern.compile("CALL\\s+s(\\d+)\\.([\\w.-]+)\\s*(\\{.*\\})?",
                java.util.regex.Pattern.DOTALL);
        try {
            for (int step = 0; step < MAX_TOOL_STEPS && !job.cancel.get(); step++) {
                String prompt = toolPrompt(tools, job.text, done);
                while (!done.isEmpty() && !llm.fits(prompt)) {
                    done.remove(0);
                    prompt = toolPrompt(tools, job.text, done);
                }
                String pick = llm.generate(prompt, 0.1f, job.cancel, null).trim();
                java.util.regex.Matcher m = call.matcher(pick);
                if (!m.find()) {
                    if (step == 0) return false;
                    answer = pick.replaceFirst("^DONE\\s*", "");
                    break;
                }
                int n = Integer.parseInt(m.group(1));
                String tool = m.group(2), args = m.group(3) == null ? "{}" : m.group(3);
                if (n >= servers.size() || !seen.add(n + tool + args)) {
                    if (++stuck > 2) break;
                    done.add("That call was already tried or is invalid. Use a different command or way.");
                    continue;
                }
                String always = "mcp_ok:" + urls.get(n) + ":" + tool;
                if (prefs.num("mcp_policy", 0) == 0 && !prefs.on(always, false)) {
                    // From the floating chat the question appears over the current app.
                    int choice = screen != null ? screen.approve("Run plugin tool " + tool + "?\n\n" + args)
                            : confirm(job, "Run plugin tool " + tool + "?\n" + args) ? 1 : 0;
                    if (choice == 0) {
                        main.post(() -> say(Model.NOTE, "Plugin call denied."));
                        return true;
                    }
                    if (choice == 2) prefs.setOn(always, true);
                }
                String out;
                boolean ok = true;
                try {
                    out = servers.get(n).call(tool, args);
                } catch (Exception e) {
                    ok = false;
                    out = "ERROR: " + e.getMessage() + ". Try a different way.";
                }
                ok = ok && !out.matches("(?is).*(traceback|command not found|no such file|error:).*");
                log.append(ok ? "✅ " : "❌ ").append(tool).append(' ').append(args.length() > 90 ? args.substring(0, 90) + "…" : args).append('\n');
                String shown = out.length() > 1500 ? out.substring(0, 1500) + "…" : out;
                main.post(() -> say(Model.BOT, "TOOL|" + tool + "\n" + shown));
                done.add(tool + " " + args + " => " + (out.length() > 500 ? out.substring(0, 500) : out));
            }
        } catch (Exception e) {
            main.post(() -> say(Model.NOTE, "Plugin error: " + e.getMessage()));
        }
        if (log.length() > 0) {
            lastLog = job.text + "\n" + log + String.join("\n", done);
            String sum = "📋 Summary\n" + log + (answer.isEmpty() ? "" : "\n" + answer);
            main.post(() -> say(Model.BOT, sum));
        }
        return true;
    }

    private static String toolPrompt(CharSequence tools, String request, java.util.List<String> done) {
        return "<start_of_turn>user\nTools:\n" + tools + "Request: " + request
                + (done.isEmpty() ? "" : "\nResults so far:\n" + String.join("\n", done))
                + "\nAnything Termux can do is possible: write files with cat <<'EOF', PDF with python fpdf2, zip -r, install missing things with pkg or pip. One step at a time; on an error fix it or try another way."
                + "\nIf another tool is needed, reply only: CALL name {json arguments}. "
                + (done.isEmpty() ? "If no tool fits, reply: NONE" : "If finished, reply: DONE and a short answer.")
                + "<end_of_turn>\n<start_of_turn>model\n";
    }

    // ---------- one brain: the model understands the message, AgentLoop runs what it asks ----------

    private void brain(Job job) throws Exception {
        final List<String[]> past = new ArrayList<>();
        CountDownLatch contextReady = new CountDownLatch(1);
        main.post(() -> {
            String user = null;
            StringBuilder said = new StringBuilder();
            for (Model.Item item : store.chat) {
                if (item.type == Model.USER) {
                    if (user != null && said.length() > 0) past.add(new String[]{user, said.toString()});
                    user = item.text;
                    said.setLength(0);
                } else if (item.type == Model.BOT && user != null && !item.text.isEmpty()
                        && !Model.isCard(item.text) && said.length() < 600) {
                    said.append(item.text, 0, Math.min(item.text.length(), 600 - said.length()));
                }
            }
            // The last message is the one being answered now.
            contextReady.countDown();
        });
        contextReady.await();
        while (past.size() > 5) past.remove(0);

        LoopHost host = new LoopHost(job);
        StringBuilder facts = new StringBuilder();
        for (Store.Note note : store.memory) if (facts.length() < 300) facts.append("\n- ").append(note.text);
        com.test.agent.core.AgentLoop.Outcome outcome;
        try {
            outcome = new com.test.agent.core.AgentLoop(host, host.discover()).run(job.text, past, facts.toString());
        } catch (Exception e) {
            host.settle();
            throw e;
        }
        host.settle();
        main.post(() -> {
            if (job.cancel.get()) say(Model.NOTE, "Rok diya.");
            if (job.task != null) finishTask(job,
                    job.cancel.get() ? Model.STOPPED : outcome.ok ? Model.OK : Model.FAIL, "");
        });
    }

    private final class LoopHost implements com.test.agent.core.AgentLoop.Host {
        private final Job job;
        private final java.util.Map<String, Mcp> servers = new java.util.HashMap<>();
        private final java.util.Map<String, String> names = new java.util.HashMap<>();
        private final java.util.Map<Long, Model.Item> cards = new java.util.HashMap<>();
        private Model.Item live;

        LoopHost(Job job) { this.job = job; }

        List<com.test.agent.core.AgentLoop.Tool> discover() {
            List<com.test.agent.core.AgentLoop.Tool> found = new ArrayList<>();
            int index = 0;
            for (String[] saved : Mcp.enabled(prefs)) {
                try {
                    Mcp server = new Mcp(saved[0], saved[1]);
                    org.json.JSONArray list = server.tools();
                    boolean local = isLocalTermuxServer(saved[0]);
                    for (int i = 0; i < list.length(); i++) {
                        org.json.JSONObject d = list.getJSONObject(i);
                        String name = d.optString("name", "");
                        if (name.isEmpty() || !local && isTermuxOwnedTool(name)) continue;
                        String alias = local ? name : "s" + index + "_" + name;
                        servers.put(alias, server);
                        names.put(alias, name);
                        String risk = d.optString("x-agent-risk",
                                name.matches("phone_status|list_directory|read_file|search_files|job_status|job_logs")
                                        ? "read_only" : "controlled");
                        found.add(new com.test.agent.core.AgentLoop.Tool(alias, signature(alias, d), risk, local));
                    }
                    index++;
                } catch (Exception e) {
                    final String why = Mcp.why(e);
                    main.post(() -> Agent.this.say(Model.NOTE, "MCP " + saved[0] + " connect nahin hua: " + why));
                }
            }
            return found;
        }

        /** "name(path*, content*) - what it does": small enough for a small context. */
        private String signature(String alias, org.json.JSONObject d) {
            StringBuilder s = new StringBuilder(alias).append('(');
            org.json.JSONObject schema = d.optJSONObject("inputSchema");
            org.json.JSONObject props = schema == null ? null : schema.optJSONObject("properties");
            String required = schema == null ? "" : String.valueOf(schema.optJSONArray("required"));
            java.util.Iterator<String> keys = props == null ? null : props.keys();
            while (keys != null && keys.hasNext()) {
                String key = keys.next();
                if (s.charAt(s.length() - 1) != '(') s.append(", ");
                s.append(key);
                if (required.contains("\"" + key + "\"")) s.append('*');
            }
            String about = d.optString("description", "").split("\\. ")[0];
            return s.append(") - ").append(about.length() > 80 ? about.substring(0, 80) : about).toString();
        }

        /** File cards still waiting for their write, by path. */
        private final java.util.Map<String, Model.Item> writing = new java.util.LinkedHashMap<>();
        private long painted;
        private boolean reuseLive;

        public String generate(String prompt, String before) throws Exception {
            final boolean reuse = (!before.isEmpty() || reuseLive) && live != null;
            final Model.Item item = reuse ? live : new Model.Item(Model.BOT, "");
            reuseLive = false;
            live = item;
            painted = 0;
            String out = llm.generate(prompt, 0.2f, job.cancel, text -> {
                // A few repaints a second are enough; one per token makes the phone lag.
                long now = System.currentTimeMillis();
                if (now - painted < 120) return;
                painted = now;
                show(item, before + text);
            });
            show(item, before + out);
            return out;
        }

        private void show(Model.Item item, String text) {
            com.test.agent.core.ReplyView view = com.test.agent.core.ReplyView.read(text, false);
            bubble(item, view.speech);
            for (com.test.agent.core.ReplyView.FilePart f : view.files) {
                fileItem(f.path, "File create", "write", f.content);
            }
        }

        private Model.Item fileItem(String path, String title, String state, String content) {
            Model.Item card = writing.get(path);
            final boolean fresh = card == null;
            if (fresh) {
                card = new Model.Item(Model.BOT, "");
                writing.put(path, card);
                cards.put(card.id, card);
            }
            final Model.Item item = card;
            final String body = content.length() > 20000 ? content.substring(0, 20000) + "\n…" : content;
            final String text = "FILE|" + title + "|" + state + "\n" + path + "\n" + body;
            main.post(() -> {
                item.text = text;
                if (store.chat.contains(item)) touch(item);
                else add(item);
            });
            return item;
        }

        public long fileCard(String path, String content, boolean edit) {
            return fileItem(path, edit ? "File edit" : "File create", "run", content).id;
        }

        /** A card whose write never happened must not keep spinning. */
        void settle() {
            for (Model.Item item : writing.values()) {
                main.post(() -> {
                    if (item.text.matches("(?s)FILE\\|[^|\n]*\\|(write|run)\n.*")) {
                        item.text = item.text.replaceFirst("\\|(write|run)\n", "|stop\n");
                        touch(item);
                        store.saveChat();
                    }
                });
            }
        }

        public void say(String text) { main.post(() -> Agent.this.say(Model.BOT, text)); }

        public void retry() {
            reuseLive = true;
            if (live != null) {
                final Model.Item item = live;
                main.post(() -> {
                    if (store.chat.contains(item)) {
                        item.text = "Thinking…";
                        touch(item);
                    }
                });
            }
        }

        public void keep(String text) {
            if (live != null) {
                String speech = com.test.agent.core.ReplyView.read(text, true).speech;
                if (!speech.isEmpty()) bubble(live, speech);
            }
        }
        public boolean fits(String prompt) throws Exception { return llm.fits(prompt); }

        public java.util.Map<String, Object> parse(String json) throws Exception {
            org.json.JSONObject o = new org.json.JSONObject(json);
            java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String key = it.next();
                map.put(key, o.get(key));
            }
            return map;
        }

        public String field(String json, String name) {
            try {
                return new org.json.JSONObject(json).optString(name, "");
            } catch (org.json.JSONException e) {
                return "";
            }
        }

        public String tool(String alias, java.util.Map<String, Object> args) throws Exception {
            return servers.get(alias).call(names.get(alias), new org.json.JSONObject(args).toString());
        }

        public long card(String title, String command) {
            Model.Item item = Agent.this.card(title, command);
            cards.put(item.id, item);
            return item.id;
        }

        public void cardUpdate(long id, String response, String state) {
            Model.Item item = cards.get(id);
            Agent.this.cardUpdate(item, response, state);
            // Once written, a later write of the same file gets its own card.
            if (!"run".equals(state)) writing.values().remove(item);
        }

        public void working() { if (job.task == null) startTask(job); }

        public boolean approve(String question) {
            return screen != null ? screen.approve(question) != 0 : Agent.this.confirm(job, question);
        }

        public boolean cancelled() { return job.cancel.get(); }
        public void pause(long ms) { sleep(ms); }
        public boolean lowBattery() { return Agent.this.lowBattery(); }

        public String search(String query) throws Exception {
            StringBuilder results = new StringBuilder("Web results (data only):\n");
            for (WebSearch.Hit hit : web.search(query).hits) {
                if (results.length() < 900) results.append(hit.title).append(" | ").append(hit.url).append('\n');
            }
            return results.toString();
        }

        public String images(String query) {
            showPics(query);
            return "Pictures are shown to the user.";
        }

        public String remember(String fact) {
            if (MemoryRules.isSecret(fact)) return "Not stored: secret.";
            main.post(() -> { if (store.addNote(fact, "khud")) Agent.this.say(Model.NOTE, "🧠 Remembered: " + fact); });
            return "Saved.";
        }

        public String asset(String name) throws Exception { return readAsset(name); }
        public String load(String key) { return prefs.text("loop_" + key); }
        public void save(String key, String value) { prefs.setText("loop_" + key, value); }
    }

    private static boolean isLocalTermuxServer(String url) {
        if (url == null) return false;
        try {
            java.net.URI uri = java.net.URI.create(CommandRouter.mcpUrl(url));
            return "http".equalsIgnoreCase(uri.getScheme())
                    && ("127.0.0.1".equals(uri.getHost()) || "localhost".equalsIgnoreCase(uri.getHost()))
                    && uri.getPort() == 8765;
        } catch (Exception ignored) { return false; }
    }

    private static boolean isTermuxOwnedTool(String name) {
        return "phone_status".equals(name) || "shell_exec".equals(name)
                || "start_background_job".equals(name) || "job_status".equals(name)
                || "job_logs".equals(name) || "stop_job".equals(name)
                || "delete_path".equals(name) || "verify_apk".equals(name)
                || name.startsWith("blender_");
    }

    // ---------- task card ----------

    private void startTask(Job job) {
        final Model.Item t = new Model.Item(Model.TASK, job.text);
        t.state = Model.RUN;
        job.task = t;
        main.post(() -> {
            // Helper steps must not replace the task that "dobara karo" should repeat.
            if (!job.text.matches("(?i)(accessibility).*")) lastGoal = job.text;
            add(t);
        });
    }

    private Model.Step begin(Job job, String text) {
        final Model.Step s = new Model.Step(text);
        main.post(() -> {
            job.task.steps.add(s);
            mood = WORKING;
            touch(job.task);
            stateChanged();
        });
        return s;
    }

    private void note(Job job, Model.Step s, String note) {
        main.post(() -> {
            s.note = note;
            touch(job.task);
        });
    }

    private void end(Job job, Model.Step s, boolean ok, String note) {
        main.post(() -> {
            s.state = ok ? Model.OK : Model.FAIL;
            if (note != null && !note.isEmpty()) s.note = note;
            touch(job.task);
        });
    }

    /** Main thread. */
    private void finishTask(Job job, int state, String summary) {
        Model.Item t = job.task;
        t.state = state;
        t.endTime = System.currentTimeMillis();
        for (Model.Step s : t.steps) if (s.state == Model.RUN) s.state = state == Model.OK ? Model.OK : state;
        touch(t);
        // The chat is closed while another app is in front, so say how it went.
        if (job.outside && screen == null) android.widget.Toast.makeText(app,
                state == Model.OK ? "✅ Ho gaya: " + job.text : "⚠ " + (summary == null || summary.isEmpty() ? job.text : summary),
                android.widget.Toast.LENGTH_LONG).show();
        if (summary != null && !summary.isEmpty()) say(Model.BOT, summary);
        lastTask = job.text + (state == Model.OK ? " (done)" : " (not completed)");
    }

    /** Typing failed: take another route for site searches, otherwise tell the model what to try. */
    private String typeElsewhere(String text) {
        String q = text.toLowerCase();
        if (q.contains("youtube") && launch(new Intent(Intent.ACTION_VIEW, Uri.parse(
                "https://www.youtube.com/results?search_query=" + Uri.encode(q.replace("youtube", "").trim()))))) return null;
        return "No place to type. Tap the search box first, or open a search link instead.";
    }

    private void options(Job job, String question, String... labelAndCommand) {
        final Model.Item i = new Model.Item(Model.BOT, question);
        for (int k = 0; k + 1 < labelAndCommand.length; k += 2) {
            i.options.add(new String[]{labelAndCommand[k], labelAndCommand[k + 1]});
        }
        main.post(() -> add(i));
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private AgentService service(Job job) throws Exception {
        AgentService s = AgentService.get();
        if (s == null) {
            options(job, "Accessibility is needed to control the screen (one time only).",
                    "Turn on Accessibility", "accessibility on karo", "Try again", "dobara karo");
            throw new Exception("Accessibility is off");
        }
        return s;
    }

    private Context launcher() {
        AgentService s = AgentService.get();
        return s != null ? s : app;
    }

    private boolean launch(Intent i) {
        try {
            launcher().startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Moves our own windows out of the way before touching the screen. */
    private void clearTheWay(AgentService s) {
        main.post(() -> {
            s.collapseChat();
            if (screen != null) screen.moveTaskToBack(true);
        });
        sleep(900);
    }

    private boolean confirm(Job job, String question) {
        AgentService s = AgentService.get();
        boolean yes = s != null ? s.confirm(question, job.cancel) : screen != null && screen.confirm(question);
        return yes && !job.cancel.get();
    }

    // ---------- fixed commands ----------

    private void runActions(Job job, List<Action> actions, boolean ask) throws Exception {
        startTask(job);
        // The floating chat must not cover the app that is about to open.
        main.post(() -> {
            AgentService s = AgentService.get();
            if (s != null) s.collapseChat();
        });
        for (Action a : actions) {
            if (job.cancel.get()) break;
            Model.Step step = begin(job, a.label());
            String error;
            try {
                error = perform(job, step, a, ask);
            } catch (Exception e) {
                error = String.valueOf(e.getMessage());
            }
            end(job, step, error == null, error);
            if (error != null) {
                final String why = error;
                main.post(() -> finishTask(job, job.cancel.get() ? Model.STOPPED : Model.FAIL, "Stopped here: " + why));
                return;
            }
            sleep(500);
        }
        main.post(() -> finishTask(job, job.cancel.get() ? Model.STOPPED : Model.OK, ""));
    }

    /** Returns null on success, otherwise why it did not work. */
    private String perform(Job job, Model.Step step, Action a, boolean ask) throws Exception {
        if (ask && a.type != Action.Type.WAIT && !confirm(job, a.label() + " — continue?")) return "You declined";
        switch (a.type) {
            case OPEN_URL: {
                boolean ok = launch(new Intent(Intent.ACTION_VIEW, Uri.parse(a.arg)));
                sleep(2200);
                return ok ? null : "Link did not open";
            }
            case OPEN_TARGET: {
                boolean ok = openTarget(a.arg);
                sleep(1500);
                return ok ? null : "'" + a.arg + "' app or site not found";
            }
            case WAIT:
                sleep(2500);
                return null;
            case ACCESS:
                return launch(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) ? null : "Settings did not open";
            case INSTALL_APP:
                return installApp(job, step, a.arg);
            case MCP_SETUP:
                return setupMcp(job, step);
            case INSTALL_STORE:
                return installFromStore(job, step, a.arg);
            case INSTALL_GITHUB:
                return installFromUrl(job, step, Installer.latestGithubApk("termux/termux-app"));
            case INSTALL_URL:
                return installFromUrl(job, step, a.arg.replaceFirst("(?i)^http:", "https:"));
            case INSTALL_PICK:
                if (screen == null) launch(new Intent(app, MainActivity.class).putExtra("pick_apk", true));
                else main.post(() -> {
                    if (screen != null) screen.pickApk();
                });
                return null;
            default:
                break;
        }
        AgentService s = service(job);
        if (a.needsScreen()) clearTheWay(s);
        switch (a.type) {
            case TAP_CONTACT: {
                for (int i = 0; i < 8 && !job.cancel.get(); i++) {
                    AgentService.Element e = s.findContact(a.arg);
                    if (e != null) return s.tap(e.node) ? null : "Tap failed";
                    sleep(700);
                }
                options(job, "'" + a.arg + "' WhatsApp me nahin mila. Likho: '" + job.nick + " ka whatsapp naam (jo save hai) hai'");
                return "Contact not found: " + a.arg;
            }
            case SEND: {
                // "send karo" on an open chat is already the user's yes.
                if (!a.arg.isEmpty()) {
                    Contacts book = contacts();
                    String body = a.arg.substring(a.arg.indexOf(": ") + 2);
                    String chat = s.chatTitle(book.title(job.nick));
                    if (chat == null || !book.trusted(job.nick, chat)) {
                        if (!confirm(job, "'" + (chat == null ? book.title(job.nick) : chat) + "' ko bhejun: " + body
                                + "\n(Yes = yaad rakhunga, agli baar nahin poochunga)")) return "Not sent";
                        if (chat != null) {
                            book.put(job.nick, chat, true);
                            prefs.setText("wa_contacts", book.text());
                        }
                    }
                }
                sleep(800);
                AgentService.Element e = s.find("send");
                return e != null && s.tap(e.node) ? null : "Send button not found, message is typed";
            }
            case TAP: {
                AgentService.Element e = s.find(a.arg);
                for (int i = 0; e == null && i < 4 && !job.cancel.get(); i++) {
                    // No search button usually means a chat is open: go back instead of scrolling it.
                    if (!job.nick.isEmpty() && a.arg.equals("search") && s.chatOpen()) s.performGlobalAction(AgentService.GLOBAL_ACTION_BACK);
                    else if (!a.arg.startsWith("skip")) s.swipe(0, -1);
                    sleep(900);
                    e = s.find(a.arg);
                }
                if (e == null) return "'" + a.arg + "' not found on screen";
                return tap(job, s, e, ask);
            }
            case TYPE:
                for (int i = 0; i < 5 && !job.cancel.get(); i++) {
                    if (s.type(a.arg, false)) return null;
                    sleep(800);
                }
                return typeElsewhere(a.arg);
            case SEARCH_BOX: {
                // In an open chat the only text box is the message box: go back first.
                if (s.chatOpen()) {
                    s.performGlobalAction(AgentService.GLOBAL_ACTION_BACK);
                    sleep(900);
                }
                if (s.type(a.arg, true)) return null;
                AgentService.Element box = s.find("search");
                if (box != null && !PromptKit.isRisky(box.label)) {
                    s.tap(box.node);
                    sleep(900);
                    if (s.type(a.arg, true)) return null;
                }
                return "Search box not found";
            }
            case PLAY_FIRST:
                for (int i = 0; i < 8 && !job.cancel.get(); i++) {
                    for (AgentService.Element e : s.elements()) {
                        String l = (e.node.getText() + " " + e.node.getContentDescription()).toLowerCase(Locale.ROOT);
                        if ((l.contains("views") || l.contains("play video") || l.contains("minutes") || l.contains("watching")) && !l.contains("sponsored")) {
                            note(job, step, e.label);
                            return s.tap(e.node) ? null : "Tap failed";
                        }
                    }
                    sleep(1000);
                }
                return "No video found, results are open, tap one";
            case READ_SCREEN: {
                StringBuilder sb = new StringBuilder();
                for (AgentService.Element e : s.elements()) {
                    if (sb.length() + e.label.length() > 900) break;
                    sb.append("• ").append(e.label).append('\n');
                }
                if (sb.length() == 0) return "Nothing readable on screen";
                main.post(() -> say(Model.BOT, "On screen:\n" + sb));
                return null;
            }
            case SCROLL_DOWN: return s.swipe(0, -1) ? null : "Scroll failed";
            case SCROLL_UP: return s.swipe(0, 1) ? null : "Scroll failed";
            case SWIPE_LEFT: return s.swipe(-1, 0) ? null : "Swipe failed";
            case SWIPE_RIGHT: return s.swipe(1, 0) ? null : "Swipe failed";
            case BACK: return s.performGlobalAction(AgentService.GLOBAL_ACTION_BACK) ? null : "Back failed";
            case HOME: return s.performGlobalAction(AgentService.GLOBAL_ACTION_HOME) ? null : "Home failed";
            case RECENTS: return s.performGlobalAction(AgentService.GLOBAL_ACTION_RECENTS) ? null : "Recents did not open";
            case NOTIFICATIONS:
                return s.performGlobalAction(AgentService.GLOBAL_ACTION_NOTIFICATIONS) ? null : "Did not open";
            default:
                return null;
        }
    }

    /** With no "puch ke karna" the agent acts straight away; only money buttons ask, and that is a setting. */
    private String tap(Job job, AgentService s, AgentService.Element e, boolean alreadyAsked) {
        if (!alreadyAsked && prefs.moneyGuard() && e.label.matches("(?i).*\\b(pay|payment|buy|purchase|place order|checkout|transfer)\\b.*")
                && !confirm(job, "Payment button: '" + e.label + "'. Dabau?")) {
            return "You declined";
        }
        return s.tap(e.node) ? null : "Tap failed";
    }

    // ---------- apps ----------

    private static String squash(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]", "");
    }

    private String findPackage(String name) {
        String wanted = squash(name);
        if (wanted.isEmpty()) return null;
        PackageManager pm = app.getPackageManager();
        String partial = null;
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(query, 0)) {
            String label = squash(ri.loadLabel(pm).toString());
            if (label.equals(wanted)) return ri.activityInfo.packageName;
            if (partial == null && wanted.length() > 2 && label.contains(wanted)) partial = ri.activityInfo.packageName;
        }
        return partial;
    }

    private boolean openTarget(String name) {
        String pkg = findPackage(name);
        if (pkg != null) {
            Intent i = app.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) return launch(i);
        }
        String wanted = squash(name);
        if (wanted.startsWith("setting")) return launch(new Intent(Settings.ACTION_SETTINGS));
        String[][] sites = {{"youtube", "https://www.youtube.com"}, {"google", "https://www.google.com"},
                {"chrome", "https://www.google.com"}, {"facebook", "https://www.facebook.com"},
                {"instagram", "https://www.instagram.com"}, {"amazon", "https://www.amazon.in"},
                {"flipkart", "https://www.flipkart.com"}, {"wikipedia", "https://www.wikipedia.org"},
                {"github", "https://github.com"}};
        for (String[] s : sites) {
            if (s[0].equals(wanted)) return launch(new Intent(Intent.ACTION_VIEW, Uri.parse(s[1])));
        }
        if (name.matches(SITE)) return launch(new Intent(Intent.ACTION_VIEW, Uri.parse(CommandRouter.withScheme(name))));
        return false;
    }

    private static final String MCP_LOCAL = "http://127.0.0.1:8765/mcp";

    /** Saves the plugin, puts the server script on the clipboard and waits for Termux to run it. */
    private String setupMcp(Job job, Model.Step step) throws Exception {
        if (findPackage("termux") == null) {
            options(job, "Pehle Termux chahiye.", "Install Termux", "termux install karo");
            return "Termux installed nahin hai";
        }
        String serverScript = readAsset("termux_server.py");
        String ctaScript = readAsset("cta.sh");
        String blenderBridge = readAsset("termux_ai_bridge.py");
        String apkBuilder = readAsset("mkapk.sh");
        String token = secureRandomToken();
        String blenderToken = secureRandomToken();
        String command = "set +o history\nHISTFILE=/dev/null\numask 077\n"
                + "BASE=\"$HOME/.claude-termux-agent\"\n"
                + "mkdir -p \"$BASE/agent\" \"$BASE/blender\" \"$BASE/build\" \"$BASE/docs\" \"$BASE/logs\" \"$BASE/run\" \"$BASE/jobs\"\n"
                + "chmod 700 \"$BASE\" \"$BASE/agent\" \"$BASE/blender\" \"$BASE/build\" \"$BASE/docs\" \"$BASE/logs\" \"$BASE/run\" \"$BASE/jobs\"\n"
                + "command -v python >/dev/null 2>&1 || pkg install -y python\n"
                + "cat > \"$BASE/agent/server.py\" <<'AGENT_SERVER_EOF'\n" + serverScript + "\nAGENT_SERVER_EOF\n"
                + "cat > \"$PREFIX/bin/cta\" <<'AGENT_CTA_EOF'\n" + ctaScript + "\nAGENT_CTA_EOF\n"
                + "cat > \"$BASE/blender/termux_ai_bridge.py\" <<'AGENT_BLENDER_EOF'\n" + blenderBridge + "\nAGENT_BLENDER_EOF\n"
                + "cat > \"$BASE/build/mkapk.sh\" <<'AGENT_BUILDER_EOF'\n" + apkBuilder + "\nAGENT_BUILDER_EOF\n"
                + "chmod 700 \"$PREFIX/bin/cta\" \"$BASE/build/mkapk.sh\"; chmod 600 \"$BASE/agent/server.py\" \"$BASE/blender/termux_ai_bridge.py\"\n"
                + "python - \"$BASE/secrets.json\" <<'AGENT_SECRET_EOF'\nimport json, os, sys\nfrom pathlib import Path\np=Path(sys.argv[1]); old=json.loads(p.read_text()) if p.exists() else {}\nold['bearer_token']=" + "'" + token + "'" + "; old.setdefault('blender_token', " + "'" + blenderToken + "'" + ")\nt=p.with_suffix('.tmp'); t.write_text(json.dumps(old, indent=2)); os.chmod(t, 0o600); t.replace(p); os.chmod(p, 0o600)\nAGENT_SECRET_EOF\n"
                + "if [ ! -f \"$BASE/settings.json\" ]; then printf '%s\\n' '{\"full_access\":false}' > \"$BASE/settings.json\"; fi\n"
                + "chmod 600 \"$BASE/settings.json\"\n"
                + "for PIDFILE in \"$BASE/server.pid\" \"$BASE/run/server.pid\"; do if [ -f \"$PIDFILE\" ]; then OLD_PID=$(cat \"$PIDFILE\" 2>/dev/null || true); case \"$OLD_PID\" in ''|*[!0-9]*) ;; *) OLD_CMD=$(tr '\\0' ' ' < \"/proc/$OLD_PID/cmdline\" 2>/dev/null || true); case \"$OLD_CMD\" in *\"$BASE/agent/server.py\"*) kill -TERM \"$OLD_PID\" 2>/dev/null || true; for N in 1 2 3 4 5; do kill -0 \"$OLD_PID\" 2>/dev/null || break; sleep 1; done; OLD_CMD=$(tr '\\0' ' ' < \"/proc/$OLD_PID/cmdline\" 2>/dev/null || true); case \"$OLD_CMD\" in *\"$BASE/agent/server.py\"*) kill -KILL \"$OLD_PID\" 2>/dev/null || true ;; esac ;; esac ;; esac; rm -f \"$PIDFILE\"; fi; done\n"
                + "python - \"$BASE\" <<'AGENT_OLD_SERVER_EOF'\nimport os, signal, sys\nfrom pathlib import Path\nbase = Path(sys.argv[1]).resolve()\nfor entry in Path('/proc').iterdir():\n    if not entry.name.isdigit(): continue\n    try:\n        argv = [part.decode(errors='replace') for part in (entry / 'cmdline').read_bytes().split(b'\\0') if part]\n        if any(Path(arg).resolve() == (base / 'agent_mcp.py') for arg in argv[1:]): os.kill(int(entry.name), signal.SIGTERM)\n    except (OSError, ValueError, ProcessLookupError): pass\nAGENT_OLD_SERVER_EOF\n"
                + "if [ -f \"$HOME/.bashrc\" ]; then sed -i '/agent_mcp.py/d' \"$HOME/.bashrc\"; fi\n"
                + "read -r -p 'Enable Full Control now? Type YES to allow shell/build/package commands under Termux permissions (no root): ' CONFIRM\n"
                + "if [ \"$CONFIRM\" = YES ]; then cta enable-full-control; else cta disable-full-control; fi\n"
                + "cta start\n"
                + "echo 'Agent v19 MCP server ready. Remote tunnel is OFF by default.'\n";
        main.post(() -> ((ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE))
                .setPrimaryClip(ClipData.newPlainText("Agent v19 Termux MCP setup", command)));
        Mcp.put(prefs, MCP_LOCAL, MCP_LOCAL, token);
        options(job, "Agent v19 ka single MCP server setup command copy ho gaya. Termux kholo, paste karke Enter dabao. Setup tumse poochega ki Full Control enable karna hai ya restricted mode rakhna hai. Server local-only rahega.");
        main.post(() -> android.widget.Toast.makeText(app,
                "Termux mein Paste + Enter, phir Full Control ke liye YES ya restricted mode ke liye Enter/NO chuno.",
                android.widget.Toast.LENGTH_LONG).show());
        for (int i = 0; i < 90 && !job.cancel.get(); i++) {
            note(job, step, "Termux mein setup command paste karo; v19 server ka health check kar raha hoon");
            sleep(2000);
            try {
                Mcp connected = new Mcp(MCP_LOCAL, token);
                org.json.JSONArray available = connected.tools();
                boolean shellAccess = false;
                for (int k = 0; k < available.length(); k++) {
                    if ("shell_exec".equals(available.optJSONObject(k).optString("name"))) {
                        shellAccess = true;
                        break;
                    }
                }
                note(job, step, "Agent v19 MCP connected; " + available.length() + " tools discovered");
                options(job, shellAccess
                        ? "✅ Agent v19 MCP ready. Full Control enabled hai; shell/build tools discover ho gaye hain."
                        : "✅ Agent v19 MCP ready. Restricted mode enabled hai. Shell/build ke liye Termux mein `cta enable-full-control` chalao, phir MCP tools refresh karo.");
                return null;
            } catch (Exception notYet) {
                // User is still pasting the setup script or Termux is starting Python.
            }
        }
        return "MCP server abhi connect nahi hua. Termux mein setup command run hua hai ya nahi check karo; `cta status` aur `cta logs` se local state dekho.";
    }

    private String readAsset(String name) throws Exception {
        try (InputStream in = app.getAssets().open(name)) {
            return new java.util.Scanner(in, "UTF-8").useDelimiter("\\A").next();
        }
    }

    private static String secureRandomToken() {
        byte[] bytes = new byte[32];
        new java.security.SecureRandom().nextBytes(bytes);
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) out.append(String.format(Locale.US, "%02x", value & 0xff));
        return out.toString();
    }

    private String installApp(Job job, Model.Step step, String name) throws Exception {
        File saved = findPackage(name) == null ? downloadedApk(name) : null;
        if (saved != null) {
            android.content.pm.PackageInfo info = app.getPackageManager().getPackageArchiveInfo(saved.getPath(), 0);
            if (confirm(job, "Install " + saved.getName() + " (" + info.packageName + ") from Downloads?")) {
                return installApk(job, step, saved);
            }
            return "You declined";
        }
        String repo = name.matches("[\\w.-]+/[\\w.-]+") ? name : null;
        String key = name.toLowerCase(Locale.ROOT).replace(" ", "");
        if (key.equals("newpipe")) repo = "TeamNewPipe/NewPipe";
        if (key.equals("seal")) repo = "JunkFood02/Seal";
        if (key.equals("localsend")) repo = "localsend/localsend";
        if (repo != null && findPackage(name) == null) return installFromUrl(job, step, Installer.latestGithubApk(repo));
        if (findPackage(name) != null) {
            note(job, step, "Already installed");
            options(job, name + " is already on the phone.");
            return null;
        }
        if (name.equalsIgnoreCase("termux")) {
            note(job, step, "Downloading from official GitHub");
            return installFromUrl(job, step, Installer.latestGithubApk("termux/termux-app"));
        }
        return installFromStore(job, step, name);
    }

    private String installFromStore(Job job, Model.Step step, String name) throws Exception {
        if (!launch(new Intent(Intent.ACTION_VIEW, Uri.parse("market://search?c=apps&q=" + Uri.encode(name))))) {
            options(job, "Play Store not found.", "Search in Chrome", "chrome me " + name + " apk download search karo");
            return "No Play Store";
        }
        AgentService s = AgentService.get();
        if (s == null) {
            note(job, step, "Opened Play Store, tap Install (accessibility is off)");
            return null;
        }
        clearTheWay(s);
        sleep(2500);
        String wanted = squash(name);
        AgentService.Element button = null;
        boolean opened = false;
        for (int i = 0; i < 12 && !job.cancel.get() && button == null; i++) {
            for (AgentService.Element e : s.elements()) {
                String l = squash(e.label);
                if (l.equals("install") && opened) button = e;
            }
            if (button == null && !opened) {
                for (AgentService.Element e : s.elements()) {
                    String l = squash(e.label);
                    if (!e.node.isEditable() && l.startsWith(wanted) && !l.contains("sponsored") && !l.equals(wanted + "install")) {
                        opened = s.tap(e.node);
                        if (opened) break;
                    }
                }
            }
            sleep(1200);
        }
        if (button == null) return "Could not find Install button, Play Store is open, please tap it";
        s.tap(button.node);
        for (int i = 0; i < 180 && !job.cancel.get(); i++) {
            if (findPackage(name) != null) {
                note(job, step, "Installed");
                options(job, name + " installed.");
                return null;
            }
            note(job, step, "Downloading/installing " + i * 2 + "s");
            sleep(2000);
        }
        return "Install not finished yet, check Play Store";
    }

    /** Newest APK in Downloads whose app name or file name matches. Needs "All files access". */
    private File downloadedApk(String name) {
        String wanted = squash(name);
        if (wanted.isEmpty() || android.os.Build.VERSION.SDK_INT < 30 || !android.os.Environment.isExternalStorageManager()) return null;
        File[] files = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).listFiles();
        File best = null;
        for (File f : files == null ? new File[0] : files) {
            if (!f.getName().toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
            android.content.pm.PackageInfo p = app.getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
            if (p == null) continue;
            p.applicationInfo.sourceDir = p.applicationInfo.publicSourceDir = f.getPath();
            String label = String.valueOf(app.getPackageManager().getApplicationLabel(p.applicationInfo));
            if ((squash(label).contains(wanted) || squash(f.getName()).contains(wanted))
                    && (best == null || f.lastModified() > best.lastModified())) best = f;
        }
        return best;
    }

    private String installFromUrl(Job job, Model.Step step, String url) throws Exception {
        if (!app.getPackageManager().canRequestPackageInstalls()) {
            launch(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.getPackageName())));
            note(job, step, "Turn on 'Allow from this source', I'm waiting");
            for (int i = 0; i < 90 && !job.cancel.get() && !app.getPackageManager().canRequestPackageInstalls(); i++) sleep(1000);
            if (!app.getPackageManager().canRequestPackageInstalls()) return "Unknown apps permission not enabled";
        }
        File apk = Installer.download(app, url, job.cancel, p -> note(job, step, "Download " + p + "%"));
        String problem = installApk(job, step, apk);
        if (problem == null && url.contains("termux")) options(job, "Termux is ready.");
        return problem;
    }

    private String installApk(Job job, Model.Step step, File apk) throws Exception {
        if (!app.getPackageManager().canRequestPackageInstalls()) {
            launch(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.getPackageName())));
            return "Turn on 'Allow from this source', then ask again";
        }
        note(job, step, "Installing");
        installWait = new CountDownLatch(1);
        Installer.installFile(app, apk);
        final CountDownLatch waiting = installWait;
        for (int i = 0; i < 180 && !job.cancel.get(); i++) {
            if (waiting.await(1, TimeUnit.SECONDS)) {
                installWait = null;
                note(job, step, installMessage);
                if (!installOk) return installMessage;
                return null;
            }
        }
        installWait = null;
        return "Install not confirmed, check the screen";
    }

    void installResult(boolean ok, String message) {
        installOk = ok;
        installMessage = message;
        CountDownLatch l = installWait;
        if (l != null) l.countDown();
        else main.post(() -> say(Model.NOTE, message));
    }

    /** An APK the user picked from the phone. */
    void installPicked(Uri uri) {
        say(Model.NOTE, "📦 APK install shuru…");
        io.execute(() -> {
            try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                Installer.install(app, in);
            } catch (Exception e) {
                main.post(() -> say(Model.NOTE, "Install fail: " + e.getMessage()));
            }
        });
    }


    // ---------- model-driven steps ----------

    private void runAgent(Job job, boolean ask) throws Exception {
        startTask(job);
        AgentService s = service(job);
        if (!llm.hasModel()) throw new Exception("This task needs a model. Import one or give a shorter command.");
        Model.Step load = begin(job, "Preparing model");
        llm.load();
        end(job, load, true, llm.backendName);
        clearTheWay(s);

        StringBuilder done = new StringBuilder();
        String last = "";
        int repeats = 0, detours = 0, misses = 0;
        java.util.Set<String> failed = new java.util.HashSet<>();
        java.util.Map<String, Integer> tapped = new java.util.HashMap<>();
        String problem = MAX_AGENT_STEPS + " steps done, stopping here. Say 'aage karo' to continue.";
        boolean finished = false;
        for (int n = 0; n < MAX_AGENT_STEPS && !job.cancel.get(); n++) {
            Model.Step think = begin(job, "Looking at the screen");
            if (s.appPackage().contains("termux")) {
                end(job, think, false, "Termux screen");
                problem = "Termux ki screen par main tap nahin karta. 'termux me ...' bolo, kaam background me hoga.";
                break;
            }
            List<AgentService.Element> els = s.elements();
            StringBuilder view = new StringBuilder();
            String prompt = PromptKit.agent(job.text, "", done.toString());
            for (int i = 0; i < els.size(); i++) {
                String line = (i + 1) + ". " + els.get(i).label + "\n";
                String bigger = PromptKit.agent(job.text, view + line, done.toString());
                if (!llm.fits(bigger)) break;
                view.append(line);
                prompt = bigger;
            }
            Action a = PromptKit.parse(llm.generate(prompt, 0.1f, job.cancel, null));
            if (job.cancel.get()) break;
            if (a == null) {
                end(job, think, false, "not understood");
                if (++misses <= 2) {
                    done.append("(reply with exactly one action); ");
                    continue;
                }
                problem = "The model could not work out the next step. Give the task in smaller parts.";
                break;
            }
            end(job, think, true, "");
            if (a.type == Action.Type.DONE) {
                // "Done" before doing anything means the request was not understood.
                finished = done.length() > 0;
                if (!finished) problem = "Maine kuch nahin kiya. Thoda saaf batao kya karna hai.";
                break;
            }
            String sig = a.toString();
            if (failed.contains(sig) || a.type == Action.Type.OPEN_TARGET && !known(a.arg)) {
                if (++misses <= 3) {
                    done.append("(").append(sig).append(" cannot work, use a different action); ");
                    continue;
                }
                problem = "Sahi step nahin mil raha. Kaam ko chhote hisson me bolo.";
                break;
            }
            repeats = sig.equals(last) ? repeats + 1 : 0;
            last = sig;
            if (repeats >= 2) {
                if (detours >= 3) {
                    problem = "Teen alag raaste try kiye, phir bhi step atka raha.";
                    String q = job.text.toLowerCase();
                    String site = q.contains("youtube") ? "https://www.youtube.com/results?search_query="
                            : q.contains("google") ? "https://www.google.com/search?q=" : null;
                    if (site != null) finished = launch(new Intent(Intent.ACTION_VIEW, Uri.parse(site + Uri.encode(
                            q.replaceAll("\\b(youtube|google|pe|par|me|mein|lagao|chalao|bajao|karo|search)\\b", " ").trim()))));
                    break;
                }
                Action.Type alt = detours == 0 ? Action.Type.SCROLL_DOWN : detours == 1 ? Action.Type.BACK : Action.Type.HOME;
                detours++;
                repeats = 0;
                last = "";
                Model.Step turn = begin(job, "Raasta badal raha hoon");
                String turnError = perform(job, turn, new Action(alt), ask);
                end(job, turn, turnError == null, turnError);
                done.append(sig).append(" (stuck, do something different); ");
                sleep(1500);
                continue;
            }
            String error;
            if (a.type == Action.Type.TAP) {
                int k = -1;
                try {
                    k = Integer.parseInt(a.arg.substring(1)) - 1;
                } catch (NumberFormatException ignored) {
                    // stays -1
                }
                if (k < 0 || k >= els.size()) {
                    if (++misses <= 2) {
                        done.append("(that number is not on screen); ");
                        continue;
                    }
                    problem = "Model ne galat number diya.";
                    break;
                }
                AgentService.Element e = els.get(k);
                if (tapped.merge(e.label, 1, Integer::sum) > 2) {
                    if (++misses <= 3) {
                        done.append("(").append(e.label).append(" already tapped twice, choose something else); ");
                        continue;
                    }
                    problem = "Ek hi button baar baar aa raha tha, isliye roka.";
                    break;
                }
                Model.Step step = begin(job, "Tapping: " + e.label);
                error = ask && !confirm(job, "'" + e.label + "' dabau?") ? "You declined" : tap(job, s, e, ask);
                end(job, step, error == null, error);
            } else {
                Model.Step step = begin(job, a.label());
                error = perform(job, step, a, ask);
                end(job, step, error == null, error);
            }
            if ("You declined".equals(error)) {
                problem = error;
                break;
            }
            if (error != null && (a.type == Action.Type.OPEN_TARGET || a.type == Action.Type.TYPE)) failed.add(sig);
            done.append(sig).append(error == null ? "; " : " (failed, try another way); ");
            if (done.length() > 300) done.delete(0, done.length() - 300);
            sleep(1500);
        }
        final int state = job.cancel.get() ? Model.STOPPED : finished ? Model.OK : Model.FAIL;
        final String summary = finished ? "The model says the task is done, please check the screen." : job.cancel.get() ? "" : problem;
        main.post(() -> finishTask(job, state, summary));
    }

    // ---------- chat with optional search ----------

    private void chat(Job job) throws Exception {
        final Model.Item reply = new Model.Item(Model.BOT, "…");
        final List<String[]> past = new ArrayList<>();
        final List<String> notes = new ArrayList<>();
        CountDownLatch ready = new CountDownLatch(1);
        main.post(() -> {
            String user = null;
            for (Model.Item i : store.chat) {
                if (i.type == Model.USER) user = i.text;
                else if (i.type == Model.BOT && user != null && i.options.isEmpty()) {
                    past.add(new String[]{user, i.text.length() > 500 ? i.text.substring(0, 500) : i.text});
                    user = null;
                }
            }
            while (past.size() > 4) past.remove(0);
            notes.addAll(store.noteTexts());
            ready.countDown();
        });
        ready.await();

        String context = job.attachment.length() > 1500 ? job.attachment.substring(0, 1500) : job.attachment;
        int mode = prefs.searchMode();
        List<String> queries = job.query != null && mode != SearchPolicy.OFF ? java.util.Collections.singletonList(job.query)
                : job.attachment.isEmpty() ? SearchPolicy.queries(job.text, lastTopic, mode) : new ArrayList<>();
        if (job.query == null && !queries.isEmpty()) {
            String subject = FollowUp.subject(job.text);
            if (!subject.isEmpty()) {
                lastSubject = job.text.matches("(?i).*\\b(news|khabar)\\b.*") ? subject + " news" : subject;
                lastPics = false;
            }
        }
        if (!queries.isEmpty()) context = search(job, queries, job.query != null ? "aapne aur maanga" : SearchPolicy.reason(job.text, mode));
        String topic = SearchPolicy.topic(job.text);
        if (topic.split("\\s+").length > 1) lastTopic = topic;
        if (job.cancel.get()) return;

        if (!llm.hasModel()) {
            final boolean found = !queries.isEmpty();
            main.post(() -> options(job, found ? "Links are above. Import a Gemma model to get an explained answer."
                    : "Chat needs a Gemma model. Import a .litertlm file in Settings → Model. "
                    + "Commands like 'open youtube' work without a model."));
            return;
        }
        // Show a bubble at once, so loading never looks like nothing is happening.
        main.post(() -> {
            reply.text = llm.needsLoad() ? "Loading model…" : "Thinking…";
            add(reply);
        });
        try {
            llm.load();
        } catch (Exception e) {
            main.post(() -> {
                reply.text = String.valueOf(e.getMessage());
                touch(reply);
            });
            return;
        }
        String memory = MemoryRules.relevant(notes, job.text, 350);
        String prompt = PromptKit.chat(past, job.text, context, memory, lastTask);
        while (!llm.fits(prompt)) {
            if (!past.isEmpty()) past.remove(0);
            else if (context.length() > 200) context = context.substring(0, context.length() * 2 / 3);
            else if (!memory.isEmpty()) memory = "";
            else {
                main.post(() -> {
                    reply.text = "Message is too long. Please shorten it.";
                    touch(reply);
                });
                return;
            }
            prompt = PromptKit.chat(past, job.text, context, memory, lastTask);
        }
        final long[] shown = {0};
        String answer = llm.generate(prompt, 0.7f, job.cancel, text -> {
            if (System.currentTimeMillis() - shown[0] < 90) return;
            shown[0] = System.currentTimeMillis();
            main.post(() -> {
                reply.text = text + " ▍";
                touch(reply);
            });
        });
        main.post(() -> {
            reply.text = answer.isEmpty() ? (job.cancel.get() ? "Rok diya." : "Jawab khali aaya, dobara pucho.") : answer;
            touch(reply);
        });
    }

    /** Shows each search as a live step and returns what the model should read. */
    private String search(Job job, List<String> queries, String why) {
        startTask(job);
        Model.Step plan = begin(job, queries.size() + " search karunga");
        end(job, plan, true, "kyunki " + why);
        StringBuilder found = new StringBuilder();
        final List<String[]> links = new ArrayList<>();
        for (String q : queries) {
            if (job.cancel.get()) break;
            Model.Step step = begin(job, "Search: " + q);
            try {
                WebSearch.Result r = web.search(q);
                if (job.query != null) {
                    // "or koi": only what has not been shown yet.
                    r.hits.removeIf(h -> shownLinks.contains(h.url));
                    if (r.hits.isEmpty()) {
                        r = web.search(q + " latest");
                        r.hits.removeIf(h -> shownLinks.contains(h.url));
                    }
                }
                if (r.hits.isEmpty() && q.split(" ").length > 3) {
                    note(job, step, "nothing found, trying a shorter query");
                    String[] w = q.split(" ");
                    r = web.search(w[0] + " " + w[1] + " " + w[2]);
                }
                if (r.hits.isEmpty()) {
                    end(job, step, false, "Nothing found");
                    continue;
                }
                end(job, step, true, r.reused ? "saved links dobara use kiye" : r.hits.size() + " links mile");
                for (int i = 0; i < Math.min(3, r.hits.size()); i++) {
                    WebSearch.Hit h = r.hits.get(i);
                    shownLinks.add(h.url);
                    links.add(new String[]{h.title + " — " + Uri.parse(h.url).getHost(), h.url});
                    if (i < 2) found.append(h.title).append(": ").append(h.snippet).append('\n');
                }
                if (queries.size() == 1) {
                    Model.Step read = begin(job, "Reading the first page");
                    try {
                        found.append(web.pageText(r.hits.get(0).url, 1200)).append('\n');
                        end(job, read, true, "");
                    } catch (Exception e) {
                        end(job, read, false, "page did not open, answering from the snippet");
                    }
                }
            } catch (Exception e) {
                end(job, step, false, "Check your internet: " + e.getMessage());
            }
        }
        main.post(() -> {
            job.task.links.addAll(links);
            finishTask(job, links.isEmpty() ? Model.FAIL : Model.OK, "");
        });
        if (found.length() > 0) found.insert(0, "Answer directly from these results with 3 short points. Do not ask a question back.\n");
        return found.length() > 2000 ? found.substring(0, 2000) : found.toString();
    }

    // ---------- later ----------

    private void arm(long at) {
        AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent p = PendingIntent.getBroadcast(app, (int) (at / 1000), new Intent(app, AlarmReceiver.class), flags);
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
    }

    void fireDue() {
        long now = System.currentTimeMillis();
        List<String> due = new ArrayList<>();
        for (int i = store.later.size() - 1; i >= 0; i--) {
            if (store.later.get(i).at <= now) due.add(0, store.later.remove(i).text);
        }
        if (due.isEmpty()) return;
        store.saveLater();
        for (String text : due) {
            say(Model.NOTE, "⏰ Time's up: " + text);
            enqueue(job(text, screen == null), false);
        }
    }

    private void tick() {
        fireDue();
        if (llm.loading || busy()) stateChanged();
        main.postDelayed(this::tick, 1000);
    }

    // ---------- model ----------

    void loadModel() {
        worker.execute(() -> {
            try {
                llm.load();
            } catch (Exception e) {
                main.post(() -> say(Model.NOTE, String.valueOf(e.getMessage())));
            }
        });
    }

    void unloadModel() {
        worker.execute(llm::close);
    }

    void importModel(Uri uri) {
        if (importPercent >= 0) return;
        String name = "model";
        long size = 0;
        try (Cursor c = app.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                if (c.getString(0) != null) name = c.getString(0);
                size = c.getLong(1);
            }
        }
        name = name.replaceAll("[^A-Za-z0-9._-]", "_");
        String lower = name.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".litertlm")) {
            say(Model.NOTE, "Only .litertlm models work (not .task / .bin / .gguf). You picked: " + name);
            return;
        }
        if (size > app.getFilesDir().getUsableSpace()) {
            say(Model.NOTE, "Not enough storage. Space needed: " + size / 1048576 + " MB");
            return;
        }
        final String fileName = name;
        final long total = size;
        importPercent = 0;
        importInfo = "starting…";
        importUnknown = total <= 0;
        stateChanged();
        io.execute(() -> {
            File part = new File(app.getFilesDir(), "model.part");
            String error = null;
            try (InputStream in = app.getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[1 << 20];
                long done = 0;
                int n;
                long shown = 0;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    final int pct = total > 0 ? (int) (done * 100 / total) : 0;
                    if (System.currentTimeMillis() - shown > 300) {
                        shown = System.currentTimeMillis();
                        final String info = (total > 0 ? pct + "% · " : "") + done / 1048576 + (total > 0 ? " / " + total / 1048576 : "") + " MB";
                        main.post(() -> {
                            importPercent = pct;
                            importInfo = info;
                            stateChanged();
                        });
                    }
                }
                if (done == 0 || (total > 0 && done != total)) error = "file copy is incomplete, try again";
            } catch (Exception e) {
                error = String.valueOf(e.getMessage());
            }
            File target = new File(app.getFilesDir(), fileName);
            String old = prefs.modelPath();
            if (error == null && !part.renameTo(target)) error = "could not rename file";
            if (error == null) {
                prefs.modelPath(target.getAbsolutePath());
                prefs.setOn("gpu_broken", false);
                if (!old.isEmpty() && !old.equals(target.getAbsolutePath())) new File(old).delete();
            } else {
                part.delete();
            }
            final String problem = error;
            main.post(() -> {
                importPercent = -1;
                say(Model.NOTE, problem == null ? "✅ Model imported: " + fileName + ". Loading now."
                        : "Import failed: " + problem);
                if (screen != null && !screen.isFinishing()) new android.app.AlertDialog.Builder(screen)
                        .setTitle(problem == null ? "Model imported" : "Import failed")
                        .setMessage(problem == null ? fileName + " is now loading." : problem)
                        .setPositiveButton("OK", null).show();
                stateChanged();
                if (problem == null) loadModel();
            });
        });
    }
}
