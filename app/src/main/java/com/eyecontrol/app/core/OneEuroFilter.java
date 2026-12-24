package com.eyecontrol.app.core;

/**
 * One Euro filter (Casiez et al. 2012): smooths a lot when the value is still,
 * lags little when it moves fast. Standard choice for pointer jitter.
 */
public class OneEuroFilter {
    private final double dCutoff;
    private double minCutoff, beta;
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

    /** Change the smoothing strength without losing the current position. */
    public void setParams(double minCutoff, double beta) {
        this.minCutoff = minCutoff;
        this.beta = beta;
    }

    /** The value's unit changed (e.g. the screen was resized): scale the state. */
    public void scale(double f) {
        xPrev *= f;
        dxPrev *= f;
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
