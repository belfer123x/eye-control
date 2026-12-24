package com.eyecontrol.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import com.eyecontrol.app.core.ActionMenu;

/**
 * Draws the action menu: the handle on the right edge, the text of an armed
 * mode next to it, and the buttons while the menu is open. It only draws; taps
 * are checked in ActionMenu.
 */
public class MenuOverlay extends View {
    private static final float HINT_DP = 190; // room for the text left of the handle

    private final ActionMenu menu;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float d, textSize;

    public MenuOverlay(Context c, ActionMenu menu) {
        super(c);
        this.menu = menu;
        d = getResources().getDisplayMetrics().density;
        textSize = 17 * d * Math.min(1.3f, getResources().getConfiguration().fontScale);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
    }

    /** The part of the screen this view needs now: {left, top, right, bottom}. Small unless the menu is open. */
    public int[] window(int screenW, int screenH) {
        if (menu.isOpen()) return new int[] {0, 0, screenW, screenH};
        float[] h = menu.handle();
        float left = menu.isArmed() ? Math.max(0, h[0] - HINT_DP * d) : h[0];
        return new int[] {(int) left, (int) h[1], screenW, (int) Math.ceil(h[3])};
    }

    @Override
    protected void onDraw(Canvas c) {
        float[] h = menu.handle();
        // Everything is in screen pixels, but the window may be only the strip around the handle.
        // It can be a frame late after opening or closing, so go by its real size.
        boolean strip = getHeight() <= (int) Math.ceil(h[3]) - (int) h[1];
        if (strip) {
            c.translate(getWidth() - h[2], -(int) h[1]);
        } else if (menu.isOpen()) {
            c.drawColor(0x99000000);
            for (int i = 0; i < menu.count(); i++) drawButton(c, i);
        }
        boolean busy = menu.isOpen() || menu.isArmed();
        box.set(h[2] - 14 * d, h[1] + 8 * d, h[2] + 8 * d, h[3] - 8 * d);
        fill.setColor(0xFFFFFFFF);
        c.drawRoundRect(box, 8 * d, 8 * d, fill);
        box.inset(2 * d, 2 * d);
        fill.setColor(menu.isArmed() ? 0xFFFFB300 : busy ? 0xFFE53935 : 0xFF1E88E5); // amber, red, blue
        c.drawRoundRect(box, 6 * d, 6 * d, fill);
        String hint = menu.hint();
        if (hint != null) {
            float cy = (h[1] + h[3]) / 2;
            box.set(h[0] - (HINT_DP - 6) * d, cy - 24 * d, h[0] + 6 * d, cy + 24 * d);
            fill.setColor(0xEE202020);
            c.drawRoundRect(box, 12 * d, 12 * d, fill);
            drawText(c, hint, box, 0xFFFFFFFF);
        }
    }

    private void drawButton(Canvas c, int i) {
        float[] b = menu.button(i);
        box.set(b[0], b[1], b[2], b[3]);
        ActionMenu.Item item = menu.item(i);
        fill.setColor(item == ActionMenu.Item.CLOSE ? 0xFFE53935 : 0xFFFFFFFF);
        c.drawRoundRect(box, 14 * d, 14 * d, fill);
        drawText(c, item.label, box, item == ActionMenu.Item.CLOSE ? 0xFFFFFFFF : 0xFF202020);
    }

    /** Centered text; two words go on two lines when one line is too narrow. */
    private void drawText(Canvas c, String s, RectF r, int color) {
        text.setColor(color);
        text.setTextSize(textSize);
        float room = r.width() - 12 * d;
        int space = s.indexOf(' ');
        String[] lines = text.measureText(s) > room && space > 0
                ? new String[] {s.substring(0, space), s.substring(space + 1)} : new String[] {s};
        float widest = 1;
        for (String l : lines) widest = Math.max(widest, text.measureText(l));
        if (widest > room) text.setTextSize(textSize * room / widest);
        float line = text.getTextSize() * 1.2f;
        float y = r.centerY() - line * (lines.length - 1) / 2 - (text.ascent() + text.descent()) / 2;
        for (String l : lines) {
            c.drawText(l, r.centerX(), y, text);
            y += line;
        }
    }
}
