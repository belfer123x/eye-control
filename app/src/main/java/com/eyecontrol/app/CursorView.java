package com.eyecontrol.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** The round cursor drawn over every app. A ring fills while a blink or dwell click is coming. */
public class CursorView extends View {
    public enum State { ACTIVE, PAUSED, NO_FACE, CENTERING, TARGET }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();
    private State state = State.CENTERING;
    private float progress;

    public CursorView(Context c) {
        super(c);
        float d = getResources().getDisplayMetrics().density;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(4 * d);
        ring.setStrokeCap(Paint.Cap.ROUND);
        dot.setColor(0xFFFFFFFF);
    }

    public void set(State s, float progress) {
        // Both ends always count: the calibration dot turns green only at exactly 1, the ring ends at 0.
        boolean end = progress != this.progress && (progress <= 0f || progress >= 1f);
        if (s != state || end || Math.abs(progress - this.progress) > 0.02f) {
            state = s;
            this.progress = progress;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f;
        if (state == State.TARGET) { // calibration dot: shrinks while you aim, green while recording
            boolean recording = progress >= 1f;
            fill.setColor(recording ? 0xFF43A047 : 0xFFE53935);
            c.drawCircle(w / 2, h / 2, r * (recording ? 0.45f : 1f - 0.55f * progress), fill);
            dot.setColor(0xFFFFFFFF);
            c.drawCircle(w / 2, h / 2, r * 0.12f, dot);
            return;
        }
        int color;
        switch (state) {
            case ACTIVE: color = 0xFF1E88E5; break;     // blue
            case PAUSED: color = 0xFF9E9E9E; break;     // grey
            case NO_FACE: color = 0xFFE53935; break;    // red
            default: color = 0xFFFFB300; break;         // amber while centering
        }
        fill.setColor((color & 0x00FFFFFF) | 0x66000000);
        c.drawCircle(w / 2, h / 2, r * 0.55f, fill);
        dot.setColor(0xFFFFFFFF);
        c.drawCircle(w / 2, h / 2, r * 0.12f, dot);
        float inset = ring.getStrokeWidth();
        arc.set(inset, inset, w - inset, h - inset);
        ring.setColor(color);
        ring.setAlpha(255);
        c.drawArc(arc, 0, 360, false, ring);
        if (progress > 0) {
            ring.setColor(0xFF43A047); // green, fills clockwise
            c.drawArc(arc, -90, 360 * progress, false, ring);
        }
    }
}
