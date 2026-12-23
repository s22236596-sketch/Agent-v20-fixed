package com.test.agent;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** The agent's face: blinks when free, looks around when thinking, smiles when done. */
final class CatView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private int mood = Agent.IDLE;

    CatView(Context c) {
        super(c);
    }

    void mood(int m) {
        mood = m;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float s = Math.min(getWidth(), getHeight()) / 100f;
        long t = System.currentTimeMillis();
        boolean busy = mood == Agent.THINKING || mood == Agent.WORKING;
        int ring = mood == Agent.ERROR ? Ui.RED : mood == Agent.DONE ? Ui.GREEN : mood == Agent.WORKING ? Ui.BLUE : Ui.GOLD;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xF2161B24);
        c.drawCircle(50 * s, 50 * s, 47 * s, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(4 * s);
        paint.setColor(ring);
        if (busy) c.drawArc(3 * s, 3 * s, 97 * s, 97 * s, (t / 3) % 360, 250, false, paint);
        else c.drawCircle(50 * s, 50 * s, 47 * s, paint);

        float breathe = (float) Math.sin(t / 600.0) * 1.2f * s;
        float ear = busy ? (float) Math.sin(t / 130.0) * 3 * s : 0;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.GOLD);
        triangle(c, 23 * s, 46 * s, 26 * s + ear, 17 * s + breathe, 47 * s, 32 * s);
        triangle(c, 77 * s, 46 * s, 74 * s - ear, 17 * s + breathe, 53 * s, 32 * s);
        c.drawOval(22 * s, 28 * s + breathe, 78 * s, 80 * s + breathe, paint);

        paint.setColor(Ui.BG);
        paint.setStrokeWidth(3 * s);
        boolean blink = t % 3600 < 160;
        float look = mood == Agent.THINKING ? (float) Math.sin(t / 300.0) * 4 * s : 0;
        float y = 50 * s + breathe;
        if (mood == Agent.DONE || blink) {
            paint.setStyle(Paint.Style.STROKE);
            c.drawArc(32 * s, y - 4 * s, 43 * s, y + 6 * s, 200, 140, false, paint);
            c.drawArc(57 * s, y - 4 * s, 68 * s, y + 6 * s, 200, 140, false, paint);
        } else {
            paint.setStyle(Paint.Style.FILL);
            c.drawOval(34 * s + look, y - 6 * s, 41 * s + look, y + 5 * s, paint);
            c.drawOval(59 * s + look, y - 6 * s, 66 * s + look, y + 5 * s, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        triangle(c, 46 * s, 61 * s + breathe, 54 * s, 61 * s + breathe, 50 * s, 66 * s + breathe);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.6f * s);
        for (int i = -1; i <= 1; i += 2) {
            c.drawLine((50 + i * 14) * s, 63 * s + breathe, (50 + i * 34) * s, 59 * s, paint);
            c.drawLine((50 + i * 14) * s, 67 * s + breathe, (50 + i * 34) * s, 70 * s, paint);
        }
        if (isShown()) postInvalidateDelayed(busy ? 30 : 110);
    }

    private void triangle(Canvas c, float x1, float y1, float x2, float y2, float x3, float y3) {
        path.reset();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        path.lineTo(x3, y3);
        path.close();
        c.drawPath(path, paint);
    }
}
