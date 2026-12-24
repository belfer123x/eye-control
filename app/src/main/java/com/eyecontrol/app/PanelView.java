package com.eyecontrol.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;

import com.eyecontrol.app.core.Panel;

/** Draws a Panel in its overlay window. A helper's finger works on it too. */
@SuppressLint("ViewConstructor")
public class PanelView extends View {
    public interface OnPress {
        void press(float screenX, float screenY);
    }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float d = getResources().getDisplayMetrics().density;
    private final OnPress onPress;
    private Panel panel;
    private Panel.Key hover;

    public PanelView(Context c, OnPress onPress) {
        super(c);
        this.onPress = onPress;
        text.setTextAlign(Paint.Align.CENTER);
    }

    public void setPanel(Panel p) {
        panel = p;
        hover = null;
        invalidate();
    }

    /** Lights up the key under the cursor, so it's clear what a blink will press. */
    public boolean hover(float x, float y) {
        Panel.Key k = panel == null ? null : panel.hit(x, y);
        if (k == hover) return false;
        hover = k;
        invalidate();
        return true;
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP && panel != null) {
            onPress.press(e.getX() + panel.bounds[0], e.getY() + panel.bounds[1]);
        }
        return true;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (panel == null) return;
        c.translate(-panel.bounds[0], -panel.bounds[1]);
        fill.setColor(0xF0202124);
        c.drawRoundRect(panel.bounds[0], panel.bounds[1], panel.bounds[2], panel.bounds[3], 16 * d, 16 * d, fill);
        for (Panel.Key k : panel.keys) {
            float[] r = k.rect;
            fill.setColor(k == hover ? 0xFF1E88E5 : k.on ? 0xFF43A047 : 0xFF3C4043);
            c.drawRoundRect(r[0], r[1], r[2], r[3], 12 * d, 12 * d, fill);
            text.setColor(0xFFFFFFFF);
            text.setTextSize(Math.min(20 * d, (r[3] - r[1]) * 0.5f));
            float w = text.measureText(k.label), max = (r[2] - r[0]) * 0.9f;
            if (w > max) text.setTextSize(text.getTextSize() * max / w);
            c.drawText(k.label, (r[0] + r[2]) / 2, (r[1] + r[3]) / 2 - (text.ascent() + text.descent()) / 2, text);
        }
    }
}
