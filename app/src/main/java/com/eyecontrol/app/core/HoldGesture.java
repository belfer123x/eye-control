package com.eyecontrol.app.core;

/**
 * Fires once when a value (e.g. the "jawOpen" blendshape) stays above a
 * threshold for holdSeconds, then repeats every repeatSeconds while still held.
 * Used for: open mouth = scroll down, raise eyebrows = scroll up.
 */
public class HoldGesture {
    private final float on, off;
    private final double holdSeconds, repeatSeconds;
    private boolean active;
    private double since, lastFire, last = Double.NaN;
    /** No frames for this long (paused, face lost): an old hold doesn't count any more. */
    static final double MAX_GAP = 0.4;

    public HoldGesture(float on, float off, double holdSeconds, double repeatSeconds) {
        this.on = on;
        this.off = off;
        this.holdSeconds = holdSeconds;
        this.repeatSeconds = repeatSeconds;
    }

    public boolean update(double t, float value) {
        if (Float.isNaN(value)) return false; // bad frame = no frame
        if (Math.abs(t - last) > MAX_GAP) active = false;
        last = t;
        if (!active) {
            if (value > on) {
                active = true;
                since = t;
                lastFire = -1e9;
            }
            return false;
        }
        if (value < off) {
            active = false;
            return false;
        }
        if (t - since >= holdSeconds && t - lastFire >= repeatSeconds) {
            lastFire = t;
            return true;
        }
        return false;
    }

    public boolean isActive() {
        return active;
    }

    public void reset() {
        active = false;
    }
}
