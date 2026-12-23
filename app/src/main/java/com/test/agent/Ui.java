package com.test.agent;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colours, shapes and small animations. Deep ink with a classic gold accent. */
final class Ui {
    static final int BG = 0xFF0C0F14;
    static final int CARD = 0xFF161B24;
    static final int LINE = 0xFF2A3242;
    static final int TEXT = 0xFFF3EFE6;
    static final int MUTED = 0xFF97A1B3;
    static final int GOLD = 0xFFDDB86F;
    static final int GREEN = 0xFF6FCF97;
    static final int RED = 0xFFEB7A7A;
    static final int BLUE = 0xFF7FB2FF;

    private Ui() {
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable round(Context c, int fill, float radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radius));
        if (stroke != 0) g.setStroke(dp(c, 1), stroke);
        return g;
    }

    static TextView text(Context c, CharSequence s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    static TextView chip(Context c, String s, View.OnClickListener l) {
        TextView t = text(c, s, 13, GOLD);
        t.setBackground(round(c, CARD, 20, LINE));
        t.setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMargins(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        t.setLayoutParams(p);
        t.setOnClickListener(l);
        press(t);
        return t;
    }

    static void selected(TextView t, boolean on) {
        t.setTextColor(on ? BG : GOLD);
        t.setBackground(round(t.getContext(), on ? GOLD : CARD, 20, on ? 0 : LINE));
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(android.view.Gravity.CENTER_VERTICAL);
        return l;
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    static void press(View v) {
        v.setOnTouchListener((view, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.93f).scaleY(0.93f).setDuration(80).start();
            } else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1).scaleY(1).setDuration(140).start();
            }
            return false;
        });
    }

    static void enter(View v) {
        v.setAlpha(0);
        v.setTranslationY(dp(v.getContext(), 16));
        v.animate().alpha(1).translationY(0).setDuration(260).setInterpolator(new DecelerateInterpolator()).start();
    }

    static void pop(View v) {
        v.setScaleX(0.4f);
        v.setScaleY(0.4f);
        v.animate().scaleX(1).scaleY(1).setDuration(320).setInterpolator(new OvershootInterpolator()).start();
    }
}
