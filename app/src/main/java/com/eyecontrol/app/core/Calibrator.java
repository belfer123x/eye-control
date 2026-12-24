package com.eyecontrol.app.core;

/**
 * Quick 5-dot calibration of how far THIS user turns their head.
 *
 * Dots appear at the center, left, right, top and bottom of the screen; the
 * user points their nose at each. From the head angles we learn a separate
 * gain for each direction (people turn more easily one way, and tilting is
 * smaller than turning), so the screen edges are reachable with a comfortable
 * head movement and small head noise moves the cursor less.
 *
 * Gains are "screen fraction per unit of Face.head()". The pose at the center
 * dot becomes the neutral pose. It is not saved: it is taken again (recenter)
 * every time control starts.
 */
public class Calibrator {
    /** Where the dots are, as screen fractions {x, y}. */
    public static final float[][] TARGETS = {
        {0.5f, 0.5f}, {0.08f, 0.5f}, {0.92f, 0.5f}, {0.5f, 0.08f}, {0.5f, 0.92f},
    };
    public static final double SETTLE = 1.3, COLLECT = 0.9;
    /** A dot waits (up to EXTRA s more) until it has this many usable frames: slow cameras, blinks. */
    static final int MIN_FRAMES = 8;
    static final double EXTRA = 3.0;
    /** Fewer usable frames than this at a dot, even after waiting: the calibration failed. */
    static final int MIN_RESULT_FRAMES = 5;
    /** No frame for this long (face lost, e.g. turned too far): start the dot again. */
    static final double MAX_GAP = 0.5;
    /** Less head movement than this (~2 degrees) toward a dot = the eyes did the pointing. */
    static final float MIN_MOVE = 0.017f;
    /** Gains at most this many times the defaults: more would turn landmark noise into jitter. */
    public static final float MAX_GAIN_RATIO = 3f;

    /** Result: gains for left, right, up, down. */
    public static class Gains {
        public float left, right, up, down;

        public Gains(float left, float right, float up, float down) {
            this.left = left;
            this.right = right;
            this.up = up;
            this.down = down;
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.US, "L%.1f R%.1f U%.1f D%.1f", left, right, up, down);
        }
    }

    private int index = -1;
    private double start;
    private final float[] sumYaw = new float[TARGETS.length], sumPitch = new float[TARGETS.length];
    private final int[] count = new int[TARGETS.length];
    private float sumGazeX, sumGazeY; // at the center dot
    private double lastT;

    public void begin(double t) {
        index = 0;
        start = t;
        lastT = t;
        java.util.Arrays.fill(sumYaw, 0);
        java.util.Arrays.fill(sumPitch, 0);
        java.util.Arrays.fill(count, 0);
        sumGazeX = sumGazeY = 0;
    }

    public boolean isRunning() {
        return index >= 0 && index < TARGETS.length;
    }

    public boolean isDone() {
        return index >= TARGETS.length;
    }

    /** Index of the dot to show now (or -1 when not running). */
    public int target() {
        return isRunning() ? index : -1;
    }

    /** 0..1 while waiting, then 1 while recording (for drawing the dot). */
    public float settleProgress(double t) {
        return (float) Math.max(0.0, Math.min(1.0, (t - start) / SETTLE));
    }

    /** Feed one frame, head only (no eye pointing). */
    public void update(double t, float yaw, float pitch, boolean usable) {
        update(t, yaw, pitch, 0f, 0f, usable);
    }

    /** Feed one frame. usable = false while blinking (head features are fine, but stay safe). */
    public void update(double t, float yaw, float pitch, float gazeX, float gazeY, boolean usable) {
        if (!isRunning()) return;
        if (t - lastT > MAX_GAP) {
            // the camera lost the face (or frames stopped): this dot's data may be stale
            start = t;
            sumYaw[index] = sumPitch[index] = 0;
            count[index] = 0;
            if (index == 0) sumGazeX = sumGazeY = 0;
        }
        lastT = t;
        double el = t - start;
        if (el >= SETTLE && usable) {
            sumYaw[index] += yaw;
            sumPitch[index] += pitch;
            count[index]++;
            if (index == 0) {
                sumGazeX += gazeX;
                sumGazeY += gazeY;
            }
        }
        if (el >= SETTLE + COLLECT && (count[index] >= MIN_FRAMES || el >= SETTLE + COLLECT + EXTRA)) {
            index++;
            start = t;
        }
    }

    /** Pose while pointing at the center dot: {yaw, pitch, gazeX, gazeY}. Use only when result() != null. */
    public float[] center() {
        float n = Math.max(1, count[0]);
        return new float[] {sumYaw[0] / n, sumPitch[0] / n, sumGazeX / n, sumGazeY / n};
    }

    /** The learned gains, or null if a dot got too little data or the head barely moved. */
    public Gains result() {
        if (!isDone()) return null;
        float[] y = new float[TARGETS.length], p = new float[TARGETS.length];
        for (int i = 0; i < TARGETS.length; i++) {
            if (count[i] < MIN_RESULT_FRAMES) return null;
            y[i] = sumYaw[i] / count[i];
            p[i] = sumPitch[i] / count[i];
        }
        float dl = y[0] - y[1], dr = y[2] - y[0], du = p[0] - p[3], dd = p[4] - p[0];
        if (dl < MIN_MOVE || dr < MIN_MOVE || du < MIN_MOVE || dd < MIN_MOVE) return null;
        float maxX = Controller.HEAD_GAIN_X * MAX_GAIN_RATIO, maxY = Controller.HEAD_GAIN_Y * MAX_GAIN_RATIO;
        return new Gains(
                Math.min(maxX, (TARGETS[0][0] - TARGETS[1][0]) / dl),
                Math.min(maxX, (TARGETS[2][0] - TARGETS[0][0]) / dr),
                Math.min(maxY, (TARGETS[0][1] - TARGETS[3][1]) / du),
                Math.min(maxY, (TARGETS[4][1] - TARGETS[0][1]) / dd));
    }
}
