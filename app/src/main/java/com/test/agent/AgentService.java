package com.test.agent;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** The hands of the agent: reads the screen, taps, types, scrolls, and hosts the floating cat. */
public class AgentService extends AccessibilityService {
    private static volatile AgentService instance;

    static AgentService get() {
        return instance;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private Overlay overlay;
    private volatile long installDialogUntil;

    @Override
    protected void onServiceConnected() {
        instance = this;
        overlay = new Overlay(this);
    }

    /** The screen is read only during a command; the one automatic tap is our own install dialog. */
    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (System.currentTimeMillis() > installDialogUntil) return;
        CharSequence pkg = event.getPackageName();
        if (pkg == null || !pkg.toString().contains("packageinstaller")) return;
        for (Element e : elements()) {
            String l = e.label.toLowerCase(Locale.ROOT);
            if (e.node.isClickable() && (l.equals("install") || l.equals("update"))) {
                installDialogUntil = 0;
                // Plain click only: a gesture would block this (main) thread.
                e.node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                return;
            }
        }
    }

    void expectInstallDialog() {
        installDialogUntil = System.currentTimeMillis() + 45_000;
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        if (overlay != null) overlay.destroy();
        overlay = null;
        return super.onUnbind(intent);
    }

    void collapseChat() {
        if (overlay != null) overlay.collapse();
    }

    void appInFront(boolean front) {
        if (overlay != null) overlay.appInFront(front);
    }

    // ---------- reading the screen ----------

    static final class Element {
        final AccessibilityNodeInfo node;
        final String label;

        Element(AccessibilityNodeInfo node, String label) {
            this.node = node;
            this.label = label;
        }
    }

    private boolean ours(AccessibilityNodeInfo n) {
        return n.getPackageName() != null && getPackageName().contentEquals(n.getPackageName());
    }

