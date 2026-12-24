package com.eyecontrol.app;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.RectF;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;

import com.eyecontrol.app.core.KeyboardLayout;
import com.eyecontrol.app.core.KeyboardLayout.Key;
import com.eyecontrol.app.core.KeyboardLayout.Mode;
import com.eyecontrol.app.core.KeyboardLayout.Type;
import com.eyecontrol.app.core.TextEdit;

import java.util.ArrayList;
import java.util.List;

/**
 * Hands-free typing: a keyboard with big keys drawn over the other apps. The
 * window doesn't get touches; the service passes its own taps to handleTap().
 *
 * Every key reads the text of the field that has the focus, changes it and
 * writes it back. The text is never logged or saved: only the short line above
 * the keys is kept while the keyboard is open, to draw it.
 *
 * Call everything from the main thread.
 */
public class KeyboardOverlay {
    private static final int MAX_TEXT = 90_000; // longer text may reach us cut, and writing it back would lose the end

    private final AccessibilityService service;
    private final WindowManager wm;
    private KeyboardView view;
    private WindowManager.LayoutParams params;
    private KeyboardLayout layout;
    private Mode mode = Mode.HEBREW, letters = Mode.HEBREW;
    private boolean shift;

    public KeyboardOverlay(AccessibilityService service) {
        this.service = service;
        wm = (WindowManager) service.getSystemService(Context.WINDOW_SERVICE);
    }

    public boolean isShown() {
        return view != null;
    }

    /** The y where the open keyboard starts, in screen pixels. */
    public int top() {
        fitScreen();
        return (int) Math.floor(layout.top);
    }

    /** The new window is above the older ones: the cursor has to be added again after this. */
    public void show() {
        if (view != null) return;
        mode = letters;
        shift = false;
        layout = newLayout();
        params = overlayParams();
        view = new KeyboardView(service);
        try {
            wm.addView(view, params);
        } catch (Exception e) { // the service was just turned off
            view = null;
            return;
        }
        refresh();
    }

    public void hide() {
        if (view == null) return;
        view.clear();
        try {
            wm.removeView(view);
        } catch (Exception ignored) {
        }
        view = null;
    }

    /** True if the point is on the keyboard: then the tap was handled here and must not reach the app below. */
    public boolean handleTap(float x, float y) {
        if (view == null) return false;
        fitScreen();
        if (!layout.contains(x, y)) return false;
        Key k = layout.hit(x, y);
        if (k != null) {
            view.flash(k);
            press(k);
        }
        return true;
    }

    /** The keys as {left, top, right, bottom} in screen pixels, for the magnet. Empty when closed. */
    public List<float[]> targets() {
        if (view == null) return new ArrayList<>();
        fitScreen();
        return layout.targets();
    }

    /** What the magnet should use while the keyboard is open: the keys, and the buttons it doesn't cover. */
    public List<float[]> targetsWith(List<float[]> buttons) {
        if (view == null) return buttons;
        fitScreen();
        return layout.targetsWith(buttons);
    }

    /** Shows the text of the field that has the focus now. Call when the screen changes. */
    public void refresh() {
        if (view == null) return;
        AccessibilityNodeInfo field = findField();
        String problem = problemWith(field);
        if (problem != null) view.showMessage(problem);
        else view.showText(read(field));
    }

    // ------------------------------------------------------------ keys

    private void press(Key k) {
        switch (k.type) {
            case CLOSE:
                hide();
                return;
            case LANGUAGE:
                letters = letters == Mode.HEBREW ? Mode.ENGLISH : Mode.HEBREW;
                setMode(letters, false);
                return;
            case SYMBOLS:
                setMode(mode == Mode.SYMBOLS ? letters : Mode.SYMBOLS, false);
                return;
            case SHIFT:
                setMode(mode, !shift);
                return;
            default:
                type(k);
        }
    }

    private void setMode(Mode m, boolean capitals) {
        mode = m;
        shift = capitals;
        layout = newLayout();
        view.invalidate();
    }

