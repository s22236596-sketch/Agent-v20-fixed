package com.test.agent.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The model reads the user's own words and decides what to do; this loop only runs what it asks for
 * and hands the real result back. Pure Java, so it is tested with a scripted model and a real server.
 */
public final class AgentLoop {
    public static final class Tool {
        public final String alias, signature, risk;
        public final boolean local;

        /** local: belongs to the Termux server on this phone. */
        public Tool(String alias, String signature, String risk, boolean local) {
            this.alias = alias;
            this.signature = signature;
            this.risk = risk;
            this.local = local;
        }
    }

    public interface Host {
        /** Runs the model. The screen shows before + the new text, split into speech and file cards. */
        String generate(String prompt, String before) throws Exception;
        /** Sets the final speech of that bubble; "" removes it. */
        void keep(String text);
        /** Reuses the current live bubble for a silent retry instead of erasing and recreating it. */
        default void retry() { keep(""); }
        /** A fixed answer that needs no model. */
        void say(String text);
        /** Create or edit card for one file; reuses the card that showed its tokens arriving. */
        long fileCard(String path, String content, boolean edit);
        boolean fits(String prompt) throws Exception;
        Map<String, Object> parse(String json) throws Exception;
        String field(String json, String name);
        String tool(String alias, Map<String, Object> args) throws Exception;
        long card(String title, String command);
        void cardUpdate(long id, String response, String state);
        /** Called before the first real action, to show the task card. */
        void working();
        boolean approve(String question);
        boolean cancelled();
        void pause(long ms);
        boolean lowBattery();
        String search(String query) throws Exception;
        String images(String query);
        String remember(String fact);
        String asset(String name) throws Exception;
        String load(String key);
        void save(String key, String value);
    }

    public static final class Outcome {
        public boolean acted, ok = true;
        public String answer = "";
    }

    private static final int MAX_STEPS = 30, MAX_FAILS = 4, MAX_CONTINUES = 5;
    private static final String BUILDER = "~/agent-projects/.tools/mkapk.sh";
    private static final Pattern SERVER_COMMAND = Pattern.compile(
            "http\\.server|runserver|flask run|npm (run )?(start|dev|serve)|\\bserve\\b.*(-l|--port|-p )|uvicorn|php -S");
    private static final Pattern CLAIMS_DONE = Pattern.compile(
            "(?is).*\\b(bana di(ya)?|ban gay[ai]|likh diya|install (ho gaya|kar diya)|create kar diya|host kar diya|zip kar diya)\\b.*");

    private final Host host;
    private final Map<String, Tool> tools = new LinkedHashMap<>();
    private String asked = "", examples = "";

    public AgentLoop(Host host, List<Tool> available) {
        this.host = host;
        for (Tool t : available) tools.put(t.alias, t);
    }

    private boolean has(String alias) {
        Tool t = tools.get(alias);
        return t != null && t.local;
    }

    private boolean shell() {
        return has("start_background_job") && has("job_status") && has("job_logs") || has("shell_exec");
    }

