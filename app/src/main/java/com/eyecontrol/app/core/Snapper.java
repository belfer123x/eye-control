package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.List;

/**
 * "Magnet": pulls the cursor toward a nearby button so small targets are easy to hit.
 *
 * Targets are rectangles {left, top, right, bottom} in screen pixels (the
 * clickable things on screen). The cursor is pulled toward the center of one
 * target; the closer the cursor, the stronger the pull. On an axis where the
 * target is big (like a full-width list row) there is no pull on that axis, so
 * the cursor can still move freely along it.
 *
 * Which target pulls:
 * - The cursor is on one or more targets: the smallest of them (a button inside
 *   a card, a floating button over a list row).
 * - The cursor is between targets: the nearest one within radiusPx.
 * A target that holds other targets (a clickable card or list row with buttons
 * in it) never pulls: inside it the cursor moves freely, so it isn't dragged
 * away from the buttons in it nor onto them; outside it, its buttons pull.
 * Hysteresis: the target that pulled last frame keeps pulling a little longer,
 * so the cursor doesn't flicker between neighbors. Between targets it gets a
 * head start of stickiness * radiusPx; on another target it keeps pulling only
 * until the cursor is a quarter of that target's size inside it (so even a tiny
 * button next to a big one can be reached).
 *
 * Call setTargets/setPrepared and apply on the same thread (the service uses the
 * main thread); prepare may run on any thread.
 */
public class Snapper {
    public float strength = 0.6f;     // 0 = off .. 1 = jumps right onto the center (more is treated as 1)
    public float radiusPx = 120f;
    public float bigFraction = 0.30f; // a side longer than this fraction of the screen gets no pull
    /** Head start of the locked target between targets, as a share of radiusPx. */
    public float stickiness = 0.35f;
    private List<float[]> targets = new ArrayList<>();
    private boolean[] holder = new boolean[0]; // holder[i]: targets[i] contains another target
    private float[] locked;

    /** A target list ready for setPrepared: checked, de-duplicated, cards marked. Immutable. */
    public static final class Targets {
        final List<float[]> rects;
        final boolean[] holder; // holder[i]: rects[i] contains another target

        private Targets(List<float[]> rects, boolean[] holder) {
            this.rects = rects;
            this.holder = holder;
        }

        public int size() {
            return rects.size();
        }
    }

    /**
     * Prepares rectangles for setPrepared. Copies them; empty, upside-down or broken
     * ones are dropped. Takes O(n^2) for n targets, so the service calls it on its
     * scan thread, not on the main thread.
     */
    public static Targets prepare(List<float[]> rects) {
        List<float[]> copy = new ArrayList<>();
        if (rects != null) {
            outer:
            for (float[] r : rects) {
                if (!valid(r)) continue;
                for (float[] o : copy) if (same(o, r)) continue outer; // a frame and the button filling it
                copy.add(new float[] {r[0], r[1], r[2], r[3]});
            }
        }
        boolean[] h = new boolean[copy.size()];
        for (int i = 0; i < h.length; i++) {
            float[] a = copy.get(i);
            for (float[] b : copy) {
                if (b != a && b[0] >= a[0] && b[1] >= a[1] && b[2] <= a[2] && b[3] <= a[3]) {
                    h[i] = true;
                    break;
                }
            }
        }
        return new Targets(copy, h);
    }

    /** Same as setPrepared(prepare(rects)). */
    public void setTargets(List<float[]> rects) {
        setPrepared(prepare(rects));
    }

    /** Replace the targets. Call on the thread that calls apply. */
    public void setPrepared(Targets t) {
        if (t == null) t = prepare(null);
        targets = t.rects;
        holder = t.holder;
        if (locked != null && find(locked) == null) locked = null;
    }

    public int targetCount() {
        return targets.size();
    }

    /** The target pulling the cursor now (a copy), or null. */
    public float[] lockedTarget() {
        return locked == null ? null : locked.clone();
    }

