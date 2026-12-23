package com.test.agent;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Draws chat items. The app screen and the floating chat both use it. */
final class Renderer {
    private final Context c;
    private final LinearLayout list;
    private final float size;
    private final Map<Long, LinearLayout> views = new HashMap<>();

    Renderer(Context c, LinearLayout list, boolean compact) {
        this.c = c;
        this.list = list;
        this.size = compact ? 13 : 15;
    }

    void showAll(List<Model.Item> items, int last) {
        list.removeAllViews();
        views.clear();
        for (int i = Math.max(0, items.size() - last); i < items.size(); i++) add(items.get(i), false);
    }

    void add(Model.Item item, boolean animate) {
        LinearLayout box = Ui.column(c);
        views.put(item.id, box);
        list.addView(box, new LinearLayout.LayoutParams(-1, -2));
        fill(box, item, animate);
        if (animate) Ui.enter(box);
    }

    void change(Model.Item item) {
        LinearLayout box = views.get(item.id);
        if (box == null) return;
        if (item.type == Model.TASK) task(box, item, true);
        else if (box.getTag() instanceof Card) paint((Card) box.getTag(), item);
        else {
            box.removeAllViews();
            fill(box, item, false);
        }
    }

    /** Tap opens, long press copies the address. */
    private TextView link(String label, String url, float textSize, int left) {
        TextView v = Ui.text(c, label, textSize, Ui.BLUE);
        v.setPadding(Ui.dp(c, left), Ui.dp(c, 6), 0, Ui.dp(c, 6));
        v.setOnClickListener(x -> {
            try {
                c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                Toast.makeText(c, "No browser found", Toast.LENGTH_SHORT).show();
            }
        });
        v.setOnLongClickListener(x -> {
            ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("link", url));
            Toast.makeText(c, "Link copied", Toast.LENGTH_SHORT).show();
            return true;
        });
        return v;
    }

    private final java.util.Set<Long> toggled = new java.util.HashSet<>();

    /** The views of one command or file card. Kept and updated, so a tap is not lost while text streams in. */
    private static final class Card {
        LinearLayout root, wait, details;
        TextView title, summary, waitText, firstLabel, first, secondLabel, second;
    }

    private Card newCard(LinearLayout box, Model.Item item) {
        Card v = new Card();
        v.root = Ui.column(c);
        int d = Ui.dp(c, 12);
        v.root.setPadding(d, d, d, d);
        v.root.setBackground(Ui.round(c, Ui.CARD, 16, Ui.LINE));
        v.title = Ui.text(c, "", size - 2, Ui.GOLD);
        v.root.addView(v.title);
        v.summary = Ui.text(c, "", size - 3, Ui.MUTED);
        v.summary.setSingleLine(true);
        v.summary.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        v.root.addView(v.summary);
        v.wait = Ui.row(c);
        v.wait.setPadding(0, Ui.dp(c, 6), 0, 0);
        v.wait.addView(new ProgressBar(c), new LinearLayout.LayoutParams(Ui.dp(c, 16), Ui.dp(c, 16)));
        v.waitText = Ui.text(c, "", size - 3, Ui.GOLD);
        v.waitText.setPadding(Ui.dp(c, 8), 0, 0, 0);
        v.wait.addView(v.waitText);
        v.root.addView(v.wait);
        v.details = Ui.column(c);
        v.firstLabel = label(v.details);
        v.first = mono(v.details);
        v.secondLabel = label(v.details);
        v.second = mono(v.details);
        v.root.addView(v.details);
        v.root.setOnClickListener(x -> {
            if (!toggled.remove(item.id)) toggled.add(item.id);
            paint(v, item);
        });
        v.root.setOnLongClickListener(x -> {
            ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE))
                    .setPrimaryClip(ClipData.newPlainText("card", item.text.substring(item.text.indexOf('\n') + 1)));
            Toast.makeText(c, "Copied", Toast.LENGTH_SHORT).show();
            return true;
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = Ui.dp(c, 8);
        box.addView(v.root, p);
        box.setTag(v);
        return v;
    }

    /** Shell/tool cards start open so commands and output stay visible separately from chat; file cards start collapsed. */
    private void paint(Card v, Model.Item item) {
        String[] f = item.text.split("\n", 2);
        String[] head = f[0].split("\\|");
        boolean file = head[0].equals("FILE");
        String state = head.length > 2 ? head[2] : "";
        String body = f.length > 1 ? f[1] : "";
        int cut = body.indexOf(Agent.RESPONSE);
        String main = cut >= 0 ? body.substring(0, cut) : body;
        String response = cut >= 0 ? body.substring(cut + Agent.RESPONSE.length()).trim() : "";
        String name = main;
        if (file) {
            int nl = main.indexOf('\n');
            name = nl >= 0 ? main.substring(0, nl) : main;
            main = nl >= 0 ? main.substring(nl + 1) : "";
        }
        boolean writing = "write".equals(state), running = "run".equals(state);
        boolean all = file ? toggled.contains(item.id) : !toggled.contains(item.id);
        String status = writing ? "likh raha hai" : running ? "chal raha hai" : "ok".equals(state) ? "✓ ho gaya"
                : "fail".equals(state) ? "✗ fail" : "■ ruka";
        v.title.setText((file ? "📄 " : ">_ ") + (head.length > 1 ? head[1] : "") + " · " + status + (all ? "  ▾" : "  ▸"));
        v.title.setTextColor("fail".equals(state) ? Ui.RED : "ok".equals(state) ? Ui.GREEN : Ui.GOLD);
        int tokens = (main.length() + 3) / 4;
        v.summary.setText(file ? name + " · ~" + tokens + " tokens" : name.replace('\n', ' '));
        v.summary.setVisibility(all && !file ? View.GONE : View.VISIBLE);
        v.wait.setVisibility(writing || running ? View.VISIBLE : View.GONE);
        v.waitText.setText(writing ? "Tokens aa rahe hain…" : file ? "File save ho rahi hai…" : "Response ka wait…");
        v.details.setVisibility(all ? View.VISIBLE : View.GONE);
        if (!all) return;
        v.firstLabel.setText(file ? (writing ? "Aa raha code" : "File me ye likha hai") : "Command");
        v.first.setText(main.length() > 12000 ? "…" + main.substring(main.length() - 12000) : main);
        boolean has = !response.isEmpty();
        v.secondLabel.setVisibility(has ? View.VISIBLE : View.GONE);
        v.second.setVisibility(has ? View.VISIBLE : View.GONE);
        v.secondLabel.setText(running ? "Ab tak ka output" : "Response");
        v.second.setText(response);
    }

    private TextView label(LinearLayout into) {
        TextView title = Ui.text(c, "", size - 3, Ui.MUTED);
        title.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 3));
        into.addView(title);
        return title;
    }

    private TextView mono(LinearLayout into) {
        TextView t = Ui.text(c, "", size - 4, Ui.TEXT);
        t.setTypeface(android.graphics.Typeface.MONOSPACE);
        t.setPadding(Ui.dp(c, 8), Ui.dp(c, 6), Ui.dp(c, 8), Ui.dp(c, 6));
        t.setBackground(Ui.round(c, Ui.BG, 8, Ui.LINE));
        into.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return t;
    }

    private void fill(LinearLayout box, Model.Item item, boolean animate) {
        if (item.type == Model.TASK) {
            task(box, item, animate);
            return;
        }
        if (item.type == Model.BOT && Model.isCard(item.text)) {
            paint(newCard(box, item), item);
            return;
        }
        if (item.type == Model.BOT && item.text.isEmpty() && item.links.isEmpty() && item.options.isEmpty()) return;
        TextView t = Ui.text(c, item.text, item.type == Model.NOTE ? size - 3 : size,
                item.type == Model.USER ? Ui.BG : item.type == Model.NOTE ? Ui.MUTED : Ui.TEXT);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        if (item.type == Model.USER) {
            p.gravity = Gravity.END;
            p.setMargins(Ui.dp(c, 44), Ui.dp(c, 10), 0, Ui.dp(c, 4));
            t.setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10));
            t.setBackground(Ui.round(c, Ui.GOLD, 20, 0));
        } else if (item.type == Model.NOTE) {
            p.gravity = Gravity.CENTER_HORIZONTAL;
            p.setMargins(0, Ui.dp(c, 4), 0, Ui.dp(c, 4));
        } else {
            // Replies sit on the page itself, no card around them.
            p.setMargins(Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 16), Ui.dp(c, 6));
        }
        t.setOnLongClickListener(v -> {
            ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE))
                    .setPrimaryClip(ClipData.newPlainText("chat", item.text));
            Toast.makeText(c, "Copied", Toast.LENGTH_SHORT).show();
            return true;
        });
        box.addView(t, p);
        for (String[] l : item.links) {
            if (!l[0].startsWith("IMG|")) continue;
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-1, -2);
            ip.topMargin = Ui.dp(c, 10);
            box.addView(Pics.card(c, l), ip);
        }
        for (String[] l : item.links) {
            if (!l[0].startsWith("IMG|")) box.addView(link("🔗 " + l[0] + "\n" + l[1], l[1], size - 2, 4));
        }
        for (String[] o : item.options) {
            box.addView(Ui.chip(c, o[0], v -> Agent.get(c).submit(o[1], "", "")));
        }
    }

    /** A live timeline: rows already drawn are updated in place so their animations are not restarted. */
    private void task(LinearLayout box, Model.Item item, boolean animate) {
        if (box.getChildCount() == 0) {
            LinearLayout head = Ui.row(c);
            head.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 2));
            head.addView(Ui.text(c, "", size - 2, Ui.MUTED));
            box.addView(head);
            box.addView(Ui.column(c));
            box.addView(Ui.column(c));
        }
        TextView title = (TextView) ((LinearLayout) box.getChildAt(0)).getChildAt(0);
        LinearLayout steps = (LinearLayout) box.getChildAt(1);
        LinearLayout links = (LinearLayout) box.getChildAt(2);
        long secs = ((item.endTime > 0 ? item.endTime : System.currentTimeMillis()) - item.time) / 1000;
        title.setText(item.state == Model.RUN ? "⚡ Task running"
                : item.state == Model.OK ? "✨ Done · " + secs + "s"
                : item.state == Model.FAIL ? "⚠ Not completed" : "■ Stopped");
        title.setTextColor(item.state == Model.OK ? Ui.GREEN : item.state == Model.FAIL ? Ui.RED : Ui.GOLD);

        for (int i = 0; i < item.steps.size(); i++) {
            Model.Step s = item.steps.get(i);
            if (i >= steps.getChildCount()) {
                LinearLayout r = Ui.row(c);
                r.setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 4));
                r.addView(new StepIcon(c), new LinearLayout.LayoutParams(Ui.dp(c, 26), Ui.dp(c, 26)));
                LinearLayout words = Ui.column(c);
                words.setPadding(Ui.dp(c, 8), 0, 0, 0);
                words.addView(Ui.text(c, "", size - 1, Ui.TEXT));
                words.addView(Ui.text(c, "", size - 3, Ui.MUTED));
                r.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
                steps.addView(r);
                if (animate) Ui.enter(r);
            }
            LinearLayout r = (LinearLayout) steps.getChildAt(i);
            ((StepIcon) r.getChildAt(0)).set(s.state, animate);
            LinearLayout words = (LinearLayout) r.getChildAt(1);
            ((TextView) words.getChildAt(0)).setText(s.text);
            TextView note = (TextView) words.getChildAt(1);
            note.setText(s.note);
            note.setVisibility(s.note.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (links.getChildCount() == 0) {
            for (String[] l : item.links) links.addView(link("🔗 " + l[0], l[1], size - 3, 34));
        }
    }
}
