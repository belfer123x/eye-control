package com.eyecontrol.app.core;

/**
 * One Euro filter (Casiez et al. 2012): smooths a lot when the value is still,
 * lags little when it moves fast. Standard choice for pointer jitter.
 */
public class OneEuroFilter {
    /** After a pause (closed eyes, no face) glide on from the last value instead of jumping to one shaky input. */
    private static final double MAX_DT = 0.15;
    private final double minCutoff, beta, dCutoff;
    private boolean started;
    private double xPrev, dxPrev, tPrev;

    public OneEuroFilter(double minCutoff, double beta) {
        this(minCutoff, beta, 1.0);
    }

    public OneEuroFilter(double minCutoff, double beta, double dCutoff) {
        this.minCutoff = minCutoff;
        this.beta = beta;
        this.dCutoff = dCutoff;
    }

    private static double alpha(double cutoff, double dt) {
        double tau = 1.0 / (2 * Math.PI * cutoff);
        return 1.0 / (1.0 + tau / dt);
    }

    /** t in seconds. */
    public double filter(double t, double x) {
        if (!started) {
            started = true;
            tPrev = t;
            xPrev = x;
            dxPrev = 0;
            return x;
        }
        double dt = Math.max(Math.min(t - tPrev, MAX_DT), 1e-4);
        double dx = (x - xPrev) / dt;
        double aD = alpha(dCutoff, dt);
        double dxHat = aD * dx + (1 - aD) * dxPrev;
        double a = alpha(minCutoff + beta * Math.abs(dxHat), dt);
        double xHat = a * x + (1 - a) * xPrev;
        tPrev = t;
        xPrev = xHat;
        dxPrev = dxHat;
        return xHat;
    }

    public void reset() {
        started = false;
    }

    OneEuroFilter copy() {
        OneEuroFilter c = new OneEuroFilter(minCutoff, beta, dCutoff);
        c.started = started;
        c.xPrev = xPrev;
        c.dxPrev = dxPrev;
        c.tPrev = tPrev;
        return c;
    }
}
