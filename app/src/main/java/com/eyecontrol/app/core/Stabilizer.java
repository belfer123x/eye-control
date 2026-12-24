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
 */
public class Stabilizer {
    public float deadZonePx;
    public double settleSeconds = 0.25;
    private boolean started, moving;
    private float ax, ay, refX, refY;
    private double lastMove;

    public Stabilizer(float deadZonePx) {
        this.deadZonePx = deadZonePx;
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
            if (Math.hypot(x - ax, y - ay) <= deadZonePx) return new float[] {ax, ay};
            moving = true;
            refX = x;
            refY = y;
            lastMove = t;
        }
        if (Math.hypot(x - refX, y - refY) > deadZonePx / 2f) {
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

    public boolean isMoving() {
        return moving;
    }

    public void reset() {
        started = false;
        moving = false;
    }
}
