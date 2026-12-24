package com.eyecontrol.app.core;

/**
 * Fires once when a value (e.g. the "jawOpen" blendshape) stays above a
 * threshold for holdSeconds, then repeats every repeatSeconds while still held.
 * Used for: open mouth = scroll down, raise eyebrows = scroll up.
 * The first fire needs the value above "on" for the whole hold; after that it
 * keeps repeating until the value drops below "off".
 */
public class HoldGesture {
    private final float on, off;
    private final double holdSeconds, repeatSeconds;
    private boolean active;
    private double since, lastFire;

    public HoldGesture(float on, float off, double holdSeconds, double repeatSeconds) {
        this.on = on;
        this.off = off;
        this.holdSeconds = holdSeconds;
        this.repeatSeconds = repeatSeconds;
    }

    public boolean update(double t, float value) {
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
        if (lastFire < since && value <= on) {
            // Before the first fire the value must stay above "on" the whole hold:
            // talking moves the jaw between "off" and "on" and must not scroll.
            since = t;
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
