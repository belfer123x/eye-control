package com.eyecontrol.app.core;

/**
 * One Euro filter (Casiez et al. 2012): smooths a lot when the value is still,
 * lags little when it moves fast. Standard choice for pointer jitter.
 */
public class OneEuroFilter {
    /** No samples for longer than this (seconds) = start over, old speed and position mean nothing. */
    public static final double MAX_GAP = 0.5;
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

    /**
     * t in seconds. A broken sample (NaN, infinite, or not newer than the last
     * one) is ignored: the last value is returned and the state doesn't change.
     */
    public double filter(double t, double x) {
        if (Double.isNaN(x) || Double.isInfinite(x) || Double.isNaN(t) || Double.isInfinite(t)) {
            return started ? xPrev : x;
        }
        // a long gap, or a clock that was set back
        if (started && Math.abs(t - tPrev) > MAX_GAP) started = false;
        if (started && t <= tPrev) return xPrev;
        if (!started) {
            started = true;
            tPrev = t;
            xPrev = x;
            dxPrev = 0;
            return x;
        }
        double dt = Math.max(t - tPrev, 1e-4);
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
}
