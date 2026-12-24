package com.eyecontrol.app.core;

import java.util.Map;

/**
 * Features computed from MediaPipe's 478 face landmarks (with irises).
 * Pure Java, no Android, so it runs in unit tests.
 *
 * Coordinates are in pixels of a MIRRORED (selfie) image, so "right" in the
 * image is the user's right.
 *
 * MediaPipe doesn't know the image is mirrored: what it calls the "right" eye
 * (points 33.., eyeBlinkRight) is always the one on the image's left, which here
 * is the user's LEFT eye. So left and right are swapped below, on purpose.
 */
public final class Face {
    private Face() {}

    // MediaPipe Face Mesh indices. "R"/"L" = the person's own right/left.
    public static final int R_EYE_OUT = 263, R_EYE_IN = 362, R_EYE_UP = 386, R_EYE_DOWN = 374, R_IRIS = 473;
    public static final int L_EYE_OUT = 33, L_EYE_IN = 133, L_EYE_UP = 159, L_EYE_DOWN = 145, L_IRIS = 468;
    public static final int NOSE_TIP = 1;
    public static final int NUM_LANDMARKS = 478;

    /**
     * Head pointing direction: where the nose tip sits relative to the line
     * between the outer eye corners, in units of that distance.
     * {yaw, pitch}. yaw grows when the head turns to the user's right, pitch
     * when the head tilts down. Uses no mouth or chin points, so opening the
     * mouth doesn't move the cursor. NaN when the landmarks make no sense
     * (eye corners on top of each other): skip such a frame.
     */
    public static float[] head(float[] x, float[] y) {
        float ax = x[R_EYE_OUT], ay = y[R_EYE_OUT], bx = x[L_EYE_OUT], by = y[L_EYE_OUT];
        float dx = bx - ax, dy = by - ay;
        float d = (float) Math.hypot(dx, dy);
        if (!(d >= 1e-3f)) return new float[] {Float.NaN, Float.NaN};
        // unit vector along the eyes (handles a tilted head) and its perpendicular
        float ux = dx / d, uy = dy / d;
        // make ux point toward image right whatever the eye order
        if (ux < 0) { ux = -ux; uy = -uy; }
        float px = -uy, py = ux; // points down the image
        float nx = x[NOSE_TIP] - (ax + bx) / 2f, ny = y[NOSE_TIP] - (ay + by) / 2f;
        return new float[] {(nx * ux + ny * uy) / d, (nx * px + ny * py) / d};
    }

    /** Iris position inside the eyes, averaged over both eyes, in eye widths. {gx, gy}. */
    public static float[] gaze(float[] x, float[] y) {
        float[] r = eyeGaze(x, y, R_EYE_OUT, R_EYE_IN, R_IRIS);
        float[] l = eyeGaze(x, y, L_EYE_OUT, L_EYE_IN, L_IRIS);
        return new float[] {(r[0] + l[0]) / 2f, (r[1] + l[1]) / 2f};
    }

    private static float[] eyeGaze(float[] x, float[] y, int c1, int c2, int iris) {
        // corner a = the one on the image left
        int a = x[c1] <= x[c2] ? c1 : c2, b = a == c1 ? c2 : c1;
        float dx = x[b] - x[a], dy = y[b] - y[a];
        float w = (float) Math.hypot(dx, dy);
        if (w < 1e-6f) return new float[] {0f, 0f};
        float ux = dx / w, uy = dy / w, px = -uy, py = ux;
        float cx = x[iris] - (x[a] + x[b]) / 2f, cy = y[iris] - (y[a] + y[b]) / 2f;
        return new float[] {(cx * ux + cy * uy) / w, (cx * px + cy * py) / w};
    }

    /** Eyelid gap / eye width, {right, left}. Open ~0.25-0.35, closed below ~0.1. */
    public static float[] eyeOpenness(float[] x, float[] y) {
        return new float[] {
            dist(x, y, R_EYE_UP, R_EYE_DOWN) / Math.max(1e-6f, dist(x, y, R_EYE_OUT, R_EYE_IN)),
            dist(x, y, L_EYE_UP, L_EYE_DOWN) / Math.max(1e-6f, dist(x, y, L_EYE_OUT, L_EYE_IN)),
        };
    }

    /**
     * How closed each eye is, 0 open .. 1 closed, {right, left}. Uses MediaPipe
     * blendshapes when given (more reliable), else the eyelid gap.
     */
    public static float[] blinkScores(float[] x, float[] y, Map<String, Float> blend) {
        if (blend != null && blend.containsKey("eyeBlinkRight") && blend.containsKey("eyeBlinkLeft")) {
            return new float[] {blend.get("eyeBlinkLeft"), blend.get("eyeBlinkRight")}; // mirrored, see above
        }
        float[] o = eyeOpenness(x, y);
        return new float[] {clamp01((0.28f - o[0]) / 0.20f), clamp01((0.28f - o[1]) / 0.20f)};
    }

    public static float blend(Map<String, Float> blend, String name) {
        if (blend == null) return 0f;
        Float v = blend.get(name);
        return v == null ? 0f : v;
    }

    private static float dist(float[] x, float[] y, int i, int j) {
        return (float) Math.hypot(x[i] - x[j], y[i] - y[j]);
    }

    static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}
