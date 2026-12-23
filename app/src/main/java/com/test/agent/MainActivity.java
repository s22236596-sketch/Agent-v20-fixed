package com.test.agent;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;

import com.test.agent.core.CommandRouter;
import com.test.agent.core.Contacts;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@SuppressWarnings("deprecation")
public class MainActivity extends Activity implements Agent.Listener {
    private static final int PICK_MODEL = 1, PICK_TEXT = 2, PICK_APK = 3, VOICE = 4, SAVE_CHAT = 5;

    private Agent agent;
    private Renderer renderer;
    private ScrollView scroll;
    private LinearLayout empty;
    private EditText input;
    private long lastBack;
    private TextView send, status, modelLine, attachChip;
    private ProgressBar modelBar;
    private CatView cat;
    private FrameLayout frame;
    private View sheet;
    private ScrollView sheetScroll;
    private String sheetTitle = "", mcpEditing = "";
    private String attachment = "", attachmentName = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        agent = Agent.get(this);
        setContentView(build());
        handle(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handle(intent);
    }

    private void handle(Intent i) {
        if (i.getBooleanExtra("pick_apk", false)) pickApk();
        i.removeExtra("pick_apk");
    }

    @Override
    protected void onStart() {
        super.onStart();
        agent.screen = this;
        agent.listen(this);
        reset();
        AgentService s = AgentService.get();
        if (s != null) s.appInFront(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        state();
    }

    @Override
    protected void onStop() {
        agent.forget(this);
        if (agent.screen == this) agent.screen = null;
        AgentService s = AgentService.get();
        if (s != null) s.appInFront(false);
        super.onStop();
    }

    @Override
    public void onBackPressed() {
        if (sheet != null) closeSheet();
        else if (System.currentTimeMillis() - lastBack < 2000) super.onBackPressed();
        else {
            lastBack = System.currentTimeMillis();
            toast("Exit ke liye dobara back dabayein");
        }
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    // ---------- layout ----------

    private View build() {
        frame = new FrameLayout(this);
        frame.setBackgroundColor(Ui.BG);
        applyInsets(frame);
        LinearLayout root = Ui.column(this);
        frame.addView(root);

        LinearLayout header = Ui.row(this);
        header.setPadding(dp(12), dp(8), dp(8), dp(6));
        cat = new CatView(this);
        header.addView(cat, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout title = Ui.column(this);
        title.setPadding(dp(10), 0, 0, 0);
        TextView name = Ui.text(this, "Agent", 21, Ui.GOLD);
        name.setTypeface(android.graphics.Typeface.SERIF, android.graphics.Typeface.BOLD);
        title.addView(name);
        status = Ui.text(this, "", 11, Ui.MUTED);
        status.setMaxLines(1);
        title.addView(status);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(Ui.chip(this, "☰", v -> tasksSheet()));
        header.addView(Ui.chip(this, "⚙", v -> settingsSheet()));
        root.addView(header);

        LinearLayout model = Ui.column(this);
        model.setBackground(Ui.round(this, Ui.CARD, 16, Ui.LINE));
        model.setPadding(dp(14), dp(8), dp(14), dp(8));
        modelLine = Ui.text(this, "", 12, Ui.TEXT);
        model.addView(modelLine);
        modelBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        modelBar.setMax(100);
        model.addView(modelBar, new LinearLayout.LayoutParams(-1, dp(8)));
        model.setOnClickListener(v -> settingsSheet());
        Ui.press(model);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
        mp.setMargins(dp(10), 0, dp(10), dp(4));
        root.addView(model, mp);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = Ui.column(this);
        page.setPadding(dp(12), dp(6), dp(12), dp(10));
        empty = Ui.column(this);
        empty.setGravity(Gravity.CENTER);
        CatView big = new CatView(this);
        empty.addView(big, new LinearLayout.LayoutParams(dp(110), dp(110)));
        TextView hello = Ui.text(this, "Hi! What should I do?", 19, Ui.TEXT);
        hello.setGravity(Gravity.CENTER);
        hello.setPadding(0, dp(14), 0, dp(10));
        empty.addView(hello);
        String[][] tips = {{"Play lofi on YouTube", "youtube pe lofi gaane chalao"}, {"Install Termux", "termux install karo"},
                {"Today's tech news", "aaj ki tech news"}, {"Go home in 2 minutes", "2 minute baad home pe jao"}};
        for (String[] s : tips) empty.addView(Ui.chip(this, s[0], v -> agent.submit(s[1], "", "")));
        page.addView(empty, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout list = Ui.column(this);
        page.addView(list);
        scroll.addView(page);
        renderer = new Renderer(this, list, false);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        attachChip = Ui.chip(this, "", v -> clearAttachment());
        attachChip.setVisibility(View.GONE);
        root.addView(attachChip);

        LinearLayout composer = Ui.row(this);
        composer.setGravity(Gravity.BOTTOM);
        composer.setBackground(Ui.round(this, Ui.CARD, 28, Ui.LINE));
        composer.setPadding(dp(6), dp(6), dp(6), dp(6));
        composer.addView(round("+", v -> plusSheet()));
        input = new EditText(this);
        input.setHint("Message…");
        input.setHintTextColor(Ui.MUTED);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(15);
        input.setBackground(null);
        input.setMaxLines(5);
        input.setPadding(dp(8), dp(10), dp(6), dp(10));
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        composer.addView(round("🎤", v -> voice()));
        send = round("➤", v -> onSend());
        send.setTextColor(Ui.BG);
        send.setBackground(Ui.round(this, Ui.GOLD, 22, 0));
        composer.addView(send);
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
                paintSend();
            }

            public void afterTextChanged(android.text.Editable e) {
            }
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.setMargins(dp(10), dp(4), dp(10), dp(8));
        root.addView(composer, cp);
        return frame;
    }

    /** Keeps everything clear of the battery bar, navigation buttons, notch and keyboard. */
    private void applyInsets(View root) {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        } else {
            root.setFitsSystemWindows(true);
        }
    }

    private TextView round(String label, View.OnClickListener l) {
        TextView t = Ui.text(this, label, 19, Ui.GOLD);
        t.setGravity(Gravity.CENTER);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        t.setOnClickListener(l);
        Ui.press(t);
        return t;
    }

    /** While working, an empty box turns the button into Stop; typed text is queued. */
    private void paintSend() {
        boolean stop = agent.busy() && input.getText().length() == 0;
        send.setText(stop ? "■" : "➤");
        send.setBackground(Ui.round(this, stop ? Ui.RED : Ui.GOLD, 22, 0));
    }

    private void onSend() {
        String text = input.getText().toString().trim();
        if (text.isEmpty() && attachment.isEmpty()) {
            if (agent.busy()) agent.stop();
            return;
        }
        input.setText("");
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(input.getWindowToken(), 0);
        String file = attachment, fileName = attachmentName;
        clearAttachment();
        agent.submit(text, file, fileName);
        Ui.pop(send);
    }

    private void toBottom() {
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private boolean nearBottom() {
        View page = scroll.getChildAt(0);
        return page.getHeight() - scroll.getScrollY() - scroll.getHeight() < dp(160);
    }

    // ---------- agent events ----------

    @Override
    public void added(Model.Item item) {
        empty.setVisibility(View.GONE);
        renderer.add(item, true);
        toBottom();
    }

    @Override
    public void changed(Model.Item item) {
        boolean follow = nearBottom();
        renderer.change(item);
        if (follow) toBottom();
    }

    @Override
    public void reset() {
        renderer.showAll(agent.store.chat, 80);
        empty.setVisibility(agent.store.chat.isEmpty() ? View.VISIBLE : View.GONE);
        toBottom();
    }

    @Override
    public void state() {
        cat.mood(agent.mood);
        status.setText((AgentService.get() != null ? "🟢 " : "⚪ Accessibility off · ") + agent.statusLine());
        LlmEngine llm = agent.llm;
        modelBar.setVisibility(View.GONE);
        if (agent.importPercent >= 0) {
            modelLine.setText("⬇ Importing model: " + agent.importInfo + " · keep the app open");
            modelBar.setIndeterminate(agent.importUnknown);
            modelBar.setProgress(agent.importPercent);
            modelBar.setVisibility(View.VISIBLE);
        } else {
            modelLine.setText(modelStatus());
            modelBar.setIndeterminate(true);
            modelBar.setVisibility(llm.loading ? View.VISIBLE : View.GONE);
        }
        paintSend();
    }

    // ---------- bottom sheets ----------

    private LinearLayout openSheet(String title) {
        String name = title.split(" · ")[0];
        int stay = sheet != null && name.equals(sheetTitle) ? sheetScroll.getScrollY() : -1;
        closeSheet();
        sheetTitle = name;
        FrameLayout scrim = new FrameLayout(this);
        scrim.setBackgroundColor(0xB0000000);
        scrim.setOnClickListener(v -> closeSheet());
        ScrollView s = new ScrollView(this);
        LinearLayout body = Ui.column(this);
        body.setBackground(Ui.round(this, 0xFF121720, 26, Ui.LINE));
        body.setPadding(dp(16), dp(14), dp(16), dp(20));
        body.setClickable(true);
        TextView t = Ui.text(this, title, 18, Ui.GOLD);
        t.setPadding(0, 0, 0, dp(10));
        body.addView(t);
        s.addView(body);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        p.topMargin = dp(60);
        scrim.addView(s, p);
        frame.addView(scrim);
        sheet = scrim;
        sheetScroll = s;
        if (stay < 0) Ui.enter(s);
        else s.post(() -> s.scrollTo(0, stay));
        return body;
    }

    private void closeSheet() {
        if (sheet != null) frame.removeView(sheet);
        sheet = null;
    }

    private void line(LinearLayout body, String text, View.OnClickListener l) {
        TextView t = Ui.text(this, text, 15, Ui.TEXT);
        t.setPadding(dp(4), dp(13), dp(4), dp(13));
        if (l != null) {
            t.setOnClickListener(l);
            t.setBackground(Ui.round(this, Ui.CARD, 18, Ui.LINE));
            t.setMinHeight(dp(52));
            t.setGravity(android.view.Gravity.CENTER_VERTICAL);
            t.setPadding(dp(12), dp(12), dp(12), dp(12));
            Ui.press(t);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(5), 0, dp(5));
        body.addView(t, lp);
    }

    private void choices(LinearLayout body, String label, String[] names, String key, int current, Runnable after) {
        body.addView(Ui.text(this, label, 12, Ui.MUTED));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        LinearLayout r = Ui.row(this);
        List<TextView> chips = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            final int v = i;
            TextView c = Ui.chip(this, names[i], x -> {
                agent.prefs.setNum(key, v);
                for (int k = 0; k < chips.size(); k++) Ui.selected(chips.get(k), k == v);
                if (after != null) after.run();
            });
            chips.add(c);
            Ui.selected(c, i == current);
            r.addView(c);
        }
        hs.addView(r);
        body.addView(hs);
    }

    private String modelStatus() {
        LlmEngine llm = agent.llm;
        if (agent.importPercent >= 0) return "⬇ Importing " + agent.importInfo;
        if (!llm.hasModel()) return "⚪ No model · tap to import";
        if (llm.loading) return "🟡 Loading… " + (System.currentTimeMillis() - llm.loadStarted) / 1000 + "s";
        if (llm.ready) return "🟢 Ready · " + llm.backendName + " · load " + llm.loadSeconds + "s"
                + (llm.tokensPerSecond > 0 ? String.format(java.util.Locale.US, " · %.1f tok/s", llm.tokensPerSecond) : "");
        if (!llm.error.isEmpty()) return "🔴 Load failed · tap for details";
        return "⚫ Model saved, not loaded";
    }

    /** Typed text survives sheet rebuilds, closing and restarts until it is saved. */
    private void keep(EditText e, String key) {
        e.setText(agent.prefs.text(key));
        e.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
                agent.prefs.setText(key, s.toString());
            }

            public void afterTextChanged(android.text.Editable x) {
            }
        });
    }

    private void copy(String text) {
        ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                .setPrimaryClip(android.content.ClipData.newPlainText("agent", text));
        toast("Copied");
    }

    private void draft(String url, String token) {
        agent.prefs.setText("draft_mcp_url", url);
        try {
            agent.prefs.setText("draft_mcp_token_enc", token == null || token.isEmpty() ? "" : SecretStore.encrypt(token));
        } catch (Exception error) {
            agent.prefs.setText("draft_mcp_token_enc", "");
        }
        agent.prefs.setText("draft_mcp_token", ""); // remove any token saved by an earlier app build
    }

    /** One card per plugin with live status and its tools, then the add or edit form. */
    private void mcpSheet() {
        LinearLayout b = openSheet("MCP Plugins");
        line(b, "‹  Settings", v -> settingsSheet());
        List<String[]> all = Mcp.servers(agent.prefs);
        if (all.isEmpty()) {
            b.addView(Ui.text(this, "Abhi koi plugin nahin. Neeche URL save karo, ya ek tap me Termux server banao.", 14, Ui.MUTED));
        }
        for (String[] s : all) {
            boolean on = s[2].equals("1");
            String host = android.net.Uri.parse(s[0]).getHost();
            LinearLayout card = section(b, host == null ? "PLUGIN" : host);
            TextView state = Ui.text(this, "⏸ Band hai, use nahin hoga", 15, Ui.MUTED);
            TextView tools = Ui.text(this, "", 12, Ui.MUTED);
            tools.setTypeface(android.graphics.Typeface.MONOSPACE);
            tools.setVisibility(View.GONE);
            state.setPadding(0, dp(8), 0, dp(4));
            state.setOnClickListener(v -> tools.setVisibility(tools.getVisibility() == View.GONE ? View.VISIBLE : View.GONE));
            card.addView(Ui.text(this, s[0], 12, Ui.MUTED));
            card.addView(state);
            card.addView(tools);
            LinearLayout actions = Ui.row(this);
            actions.addView(Ui.chip(this, "↻ Test", v -> testPlugin(s[0], s[1], state, tools)));
            actions.addView(Ui.chip(this, "✎ Edit", v -> {
                mcpEditing = s[0];
                draft(s[0], s[1]);
                mcpSheet();
                toast("Neeche form me badlo, phir Save");
            }));
            actions.addView(Ui.chip(this, on ? "⏸ Off" : "▶ On", v -> {
                List<String[]> list = Mcp.servers(agent.prefs);
                for (String[] x : list) if (x[0].equals(s[0])) x[2] = on ? "0" : "1";
                Mcp.save(agent.prefs, list);
                mcpSheet();
            }));
            actions.addView(Ui.chip(this, "📋 URL", v -> copy(s[0])));
            actions.addView(Ui.chip(this, "✕ Remove", v -> ask("Remove this plugin?", () -> {
                List<String[]> list = Mcp.servers(agent.prefs);
                list.removeIf(x -> x[0].equals(s[0]));
                Mcp.save(agent.prefs, list);
                if (mcpEditing.equals(s[0])) mcpEditing = "";
                mcpSheet();
            })));
            HorizontalScrollView row = new HorizontalScrollView(this);
            row.addView(actions);
            card.addView(row);
            if (on) testPlugin(s[0], s[1], state, tools);
        }
        LinearLayout c = section(b, mcpEditing.isEmpty() ? "ADD PLUGIN" : "EDIT PLUGIN");
        EditText url = field("MCP URL (https://… or http://127.0.0.1…)");
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        keep(url, "draft_mcp_url");
        EditText token = field("Bearer token (optional)");
        token.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        try {
            String savedDraft = agent.prefs.text("draft_mcp_token_enc");
            if (!savedDraft.isEmpty()) token.setText(SecretStore.decrypt(savedDraft));
        } catch (Exception ignored) { }
        c.addView(url);
        c.addView(token);
        line(c, "💾  Save", v -> {
            String u;
            try {
                u = Mcp.validatedEndpoint(url.getText().toString());
            } catch (Exception invalid) {
                toast(invalid.getMessage() == null ? "MCP URL valid nahin hai" : invalid.getMessage());
                return;
            }
            // Saved first; the card above then shows whether it is reachable.
            Mcp.put(agent.prefs, mcpEditing, u, token.getText().toString().trim());
            mcpEditing = "";
            draft("", "");
            agent.prefs.setText("draft_mcp_token_enc", "");
            toast("Saved");
            mcpSheet();
        });
        if (!mcpEditing.isEmpty()) {
            line(c, "✖  Cancel edit", v -> {
                mcpEditing = "";
                draft("", "");
                agent.prefs.setText("draft_mcp_token_enc", "");
                mcpSheet();
            });
        }
        c.addView(Ui.text(this, "Full Control Termux mein locally enable hota hai: `cta enable-full-control`. Isse local Termux MCP ke normal requested file/shell/build steps bina har step par pooche chal sakte hain. Destructive file actions, overwrite aur Blender Python execution phir bhi approval maangte hain. Ye sirf Termux user ke Android permissions ke andar hai; root nahi. Remote tunnel default OFF hai.", 12, Ui.MUTED));
        choices(c, "Other MCP tool permission", new String[]{"Ask before first use", "Auto for requested tasks"}, "mcp_policy", agent.prefs.num("mcp_policy", 0), null);
        line(c, "↺  'Always allow' wale tools reset karo", v -> {
            agent.prefs.removeStartingWith("mcp_ok:");
            toast("Reset ho gaya");
        });
        line(b, "⚡  Termux server set-up (ek tap)", v -> {
            closeSheet();
            agent.submit("termux mcp server setup karo", "", "");
        });
    }

    private void contactsSheet() {
        LinearLayout b = openSheet("WhatsApp contacts");
        line(b, "‹  Settings", v -> settingsSheet());
        Contacts book = agent.contacts();
        b.addView(Ui.text(this, "✅ = bina pooche bhejta hoon. ❔ = pehli baar poochunga. Naam par tap = badlo.", 13, Ui.MUTED));
        for (Contacts.C x : book.list) {
            LinearLayout r = Ui.row(this);
            TextView t = Ui.text(this, x.nick + " → " + x.title, 14, Ui.TEXT);
            t.setOnClickListener(v -> {
                agent.prefs.setText("draft_nick", x.nick);
                agent.prefs.setText("draft_name", x.title);
                contactsSheet();
            });
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            r.addView(Ui.chip(this, x.trusted ? "✅" : "❔", v -> {
                book.put(x.nick, x.title, !x.trusted);
                agent.prefs.setText("wa_contacts", book.text());
                contactsSheet();
            }));
            r.addView(Ui.chip(this, "✕", v -> {
                book.remove(x.nick);
                agent.prefs.setText("wa_contacts", book.text());
                contactsSheet();
            }));
            b.addView(r);
        }
        LinearLayout c = section(b, "ADD / EDIT");
        EditText nick = field("Nickname (jaise: ammi)");
        keep(nick, "draft_nick");
        EditText name = field("WhatsApp me save naam");
        keep(name, "draft_name");
        c.addView(nick);
        c.addView(name);
        line(c, "💾  Save", v -> {
            String n = nick.getText().toString().trim(), w = name.getText().toString().trim();
            if (n.isEmpty() || w.isEmpty()) {
                toast("Dono bharo");
                return;
            }
            book.put(n, w, false);
            agent.prefs.setText("wa_contacts", book.text());
            agent.prefs.setText("draft_nick", "");
            agent.prefs.setText("draft_name", "");
            contactsSheet();
        });
    }

    private void testPlugin(String url, String token, TextView state, TextView tools) {
        state.setText("◌ Checking…");
        state.setTextColor(Ui.MUTED);
        new Thread(() -> {
            StringBuilder names = new StringBuilder();
            String error = null;
            int count = 0;
            try {
                org.json.JSONArray all = new Mcp(url, token).tools();
                count = all.length();
                for (int i = 0; i < all.length(); i++) {
                    org.json.JSONObject item = all.getJSONObject(i);
                    if (names.length() > 0) names.append('\n');
                    names.append("• ").append(item.optString("name"));
                    org.json.JSONArray caps = item.optJSONArray("x-agent-capabilities");
                    if (caps != null && caps.length() > 0) names.append("  ").append(caps.toString());
                }
            } catch (Exception e) {
                error = Mcp.why(e);
            }
            final String msg = error == null ? "● Online · " + count + " tools  ▾" : "● Offline · " + error;
            final int color = error == null ? Ui.GREEN : Ui.RED;
            runOnUiThread(() -> {
                state.setText(msg);
                state.setTextColor(color);
                tools.setText(names.toString().trim());
            });
        }).start();
    }

    private LinearLayout section(LinearLayout body, String title) {
        TextView t = Ui.text(this, title, 12, Ui.GOLD);
        t.setPadding(dp(4), dp(10), 0, dp(6));
        body.addView(t);
        LinearLayout card = Ui.column(this);
        card.setBackground(Ui.round(this, Ui.CARD, 18, Ui.LINE));
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        body.addView(card, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    private void toggle(LinearLayout card, String label, String key, boolean on) {
        final boolean[] now = {on};
        line(card, (on ? "✅  " : "⬜  ") + label, v -> {
            now[0] = !now[0];
            agent.prefs.setOn(key, now[0]);
            ((TextView) v).setText((now[0] ? "✅  " : "⬜  ") + label);
        });
    }

    private void memorySheet() {
        LinearLayout b = openSheet("Memory · " + agent.store.memory.size() + " baatein");
        LinearLayout add = Ui.row(this);
        EditText e = field("Write something to remember…");
        keep(e, "draft_memory");
        add.addView(e, new LinearLayout.LayoutParams(0, -2, 1));
        add.addView(Ui.chip(this, "Add", v -> {
            if (agent.store.addNote(e.getText().toString(), "added by you")) {
                agent.prefs.setText("draft_memory", "");
                memorySheet();
            }
        }));
        b.addView(add);
        toggle(b, "Learn from chats automatically", "auto_memory", agent.prefs.autoMemory());
        for (Store.Note n : new ArrayList<>(agent.store.memory)) {
            LinearLayout r = Ui.row(this);
            TextView t = Ui.text(this, n.text + "\n" + n.by, 14, Ui.TEXT);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            r.addView(Ui.chip(this, "✎", v -> editNote(n)));
            r.addView(Ui.chip(this, "✕", v -> {
                agent.store.memory.remove(n);
                agent.store.saveMemory();
                memorySheet();
            }));
            r.setPadding(0, dp(6), 0, dp(6));
            b.addView(r);
        }
        line(b, "🗑  Clear all memory", v -> ask("Delete all memory?", () -> {
            agent.store.memory.clear();
            agent.store.saveMemory();
            memorySheet();
        }));
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(Ui.MUTED);
        e.setTextColor(Ui.TEXT);
        e.setTextSize(14);
        return e;
    }

    private void editNote(Store.Note n) {
        LinearLayout b = openSheet("Edit");
        EditText e = field("");
        e.setText(n.text);
        b.addView(e);
        b.addView(Ui.chip(this, "Save", v -> {
            String t = e.getText().toString().trim();
            if (!t.isEmpty()) {
                n.text = t;
                agent.store.saveMemory();
            }
            memorySheet();
        }));
    }

    private void tasksSheet() {
        LinearLayout b = openSheet("Tasks");
        line(b, "Now: " + agent.statusLine(), null);
        if (agent.busy()) line(b, "■  Stop current task", v -> {
            agent.stop();
            closeSheet();
        });
        List<String> w = agent.waiting();
        for (int i = 0; i < w.size(); i++) {
            final int k = i;
            line(b, "⏳ " + w.get(i) + "   ✕", v -> {
                agent.removeWaiting(k);
                tasksSheet();
            });
        }
        for (Store.Later l : new ArrayList<>(agent.store.later)) {
            line(b, "⏰ " + Agent.clock(l.at) + "  " + l.text + "   ✕", v -> {
                agent.store.later.remove(l);
                agent.store.saveLater();
                tasksSheet();
            });
        }
        line(b, "🕘  History", v -> {
            closeSheet();
            agent.submit("history dikhao", "", "");
        });
        line(b, "🔗  Saved search links (" + agent.web.saved().size() + ")", v -> linksSheet());
    }

    private void linksSheet() {
        LinearLayout b = openSheet("Saved search links");
        for (String[] s : agent.web.saved()) {
            LinearLayout tools = Ui.row(this);
            tools.addView(Ui.chip(this, "📋 Copy", v -> copy(s[1])));
            tools.addView(Ui.chip(this, "✕", v -> {
                agent.web.remove(s[0]);
                linksSheet();
            }));
            line(b, s[0] + "\n" + Uri.parse(s[1]).getHost(), v -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(s[1])));
                } catch (ActivityNotFoundException e) {
                    toast("No browser found");
                }
            });
            b.addView(tools);
        }
        line(b, "🗑  Delete all links", v -> {
            agent.web.clearSaved();
            linksSheet();
        });
    }

    private void settingsSheet() {
        LinearLayout b = openSheet("Settings");
        LinearLayout c = section(b, "MODEL");
        ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo();
        ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mem);
        File f = new File(agent.prefs.modelPath());
        line(c, modelStatus() + "\n" + (agent.llm.hasModel() ? f.getName() + " · " + f.length() / 1048576 + " MB" : "No file")
                + "\nFree RAM " + mem.availMem / 1048576 + " / " + mem.totalMem / 1048576 + " MB", null);
        if (!agent.llm.error.isEmpty()) c.addView(Ui.text(this, agent.llm.error, 12, Ui.RED));
        if (!agent.llm.gpuNote.isEmpty()) c.addView(Ui.text(this, agent.llm.gpuNote, 12, Ui.RED));
        line(c, "⬇  Import model (.litertlm)", v -> {
            closeSheet();
            pick(PICK_MODEL, "*/*");
        });
        if (agent.llm.hasModel()) {
            line(c, "▶  Load into RAM", v -> {
                closeSheet();
                toast("Loading model…");
                agent.loadModel();
            });
            line(c, "⏏  Unload from RAM", v -> {
                closeSheet();
                toast("Unloading model…");
                agent.unloadModel();
            });
            line(c, "↻  Retry GPU", v -> {
                closeSheet();
                agent.prefs.setOn("gpu_broken", false);
                agent.unloadModel();
                agent.loadModel();
            });
        }
        choices(c, "Speed", new String[]{"Low · CPU", "Medium · GPU", "Max · GPU long"}, "speed", agent.prefs.speed(), () -> {
            if (agent.llm.hasModel()) agent.loadModel();
        });

        c = section(b, "ASSISTANT");
        choices(c, "Mode", new String[]{"✨ Auto", "💬 Chat only", "⚡ Tasks"}, "mode", agent.prefs.num("mode", 0), null);
        choices(c, "Web search", new String[]{"Auto", "Only when asked", "Off"}, "search_mode",
                agent.prefs.searchMode(), null);
        line(c, "🧠  Memory (" + agent.store.memory.size() + ")", v -> memorySheet());
        toggle(c, "Ask once before payment buttons", "money_guard", agent.prefs.moneyGuard());
        line(c, "👥  WhatsApp contacts & nicknames (" + agent.contacts().list.size() + ")  ›", v -> contactsSheet());

        c = section(b, "PLUGINS (MCP)");
        line(c, "🔌  MCP plugins (" + Mcp.servers(agent.prefs).size() + ")  ›", v -> mcpSheet());

        c = section(b, "PHONE");
        line(c, AgentService.get() != null ? "✅  Accessibility is ON" : "⚠  Turn on Accessibility", v -> openAccessibility());
        if (Build.VERSION.SDK_INT >= 30) {
            line(c, android.os.Environment.isExternalStorageManager() ? "✅  Can find downloaded APKs" : "📂  Allow finding downloaded APKs",
                    v -> start(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + getPackageName())), 0));
        }
        toggle(c, "Floating cat over other apps", "cat", agent.prefs.showCat());

        c = section(b, "CHAT");
        line(c, "💾  Save chat (.txt)", v -> {
            closeSheet();
            start(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain")
                    .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "agent-chat.txt"), SAVE_CHAT);
        });
        line(c, "🧹  Clear chat (memory stays)", v -> {
            closeSheet();
            if (agent.busy()) toast("Stop the running task first");
            else ask("Delete the whole chat?", agent::clearChat);
        });
    }

    private void plusSheet() {
        LinearLayout b = openSheet("Add");
        line(b, "📄  Attach file", v -> {
            closeSheet();
            pick(PICK_TEXT, "*/*");
        });
        line(b, "🧠  Add memory", v -> memorySheet());
    }

    private void ask(String question, Runnable yes) {
        new AlertDialog.Builder(this).setMessage(question)
                .setPositiveButton("Yes", (d, w) -> yes.run())
                .setNegativeButton("No", null).show();
    }

    /** Worker thread: 0 deny, 1 allow once, 2 always allow. */
    int approve(String question) {
        CountDownLatch latch = new CountDownLatch(1);
        final int[] choice = {0};
        runOnUiThread(() -> new AlertDialog.Builder(this).setMessage(question)
                .setPositiveButton("Allow once", (d, w) -> choice[0] = 1)
                .setNeutralButton("Always allow", (d, w) -> choice[0] = 2)
                .setNegativeButton("Deny", null)
                .setOnDismissListener(d -> latch.countDown())
                .show());
        try {
            latch.await(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return choice[0];
    }

    /** Called from the worker thread when accessibility is off. */
    boolean confirm(String question) {
        CountDownLatch latch = new CountDownLatch(1);
        final boolean[] yes = {false};
        runOnUiThread(() -> new AlertDialog.Builder(this).setMessage(question)
                .setPositiveButton("Yes", (d, w) -> yes[0] = true)
                .setNegativeButton("No", null)
                .setOnDismissListener(d -> latch.countDown())
                .show());
        try {
            latch.await(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return yes[0];
    }

    private void openAccessibility() {
        new AlertDialog.Builder(this)
                .setTitle("Turn on Accessibility")
                .setMessage("Lets the app read the screen, tap, type and show the floating cat.\n\n"
                        + "If the switch is grey: App info → ⋮ → Allow restricted settings, then come back.")
                .setPositiveButton("Accessibility", (d, w) -> start(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), 0))
                .setNegativeButton("App info", (d, w) -> start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())), 0))
                .show();
    }

    // ---------- pickers ----------

    void pickApk() {
        pick(PICK_APK, "application/vnd.android.package-archive");
    }

    private void voice() {
        start(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN"), VOICE);
    }

    private void pick(int code, String mime) {
        start(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime), code);
    }

    private void start(Intent i, int code) {
        try {
            startActivityForResult(i, code);
        } catch (ActivityNotFoundException e) {
            toast("Not available on this phone");
        }
    }

    private void clearAttachment() {
        attachment = "";
        attachmentName = "";
        attachChip.setVisibility(View.GONE);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        if (code == VOICE) {
            ArrayList<String> said = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (said != null && !said.isEmpty()) input.setText(said.get(0));
            return;
        }
        Uri uri = data.getData();
        if (uri == null) return;
        if (code == PICK_MODEL) agent.importModel(uri);
        else if (code == PICK_TEXT) readText(uri);
        else if (code == PICK_APK) agent.installPicked(uri);
        else if (code == SAVE_CHAT) saveChat(uri);
    }

    private void saveChat(Uri uri) {
        StringBuilder sb = new StringBuilder();
        for (Model.Item i : agent.store.chat) {
            if (i.type == Model.BOT && i.text.isEmpty()) continue;
            sb.append(i.type == Model.USER ? "You: " : i.type == Model.TASK ? "Task: " : "Agent: ").append(i.text).append('\n');
            for (Model.Step s : i.steps) sb.append("  • ").append(s.text).append(' ').append(s.note).append('\n');
        }
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            toast("Chat saved");
        } catch (Exception e) {
            toast("Save failed: " + e.getMessage());
        }
    }

    private void readText(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            byte[] buf = new byte[8000];
            int total = 0, n;
            while (total < buf.length && (n = in.read(buf, total, buf.length - total)) > 0) total += n;
            for (int i = 0; i < total; i++) {
                if (buf[i] == 0) {
                    toast("Not a text file");
                    return;
                }
            }
            attachment = new String(buf, 0, total, StandardCharsets.UTF_8);
            attachmentName = uri.getLastPathSegment() == null ? "file" : new File(uri.getLastPathSegment()).getName();
            attachChip.setText("📎 " + attachmentName + "  ✕  (only the first part is read)");
            attachChip.setVisibility(View.VISIBLE);
        } catch (Exception e) {
            toast("Could not read file: " + e.getMessage());
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
