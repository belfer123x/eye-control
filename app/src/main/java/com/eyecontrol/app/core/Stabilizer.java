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
 *
 * The zone may be taller than wide: a tall screen turns the same small shake of
 * the head into a longer way up and down than sideways.
 */
public class Stabilizer {
    /** Half the width and half the height of the dead zone, pixels. */
    public float deadX, deadY;
    public double settleSeconds = 0.25;
    private boolean started, moving;
    private float ax, ay, refX, refY;
    private double lastMove;

    public Stabilizer(float deadZonePx) {
        deadX = deadY = deadZonePx;
    }

    public float[] update(double t, float x, float y) {
        if (!started) {
            started = true;
            ax = refX = x;
            ay = refY = y;
            lastMove = t;
            return new float[] {x, y};
        }
        if (!moving) {
            if (away(x - ax, y - ay) <= 1) return new float[] {ax, ay};
            moving = true;
            refX = x;
            refY = y;
            lastMove = t;
        }
        if (away(x - refX, y - refY) > 0.5) {
            refX = x;
            refY = y;
            lastMove = t;
        } else if (t - lastMove > settleSeconds) {
            moving = false;
            ax = x;
            ay = y;
        }
        return new float[] {x, y};
    }

    /** 1 = on the edge of the dead zone. */
    private double away(float dx, float dy) {
        return Math.hypot(dx / Math.max(deadX, 1e-3f), dy / Math.max(deadY, 1e-3f));
    }

    Stabilizer copy() {
        Stabilizer c = new Stabilizer(0);
        c.deadX = deadX;
        c.deadY = deadY;
        c.settleSeconds = settleSeconds;
        c.started = started;
        c.moving = moving;
        c.ax = ax;
        c.ay = ay;
        c.refX = refX;
        c.refY = refY;
        c.lastMove = lastMove;
        return c;
    }

    public boolean isMoving() {
        return moving;
    }

    public void reset() {
        started = false;
        moving = false;
    }
}