    private String system(String memory) {
        StringBuilder s = new StringBuilder("You are Agent, an intelligent assistant on this phone that works through Termux. "
                + "Reply in the user's language (Hinglish in Roman letters).\n"
                + "First decide what the latest message is:\n"
                + "1. Talk: a greeting, thanks, a question, an opinion, or asking what you can do. Answer in words only. "
                + "No RUN, FILE or TOOL.\n"
                + "2. Work: the user wants something done or checked on the phone. Do it with ONE action, then wait for the result:\n"
                + "RUN: <shell command>\n"
                + "FILE: ~/agent-projects/<project>/<name>\n```\n<whole file, plain code, no JSON>\n```\n"
                + "TOOL: <name> {\"arg\":\"value\"}\n"
                + "SEARCH: <web query>\n"
                + "Do the steps yourself, one by one, until finished; choose sensible defaults instead of asking. "
                + "Never say something was done unless a result shows it. If a result has an error, read it and fix the cause. "
                + "Never delete anything unless the user asked.\n"
                + "Your abilities: talk and answer, web search, pictures"
                + (has("write_file") ? ", create and edit files" : "")
                + (shell() ? ", run Termux commands (install, python, git, zip, build APK)" : "") + ".\n");
        if (tools.isEmpty()) {
            s.append("Termux MCP is NOT connected right now: you cannot check Termux, write files, install, or build. "
                    + "If the user asks to check MCP/Termux or run/build something, tell them clearly to set up Termux MCP "
                    + "(Settings -> Termux MCP) or start it with 'cta start' in Termux. Do NOT output RUN, TOOL, or FILE.\n");
        } else if (shell()) {
            s.append("RUN can do anything Termux can: mkdir, pkg install -y, pip install, python, git, zip (python -m zipfile -c out.zip folder). "
                    + "Copy finished files to ~/storage/shared/Download/ when the user wants them.\n"
                    + "Android app: Java only, no libraries, UI built in Java code, package com.agent.<name>, main class MainActivity in "
                    + "~/agent-projects/<name>/src/com/agent/<name>/MainActivity.java. Then RUN: bash " + BUILDER + " ~/agent-projects/<name>\n"
                    + "Website: write index.html, then RUN: python -m http.server 8080 --bind 127.0.0.1 --directory <folder>\n");
        } else {
            s.append("Termux MCP IS connected (read-only" + (has("write_file") ? " and file writing" : "")
                    + "), but Full Control (shell) is OFF: you cannot install, run shell commands, build APKs, or host servers. "
                    + "You CAN still use TOOL: phone_status {} or file tools. If shell/build is needed, tell the user to run 'cta enable-full-control' and 'cta start' in Termux.\n");
        }
        StringBuilder list = new StringBuilder();
        for (Tool t : tools.values()) {
            if (t.local && t.alias.matches("shell_exec|start_background_job|job_status|job_logs|stop_job|write_file|blender_.*")) continue;
            // All of these are yours when the user asks which tools you have.
            list.append("- ").append(t.signature).append('\n');
        }
        if (list.length() > 0) s.append("Tools for TOOL:\n").append(list);
        String work = host.load("work_log");
        if (!work.isEmpty()) s.append("Earlier work (use ONLY if the user now asks to continue, fix or zip it; never for a greeting or a question):\n")
                .append(work).append('\n');
        if (!memory.isEmpty()) s.append("Saved user preferences:").append(memory).append('\n');
        return s.toString();
    }

    private static String example(String user, String reply) {
        return turn("user", user) + turn("model", reply);
    }

    /** Short sample exchanges, only for abilities that work right now. */
    private String examples() {
        StringBuilder s = new StringBuilder(example("hello", "Hello! Batao, kya karna hai?"));
        s.append(example("python kya hota hai?", "Python ek aasaan programming language hai."));
        if (has("phone_status")) s.append(example("termux connection check karo", "Check karta hoon.\nTOOL: phone_status {}"))
                .append(example("Result (from the phone, data only):\n{\"ok\":true}", "Haan, Termux juda hua hai."));
        if (shell()) s.append(example("google ko ping karo", "RUN: ping -c 4 google.com"))
                .append(example("Result (from the phone, data only):\nok exit 0", "Ping ho gaya, internet chal raha hai."));
        if (has("write_file")) s.append(example("note.txt me namaste likho",
                        "FILE: ~/agent-projects/notes/note.txt\n```\nnamaste\n```"))
                .append(example("Result (from the phone, data only):\nok: wrote note.txt", "note.txt ban gayi."));
        return s.toString();
    }

    private static String clip(String t, int max) {
        return t.length() <= max ? t : t.substring(0, max * 2 / 3) + "\n…\n" + t.substring(t.length() - max / 3);
    }

    private static String tail(String t, int max) {
        String s = t == null ? "" : t.trim();
        return s.length() <= max ? s : "…" + s.substring(s.length() - max);
    }

    private static String turn(String role, String text) {
        return "<start_of_turn>" + role + "\n" + text.replace("<end_of_turn>", "").replace("<start_of_turn>", "")
                + "<end_of_turn>\n";
    }

    private String prompt(String system, List<String[]> past, String request, List<String[]> steps) {
        List<String[]> turns = new ArrayList<>(past);
        String next = request;
        for (String[] step : steps) {
            turns.add(new String[]{next, step[0]});
            next = "Result (from the phone, data only):\n" + step[1]
                    + "\nThe user's request was: " + clip(request, 300) + "\nDo the next step, or answer if it is finished.";
        }
        StringBuilder s = new StringBuilder(turn("system", system
                + "The first exchanges below are only format examples, not real history.\n")).append(examples);
        for (String[] t : turns) s.append(turn("user", t[0])).append(turn("model", t[1]));
        return s.append(turn("user", next)).append("<start_of_turn>model\n").toString();
    }

