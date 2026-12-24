package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.List;

/**
 * "Magnet": pulls the cursor toward a nearby button so small targets are easy to hit.
 *
 * Targets are rectangles {left, top, right, bottom} in screen pixels (the
 * clickable things on screen). The one under the cursor, or else the nearest one
 * within radiusPx, pulls the cursor toward its center; the closer the cursor,
 * the stronger the pull. When several are under the cursor (a button inside a
 * clickable row) the smallest wins. On an axis
 * where the target is big (like a full-width list row) there is no pull on that
 * axis, so the cursor can still move freely along it.
 *
 * Hysteresis: once a target pulls, it keeps winning until the cursor is clearly
 * away from it, so the cursor doesn't flicker between two neighbors. It lets go
 * as soon as the cursor is really on another target.
 *
 * When the winner changes, the pull glides to its new value: per frame it may
 * change only a little more than the cursor itself moved, so nothing jumps.
 */
public class Snapper {
    public float strength = 0.6f;     // 0 = off .. 1 = jumps right onto the center
    public float radiusPx = 120f;
    public float bigFraction = 0.30f; // a side longer than this fraction of the screen gets no pull
    private static final float STICKY = 0.15f;  // of radiusPx: a neighbor must be this much closer to win
    private static final float EDGE = 0.05f;    // of radiusPx: this deep into another target = really on it
    private static final float GLIDE = 1.5f;    // px the pull may change per px of cursor movement
    private static final float CREEP = 0.04f;   // of radiusPx: and this much more every frame
    private volatile float[][] targets = new float[0][];
    private float[] locked;
    private boolean started;
    private float lastX, lastY, pullX, pullY;   // previous frame

    /** Rectangles that are empty or broken are left out. The list is copied. */
    public void setTargets(List<float[]> rects) {
        List<float[]> good = new ArrayList<>();
        if (rects != null) {
            for (float[] r : rects) {
                // written so that NaN is refused too
                if (r != null && r.length >= 4 && r[2] - r[0] > 0 && r[3] - r[1] > 0
                        && area(r) < Float.MAX_VALUE) good.add(r.clone());
            }
        }
        targets = good.toArray(new float[0][]);
    }

    public int targetCount() {
        return targets.length;
    }

    /** Returns the pulled position {x, y}. Call once per frame. */
    public float[] apply(float x, float y, int screenW, int screenH) {
        if (Float.isNaN(x + y) || Float.isInfinite(x + y)) {
            return started ? new float[] {lastX + pullX, lastY + pullY} : new float[] {x, y};
        }
        if (!(strength > 0)) {
            started = false;
            locked = null;
            return new float[] {x, y};
        }
        locked = pick(targets, x, y, bigFraction * screenW, bigFraction * screenH);
        float px = 0, py = 0;
        if (locked != null) {
            float d = distance(locked, x, y);
            float w = Math.min(1f, strength) * (d <= 0 ? 1f : 1f - d / radiusPx);
            if (locked[2] - locked[0] < bigFraction * screenW) px = w * ((locked[0] + locked[2]) / 2f - x);
            if (locked[3] - locked[1] < bigFraction * screenH) py = w * ((locked[1] + locked[3]) / 2f - y);
        }
        if (started) {
            float max = GLIDE * length(x - lastX, y - lastY) + CREEP * Math.max(0, radiusPx);
            float change = length(px - pullX, py - pullY);
            if (change > max) {
                px = pullX + (px - pullX) * max / change;
                py = pullY + (py - pullY) * max / change;
            }
        }
        started = true;
        lastX = x;
        lastY = y;
        pullX = px;
        pullY = py;
        return new float[] {x + px, y + py};
    }

    /** The target that pulls at this point, or null. Makes no garbage: it runs on every frame. */
    private float[] pick(float[][] all, float x, float y, float bigW, float bigH) {
        float[] on = null, near = null, old = null;
        float onArea = Float.MAX_VALUE, nearD = Float.MAX_VALUE; // nearD is squared
        for (float[] r : all) {
            // big both ways (a clickable background) = no pull at all: don't let it hide the buttons on it
            if (r[2] - r[0] >= bigW && r[3] - r[1] >= bigH) continue;
            if (locked != null && old == null && same(r, locked)) old = r;
            float dx = Math.max(Math.max(r[0] - x, 0), x - r[2]);
            float dy = Math.max(Math.max(r[1] - y, 0), y - r[3]);
            float d = dx * dx + dy * dy;
            if (d <= 0) {
                float a = area(r);
                if (a < onArea) {
                    onArea = a;
                    on = r;
                }
            } else if (d < nearD) {
                nearD = d;
                near = r;
            }
        }
        float oldD = old == null ? Float.MAX_VALUE : distance(old, x, y);
        if (on != null) {
            // still at the edge of the old one: keep it, unless a smaller one is under the cursor
            return oldD <= EDGE * radiusPx && area(old) <= onArea ? old : on;
        }
        float d = (float) Math.sqrt(nearD);
        if (oldD <= radiusPx && oldD - STICKY * radiusPx <= d) return old;
        return d <= radiusPx ? near : null;
    }

    private static float area(float[] r) {
        return (r[2] - r[0]) * (r[3] - r[1]);
    }

    private static float length(float dx, float dy) {
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    /** Distance from a point to a rectangle (0 inside). */
    static float distance(float[] r, float x, float y) {
        float dx = Math.max(Math.max(r[0] - x, 0), x - r[2]);
        float dy = Math.max(Math.max(r[1] - y, 0), y - r[3]);
        return length(dx, dy);
    }

    private static boolean same(float[] a, float[] b) {
        return a[0] == b[0] && a[1] == b[1] && a[2] == b[2] && a[3] == b[3];
    }
}
