package com.eyecontrol.app.core;

/**
 * Optional click when the cursor rests in one spot for `seconds`.
 * Re-arms only after the cursor leaves that spot, so it never repeats.
 * Only time that update() really saw counts: hold() and gaps don't.
 */
public class DwellClicker {
    public double seconds;
    public float radiusPx;
    private boolean hasAnchor, armed = true;
    private float ax, ay;
    private double since, last;
    /** No frames for this long (paused, face lost): the count starts again. */
    static final double MAX_GAP = 0.4;

    public DwellClicker(double seconds, float radiusPx) {
        this.seconds = seconds;
        this.radiusPx = radiusPx;
    }

    public boolean update(double t, float x, float y) {
        if (Float.isNaN(x) || Float.isNaN(y)) return false; // bad frame = no frame
        if (Math.abs(t - last) > MAX_GAP) since = t;
        last = t;
        if (!hasAnchor || Math.hypot(x - ax, y - ay) > radiusPx) {
            if (hasAnchor) armed = true; // left the spot
            hasAnchor = true;
            ax = x;
            ay = y;
            since = t;
            return false;
        }
        if (armed && t - since >= seconds) {
            armed = false;
            return true;
        }
        return false;
    }

    public float progress(double t) {
        if (!hasAnchor || !armed) return 0f;
        return (float) Math.min(1.0, (t - since) / seconds);
    }

    public void reset() {
        hasAnchor = false;
        armed = true;
    }

    /** Call instead of update() while a blink freezes the cursor: that time doesn't count. */
    public void hold(double t) {
        if (Math.abs(t - last) > MAX_GAP) since = t;
        else since += t - last;
        last = t;
    }

    /** No click where the cursor is next seen: it must really move first (start, resume). */
    public void disarm() {
        hasAnchor = false;
        armed = false;
    }

    /** This spot was already clicked in another way: no second click until the cursor leaves it. */
    public void clicked(float x, float y) {
        hasAnchor = true;
        armed = false;
        ax = x;
        ay = y;
    }
}
