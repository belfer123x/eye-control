package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.List;

/**
 * A group of big buttons drawn over other apps and pressed with the cursor: the
 * action menu, the keyboard. Only geometry and labels; PanelView draws it.
 *
 * Everything is in screen pixels, like the cursor, the magnet and the gestures.
 */
public class Panel {

    public static class Key {
        public final String id;
        public final String label;
        /** {left, top, right, bottom}: also what the magnet pulls to. */
        public final float[] rect;
        /** Drawn as switched on (for example Shift on a keyboard). */
        public boolean on;

        public Key(String id, String label, float left, float top, float right, float bottom) {
            this.id = id;
            this.label = label;
            this.rect = new float[] {left, top, right, bottom};
        }
    }

    /** The whole panel {left, top, right, bottom}. A click between keys is swallowed. */
    public final float[] bounds;
    /** true = a click outside only closes the panel (menu). false = it goes on to the app (keyboard). */
    public final boolean modal;
    public final List<Key> keys = new ArrayList<>();

    public Panel(float left, float top, float right, float bottom, boolean modal) {
        this.bounds = new float[] {left, top, right, bottom};
        this.modal = modal;
    }

    public boolean contains(float x, float y) {
        return inside(bounds, x, y);
    }

    /** The key at this point, or null (between keys or outside the panel). */
    public Key hit(float x, float y) {
        for (Key k : keys) if (inside(k.rect, x, y)) return k;
        return null;
    }

    /** Adds equal keys in rows of `cols` that fill the panel, first key at the right when rtl. */
    public Panel grid(int cols, float gap, boolean rtl, String[][] idsAndLabels) {
        int rows = (idsAndLabels.length + cols - 1) / cols;
        float w = (bounds[2] - bounds[0] - gap * (cols + 1)) / cols;
        float h = (bounds[3] - bounds[1] - gap * (rows + 1)) / rows;
        for (int i = 0; i < idsAndLabels.length; i++) {
            int col = rtl ? cols - 1 - i % cols : i % cols;
            float l = bounds[0] + gap + col * (w + gap), t = bounds[1] + gap + (i / cols) * (h + gap);
            keys.add(new Key(idsAndLabels[i][0], idsAndLabels[i][1], l, t, l + w, t + h));
        }
        return this;
    }

    /**
     * What the magnet may pull to while `open` is on screen (null = no panel): its keys, plus
     * the app's buttons that it doesn't cover. Under a modal panel no app button can be pressed.
     */
    public static List<float[]> targets(Panel open, List<float[]> app) {
        if (open == null) return app;
        List<float[]> out = new ArrayList<>();
        for (Key k : open.keys) out.add(k.rect);
        if (!open.modal) for (float[] r : app) if (!overlap(r, open.bounds)) out.add(r);
        return out;
    }

    private static boolean overlap(float[] a, float[] b) {
        return a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3];
    }

    private static boolean inside(float[] r, float x, float y) {
        return x >= r[0] && x < r[2] && y >= r[1] && y < r[3];
    }
}
