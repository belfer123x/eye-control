package com.eyecontrol.app.core;

/** Where the finger goes to scroll what is under the cursor. */
public final class Swipe {
    private Swipe() {}

    /**
     * {x1, y1, x2, y2}: a vertical swipe around the cursor, kept away from the
     * screen edges, where a swipe means back, home or the notification shade.
     */
    public static float[] vertical(float x, float y, int w, int h, boolean scrollDown) {
        float len = 0.35f * h;
        float fx = Math.max(0.12f * w, Math.min(0.88f * w, x));
        float top = Math.max(0.12f * h, Math.min(0.88f * h - len, y - len / 2));
        return scrollDown ? new float[] {fx, top + len, fx, top} : new float[] {fx, top, fx, top + len};
    }
}