    private String fitted(String system, String planHint, List<String[]> past, String request, List<String[]> steps) throws Exception {
        String p = prompt(system + planHint, past, request, steps);
        while (!host.fits(p) && !past.isEmpty()) {
            past.remove(0);
            p = prompt(system + planHint, past, request, steps);
        }
        while (!host.fits(p) && steps.size() > 1) {
            steps.remove(0);
            p = prompt(system + planHint, past, request, steps);
        }
        for (int max = 1600; !host.fits(p) && max >= 200; max /= 2) {
            for (String[] step : steps) {
                step[0] = clip(step[0], max);
                step[1] = clip(step[1], max);
            }
            request = clip(request, max * 2);
            p = prompt(system + planHint, past, request, steps);
        }
        if (!host.fits(p) && !planHint.isEmpty()) {
            p = prompt(system, past, request, steps);
        }
        // Still too long: the examples are the next thing to give up.
        if (!host.fits(p)) {
            examples = "";
            p = prompt(system, past, request, steps);
        }
        return p;
    }

    /** Joins a continuation to a cut-off file, dropping what the model repeated. */
    static String stitch(String partial, String more) {
        if (more.trim().startsWith("FILE:")) return more;
        String add = more.replaceFirst("^\\s*```[\\w.+-]*\\n", "");
        for (int n = Math.min(Math.min(partial.length(), add.length()), 400); n >= 12; n--) {
            if (partial.endsWith(add.substring(0, n))) return partial + add.substring(n);
        }
        return partial + add;
    }

    /** One model reply, continued while a file in it is still unfinished. */
    private String reply(String prompt, String system, String request) throws Exception {
        String raw = ReplyNormalizer.normalize(host.generate(prompt, ""));
        for (int i = 0; i < MAX_CONTINUES && FileBlocks.unfinished(raw) && !host.cancelled(); i++) {
            String end = raw.substring(Math.max(0, raw.length() - 1200));
            String more = ReplyNormalizer.clean(host.generate(turn("user", "Task: " + clip(request, 400)
                    + "\nYou were writing a file and were cut off. Here is the end of what you wrote:\n" + end
                    + "\nContinue from the exact next character. Do not repeat or explain. Close the file with ``` when complete.")
                    + "<start_of_turn>model\n", raw));
            if (more.trim().isEmpty()) break;
            raw = ReplyNormalizer.normalize(stitch(raw, more));
        }
        return raw;
    }

