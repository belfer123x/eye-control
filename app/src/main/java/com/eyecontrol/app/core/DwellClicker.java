package com.eyecontrol.app.core;

/**
 * Optional click when the cursor rests in one spot for `seconds`.
 * Re-arms only after the cursor leaves that spot, so it never repeats.
 */
public class DwellClicker {
    public double seconds;
    public float radiusPx;
    private boolean hasAnchor, armed = true;
    private float ax, ay;
    private double since;

    public DwellClicker(double seconds, float radiusPx) {
        this.seconds = seconds;
        this.radiusPx = radiusPx;
    }

    public boolean update(double t, float x, float y) {
        if (!hasAnchor || Math.hypot(x - ax, y - ay) > radiusPx) {
            hasAnchor = true;
            ax = x;
            ay = y;
            since = t;
            armed = true;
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
    }
}