    /** Returns the pulled position {x, y}. Feed it the cursor before the pull, never its own output. */
    public float[] apply(float x, float y, int screenW, int screenH) {
        float s = Math.min(strength, 1f);
        if (!(s > 0) || !(radiusPx > 0) || targets.isEmpty()) {
            locked = null;
            return new float[] {x, y};
        }
        float[] best = pick(x, y);
        locked = best;
        if (best == null || isHolder(best)) return new float[] {x, y};
        float d = distance(best, x, y);
        float w = s * (1f - d / radiusPx);
        float cx = (best[0] + best[2]) / 2f, cy = (best[1] + best[3]) / 2f;
        boolean pullX = best[2] - best[0] < bigFraction * screenW;
        boolean pullY = best[3] - best[1] < bigFraction * screenH;
        return new float[] {pullX ? x + w * (cx - x) : x, pullY ? y + w * (cy - y) : y};
    }

    private float[] pick(float x, float y) {
        // The target that pulled last frame, if it is still on screen and within reach.
        float[] held = locked == null ? null : find(locked);
        if (held != null && distance(held, x, y) > radiusPx) held = null;

        // 1. On a target: the smallest one under the cursor.
        float[] under = null;
        float underArea = Float.MAX_VALUE;
        for (float[] r : targets) {
            if (distance(r, x, y) == 0) {
                float a = area(r);
                if (a < underArea) {
                    underArea = a;
                    under = r;
                }
            }
        }
        if (under != null) {
            if (held != null && held != under && depth(under, x, y) < handover(under)) return held;
            return under;
        }

        // 2. Between targets: the nearest within reach, with a head start for the held one.
        float[] best = null;
        float bestD = Float.MAX_VALUE;
        for (int i = 0; i < targets.size(); i++) {
            if (holder[i]) continue;
            float[] r = targets.get(i);
            float d = distance(r, x, y);
            if (r == held) d -= stickiness * radiusPx;
            if (d < bestD || (d == bestD && best != null && area(r) < area(best))) {
                bestD = d;
                best = r;
            }
        }
        if (best == null || distance(best, x, y) > radiusPx) return null;
        return best;
    }

    private boolean isHolder(float[] r) {
        for (int i = 0; i < targets.size(); i++) if (targets.get(i) == r) return holder[i];
        return false;
    }

    /** How far into another target the cursor must be before it takes over from the held one. */
    private float handover(float[] r) {
        return Math.min(stickiness * radiusPx, 0.25f * Math.min(r[2] - r[0], r[3] - r[1]));
    }

    /** Distance from a point to a rectangle (0 inside). */
    static float distance(float[] r, float x, float y) {
        float dx = Math.max(Math.max(r[0] - x, 0), x - r[2]);
        float dy = Math.max(Math.max(r[1] - y, 0), y - r[3]);
        return (float) Math.hypot(dx, dy);
    }

    /** How far a point inside a rectangle is from its nearest edge. */
    static float depth(float[] r, float x, float y) {
        return Math.min(Math.min(x - r[0], r[2] - x), Math.min(y - r[1], r[3] - y));
    }

    private static float area(float[] r) {
        return (r[2] - r[0]) * (r[3] - r[1]);
    }

    private static boolean valid(float[] r) {
        if (r == null || r.length < 4) return false;
        for (int i = 0; i < 4; i++) if (Float.isNaN(r[i]) || Float.isInfinite(r[i])) return false;
        return r[2] > r[0] && r[3] > r[1];
    }

    private static boolean same(float[] a, float[] b) {
        return a[0] == b[0] && a[1] == b[1] && a[2] == b[2] && a[3] == b[3];
    }

    /** The target in the current list equal to r, or null. */
    private float[] find(float[] r) {
        for (float[] o : targets) if (same(o, r)) return o;
        return null;
    }
}