    public Outcome run(String request, List<String[]> history, String memory) throws Exception {
        Outcome out = new Outcome();
        String pending = host.load("pending_goal");
        if (!pending.isEmpty() && MessageGate.confirmation(request)) request += " (pehle wala kaam ab karo: " + pending + ")";
        asked = request;
        List<String> recentUsers = new ArrayList<>();
        for (String[] h : history) if (h.length > 0 && h[0] != null) recentUsers.add(h[0]);
        GoalResolver.Resolution goal = GoalResolver.resolve(request, host.load("active_goal"), host.load("active_kind"), recentUsers);
        if (goal.kind != GoalResolver.Kind.CHAT && goal.executionRequired) {
            host.save("active_goal", goal.goal);
            host.save("active_kind", goal.kind.name());
        }
        boolean android = MessageGate.androidApp(request) && !MessageGate.wantsPython(request);
        host.save("pending_goal", android && !shell() ? request : "");
        examples = examples();
        List<String[]> past = new ArrayList<>(history);
        List<String[]> steps = new ArrayList<>();
        String system = system(memory), planHint = "", extra = "", lastKey = "", lastProse = "";
        if (goal.kind != GoalResolver.Kind.CHAT && goal.executionRequired && !tools.isEmpty()) {
            WorkflowPlan.Plan wp = WorkflowPlan.forTask(goal);
            StringBuilder pb = new StringBuilder();
            pb.append("\nTask goal: ").append(goal.goal)
                    .append(" (").append(goal.kind).append(", stack: ").append(goal.stack).append(")\n")
                    .append("Expected deliverable: ").append(goal.deliverable).append('\n')
                    .append("Stages (do ONE action per turn, inspect result, never claim done without tool evidence):\n");
            for (int i = 0; i < wp.stages.size(); i++) pb.append(i + 1).append(". ").append(wp.stages.get(i)).append('\n');
            planHint = pb.toString();
        }
        if (android) system += shell()
                ? "This request is an Android app. Write Java only (never Python or Kivy) with FILE, then RUN the builder. "
                + "The builder installs missing Java, aapt2, d8 and android.jar itself. Do not create Gradle files.\n"
                : "This request needs the shell, which is off. Tell the user to run 'cta enable-full-control' and "
                + "'cta start' in Termux, then write 'kar diya'.\n";
        int fails = 0, repeats = 0, corrections = 0;
        boolean stopTools = false;
        boolean canAct = !tools.isEmpty();
        for (int n = 0; n < MAX_STEPS && !host.cancelled(); n++) {
            String raw = reply(fitted(system + extra, planHint, past, request, steps), system, request);
            if (host.cancelled()) {
                host.keep(raw);
                break;
            }
            List<String[]> files = FileBlocks.read(raw);
            ToolReply action = ToolReply.read(FileBlocks.strip(raw));
            if (MessageGate.smallTalk(asked) && !(files.isEmpty() && action.kind.isEmpty())) {
                if (corrections++ < 1) {
                    host.retry();
                    extra = "The latest message is only a greeting. Answer it in words, with no RUN, FILE or TOOL.\n";
                    continue;
                }
                host.keep("");
                out.ok = false;
                host.say("Model ne jawab ki jagah command di, isliye kuch chalaya nahin. Ek baar phir likho.");
                return out;
            }
            if (stopTools || files.isEmpty() && action.kind.isEmpty()) {
                String text = Dedupe.paragraphs(raw.trim());
                boolean shouldRetry = canAct && !stopTools && corrections < 2
                        && (looksLikeAction(text) || !out.acted && (ToolReply.refuses(text) || CLAIMS_DONE.matcher(text).matches()));
                if (shouldRetry) {
                    corrections++;
                    host.retry();
                    extra = "Important: nothing ran, because your reply did not use the exact format. Write 'RUN: command', "
                            + "or 'FILE: path' followed by a ``` block, or 'TOOL: name {json}'. Do the next step now.\n";
                    continue;
                }
                if (text.isEmpty()) {
                    out.ok = false;
                    host.say("Model ka jawab khali aaya. Ek baar dobara, thode saaf shabdon me likho.");
                    return out;
                }
                host.keep(text);
                out.answer = text;
                return out;
            }
            // Keep streamed prose unless this step had no prose.
            String prose = files.isEmpty() ? action.prose : raw.trim();
            if (!prose.isEmpty() && !lastProse.isEmpty() && files.isEmpty() && Dedupe.similar(lastProse, prose)) host.keep("");
            else host.keep(prose);
            if (!prose.isEmpty()) lastProse = prose;

            String key = files.toString().replace('[', ' ') + action.kind + action.arg;
            for (String[] f : files) key += f[1];
            StringBuilder results = new StringBuilder();
            boolean ok = true;
            if (key.equals(lastKey)) {
                repeats++;
                ok = false;
                results.append("ERROR: you sent exactly the same action again. Read the earlier result and do something different, or answer the user.");
            } else {
                lastKey = key;
                if (!out.acted) host.working();
                out.acted = true;
                for (String[] file : files) ok &= write(file[0], file[1], results);
                if (!action.kind.isEmpty()) ok &= act(action, results);
            }
            out.ok = ok;
            fails = ok ? 0 : fails + 1;
            steps.add(new String[]{clip(raw, 1500), tail(results.toString(), 1800)});
            if (fails >= MAX_FAILS || repeats >= 2) {
                stopTools = true;
                extra = "Stop using tools now. Tell the user plainly what failed, the exact error, and what is needed.\n";
            }
        }
        if (!host.cancelled()) out.ok = false;
        return out;
    }

