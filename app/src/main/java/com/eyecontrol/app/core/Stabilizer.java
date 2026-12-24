package com.eyecontrol.app.core;

import java.util.Arrays;

/**
 * Keeps a resting cursor still without making moves jumpy, even when the face
 * landmarks are noisy (a phone camera's landmarks jitter by about a pixel,
 * which is a degree of head angle and 100+ screen pixels of raw cursor).
 *
 * Two states:
 *  - still: the cursor rests on its anchor = the average of the raw frames
 *    since the head stopped (refined over the first REFINE_FRAMES, shown with
 *    a short ease, then frozen). It starts moving only when the raw pointing
 *    has really left the anchor: on two frames in a row, the average of the
 *    last 1, 2, 4, 8 or 16 frames is further away than both deadZonePx and K
 *    times the noise expected for that average. The noise is measured from the
 *    input itself (frame-to-frame changes while resting), so a noisy camera or
 *    a high sensitivity raises the bar instead of making the cursor wander.
 *    Slow small moves get through on the longer averages, big moves at once.
 *  - moving: the cursor shows the smoothed position (after a short glide from
 *    where it was, so there is no jump); once the recent average has stayed
 *    put for settleSeconds it becomes still again.
 *
 * update(t, x, y) uses the same values for both; update(t, raw, smoothed)
 * decides on the raw values and shows the smoothed ones while moving.
 */
public class Stabilizer {
    /** A move must be at least this many pixels. */
    public float deadZonePx;
    public double settleSeconds = 0.25;
    /** Where the caller clamps the raw values: frames pinned there say nothing about noise. */
    public float minX = Float.NEGATIVE_INFINITY, maxX = Float.POSITIVE_INFINITY,
            minY = Float.NEGATIVE_INFINITY, maxY = Float.POSITIVE_INFINITY;
    /** How many noise sigmas count as a real move. */
    static final float K = 4f;
    /** Sigmas of change (between 8-frame averages) that still count as moving. */
    static final float SETTLE_K = 3f;
    static final int WINDOW = 16, NOISE_FRAMES = 300;
    static final float GLIDE_SECONDS = 0.08f;
    /** While still, the shown cursor eases toward the (refining) anchor this slowly. */
    static final float EASE_SECONDS = 0.2f;
    /** While still, keep averaging this many frames since the stop, so the cursor settles where the head points. */
    static final int REFINE_FRAMES = 30;

    private boolean started, moving, leftBefore;
    private float ax, ay;
    /** How many raw frames the anchor is worth (its own noise). */
    private float anchorFrames;
    private float refX, refY;
    private double lastMove;
    private float glideX, glideY, outX, outY;
    private int framesSinceMove;
    private double sumX, sumY;
    private double glideStart, lastT, frameDt;

    private final float[] bx = new float[WINDOW], by = new float[WINDOW];
    private int bLen, bPos;
    private final Noise nx = new Noise(), ny = new Noise();

    public Stabilizer(float deadZonePx) {
        this.deadZonePx = deadZonePx;
    }

    public float[] update(double t, float x, float y) {
        return update(t, x, y, x, y);
    }

    /** Measure noise only (frames that don't move the cursor, e.g. while centering). */
    public void observe(float rawX, float rawY) {
        if (Float.isFinite(rawX) && Float.isFinite(rawY)) {
            nx.add(rawX, rawX > minX && rawX < maxX);
            ny.add(rawY, rawY > minY && rawY < maxY);
        }
    }

    /**
     * @param rawX,rawY the unsmoothed target: decides still / moving, and where to rest
     * @param sx,sy the smoothed target, shown while moving
     */
    public float[] update(double t, float rawX, float rawY, float sx, float sy) {
        if (!(Float.isFinite(rawX) && Float.isFinite(rawY) && Float.isFinite(sx) && Float.isFinite(sy))) {
            return new float[] {outX, outY};
        }
        boolean rest = started && !moving;
        nx.add(rawX, rest && rawX > minX && rawX < maxX);
        ny.add(rawY, rest && rawY > minY && rawY < maxY);
        bx[bPos] = rawX;
        by[bPos] = rawY;
        bPos = (bPos + 1) % WINDOW;
        bLen = Math.min(bLen + 1, WINDOW);
        framesSinceMove++;
        sumX += rawX;
        sumY += rawY;
        frameDt = started ? Math.max(0, t - lastT) : 0;
        lastT = t;
        if (!started) {
            started = true;
            moving = false;
            leftBefore = false;
            ax = outX = sx;
            ay = outY = sy;
            anchorFrames = 1;
            framesSinceMove = 1;
            sumX = rawX;
            sumY = rawY;
            glideX = glideY = 0;
            return new float[] {ax, ay};
        }
        float sigX = Math.max(nx.sigma(), 0.1f), sigY = Math.max(ny.sigma(), 0.1f);
        if (!moving) {
            // a real move shows on two frames in a row; one odd frame is noise
            boolean left = leftAnchor(sigX, sigY);
            boolean go = left && leftBefore;
            leftBefore = left;
            if (!go) {
                if (framesSinceMove <= REFINE_FRAMES) {
                    ax = (float) (sumX / framesSinceMove);
                    ay = (float) (sumY / framesSinceMove);
                    anchorFrames = framesSinceMove;
                }
                return showStill(t, ax, ay);
            }
            moving = true;
            leftBefore = false;
            refX = mean(bx, bLen);
            refY = mean(by, bLen);
            lastMove = t;
            framesSinceMove = 0;
            sumX = sumY = 0;
            startGlide(t, sx, sy);
        }
        // still moving? compare the recent average with where it was
        int n = Math.min(bLen, 8);
        float mx = mean(bx, n), my = mean(by, n);
        double moved = Math.hypot(mx - refX, my - refY);
        double movedSigmas = Math.hypot((mx - refX) / sigX, (my - refY) / sigY);
        if (moved > deadZonePx / 2f && movedSigmas > SETTLE_K * Math.sqrt(2.0 / n)) {
            refX = mx;
            refY = my;
            lastMove = t;
            framesSinceMove = 0;
            sumX = sumY = 0;
        } else if (t - lastMove > settleSeconds) {
            // rest on the average of the frames since the head stopped (the smoothed
            // value may still be catching up), gliding there from where the cursor is
            int m = Math.max(1, framesSinceMove);
            moving = false;
            ax = (float) (sumX / m);
            ay = (float) (sumY / m);
            anchorFrames = m;
            return showStill(t, ax, ay);
        }
        return show(t, sx, sy);
    }

