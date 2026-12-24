package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The practice screen's rules: places, hits and misses, cursor against click, advice. */
public class PracticeTest {
    static final float D = 3f; // 360 x 720 dp of free area
    static final float W = 1080, H = 2160;

    static Practice practice() {
        Practice p = new Practice(0);
        p.setArea(W, H, D, exit(W, D));
        return p;
    }

    /** Like PracticeActivity: 140 x 64 dp, top middle. */
    static float[] exit(float w, float d) {
        return new float[] {w / 2 - 70 * d, 0, w / 2 + 70 * d, 64 * d};
    }

    static Practice.Tap hit(Practice p, long t) {
        float[] r = p.target();
        return p.tap((r[0] + r[2]) / 2, (r[1] + r[3]) / 2, t);
    }

    @Test
    public void targetsStayOnScreenAndOffTheExitButton() {
        float[][] screens = {{1080, 2160, 3}, {2160, 1000, 3}, {640, 1100, 2}, {960, 960, 3}, {1600, 2400, 2}};
        for (float[] s : screens) {
            Practice p = new Practice(0);
            float[] e = exit(s[0], s[2]);
            p.setArea(s[0], s[1], s[2], e);
            float last = Float.MAX_VALUE;
            for (int i = 0; i < Practice.TOTAL; i++) {
                float[] r = p.rect(i);
                String at = "target " + i + " on " + s[0] + "x" + s[1];
                assertTrue(at, r[0] >= 0 && r[1] >= 0 && r[2] <= s[0] + 0.01f && r[3] <= s[1] + 0.01f);
                assertTrue(at + " covers exit", r[2] <= e[0] || r[0] >= e[2] || r[1] >= e[3]);
                assertTrue("never grows", r[2] - r[0] <= last + 0.01f);
                last = r[2] - r[0];
            }
        }
    }

    @Test
    public void allCornersAreUsed() {
        Practice p = practice();
        boolean tl = false, tr = false, bl = false, br = false;
        for (int i = 0; i < Practice.TOTAL; i++) {
            float[] r = p.rect(i);
            boolean l = r[0] < 1, t = r[1] < 1, rt = r[2] > W - 1, b = r[3] > H - 1;
            tl |= l && t;
            tr |= rt && t;
            bl |= l && b;
            br |= rt && b;
        }
        assertTrue(tl && tr && bl && br);
    }

    @Test
    public void hittingEverythingIsGood() {
        Practice p = practice();
        for (int i = 1; i <= Practice.TOTAL; i++) assertEquals(Practice.Tap.HIT, hit(p, i * 2000L));
        assertTrue(p.finished());
        assertNull(p.target());
        assertEquals(Practice.Tap.IGNORED, p.tap(5, 5, 99_000));
        Practice.Summary s = p.summary();
        assertEquals(Practice.TOTAL, s.hits);
        assertEquals(0, s.misses);
        assertEquals(2f, s.averageSeconds, 1e-3f);
        assertEquals(Practice.Advice.GOOD, s.advice);
    }

    @Test
    public void aMissKeepsTheTarget() {
        Practice p = practice();
        float[] r = p.target();
        assertEquals(Practice.Tap.MISS, p.tap(r[2] + 5 * D, r[1] + 5, 1000)); // just beside it
        assertEquals(Practice.Tap.MISS, p.tap(5, H - 5, 1500));               // far away
        assertEquals(0, p.index());
        assertEquals(Practice.Tap.HIT, p.tap(r[0] + 1, r[1] + 1, 2000));
        Practice.Summary s = p.summary();
        assertEquals(2, s.misses);
        assertEquals(1, s.nearMisses);
        assertEquals(1, s.hits);
    }

    @Test
    public void cursorAndClickAreCountedApart() {
        Practice p = practice();
        // 1: the cursor gets there after 2 s, the click works 1 s later
        assertFalse(p.cursor(5, 5, 500));
        assertFalse(p.cursor(W / 2, H / 2, 2000));
        assertEquals(Practice.Tap.HIT, hit(p, 3000));
        // 2: it gets there, but no click comes until the time is up
        float[] r = p.target();
        p.cursor(r[0] + 9, r[1] + 9, 4000);
        assertTrue(p.cursor(r[0] + 9, r[1] + 9, 3000 + Practice.LIMIT_MS));
        // a blink aimed at the old target isn't a miss of the new one
        assertEquals(Practice.Tap.IGNORED, p.tap(r[0] + 9, r[1] + 9, 3100 + Practice.LIMIT_MS));
        // 3: it never gets there
        assertTrue(p.cursor(5, 5, 3000 + 2 * Practice.LIMIT_MS));
        Practice.Summary s = p.summary();
        assertEquals(3, s.done);
        assertEquals(1, s.hits);
        assertEquals(2, s.reached);
        assertEquals(1, s.notClicked);
        assertEquals(1, s.notReached);
        assertEquals(0, s.misses);
        assertEquals(1.5f, s.reachSeconds, 1e-3f); // 2 s and 1 s
        assertEquals(1f, s.clickSeconds, 1e-3f);
    }

    @Test
    public void timeStandsStillWhilePausedOrWithoutAFace() {
        Practice p = practice();
        p.cursor(5, 5, 1000);
        for (long t = 1100; t <= 61_000; t += 100) p.hold(t);
        assertFalse(p.cursor(5, 5, 61_100));
        assertEquals(Practice.Tap.HIT, hit(p, 62_000));
        assertEquals(2f, p.summary().averageSeconds, 1e-3f);
    }

    @Test
    public void stoppingHalfwayKeepsTheNumbers() {
        Practice p = practice();
        for (int i = 1; i <= 6; i++) hit(p, i * 1000L);
        p.tap(5, H / 2, 6500);
        Practice.Summary s = p.summary();
        assertEquals(6, s.done);
        assertEquals(6, s.hits);
        assertEquals(1, s.misses);
        assertEquals(5, s.hitsBySize[0]);
        assertEquals(1, s.doneBySize[1]);
        assertEquals(Practice.Advice.TOO_SHORT, practice().summary().advice);
    }

    @Test
    public void adviceFollowsTheProblem() {
        // {reached?, far misses, near misses, hit?} for every target
        assertEquals(Practice.Advice.CALIBRATE, round(false, 0, 0, false));
        assertEquals(Practice.Advice.BLINK_SHORTER, round(true, 0, 0, false));
        assertEquals(Practice.Advice.BLINK_LONGER, round(true, 1, 0, true));
        assertEquals(Practice.Advice.MAGNET, round(true, 0, 1, true));
        assertEquals(Practice.Advice.GOOD, round(true, 0, 0, true));
        Practice p = practice();
        for (int i = 1; i <= Practice.TOTAL; i++) hit(p, i * 9000L);
        assertEquals(Practice.Advice.FASTER, p.summary().advice);
    }

    static Practice.Advice round(boolean reach, int far, int near, boolean click) {
        Practice p = practice();
        long t = 0;
        while (!p.finished()) {
            float[] r = p.target();
            float cx = (r[0] + r[2]) / 2, cy = (r[1] + r[3]) / 2;
            t += 1000;
            if (reach) p.cursor(cx, cy, t);
            for (int i = 0; i < far; i++) p.tap(cx, cy > H / 2 ? 5 : H - 5, t);
            for (int i = 0; i < near; i++) p.tap(cx, cy > H / 2 ? r[1] - 9 : r[3] + 9, t);
            if (click) p.tap(cx, cy, t += 1000);
            else p.cursor(-999, -999, t += Practice.LIMIT_MS);
        }
        return p.summary().advice;
    }
}