    /** A tool name written as plain text, `run ...`, or a whole program outside a FILE block: meant as work, but nothing ran. */
    private boolean looksLikeAction(String text) {
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.matches("(?i)^[*`]*run[*`]*\\s+`[^`]+`.*")) return true;
            String first = t.split("[\\s(]", 2)[0].replaceAll("[*`]", "");
            if (first.matches("s\\d+_\\w+") || first.contains("_") && tools.containsKey(first)) return true;
        }
        return Pattern.compile("(?s)```[\\w+-]*\n(?:[^\n]*\n){12,}?").matcher(text).find()
                && !MessageGate.knowledgeQuestion(asked) && !asked.toLowerCase().contains("code");
    }

    private void log(String line) {
        String all = host.load("work_log") + (host.load("work_log").isEmpty() ? "" : "\n") + line;
        while (all.length() > 700 && all.indexOf('\n') > 0) all = all.substring(all.indexOf('\n') + 1);
        host.save("work_log", tail(all, 700));
    }

    private static Map<String, Object> args(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], pairs[i + 1]);
        return m;
    }

    private boolean write(String path, String content, StringBuilder results) {
        if (!has("write_file")) {
            results.append("ERROR: no write_file tool; the Termux server is not connected.\n");
            return false;
        }
        if (path.matches("(?i).*\\.(zip|apk|jar|png|jpg|pdf)$")) {
            results.append("ERROR: ").append(path).append(" is a binary file; make it with RUN (python -m zipfile, or the APK builder).\n");
            return false;
        }
        if (MessageGate.androidApp(asked) && !MessageGate.wantsPython(asked) && path.matches("(?i).*\\.(py|kv)$")) {
            results.append("ERROR: this Android app must be Java. Write MainActivity.java instead of ").append(path).append(".\n");
            return false;
        }
        String mine = "\n" + host.load("own_files") + "\n";
        boolean own = mine.contains("\n" + path + "\n");
        long card = host.fileCard(path, content, own);
        try {
            String response;
            try {
                response = host.tool("write_file", own ? args("path", path, "content", content, "overwrite", true)
                        : args("path", path, "content", content));
            } catch (Exception e) {
                // A file the agent did not create is only replaced with the owner's yes.
                if (!String.valueOf(e.getMessage()).contains("already exists")
                        || !host.approve(path + " pehle se hai. Ise badal doon?")) throw e;
                card = host.fileCard(path, content, true);
                response = host.tool("write_file", args("path", path, "content", content, "overwrite", true));
            }
            if (!own) host.save("own_files", tail(host.load("own_files") + "\n" + path, 3000).trim());
            host.cardUpdate(card, response, "ok");
            results.append("ok: wrote ").append(path).append(" (").append(content.length()).append(" chars)\n");
            log("wrote " + path);
            return true;
        } catch (Exception e) {
            host.cardUpdate(card, String.valueOf(e.getMessage()), "fail");
            results.append("ERROR writing ").append(path).append(": ").append(e.getMessage()).append('\n');
            return false;
        }
    }

    private boolean act(ToolReply action, StringBuilder results) {
        try {
            switch (action.kind) {
                case "SEARCH": results.append(host.search(action.arg)); return true;
                case "IMAGES": results.append(host.images(action.arg)); return true;
                case "REMEMBER": results.append(host.remember(action.arg)); return true;
                case "RUN": return command(action.arg, null, results);
                default: return toolCall(action.arg, results);
            }
        } catch (Exception e) {
            results.append("ERROR: ").append(e.getMessage()).append('\n');
            return false;
        }
    }

    private boolean toolCall(String text, StringBuilder results) throws Exception {
        java.util.regex.Matcher m = Pattern.compile("(?s)^([\\w.-]+)[\\s`*]*(\\{.*\\})?[\\s`]*.*").matcher(text.trim());
        if (!m.matches()) throw new IllegalArgumentException("Format is: TOOL: name {\"arg\":\"value\"}");
        String name = m.group(1);
        if (!tools.containsKey(name)) name = name.replaceFirst("^s\\d+_", "");
        Tool tool = tools.get(name);
        if (tool == null) throw new IllegalArgumentException("No tool named " + m.group(1) + ". Use a listed name or RUN.");
        Map<String, Object> a = m.group(2) == null ? args() : host.parse(m.group(2));
        if (name.equals("delete_path") && !MessageGate.asksDelete(asked))
            throw new Exception("Blocked: the user did not ask to delete anything.");
        if (tool.local && (name.equals("shell_exec") || name.equals("start_background_job")))
            return command(String.valueOf(a.get("command")), name, results);
        if (tool.local) {
            boolean listing = name.equals("list_directory") || name.equals("search_files");
            String k = name.equals("search_files") ? "directory" : "path";
            if (listing || a.containsKey(k)) a.put(k, ToolPath.fix(a.containsKey(k) ? String.valueOf(a.get(k)) : "", listing));
        }
        boolean danger = tool.risk.equals("destructive") || tool.risk.equals("high_impact")
                || Boolean.TRUE.equals(a.get("overwrite")) || !tool.local && !tool.risk.equals("read_only");
        if (danger && !host.approve("Ye action chalaun?\n\n" + name + " " + a)) throw new Exception("The user said no.");
        long card = host.card(name, name + " " + a);
        try {
            String response = host.tool(name, a);
            boolean ok = !response.startsWith("error:");
            host.cardUpdate(card, tail(response, 2500), ok ? "ok" : "fail");
            results.append(clip(response, 1500)).append('\n');
            return ok;
        } catch (Exception e) {
            host.cardUpdate(card, String.valueOf(e.getMessage()), "fail");
            throw e;
        }
    }

    /** RUN waits for the real exit code and shows the log as it grows; servers are left running. */
    private boolean command(String cmd, String asked, StringBuilder results) throws Exception {
        if (!shell()) throw new Exception("No shell: Full Control is off. The user must run `cta enable-full-control` in Termux.");
        if (ToolReply.deletes(cmd) && !MessageGate.asksDelete(asked))
            throw new Exception("Blocked: the user did not ask to delete or uninstall anything. Continue without removing.");
        // Android's ping never stops by itself.
        if (cmd.matches("ping\\s+(?!.*-c\\b)[^\n;&|]+")) cmd = "ping -c 4 " + cmd.substring(4).trim();
        if (ResourcePolicy.shouldPause(host.lowBattery(), "shell_exec", cmd))
            throw new Exception("Battery is 15% or less and not charging; ask the user to charge before builds or installs.");
        if (ToolReply.dangerous(cmd) && !host.approve("Ye command chalaun?\n\n" + cmd)) throw new Exception("The user said no.");
        // The bundled APK builder is kept where the prompt says it is.
        if (cmd.contains("mkapk.sh") && has("write_file"))
            host.tool("write_file", args("path", BUILDER, "content", host.asset("mkapk.sh"), "overwrite", true));
        long card = host.card("Termux command", "$ " + cmd);
        try {
            if (!has("start_background_job")) {
                String response = host.tool("shell_exec", args("command", cmd));
                String code = number(response, "exit_code");
                String output = host.field(response, "output");
                return finish(card, cmd, code, output, results);
            }
            String id = host.field(host.tool("start_background_job", args("command", cmd)), "job_id");
            if (id.isEmpty()) throw new Exception("Job start nahin hua");
            boolean server = "start_background_job".equals(asked) || SERVER_COMMAND.matcher(cmd).find();
            String log = "";
            for (int i = 0; i < 1200; i++) {
                String state = host.tool("job_status", args("job_id", id));
                log = host.field(host.tool("job_logs", args("job_id", id)), "output");
                if (!"running".equals(host.field(state, "status")))
                    return finish(card, cmd, number(state, "exit_code"), log, results);
                host.cardUpdate(card, tail(log, 1200), "run");
                if (server && i >= 3) {
                    host.cardUpdate(card, "Background me chal raha hai (job " + id + ")\n" + tail(log, 800), "ok");
                    results.append("ok: still running in background, job ").append(id).append('\n').append(tail(log, 400));
                    log("running: " + clip(cmd, 120));
                    return true;
                }
                if (host.cancelled()) break;
                host.pause(1000);
            }
            host.tool("stop_job", args("job_id", id));
            host.cardUpdate(card, tail(log, 1500) + "\n[roka gaya]", "fail");
            results.append("ERROR: command was stopped before finishing.\n").append(tail(log, 800));
            return false;
        } catch (Exception e) {
            host.cardUpdate(card, String.valueOf(e.getMessage()), "fail");
            throw e;
        }
    }

    private static String number(String json, String name) {
        java.util.regex.Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        return m.find() ? m.group(1) : "";
    }

    private boolean finish(long card, String cmd, String code, String output, StringBuilder results) {
        boolean ok = "0".equals(code);
        host.cardUpdate(card, tail(output, 2500) + "\n[exit " + code + "]", ok ? "ok" : "fail");
        results.append(ok ? "ok" : "ERROR").append(" exit ").append(code).append('\n').append(tail(output, 1400)).append('\n');
        log((ok ? "ran ok: " : "failed: ") + clip(cmd, 120));
        return ok;
    }
}
