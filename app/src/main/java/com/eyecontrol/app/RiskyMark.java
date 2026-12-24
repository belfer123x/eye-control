package com.eyecontrol.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** "Tap again to confirm": a red ring around a held tap. The ring empties as the time runs out. Covers the whole screen. */
class RiskyMark extends View {
    private static final String TEXT = "לחיצה נוספת לאישור";

    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float x, y, d;
    private float left = 1f;

    /** (x, y) = the tap, in screen pixels. */
    RiskyMark(Context c, float x, float y) {
        super(c);
        this.x = x;
        this.y = y;
        d = getResources().getDisplayMetrics().density;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(6 * d);
        box.setColor(0xFFC62828);
        text.setColor(0xFFFFFFFF);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(20 * d);
        text.setFakeBoldText(true);
    }

    void setLeft(float left) {
        this.left = left;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float radius = 38 * d;
        ring.setColor(0x66FFFFFF);
        c.drawCircle(x, y, radius, ring);
        r.set(x - radius, y - radius, x + radius, y + radius);
        ring.setColor(0xFFE53935);
        c.drawArc(r, -90, 360 * left, false, ring);
        // the words: above the ring, or below it near the top; always inside the screen
        float w = text.measureText(TEXT) + 28 * d, h = 38 * d;
        float cx = Math.max(w / 2, Math.min(getWidth() - w / 2, x));
        float top = y - radius - 14 * d - h;
        if (top < 32 * d) top = y + radius + 14 * d;
        r.set(cx - w / 2, top, cx + w / 2, top + h);
        c.drawRoundRect(r, 12 * d, 12 * d, box);
        c.drawText(TEXT, cx, top + h / 2 - (text.ascent() + text.descent()) / 2, text);
    }
}
