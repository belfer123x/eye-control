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
    public static final int NUM_LANDMARKS = 478;

    /**
     * Where the head direction is read: the nose and the sides of the face. No eye corners (they
     * move with the lids: closing the eyes threw the cursor up by a third of the screen), and
     * no mouth, chin or forehead. {landmark, x, y, z} on MediaPipe's own model of a face, in cm:
     * x to the image's right, y up, z toward the camera. Both sides must match (x and -x).
     */
    static final float[][] RIGID = {
        {1, 0f, -1.13f, 7.48f}, {4, 0f, -0.46f, 7.59f}, {5, 0f, 0.37f, 7.24f}, {195, 0f, 1.06f, 6.77f},
        {127, -7.74f, 2.36f, -2.01f}, {356, 7.74f, 2.36f, -2.01f},
        {234, -7.66f, 0.67f, -2.44f}, {454, 7.66f, 0.67f, -2.44f},
        {93, -7.54f, -1.05f, -2.43f}, {323, 7.54f, -1.05f, -2.43f},
    };
    /** Weights of these points: together they give the image of 1 cm sideways, and of 1 cm forward, on the face. */
    private static final float[] SIDEWAYS = new float[RIGID.length], FORWARD = new float[RIGID.length];
    /** Same size as the values of version 0.3 and before, so a saved calibration still fits. */
    private static final float SCALE_X = 0.47f, SCALE_Y = 0.53f;

    static { // least squares; the sides match, so x can be solved apart from y and z
        float my = 0, mz = 0, xx = 0, yy = 0, yz = 0, ff = 0;
        for (float[] r : RIGID) {
            my += r[2] / RIGID.length;
            mz += r[3] / RIGID.length;
            xx += r[1] * r[1];
        }
        for (float[] r : RIGID) {
            yy += (r[2] - my) * (r[2] - my);
            yz += (r[2] - my) * (r[3] - mz);
        }
        for (int i = 0; i < RIGID.length; i++) {
            SIDEWAYS[i] = RIGID[i][1] / xx;
            FORWARD[i] = RIGID[i][3] - mz - yz / yy * (RIGID[i][2] - my);
            ff += FORWARD[i] * FORWARD[i];
        }
        for (int i = 0; i < RIGID.length; i++) FORWARD[i] /= ff;
    }

    /**
     * Head pointing direction: where the face's "forward" goes in the image, compared with its
     * width, so it doesn't depend on the distance or on a head tilted to the shoulder.
     * {yaw, pitch}. yaw grows when the head turns to the user's right, pitch when it tilts down.
     */
    public static float[] head(float[] x, float[] y) {
        float sx = 0, sy = 0, fx = 0, fy = 0;
        for (int i = 0; i < RIGID.length; i++) {
            int p = (int) RIGID[i][0];
            sx += SIDEWAYS[i] * x[p];
            sy += SIDEWAYS[i] * y[p];
            fx += FORWARD[i] * x[p];
            fy += FORWARD[i] * y[p];
        }
        float d = sx * sx + sy * sy;
        if (d < 1e-6f) return new float[] {0f, 0f};
        return new float[] {SCALE_X * (fx * sx + fy * sy) / d, SCALE_Y * (fy * sx - fx * sy) / d};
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
