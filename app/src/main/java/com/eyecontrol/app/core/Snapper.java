package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.List;

/**
 * "Magnet": pulls the cursor toward a nearby button so small targets are easy to hit.
 *
 * Targets are rectangles {left, top, right, bottom} in screen pixels (the
 * clickable things on screen). The nearest one within radiusPx pulls the cursor
 * toward its center; the closer the cursor, the stronger the pull. On an axis
 * where the target is big (like a full-width list row) there is no pull on that
 * axis, so the cursor can still move freely along it.
 *
 * Hysteresis: once a target pulls, it keeps winning until the cursor is clearly
 * away from it, so the cursor doesn't flicker between two neighbors.
 */
public class Snapper {
    public float strength = 0.6f;     // 0 = off .. 1 = jumps right onto the center
    public float radiusPx = 120f;
    public float bigFraction = 0.30f; // a side longer than this fraction of the screen gets no pull
    private List<float[]> targets = new ArrayList<>();
    private float[] locked;

    public void setTargets(List<float[]> rects) {
        targets = rects == null ? new ArrayList<>() : rects;
        if (locked != null && !contains(targets, locked)) locked = null;
    }

    public int targetCount() {
        return targets.size();
    }

    /** Returns the pulled position {x, y}. */
    public float[] apply(float x, float y, int screenW, int screenH) {
        if (strength <= 0 || targets.isEmpty()) return new float[] {x, y};
        float[] best = null;
        float bestD = Float.MAX_VALUE;
        for (float[] r : targets) {
            float d = distance(r, x, y);
            if (r == locked || (locked != null && same(r, locked))) d -= radiusPx * 0.35f; // stickiness
            if (d < bestD) {
                bestD = d;
                best = r;
            }
        }
        if (best == null || distance(best, x, y) > radiusPx) {
            locked = null;
            return new float[] {x, y};
        }
        locked = best;
        float d = distance(best, x, y);
        float w = strength * (1f - d / radiusPx);
        float cx = (best[0] + best[2]) / 2f, cy = (best[1] + best[3]) / 2f;
        boolean pullX = best[2] - best[0] < bigFraction * screenW;
        boolean pullY = best[3] - best[1] < bigFraction * screenH;
        return new float[] {pullX ? x + w * (cx - x) : x, pullY ? y + w * (cy - y) : y};
    }

    /** Distance from a point to a rectangle (0 inside). */
    static float distance(float[] r, float x, float y) {
        float dx = Math.max(Math.max(r[0] - x, 0), x - r[2]);
        float dy = Math.max(Math.max(r[1] - y, 0), y - r[3]);
        return (float) Math.hypot(dx, dy);
    }

    private static boolean same(float[] a, float[] b) {
        return a[0] == b[0] && a[1] == b[1] && a[2] == b[2] && a[3] == b[3];
    }

    private static boolean contains(List<float[]> list, float[] r) {
        for (float[] o : list) if (same(o, r)) return true;
        return false;
    }
}