    private void startGlide(double t, float toX, float toY) {
        glideX = outX - toX;
        glideY = outY - toY;
        glideStart = t;
    }

    /** Still: ease toward the anchor (no jump when it is set or refined). */
    private float[] showStill(double t, float x, float y) {
        double k = 1 - Math.exp(-frameDt / EASE_SECONDS);
        outX += (float) ((x - outX) * k);
        outY += (float) ((y - outY) * k);
        if (Math.hypot(x - outX, y - outY) < 0.5) { // close enough: stop exactly
            outX = x;
            outY = y;
        }
        return new float[] {outX, outY};
    }

    private float[] show(double t, float x, float y) {
        double k = Math.exp(-Math.max(0, t - glideStart) / GLIDE_SECONDS);
        outX = (float) (x + glideX * k);
        outY = (float) (y + glideY * k);
        return new float[] {outX, outY};
    }

    /** Has the raw pointing clearly left the anchor (any recent average since the head stopped)? */
    private boolean leftAnchor(float sigX, float sigY) {
        int max = Math.max(1, Math.min(bLen, framesSinceMove));
        // with only a few frames of noise measured, its estimate is rough: ask for more
        double k = K * (1 + 1.5 / Math.sqrt(Math.max(1, Math.min(nx.frames(), ny.frames()))));
        for (int n = 1; n <= max; n *= 2) {
            float dx = mean(bx, n) - ax, dy = mean(by, n) - ay;
            if (Math.hypot(dx, dy) <= deadZonePx) continue;
            double spread = Math.sqrt(1.0 / n + 1.0 / anchorFrames);
            if (Math.hypot(dx / sigX, dy / sigY) > k * spread) return true;
        }
        return false;
    }

    /** Mean of the newest n values in the ring buffer. */
    private float mean(float[] b, int n) {
        float s = 0;
        for (int i = 1; i <= n; i++) s += b[(bPos - i + WINDOW) % WINDOW];
        return s / n;
    }

    public boolean isMoving() {
        return moving;
    }

    /** Per-frame noise of the raw input, {x, y} pixels (for tests and the live readout). */
    public float[] noise() {
        return new float[] {nx.sigma(), ny.sigma()};
    }

    /** The screen was resized (rotated): scale everything kept in pixels. */
    public void rescale(float sx, float sy) {
        ax *= sx;
        ay *= sy;
        outX *= sx;
        outY *= sy;
        refX *= sx;
        refY *= sy;
        glideX *= sx;
        glideY *= sy;
        sumX *= sx;
        sumY *= sy;
        for (int i = 0; i < WINDOW; i++) {
            bx[i] *= sx;
            by[i] *= sy;
        }
        nx.scale(sx);
        ny.scale(sy);
    }

    /** The pointing gain changed by this factor (sensitivity slider): so did the noise in pixels. */
    public void scaleNoise(float f) {
        nx.scale(f);
        ny.scale(f);
    }

    /** The mapping changed in a way that can't be scaled (new calibration): measure the noise again. */
    public void clearNoise() {
        nx.clear();
        ny.clear();
    }

    /** Forget the position (not the measured noise, which belongs to the camera and face). */
    public void reset() {
        started = false;
        moving = false;
        leftBefore = false;
        bLen = 0;
    }

    /**
     * Per-frame noise of one coordinate, from the frame-to-frame changes while
     * the cursor rests (the largest 10% are dropped, so a slow drift or a
     * twitch barely counts). Long memory: a noisy estimate means false moves.
     */
    static final class Noise {
        private final float[] d2 = new float[NOISE_FRAMES];
        private final float[] tmp = new float[NOISE_FRAMES];
        private int len, pos;
        private float prev;
        private boolean hasPrev;
        private float cached = -1;

        void add(float v, boolean record) {
            if (hasPrev && record) {
                float d = v - prev;
                d2[pos] = d * d;
                pos = (pos + 1) % NOISE_FRAMES;
                len = Math.min(len + 1, NOISE_FRAMES);
                cached = -1;
            }
            prev = v;
            hasPrev = true;
        }

        /** Standard deviation of one frame's value, 0 until there are enough frames. */
        float sigma() {
            if (len < 8) return 0f;
            if (cached >= 0) return cached;
            System.arraycopy(d2, 0, tmp, 0, len);
            Arrays.sort(tmp, 0, len);
            int m = Math.max(1, (int) (len * 0.9f));
            double s = 0;
            for (int i = 0; i < m; i++) s += tmp[i];
            // lowest 90% of a squared normal average 0.623 of the full mean; a change has twice the variance
            cached = (float) Math.sqrt(s / m / 0.623 / 2);
            return cached;
        }

        void scale(float f) {
            for (int i = 0; i < len; i++) d2[i] *= f * f;
            prev *= f;
            cached = -1;
        }

        int frames() {
            return len;
        }

        void clear() {
            len = 0;
            pos = 0;
            hasPrev = false;
            cached = -1;
        }
    }
}
