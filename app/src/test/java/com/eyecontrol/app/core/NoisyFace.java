package com.eyecontrol.app.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * Like SyntheticFace, but with what a real camera adds: random noise on every
 * landmark plus a slow drift. Only the landmarks the app reads are filled, so
 * it is fast enough for long simulations. Seeded, so runs repeat exactly.
 */
final class NoisyFace {
    /** Image pixels; the eyes' outer corners are 184 px apart. */
    double noisePx = 0.35, driftPx = 0.5, driftSeconds = 3;
    final float[] x = new float[Face.NUM_LANDMARKS], y = new float[Face.NUM_LANDMARKS];
    private static final int[] USED = {
        Face.R_EYE_OUT, Face.R_EYE_IN, Face.R_EYE_UP, Face.R_EYE_DOWN, Face.R_IRIS,
        Face.L_EYE_OUT, Face.L_EYE_IN, Face.L_EYE_UP, Face.L_EYE_DOWN, Face.L_IRIS, Face.NOSE_TIP};
    private static final double[][] P = {
        {0.46, -0.2, 0}, {0.18, -0.2, 0}, {0.32, -0.242, -0.02}, {0.32, -0.158, -0.02}, {0.32, -0.2, -0.03},
        {-0.46, -0.2, 0}, {-0.18, -0.2, 0}, {-0.32, -0.242, -0.02}, {-0.32, -0.158, -0.02}, {-0.32, -0.2, -0.03},
        {0, 0.15, -0.45}};
    private final double[][] drift = new double[P.length][2];
    private final Random rnd;

    NoisyFace(Random rnd) {
        this.rnd = rnd;
    }

    /** Next frame, dt seconds after the last one, with the head at these angles. */
    void frame(double dt, double yawDeg, double pitchDeg) {
        double a = Math.toRadians(yawDeg), b = Math.toRadians(pitchDeg);
        double ca = Math.cos(a), sa = Math.sin(a), cb = Math.cos(b), sb = Math.sin(b);
        double keep = Math.exp(-dt / driftSeconds), add = driftPx * Math.sqrt(1 - keep * keep);
        for (int i = 0; i < P.length; i++) {
            double x1 = P[i][0] * ca - P[i][2] * sa, z1 = P[i][0] * sa + P[i][2] * ca;
            double y2 = P[i][1] * cb - z1 * sb;
            drift[i][0] = keep * drift[i][0] + add * rnd.nextGaussian();
            drift[i][1] = keep * drift[i][1] + add * rnd.nextGaussian();
            x[USED[i]] = (float) (240 + 200 * x1 + drift[i][0] + noisePx * rnd.nextGaussian());
            y[USED[i]] = (float) (320 + 200 * y2 + drift[i][1] + noisePx * rnd.nextGaussian());
        }
    }

    Map<String, Float> blend(double right, double left, double jaw) {
        Map<String, Float> m = new HashMap<>();
        m.put("eyeBlinkRight", score(right));
        m.put("eyeBlinkLeft", score(left));
        m.put("jawOpen", score(jaw));
        m.put("browInnerUp", score(0.08));
        m.put("browOuterUpLeft", score(0.05));
        m.put("browOuterUpRight", score(0.05));
        return m;
    }

    private float score(double v) {
        return (float) Math.max(0, Math.min(1, v + 0.015 * rnd.nextGaussian()));
    }
}
