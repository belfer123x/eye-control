package com.eyecontrol.app.core;

/**
 * A tiny 3D "head" with only the landmarks the app uses, rotated and projected
 * like a mirrored front camera would see it. For tests only.
 */
final class SyntheticFace {
    final float[] x = new float[Face.NUM_LANDMARKS];
    final float[] y = new float[Face.NUM_LANDMARKS];

    /**
     * @param yawDeg   head turn, positive = user turns to their right
     * @param pitchDeg head tilt, positive = user tilts down
     * @param irisX    iris offset inside the eye, fraction of eye width (+ = user's right)
     */
    SyntheticFace(double yawDeg, double pitchDeg, double irisX, double irisY, double eyeOpen) {
        double[][] p = new double[Face.NUM_LANDMARKS][3];
        double eyeW = 0.28;
        // in the mirrored image the user's right eye is on the image right
        setEye(p, Face.R_EYE_OUT, Face.R_EYE_IN, Face.R_EYE_UP, Face.R_EYE_DOWN, Face.R_IRIS, 0.32, eyeW, irisX, irisY, eyeOpen);
        setEye(p, Face.L_EYE_OUT, Face.L_EYE_IN, Face.L_EYE_UP, Face.L_EYE_DOWN, Face.L_IRIS, -0.32, eyeW, irisX, irisY, eyeOpen);
        for (float[] r : Face.RIGID) { // cm on MediaPipe's face model -> these units; its eye corners are at 4.45, 2.66, 3.17
            p[(int) r[0]] = new double[] {r[1] * 0.1035, -0.2 - (r[2] - 2.66) * 0.1035, -(r[3] - 3.17) * 0.1035};
        }
        double a = Math.toRadians(yawDeg), b = Math.toRadians(pitchDeg);
        for (int i = 0; i < p.length; i++) {
            double px = p[i][0], py = p[i][1], pz = p[i][2];
            // yaw: rotate about the vertical axis so the nose (z<0) goes to +x for positive yaw
            double x1 = px * Math.cos(a) - pz * Math.sin(a);
            double z1 = px * Math.sin(a) + pz * Math.cos(a);
            // pitch: nose goes down (+y) for positive pitch
            double y2 = py * Math.cos(b) - z1 * Math.sin(b);
            x[i] = (float) (240 + 200 * x1);
            y[i] = (float) (320 + 200 * y2);
        }
    }

    SyntheticFace() {
        this(0, 0, 0, 0, 0.3);
    }

    static SyntheticFace head(double yaw, double pitch) {
        return new SyntheticFace(yaw, pitch, 0, 0, 0.3);
    }

    private static void setEye(double[][] p, int out, int in, int up, int down, int iris,
                               double cx, double w, double irisX, double irisY, double open) {
        double s = Math.signum(cx);
        p[out] = new double[] {cx + s * w / 2, -0.2, 0};
        p[in] = new double[] {cx - s * w / 2, -0.2, 0};
        p[up] = new double[] {cx, -0.2 - open * w / 2, -0.02};
        p[down] = new double[] {cx, -0.2 + open * w / 2, -0.02};
        p[iris] = new double[] {cx + irisX * w, -0.2 + irisY * w, -0.03};
    }
}