    private void type(Key k) {
        AccessibilityNodeInfo field = findField();
        String problem = problemWith(field);
        if (problem != null) {
            view.showMessage(problem);
            return;
        }
        if (k.type == Type.ENTER && !field.isMultiLine()) { // one line only: enter means search / send / next
            boolean ok = Build.VERSION.SDK_INT >= 30 && field.performAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
            if (!ok) view.showMessage("אין ירידת שורה בשדה הזה");
            return;
        }
        TextEdit.State before = read(field);
        TextEdit.State after = TextEdit.apply(k, before.text, before.start, before.end);
        boolean changed = !after.text.equals(before.text);
        if (changed) {
            Bundle b = new Bundle();
            b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, after.text);
            if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) {
                view.showMessage("אי אפשר לכתוב בשדה הזה");
                return;
            }
        }
        if (changed || after.start != before.start || after.end != before.end) {
            Bundle b = new Bundle();
            b.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, after.start);
            b.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, after.end);
            field.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, b); // false = it is already there
        }
        if (shift && k.type == Type.TEXT) setMode(mode, false); // one capital letter at a time
        view.showText(after);
    }

    // ------------------------------------------------------------ the text field

    private AccessibilityNodeInfo findField() {
        try {
            AccessibilityNodeInfo n = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            // refresh: the copy we get can be older than our last key
            return n != null && n.refresh() && n.isEditable() ? n : null;
        } catch (Exception e) { // the window closed while we looked
            return null;
        }
    }

    /** Why typing here is impossible, or null if it is fine. */
    private static String problemWith(AccessibilityNodeInfo field) {
        if (field == null) return "קודם לוחצים על המקום שבו רוצים לכתוב";
        // Only dots can be read here. Writing them back would erase the real password.
        if (field.isPassword() || (!field.isShowingHintText() && TextEdit.isMasked(field.getText()))) return "סיסמה: קודם לוחצים על \"הצגת סיסמה\" בשדה";
        CharSequence t = field.getText();
        if (t != null && t.length() > MAX_TEXT) return "הטקסט ארוך מדי להקלדה כאן";
        return null;
    }

    private static TextEdit.State read(AccessibilityNodeInfo field) {
        if (field.isShowingHintText()) return new TextEdit.State("", 0, 0); // the hint is not real text
        return new TextEdit.State(field.getText(), field.getTextSelectionStart(), field.getTextSelectionEnd());
    }

    // ------------------------------------------------------------ window

    private KeyboardLayout newLayout() {
        int[] s = screenSize();
        return new KeyboardLayout(s[0], s[1], mode, letters, shift);
    }

    /** After the phone was turned: new key places and window size. */
    private void fitScreen() {
        int[] s = screenSize();
        if (view == null || (s[0] == layout.screenW && s[1] == layout.screenH)) return;
        layout = newLayout();
        params = overlayParams();
        if (view.isAttachedToWindow()) wm.updateViewLayout(view, params);
        refresh(); // the strip is wider or narrower now
    }

    private WindowManager.LayoutParams overlayParams() {
        int top = (int) Math.floor(layout.top);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(layout.screenW, layout.screenH - top,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT; // the keys are in screen pixels, also in a Hebrew phone
        p.x = 0;
        p.y = top;
        if (Build.VERSION.SDK_INT >= 28) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        if (Build.VERSION.SDK_INT >= 30) p.setFitInsetsTypes(0);
        return p;
    }

    /** Full screen size in pixels for the current rotation (same coordinates as gestures). */
    @SuppressWarnings("deprecation")
    private int[] screenSize() {
        Display d = service.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Point p = new Point();
        d.getRealSize(p);
        return new int[] {p.x, p.y};
    }

    // ------------------------------------------------------------ drawing

    private class KeyboardView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path arrow = new Path();
        private String strip = ""; // the line above the keys: the text near the cursor, or a message
        private boolean warning;
        private float flashX, flashY; // middle of the key that was just pressed
        private boolean flashing;
        private final Runnable endFlash = () -> {
            flashing = false;
            invalidate();
        };

        KeyboardView(Context c) {
            super(c);
            text.setTextAlign(Paint.Align.CENTER);
        }

        void showText(TextEdit.State s) {
            text.setTextSize((layout.previewBottom - layout.top) * 0.55f);
            for (int n = 60; n >= 4; n -= 4) { // as much as fits; the rest of the text is not kept
                strip = TextEdit.preview(s, n);
                if (text.measureText(strip) <= layout.screenW * 0.9f) break;
            }
            warning = false;
            invalidate();
        }

        void showMessage(String m) {
            strip = m;
            warning = true;
            invalidate();
        }

        void clear() {
            removeCallbacks(endFlash);
            strip = "";
        }

        void flash(Key k) {
            flashX = (k.left + k.right) / 2;
            flashY = (k.top + k.bottom) / 2;
            flashing = true;
            removeCallbacks(endFlash);
            postDelayed(endFlash, 180);
            invalidate();
        }

        @Override
        protected void onConfigurationChanged(Configuration c) {
            super.onConfigurationChanged(c);
            post(KeyboardOverlay.this::fitScreen);
        }

        @Override
        protected void onDraw(Canvas c) {
            KeyboardLayout l = layout;
            c.drawColor(0xF0202124);
            c.save();
            c.translate(0, -(float) Math.floor(l.top)); // from here on in screen pixels
            r.set(0, l.top, l.screenW, l.previewBottom);
            text.setColor(warning ? 0xFFFFCA28 : 0xFFFFFFFF);
            drawFitting(c, strip, 0.55f);
            float round = Math.min(l.screenW, l.screenH) * 0.012f;
            for (Key k : l.keys) {
                r.set(k.left, k.top, k.right, k.bottom);
                boolean pressed = flashing && r.contains(flashX, flashY);
                fill.setColor(pressed ? 0xFF43A047 : k.type == Type.CLOSE ? 0xFF8E3B38
                        : k.type == Type.TEXT || k.type == Type.SPACE ? 0xFF5F6368 : 0xFF3C4043);
                c.drawRoundRect(r, round, round, fill);
                text.setColor(0xFFFFFFFF);
                if (k.type == Type.LEFT || k.type == Type.RIGHT) drawArrow(c, k.type == Type.LEFT);
                else drawFitting(c, k.label, k.type == Type.TEXT ? 0.62f : 0.36f);
            }
            c.restore();
        }

        /** Text in the middle of r, smaller if it is too wide. */
        private void drawFitting(Canvas c, String s, float heightShare) {
            text.setTextSize(r.height() * heightShare);
            float w = text.measureText(s), max = r.width() * 0.9f;
            if (w > max) text.setTextSize(text.getTextSize() * max / w);
            c.drawText(s, r.centerX(), r.centerY() - (text.ascent() + text.descent()) / 2, text);
        }

        private void drawArrow(Canvas c, boolean left) {
            float h = Math.min(r.width(), r.height()) * 0.22f, dir = left ? -1 : 1;
            arrow.rewind();
            arrow.moveTo(r.centerX() + dir * h, r.centerY());
            arrow.lineTo(r.centerX() - dir * h, r.centerY() - h);
            arrow.lineTo(r.centerX() - dir * h, r.centerY() + h);
            arrow.close();
            c.drawPath(arrow, text);
        }
    }
}
