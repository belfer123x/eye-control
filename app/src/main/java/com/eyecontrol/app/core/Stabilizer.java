package com.eyecontrol.app.core;

/**
 * Keeps a resting cursor perfectly still without making moves jumpy.
 *
 * Two states:
 *  - still: the cursor stays on its anchor until the smoothed position goes
 *    more than deadZone pixels away from it.
 *  - moving: the cursor follows smoothly; once it has moved less than half the
 *    dead zone for settleSeconds, it becomes still again at that spot.
 *
 * (A plain dead zone makes the cursor move in visible jumps; this doesn't.)
 * When a move starts, the cursor is a whole dead zone behind. It catches up
 * within about GLIDE * 3 seconds instead of jumping there.
 */
public class Stabilizer {
    public float deadZonePx;
    public double settleSeconds = 0.25;
    static final double GLIDE = 0.06; // seconds: how fast the distance left behind shrinks
    private boolean started, moving;
    private float ax, ay, refX, refY;
    private float behindX, behindY; // shown position minus the real one, shrinks to 0 while moving
    private float outX, outY;
    private double lastMove, lastT;

    public Stabilizer(float deadZonePx) {
        this.deadZonePx = deadZonePx;
    }

    public float[] update(double t, float x, float y) {
        if (bad(x) || bad(y) || Double.isNaN(t)) return started ? new float[] {outX, outY} : new float[] {x, y};
        if (!started) {
            started = true;
            ax = refX = x;
            ay = refY = y;
            lastMove = lastT = t;
            return show(x, y);
        }
        double dt = Math.max(0, t - lastT);
        lastT = t;
        if (t < lastMove) lastMove = t; // the clock was set back
        if (!moving) {
            float away = (float) Math.hypot(x - ax, y - ay);
            if (away <= Math.max(0, deadZonePx)) return show(ax, ay);
            moving = true;
            refX = x;
            refY = y;
            lastMove = t;
            float part = Math.max(0, deadZonePx) / away; // a quick move isn't held back by more than the dead zone
            behindX = (ax - x) * part;
            behindY = (ay - y) * part;
        }
        float keep = (float) Math.exp(-dt / GLIDE);
        behindX *= keep;
        behindY *= keep;
        show(x + behindX, y + behindY);
        if (Math.hypot(x - refX, y - refY) > deadZonePx / 2f) {
            refX = x;
            refY = y;
            lastMove = t;
        } else if (t - lastMove > settleSeconds) {
            moving = false;
            ax = outX; // rest exactly where it is shown
            ay = outY;
        }
        return new float[] {outX, outY};
    }

    private float[] show(float x, float y) {
        outX = x;
        outY = y;
        return new float[] {x, y};
    }

    private static boolean bad(float v) {
        return Float.isNaN(v) || Float.isInfinite(v);
    }

    public boolean isMoving() {
        return moving;
    }

    public void reset() {
        started = false;
        moving = false;
    }
}
