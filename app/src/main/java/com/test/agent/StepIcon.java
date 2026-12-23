package com.test.agent;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Spinning ring while working, then a tick or cross that draws itself. */
final class StepIcon extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int state = -1;
    private long since;

    StepIcon(Context c) {
        super(c);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(Ui.dp(c, 2.2f));
    }

    void set(int newState, boolean animate) {
        if (newState == state) return;
        state = newState;
        since = animate ? System.currentTimeMillis() : 0;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight(), pad = w * 0.2f;
        long now = System.currentTimeMillis();
        if (state == Model.RUN) {
            paint.setColor(Ui.GOLD);
            canvas.drawArc(pad, pad, w - pad, h - pad, (now / 3) % 360, 260, false, paint);
            postInvalidateOnAnimation();
            return;
        }
        float t = Math.min(1f, (now - since) / 380f);
        paint.setColor(state == Model.OK ? Ui.GREEN : state == Model.FAIL ? Ui.RED : Ui.MUTED);
        canvas.drawArc(pad, pad, w - pad, h - pad, -90, 360 * t, false, paint);
        float a = Math.min(1f, t * 2), b = Math.max(0f, t * 2 - 1);
        if (state == Model.OK) {
            line(canvas, w * .34f, h * .52f, w * .45f, h * .63f, a);
            line(canvas, w * .45f, h * .63f, w * .67f, h * .40f, b);
        } else if (state == Model.FAIL) {
            line(canvas, w * .39f, h * .39f, w * .61f, h * .61f, a);
            line(canvas, w * .61f, h * .39f, w * .39f, h * .61f, b);
        } else {
            line(canvas, w * .38f, h * .5f, w * .62f, h * .5f, a);
        }
        if (t < 1) postInvalidateOnAnimation();
    }

    private void line(Canvas c, float x1, float y1, float x2, float y2, float part) {
        if (part > 0) c.drawLine(x1, y1, x1 + (x2 - x1) * part, y1 + (y2 - y1) * part, paint);
    }
}