    /** The window of the app being used, skipping our own floating windows. */
    private AccessibilityNodeInfo appRoot() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && !ours(root)) return root;
        for (AccessibilityWindowInfo w : getWindows()) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo n = w.getRoot();
            if (n != null && !ours(n)) return n;
        }
        return root;
    }

    /** Visible things with a name or that can be typed into, top to bottom. */
    List<Element> elements() {
        List<Element> out = new ArrayList<>();
        collect(appRoot(), out, 0);
        return out;
    }

    private void collect(AccessibilityNodeInfo n, List<Element> out, int depth) {
        if (n == null || depth > 40 || out.size() >= 120) return;
        if (n.isVisibleToUser()) {
            CharSequence t = n.getText();
            if (t == null || t.length() == 0) t = n.getContentDescription();
            if ((t == null || t.length() == 0) && Build.VERSION.SDK_INT >= 26 && n.isEditable()) t = n.getHintText();
            String label = t == null ? "" : t.toString().replaceAll("\\s+", " ").trim();
            if (n.isEditable()) label = "[input] " + label;
            if (!label.isEmpty()) {
                out.add(new Element(n, label.length() > 60 ? label.substring(0, 60) : label));
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), out, depth + 1);
    }

    private Element control(boolean send) {
        AccessibilityNodeInfo root = appRoot();
        if (root == null) return null;
        String[] ids = send ? new String[]{"send", "send_btn", "send_button", "composer_send", "button_send"}
                : new String[]{"menuitem_search", "my_search_bar", "search_bar_inner_layout", "search_button", "action_search", "search_icon", "search"};
        for (String id : ids) {
            for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByViewId(root.getPackageName() + ":id/" + id)) {
                if (n.isVisibleToUser()) return new Element(n, send ? "send" : "search");
            }
        }
        String names = send ? "send|भेजें|भेजो|पाठवा|পাঠান|அனுப்பு|పంపు|ਭੇਜੋ|મોકલો|enviar|envoyer|إرسال|بھیجیں"
                : "search|खोजें|खोज|शोधा|সার্চ|தேடு|వెతుకు|ਖੋਜੋ|શોધો|buscar|rechercher|بحث|تلاش";
        for (Element e : elements()) {
            if (!e.node.isEditable() && e.label.toLowerCase(Locale.ROOT).matches("(" + names + ")(?![\\p{L}]).*")) return e;
        }
        return null;
    }

    Element find(String wanted) {
        String w = wanted.toLowerCase(Locale.ROOT).trim();
        if (w.isEmpty()) return null;
        if (w.equals("send") || w.equals("search")) {
            Element control = control(w.equals("send"));
            if (control != null) return control;
        }
        Element partial = null, box = null;
        for (Element e : elements()) {
            String l = e.label.toLowerCase(Locale.ROOT).replace("[input] ", "");
            String full = l + " " + String.valueOf(e.node.getContentDescription()).toLowerCase(Locale.ROOT);
            if (e.node.isEditable()) {
                if (box == null && full.contains(w)) box = e;
                continue;
            }
            if (l.equals(w)) return e;
            if (partial == null && full.contains(w)) partial = e;
        }
        if (partial == null) return box;
        return partial;
    }

    /** A chat row with this name, never the search box itself. */
    Element findContact(String name) {
        String w = name.toLowerCase(Locale.ROOT).trim();
        Element partial = null;
        for (Element e : elements()) {
            if (e.node.isEditable()) continue;
            String l = e.label.toLowerCase(Locale.ROOT);
            if (l.equals(w)) return e;
            if (partial == null && l.startsWith(w)) partial = e;
        }
        return partial;
    }

    /** Package of the app in front, never ours. */
    String appPackage() {
        AccessibilityNodeInfo root = appRoot();
        return root == null || root.getPackageName() == null ? "" : root.getPackageName().toString();
    }

    /** A WhatsApp conversation is on screen (not the chat list). */
    boolean chatOpen() {
        AccessibilityNodeInfo root = appRoot();
        if (root == null) return false;
        for (String id : new String[]{":id/conversation_contact_name", ":id/entry"}) {
            if (!root.findAccessibilityNodeInfosByViewId(root.getPackageName() + id).isEmpty()) return true;
        }
        return false;
    }

    /** The name at the top of the open chat, or null when it cannot be read. */
    String chatTitle(String expected) {
        AccessibilityNodeInfo root = appRoot();
        if (root == null) return null;
        for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByViewId(root.getPackageName() + ":id/conversation_contact_name")) {
            if (n.getText() != null) return n.getText().toString().trim();
        }
        int top = getResources().getDisplayMetrics().heightPixels / 7;
        Rect r = new Rect();
        for (Element e : elements()) {
            e.node.getBoundsInScreen(r);
            if (!e.node.isEditable() && r.top < top
                    && e.label.toLowerCase(Locale.ROOT).contains(expected.toLowerCase(Locale.ROOT))) return e.label;
        }
        return null;
    }

    // ---------- acting ----------

    boolean tap(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo n = node;
        for (int i = 0; n != null && i < 6; i++, n = n.getParent()) {
            if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
        }
        // Web pages often expose no clickable flag: touch the middle of the element instead.
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (r.isEmpty()) return false;
        Path p = new Path();
        p.moveTo(r.centerX(), r.centerY());
        return gesture(p, 60);
    }

    /** Lets our own gestures pass through the floating cat instead of hitting it. */
    private void catTouchable(boolean touchable) {
        CountDownLatch applied = new CountDownLatch(1);
        main.post(() -> {
            if (overlay != null) overlay.touchable(touchable);
            applied.countDown();
        });
        if (Looper.myLooper() == Looper.getMainLooper()) return;
        try {
            applied.await(1, TimeUnit.SECONDS);
            if (!touchable) Thread.sleep(120);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean gesture(Path path, long ms) {
        catTouchable(false);
        try {
            return send(path, ms);
        } finally {
            catTouchable(true);
        }
    }

    private boolean send(Path path, long ms) {
        CountDownLatch latch = new CountDownLatch(1);
        final boolean[] ok = {false};
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, ms)).build();
        boolean sent = dispatchGesture(g, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription d) {
                ok[0] = true;
                latch.countDown();
            }

            @Override
            public void onCancelled(GestureDescription d) {
                latch.countDown();
            }
        }, main);
        if (!sent) return false;
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ok[0];
    }

    /** Direction the finger moves: -1, 0 or 1 on each axis. */
    boolean swipe(int dx, int dy) {
        DisplayMetrics m = getResources().getDisplayMetrics();
        float cx = m.widthPixels / 2f, cy = m.heightPixels / 2f;
        float ax = m.widthPixels * 0.32f, ay = m.heightPixels * 0.21f;
        Path p = new Path();
        p.moveTo(cx - dx * ax, cy - dy * ay);
        p.lineTo(cx + dx * ax, cy + dy * ay);
        return gesture(p, 350);
    }

    private AccessibilityNodeInfo inputField() {
        AccessibilityNodeInfo root = appRoot();
        if (root == null) return null;
        AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (focused != null && focused.isEditable()) return focused;
        for (Element e : elements()) {
            if (e.node.isEditable()) return e.node;
        }
        return null;
    }

    /** Never types into password fields. */
    boolean type(String text, boolean submit) {
        AccessibilityNodeInfo field = inputField();
        if (field == null || field.isPassword()) return false;
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        boolean ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        if (ok && submit && Build.VERSION.SDK_INT >= 30) {
            field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
        }
        return ok;
    }

    // ---------- yes / no question over any app ----------

    /** Blocks the worker until the user answers. No answer in 60 seconds counts as no. */
    boolean confirm(String question, java.util.concurrent.atomic.AtomicBoolean cancel) {
        CountDownLatch latch = new CountDownLatch(1);
        final boolean[] yes = {false};
        final LinearLayout[] box = {null};
        main.post(() -> {
            LinearLayout l = box();
            TextView q = Ui.text(this, question, 14, Color.WHITE);
            l.addView(q, new LinearLayout.LayoutParams(0, -2, 1));
            TextView ok = Ui.chip(this, "Yes", v -> {
                yes[0] = true;
                latch.countDown();
            });
            TextView no = Ui.chip(this, "No", v -> latch.countDown());
            l.addView(ok);
            l.addView(no);
            if (add(l, Gravity.BOTTOM)) box[0] = l;
            else latch.countDown();
        });
        try {
            for (int i = 0; i < 600 && !cancel.get(); i++) {
                if (latch.await(100, TimeUnit.MILLISECONDS)) break;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        main.post(() -> {
            if (box[0] != null) remove(box[0]);
        });
        return yes[0] && !cancel.get();
    }

    private LinearLayout box() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Ui.dp(this, 10);
        l.setPadding(pad, pad, pad, pad);
        l.setBackground(Ui.round(this, 0xF2161A23, 18, Ui.GOLD));
        return l;
    }

    private boolean add(LinearLayout l, int side) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        p.gravity = side;
        p.y = Ui.dp(this, 36);
        try {
            ((WindowManager) getSystemService(WINDOW_SERVICE)).addView(l, p);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void remove(LinearLayout l) {
        try {
            ((WindowManager) getSystemService(WINDOW_SERVICE)).removeView(l);
        } catch (Exception ignored) {
            // already gone
        }
    }
}
