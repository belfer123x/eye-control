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
 * Gains are "screen fraction per unit of Face.head()". The neutral pose is
 * not stored: it is taken again (recenter) every time control starts.
 */
public class Calibrator {
    /** Where the dots are, as screen fractions {x, y}. */
    public static final float[][] TARGETS = {
        {0.5f, 0.5f}, {0.08f, 0.5f}, {0.92f, 0.5f}, {0.5f, 0.08f}, {0.5f, 0.92f},
    };
    public static final double SETTLE = 1.3, COLLECT = 0.9;
    /** No frames for this long = the face was lost: the dot starts over. */
    public static final double GAP = 0.4;
    /** With too few good frames a dot stays up to this much longer. */
    public static final double EXTRA = 3.0;
    /** A dot that keeps losing the face gives up after this many restarts, so it can't go on forever. */
    static final int MAX_RESTARTS = 5;
    private static final int WANTED = 10, NEEDED = 5; // frames per dot
    /** Outside this range the cursor is too jumpy or the edges are out of reach. */
    public static final float MIN_GAIN = 1f, MAX_GAIN = 15f;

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
            return String.format("L%.1f R%.1f U%.1f D%.1f", left, right, up, down);
        }
    }

    private int index = -1;
    private double start, last;
    private int restarts;
    private final float[][] yaws = new float[TARGETS.length][300], pitches = new float[TARGETS.length][300];
    private final int[] count = new int[TARGETS.length];
    private boolean failed;

    public void begin(double t) {
        index = 0;
        start = last = t;
        restarts = 0;
        java.util.Arrays.fill(count, 0);
        failed = false;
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

    /** Feed one frame. usable = false while blinking (head features are fine, but stay safe). */
    public void update(double t, float yaw, float pitch, boolean usable) {
        if (!isRunning() || Double.isNaN(t)) return;
        if (Math.abs(t - last) > GAP) {
            if (restarts++ >= MAX_RESTARTS) {
                giveUp();
                return;
            }
            start = t;
            count[index] = 0;
        }
        last = t;
        double el = t - start;
        boolean real = !Float.isNaN(yaw + pitch) && !Float.isInfinite(yaw + pitch);
        if (el >= SETTLE && usable && real && count[index] < yaws[index].length) {
            yaws[index][count[index]] = yaw;
            pitches[index][count[index]++] = pitch;
        }
        if (el < SETTLE + COLLECT) return;
        if (count[index] < WANTED && el < SETTLE + COLLECT + EXTRA) return; // wait for more
        if (count[index] < NEEDED) {
            giveUp();
            return;
        }
        index++;
        start = t;
        restarts = 0;
    }

    /** Finish now without a result: the other dots can't save it. */
    private void giveUp() {
        failed = true;
        index = TARGETS.length;
    }

    /** The middle value: a glance away during a dot doesn't change it. */
    private static float median(float[] v, int n) {
        float[] s = java.util.Arrays.copyOf(v, n);
        java.util.Arrays.sort(s);
        return n % 2 == 1 ? s[n / 2] : (s[n / 2 - 1] + s[n / 2]) / 2f;
    }

    private static float gain(float screen, float head) {
        return Math.max(MIN_GAIN, Math.min(MAX_GAIN, screen / head));
    }

    /** The head {yaw, pitch} while looking at the first dot = the middle of the screen. Only after result() gave gains. */
    public float[] center() {
        return new float[] {median(yaws[0], count[0]), median(pitches[0], count[0])};
    }

    /** The learned gains, or null if a dot got no data or the head barely moved. */
    public Gains result() {
        if (!isDone() || failed) return null;
        float[] y = new float[TARGETS.length], p = new float[TARGETS.length];
        for (int i = 0; i < TARGETS.length; i++) {
            if (count[i] < NEEDED) return null;
            y[i] = median(yaws[i], count[i]);
            p[i] = median(pitches[i], count[i]);
        }
        float dl = y[0] - y[1], dr = y[2] - y[0], du = p[0] - p[3], dd = p[4] - p[0];
        final float MIN = 0.012f; // ~2 degrees: less means the head didn't really turn
        if (dl < MIN || dr < MIN || du < MIN || dd < MIN) return null;
        return new Gains(
                gain(TARGETS[0][0] - TARGETS[1][0], dl),
                gain(TARGETS[2][0] - TARGETS[0][0], dr),
                gain(TARGETS[0][1] - TARGETS[3][1], du),
                gain(TARGETS[4][1] - TARGETS[0][1], dd));
    }
}
