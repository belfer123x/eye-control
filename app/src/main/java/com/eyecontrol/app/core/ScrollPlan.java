package com.eyecontrol.app.core;

/**
 * Where the finger goes for a scroll or a sideways swipe: {x1, y1, x2, y2, durationMs}.
 *
 * Android scrolls the list where the finger goes down, so the stroke starts on
 * the cursor, or as near to it as there is room. It stays away from the screen
 * edges (a swipe from there means "back", "home" or "open the notifications")
 * and above the on-screen keyboard (a swipe there types).
 */
public final class ScrollPlan {

    /** Pass as keyboardTop when no keyboard is open. */
    public static final int NO_KEYBOARD = Integer.MAX_VALUE;

    /** Strip along each edge that belongs to the system, as a part of the shorter screen side (about 48dp on a phone). */
    static final float EDGE = 0.12f;
    /** Space kept between the stroke and the keyboard, same unit. */
    static final float KEYBOARD_GAP = 0.02f;
    /** Length of a scroll, as a part of the height that is left to use. */
    static final float SCROLL = 0.38f;
    /** A shorter scroll than this is not worth sending, and can look like a tap. Part of the shorter side. */
    static final float MIN_SCROLL = 0.05f;
    /** A sideways swipe goes between these parts of the width. */
    static final float SWIPE_FROM = 0.20f, SWIPE_TO = 0.80f;
    static final long SCROLL_MS = 350, SWIPE_MS = 250;

    private ScrollPlan() {
    }

    /**
     * down = show what is further down, so the finger moves up.
     * Returns null when the keyboard leaves no room above it.
     */
    public static float[] scroll(boolean down, int w, int h, float cursorX, float cursorY, int keyboardTop) {
        float[] r = rows(w, h, keyboardTop);
        if (r == null) return null;
        float edge = EDGE * Math.min(w, h);
        float x = clamp(cursorX, edge, w - edge);
        float len = (r[1] - r[0]) * SCROLL;
        float y = down ? clamp(cursorY, r[0] + len, r[1]) : clamp(cursorY, r[0], r[1] - len);
        return new float[] {x, y, x, down ? y - len : y + len, SCROLL_MS};
    }

    /** right = the finger moves right. On the row of the cursor. Returns null like scroll(). */
    public static float[] swipe(boolean right, int w, int h, float cursorY, int keyboardTop) {
        float[] r = rows(w, h, keyboardTop);
        if (r == null) return null;
        float y = clamp(cursorY, r[0], r[1]);
        float from = w * SWIPE_FROM, to = w * SWIPE_TO;
        return new float[] {right ? from : to, y, right ? to : from, y, SWIPE_MS};
    }

    /** The {top, bottom} that a stroke may use, or null when that is too little. */
    private static float[] rows(int w, int h, int keyboardTop) {
        if (w <= 0 || h <= 0) return null;
        float side = Math.min(w, h);
        float top = EDGE * side;
        float bottom = Math.min(h - EDGE * side, keyboardTop - KEYBOARD_GAP * side);
        if ((bottom - top) * SCROLL < MIN_SCROLL * side) return null;
        return new float[] {top, bottom};
    }

    /** No number (NaN) = the middle. */
    private static float clamp(float v, float lo, float hi) {
        if (Float.isNaN(v)) return (lo + hi) / 2;
        return Math.max(lo, Math.min(hi, v));
    }
}
