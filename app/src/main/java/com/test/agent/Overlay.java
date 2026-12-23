package com.test.agent;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Floating cat that can be dragged anywhere; tapping it opens a small chat over any app. */
final class Overlay implements Agent.Listener {
    private final AccessibilityService service;
    private final Agent agent;
    private final WindowManager wm;
    private CatView cat;
    private WindowManager.LayoutParams catParams;
    private LinearLayout panel;
    private ScrollView scroll;
    private Renderer renderer;
    private TextView status, send;
    private EditText input;
    private boolean appInFront;

    Overlay(AccessibilityService service) {
        this.service = service;
        this.agent = Agent.get(service);
        this.wm = (WindowManager) service.getSystemService(AccessibilityService.WINDOW_SERVICE);
        agent.listen(this);
        appInFront = agent.screen != null;
        refresh();
    }

    void destroy() {
        agent.forget(this);
        collapse();
        removeCat();
    }

    /** Our own screen already shows everything, so the cat hides while it is open. */
    void appInFront(boolean front) {
        appInFront = front;
        if (front) collapse();
        refresh();
    }

    void refresh() {
        if (!appInFront && agent.prefs.showCat() && panel == null) addCat();
        else removeCat();
    }

    private WindowManager.LayoutParams params(int w, int h, int flags) {
        return new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                flags, PixelFormat.TRANSLUCENT);
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void addCat() {
        if (cat != null) return;
        cat = new CatView(service);
        cat.mood(agent.mood);
        DisplayMetrics m = service.getResources().getDisplayMetrics();
        int size = Ui.dp(service, 62);
        catParams = params(size, size, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        catParams.gravity = Gravity.TOP | Gravity.START;
        catParams.x = agent.prefs.num("cat_x", m.widthPixels - size);
        catParams.y = agent.prefs.num("cat_y", m.heightPixels / 3);
        final float[] down = new float[4];
        final long[] at = {0};
        final boolean[] moved = {false};
        cat.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                down[0] = e.getRawX();
                down[1] = e.getRawY();
                down[2] = catParams.x;
                down[3] = catParams.y;
                at[0] = System.currentTimeMillis();
                moved[0] = false;
                v.animate().scaleX(.88f).scaleY(.88f).setDuration(80).start();
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                float dx = e.getRawX() - down[0], dy = e.getRawY() - down[1];
                if (Math.abs(dx) + Math.abs(dy) > Ui.dp(service, 8)) moved[0] = true;
                if (moved[0]) {
                    catParams.x = (int) (down[2] + dx);
                    catParams.y = (int) (down[3] + dy);
                    update(cat, catParams);
                }
            } else {
                v.animate().scaleX(1).scaleY(1).setDuration(160).start();
                if (moved[0]) {
                    catParams.x = catParams.x + size / 2 < m.widthPixels / 2 ? 0 : m.widthPixels - size;
                    update(cat, catParams);
                    agent.prefs.setNum("cat_x", catParams.x);
                    agent.prefs.setNum("cat_y", catParams.y);
                } else if (e.getAction() == MotionEvent.ACTION_UP) {
                    if (System.currentTimeMillis() - at[0] > 600) agent.stop();
                    else expand();
                }
            }
            return true;
        });
        try {
            wm.addView(cat, catParams);
            Ui.pop(cat);
        } catch (Exception e) {
            cat = null;
        }
    }

    private void removeCat() {
        if (cat == null) return;
        remove(cat);
        cat = null;
    }

    private void expand() {
        removeCat();
        DisplayMetrics m = service.getResources().getDisplayMetrics();
        panel = Ui.column(service);
        panel.setBackground(Ui.round(service, 0xFA10141B, 24, Ui.GOLD));
        int pad = Ui.dp(service, 10);
        panel.setPadding(pad, pad, pad, pad);

        LinearLayout head = Ui.row(service);
        status = Ui.text(service, "", 12, Ui.GOLD);
        status.setMaxLines(2);
        head.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(Ui.chip(service, "App ⤢", v -> {
            collapse();
            service.startActivity(new Intent(service, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }));
        head.addView(Ui.chip(service, "⌨▾", v -> hideKeyboard()));
        head.addView(Ui.chip(service, "Hide icon", v -> {
            agent.prefs.setOn("cat", false);
            collapse();
        }));
        head.addView(Ui.chip(service, "✕", v -> collapse()));
        panel.addView(head);

        scroll = new ScrollView(service);
        LinearLayout list = Ui.column(service);
        scroll.addView(list);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, (int) (m.heightPixels * 0.3f)));
        renderer = new Renderer(service, list, true);
        renderer.showAll(agent.store.chat, 8);

        LinearLayout bar = Ui.row(service);
        bar.setBackground(Ui.round(service, Ui.CARD, 22, Ui.LINE));
        input = new EditText(service);
        input.setHint("Type a command…");
        input.setHintTextColor(Ui.MUTED);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(14);
        input.setBackground(null);
        input.setMaxLines(3);
        input.setPadding(Ui.dp(service, 14), Ui.dp(service, 10), Ui.dp(service, 8), Ui.dp(service, 10));
        bar.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        send = Ui.chip(service, "➤", v -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) {
                agent.stop();
                return;
            }
            input.setText("");
            hideKeyboard();
            agent.submit(text, "", "", true);
        });
        bar.addView(send);
        panel.addView(bar);

        WindowManager.LayoutParams p = params(m.widthPixels - Ui.dp(service, 16), -2,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH);
        panel.setOnTouchListener((v, e) -> {
            if (e.getAction() == android.view.MotionEvent.ACTION_OUTSIDE) hideKeyboard();
            return false;
        });
        p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        p.y = Ui.dp(service, 36);
        p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;
        try {
            wm.addView(panel, p);
            Ui.enter(panel);
        } catch (Exception e) {
            panel = null;
            refresh();
            return;
        }
        state();
        bottom();
    }

    private void hideKeyboard() {
        if (input == null) return;
        ((android.view.inputmethod.InputMethodManager) service.getSystemService(android.content.Context.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(input.getWindowToken(), 0);
        input.clearFocus();
    }

    void collapse() {
        if (panel == null) return;
        hideKeyboard();
        remove(panel);
        panel = null;
        refresh();
    }

    /** Our own taps must pass through the cat. */
    void touchable(boolean yes) {
        if (cat == null) return;
        if (yes) catParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else catParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        update(cat, catParams);
    }

    private void update(View v, WindowManager.LayoutParams p) {
        try {
            wm.updateViewLayout(v, p);
        } catch (Exception ignored) {
            // view already gone
        }
    }

    private void remove(View v) {
        try {
            wm.removeView(v);
        } catch (Exception ignored) {
            // view already gone
        }
    }

    private void bottom() {
        if (scroll != null) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    @Override
    public void added(Model.Item item) {
        if (panel == null) return;
        renderer.add(item, true);
        bottom();
    }

    @Override
    public void changed(Model.Item item) {
        if (panel == null) return;
        renderer.change(item);
        bottom();
    }

    @Override
    public void reset() {
        if (panel != null) renderer.showAll(agent.store.chat, 8);
    }

    @Override
    public void state() {
        if (cat != null) cat.mood(agent.mood);
        if (panel != null) {
            status.setText("🐱 " + agent.statusLine());
            send.setText(agent.busy() ? "➤ / ■" : "➤");
        }
    }
}
