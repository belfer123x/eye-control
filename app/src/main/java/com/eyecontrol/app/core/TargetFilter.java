package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Decides which of the clickable things on screen the magnet may pull toward.
 * The accessibility service walks the windows and their nodes and feeds them in
 * here; this class has no Android code so its rules can be tested.
 *
 * Usage: for each window, top-most first, call beginWindow, then addNode for
 * each of its nodes; finally call finish.
 *
 * Rules:
 * - Accessibility overlays (our own cursor, other services' overlays) give no
 *   targets and hide nothing.
 * - Only visible nodes that can be clicked, long-pressed, checked or typed into.
 * - Each rect is clipped to its window and to the screen; tiny, empty and huge
 *   ones (more than maxAreaFraction of the screen) are dropped.
 * - A target whose center is covered by a higher window (a dialog, the
 *   notification shade, the keyboard, the status bar) is dropped, since a tap
 *   there would land on that window.
 * - Identical rects in a window count once. (Cards that hold buttons are kept;
 *   Snapper makes them not pull.)
 */
public final class TargetFilter {
    public float maxAreaFraction = 0.35f;
    /** A side must be longer than this to be a target. */
    public float minSidePx = 4f;

    private final float screenW, screenH;
    private final List<float[]> higherWindows = new ArrayList<>();
    private final List<float[]> out = new ArrayList<>();
    private List<float[]> current; // targets of the window being read
    private float[] window;        // its bounds, clipped to the screen
    private boolean skipping;

    public TargetFilter(int screenW, int screenH) {
        this.screenW = screenW;
        this.screenH = screenH;
    }

    /** Next window, top-most first. overlay = an accessibility overlay window. */
    public void beginWindow(float l, float t, float r, float b, boolean overlay) {
        endWindow();
        skipping = overlay;
        if (overlay) return;
        window = clip(new float[] {l, t, r, b}, new float[] {0, 0, screenW, screenH});
        current = new ArrayList<>();
    }

    /** A node of the current window, bounds in screen pixels. */
    public void addNode(float l, float t, float r, float b, boolean visible, boolean actionable) {
        if (skipping || !visible || !actionable) return;
        if (current == null) { // no beginWindow: treat as one full-screen window
            window = new float[] {0, 0, screenW, screenH};
            current = new ArrayList<>();
        }
        if (window == null) return; // window is off screen
        float[] rect = clip(new float[] {l, t, r, b}, window);
        if (rect == null) return;
        float w = rect[2] - rect[0], h = rect[3] - rect[1];
        if (!(w > minSidePx) || !(h > minSidePx)) return;
        if (w * h >= maxAreaFraction * screenW * screenH) return;
        float cx = (rect[0] + rect[2]) / 2f, cy = (rect[1] + rect[3]) / 2f;
        for (float[] hw : higherWindows) {
            if (cx >= hw[0] && cx < hw[2] && cy >= hw[1] && cy < hw[3]) return;
        }
        for (float[] o : current) if (same(o, rect)) return;
        current.add(rect);
    }

    /** The targets, as {left, top, right, bottom}. */
    public List<float[]> finish() {
        endWindow();
        return out;
    }

    private void endWindow() {
        if (current != null) out.addAll(current);
        if (!skipping && window != null) higherWindows.add(window);
        current = null;
        window = null;
        skipping = false;
    }

    /** a cut to the bounds of c, or null if nothing is left. */
    private static float[] clip(float[] a, float[] c) {
        if (c == null) return null;
        for (float v : a) if (Float.isNaN(v)) return null;
        float l = Math.max(a[0], c[0]), t = Math.max(a[1], c[1]);
        float r = Math.min(a[2], c[2]), b = Math.min(a[3], c[3]);
        if (!(r > l) || !(b > t)) return null;
        return new float[] {l, t, r, b};
    }

    private static boolean same(float[] a, float[] b) {
        return a[0] == b[0] && a[1] == b[1] && a[2] == b[2] && a[3] == b[3];
    }
}
