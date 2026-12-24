package com.eyecontrol.app.core;

/**
 * The rules of the practice screen: targets appear one after the other, large at first and then
 * smaller, and the person brings the cursor to each one and clicks.
 *
 * It keeps the two halves apart: did the cursor get to the target, and did the click work there.
 * The list is fixed, so two rounds with different settings can be compared. Places are fractions of
 * the free area (0 = touching one edge, 1 = touching the other), so edges and corners are included
 * on every screen and nothing lands outside it. Times are milliseconds of any steady clock.
 */
public class Practice {
    public enum Tap { HIT, MISS, IGNORED }

    /** The one thing worth changing after a round. */
    public enum Advice { TOO_SHORT, GOOD, CALIBRATE, BLINK_SHORTER, BLINK_LONGER, MAGNET, FASTER }

    /** A comfortable size, a normal button, and the smallest button Android recommends. */
    static final float[] SIZES_DP = {96, 64, 48};
    static final float[][][] PLACES = {
            {{0.5f, 0.5f}, {0.15f, 0.3f}, {0.85f, 0.7f}, {1f, 0.4f}, {0f, 0.6f}},
            {{0.5f, 0.7f}, {0f, 0f}, {1f, 1f}, {0.3f, 0.4f}, {0.5f, 1f}},
            {{0.7f, 0.35f}, {1f, 0f}, {0f, 1f}, {0.35f, 0.65f}, {1f, 0.5f}},
    };
    static final int PER_SIZE = 5;
    public static final int TOTAL = 15;

    /** After this long the next target comes, so one corner out of reach can't hold the person. */
    static final long LIMIT_MS = 15_000;
    /** A blink that began before the target was replaced isn't a miss of the new one. */
    static final long GRACE_MS = 800;
    static final float NEAR_DP = 40, GAP_DP = 8;
    static final float SLOW_SECONDS = 6;

    /** What happened so far. Also right when the person stops halfway. */
    public static class Summary {
        public int done, hits, misses, nearMisses;
        /** Targets the cursor got to, and the two ways to fail one. */
        public int reached, notReached, notClicked;
        public final int[] doneBySize = new int[SIZES_DP.length], hitsBySize = new int[SIZES_DP.length];
        /** Averages; 0 if there was nothing to average. */
        public float averageSeconds, reachSeconds, clickSeconds;
        public Advice advice;
    }

    private final boolean[] hit = new boolean[TOTAL];
    private final int[] near = new int[TOTAL], far = new int[TOTAL];
    private final long[] took = new long[TOTAL], reach = new long[TOTAL]; // reach: -1 = never
    private int index;
    private long shownAt, reachedAt = -1, lastMs, ignoreUntil;
    private float width, height, density = 1;
    private float[] avoid;

    public Practice(long nowMs) {
        shownAt = lastMs = nowMs;
    }

    /** The free area in pixels and the exit button {left, top, right, bottom} in it (or null). */
    public void setArea(float width, float height, float density, float[] exitButton) {
        this.width = width;
        this.height = height;
        this.density = density;
        avoid = exitButton;
    }

    public int index() {
        return index;
    }

    public boolean finished() {
        return index >= TOTAL;
    }

    /** The current target {left, top, right, bottom} in the area, or null at the end. */
    public float[] target() {
        return finished() ? null : rect(index);
    }

    float[] rect(int i) {
        float size = Math.min(SIZES_DP[i / PER_SIZE] * density, Math.min(width, height));
        float[] p = PLACES[i / PER_SIZE][i % PER_SIZE];
        float x = p[0] * (width - size), y = p[1] * (height - size);
        float gap = GAP_DP * density;
        if (avoid != null && x < avoid[2] + gap && x + size > avoid[0] - gap
                && y < avoid[3] + gap && y + size > avoid[1] - gap) {
            y = Math.min(avoid[3] + gap, height - size); // never under the exit button
        }
        return new float[] {x, y, x + size, y + size};
    }

    /** Where the cursor is, a few times a second. True when time ran out and the target changed. */
    public boolean cursor(float x, float y, long nowMs) {
        lastMs = nowMs;
        if (finished()) return false;
        if (reachedAt < 0 && Snapper.distance(rect(index), x, y) == 0) reachedAt = nowMs;
        if (nowMs - shownAt < LIMIT_MS) return false;
        next(nowMs);
        ignoreUntil = nowMs + GRACE_MS;
        return true;
    }

    /** Instead of cursor() while nobody moves it (paused, no face): the time stands still. */
    public void hold(long nowMs) {
        long d = nowMs - lastMs;
        lastMs = nowMs;
        shownAt += d;
        if (reachedAt >= 0) reachedAt += d;
    }

    /** A click at this point of the area. On the target = hit and the next one comes. */
    public Tap tap(float x, float y, long nowMs) {
        if (finished() || nowMs < ignoreUntil) return Tap.IGNORED;
        float d = Snapper.distance(rect(index), x, y);
        if (d > 0) {
            if (d <= NEAR_DP * density) near[index]++;
            else far[index]++;
            return Tap.MISS;
        }
        if (reachedAt < 0) reachedAt = nowMs;
        hit[index] = true;
        next(nowMs);
        return Tap.HIT;
    }

    private void next(long nowMs) {
        took[index] = nowMs - shownAt;
        reach[index] = reachedAt < 0 ? -1 : reachedAt - shownAt;
        index++;
        shownAt = nowMs;
        reachedAt = -1;
    }

    public Summary summary() {
        Summary s = new Summary();
        s.done = index;
        long time = 0, reachTime = 0, clickTime = 0;
        for (int i = 0; i < TOTAL; i++) { // also the misses of a target left in the middle
            s.nearMisses += near[i];
            s.misses += near[i] + far[i];
            if (i >= index) continue;
            s.doneBySize[i / PER_SIZE]++;
            if (reach[i] < 0) s.notReached++;
            else {
                s.reached++;
                reachTime += reach[i];
                if (!hit[i]) s.notClicked++;
            }
            if (!hit[i]) continue;
            s.hits++;
            s.hitsBySize[i / PER_SIZE]++;
            time += took[i];
            clickTime += took[i] - reach[i];
        }
        s.averageSeconds = seconds(time, s.hits);
        s.reachSeconds = seconds(reachTime, s.reached);
        s.clickSeconds = seconds(clickTime, s.hits);
        s.advice = advice(s);
        return s;
    }

    private static float seconds(long ms, int n) {
        return n == 0 ? 0 : ms / 1000f / n;
    }

    /** One piece of advice, the most basic problem first: getting there, then clicking, then speed. */
    static Advice advice(Summary s) {
        if (s.done < 3 && s.misses < 3) return Advice.TOO_SHORT;
        if (s.notReached >= 2 && s.notReached >= s.notClicked) return Advice.CALIBRATE;
        int farMisses = s.misses - s.nearMisses;
        if (farMisses >= 3 && farMisses >= s.nearMisses) return Advice.BLINK_LONGER;
        if (s.misses >= 3) return Advice.MAGNET;
        if (s.notClicked >= 2) return Advice.BLINK_SHORTER;
        if (s.averageSeconds > SLOW_SECONDS) return Advice.FASTER;
        return Advice.GOOD;
    }
}
