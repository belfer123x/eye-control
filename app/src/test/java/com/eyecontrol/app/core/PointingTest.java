package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/** Hard cases for the pointing chain: calibration, magnet, dead zone, filter, face features. */
public class PointingTest {
    static final int W = 1080, H = 2340;
    static final double DT = 1 / 30.0;
    /** Head {yaw, pitch} at each calibration dot. */
    static final float[][] POSE = {{0, 0.3f}, {-0.12f, 0.3f}, {0.08f, 0.3f}, {0, 0.24f}, {0, 0.38f}};

    // ---------------------------------------------------------------- Calibrator

    static double feed(Calibrator c, double t, double seconds) {
        for (double end = t + seconds; t < end && c.isRunning(); t += DT) {
            float[] p = POSE[c.target()];
            c.update(t, p[0], p[1], true);
        }
        return t;
    }

    @Test
    public void calibrationSurvivesALostFace() {
        Calibrator c = new Calibrator();
        c.begin(0);
        double t = feed(c, 0, 3); // dot 0 done, dot 1 shown for 0.8 s
        assertEquals(1, c.target());
        t += 4;                   // no face for 4 s
        t = feed(c, t, 0.5);
        assertEquals("the same dot is still shown", 1, c.target());
        assertTrue("its timer started over", c.settleProgress(t) < 0.6f);
        feed(c, t, 60);
        assertTrue(c.isDone());
        assertNotNull(c.result());
        assertEquals(0.42f / 0.12f, c.result().left, 0.05f);
    }

    @Test
    public void calibrationWaitsForEnoughFrames() {
        Calibrator c = new Calibrator();
        c.begin(0);
        for (double t = 0; t < 60 && c.isRunning(); t += 0.3) { // very slow camera: 3 frames per dot
            float[] p = POSE[c.target()];
            c.update(t, p[0], p[1], true);
        }
        assertTrue(c.isDone());
        assertNotNull(c.result());
    }

    @Test
    public void calibrationAlwaysEnds() {
        Calibrator closedEyes = new Calibrator();
        closedEyes.begin(0);
        double t = 0;
        for (; t < 60 && closedEyes.isRunning(); t += DT) closedEyes.update(t, 0, 0, false);
        assertTrue("" + t, closedEyes.isDone() && t < 10);
        assertNull(closedEyes.result());
        Calibrator flicker = new Calibrator();
        flicker.begin(0);
        for (t = 0; t < 60 && flicker.isRunning(); t += 0.5) flicker.update(t, 0, 0, true);
        assertTrue("" + t, flicker.isDone() && t < 10);
        assertNull(flicker.result());
        flicker.begin(100);
        feed(flicker, 100, 60);
        assertNotNull("works again after a failure", flicker.result());
    }

    @Test
    public void aGlanceAwayOrNaNDoesNotRuinCalibration() {
        Calibrator c = new Calibrator();
        c.begin(0);
        int n = 0;
        for (double t = 0; t < 60 && c.isRunning(); t += DT, n++) {
            float[] p = POSE[c.target()];
            boolean away = n % 10 < 3; // 30% of the frames look somewhere else
            c.update(t, n % 10 == 5 ? Float.NaN : p[0] + (away ? 0.5f : 0), p[1] - (away ? 0.4f : 0), true);
        }
        Calibrator.Gains g = c.result();
        assertNotNull(g);
        assertEquals(0.42f / 0.12f, g.left, 0.05f);
        assertEquals(0.42f / 0.08f, g.right, 0.05f);
        assertEquals(0.42f / 0.06f, g.up, 0.05f);
        assertEquals(0.42f / 0.08f, g.down, 0.05f);
    }

    @Test
    public void gainsStayInASaneRange() {
        Calibrator c = new Calibrator();
        c.begin(0);
        float[][] pose = {{0, 0}, {-0.013f, 0}, {0.9f, 0}, {0, -0.013f}, {0, 0.9f}};
        for (double t = 0; t < 60 && c.isRunning(); t += DT) {
            float[] p = pose[c.target()];
            c.update(t, p[0], p[1], true);
        }
        Calibrator.Gains g = c.result();
        assertEquals(Calibrator.MAX_GAIN, g.left, 0f);
        assertEquals(Calibrator.MIN_GAIN, g.right, 0f);
        assertEquals(Calibrator.MAX_GAIN, g.up, 0f);
        assertEquals(Calibrator.MIN_GAIN, g.down, 0f);
    }

    // ---------------------------------------------------------------- OneEuroFilter

    @Test
    public void filterIgnoresBrokenSamples() {
        OneEuroFilter f = new OneEuroFilter(1, 0.01);
        for (int i = 0; i < 30; i++) f.filter(i * DT, 100);
        assertEquals(100, f.filter(30 * DT, Double.NaN), 0);
        assertEquals(100, f.filter(Double.NaN, 900), 0);
        assertEquals(100, f.filter(30 * DT, Double.POSITIVE_INFINITY), 0);
        assertEquals("same time twice", 100, f.filter(29 * DT, 900), 0);
        assertEquals("a late frame", 100, f.filter(27 * DT, 900), 0);
        assertEquals(100, f.filter(31 * DT, 100), 1e-9);
    }

    @Test
    public void filterStartsOverAfterAGapOrClockReset() {
        OneEuroFilter f = new OneEuroFilter(1, 0.01);
        for (int i = 0; i < 30; i++) f.filter(i * DT, 100 + i * 20);
        assertEquals("after a gap", 300, f.filter(5, 300), 0);
        assertEquals("no old speed left", 300, f.filter(5 + DT, 300), 1e-9);
        assertEquals("clock went back", 50, f.filter(1, 50), 0);
        assertTrue(f.filter(1 + DT, 60) > 50);
    }

    // ---------------------------------------------------------------- Face

    @Test
    public void faceFeaturesNeverCrashOrReturnNaN() {
        SyntheticFace ok = new SyntheticFace();
        float[] nan = new float[Face.NUM_LANDMARKS];
        java.util.Arrays.fill(nan, Float.NaN);
        float[][][] faces = {
            {null, null}, {new float[0], new float[0]}, {new float[10], new float[478]},
            {new float[478], new float[478]}, {nan, nan},
            {java.util.Arrays.copyOf(ok.x, 468), java.util.Arrays.copyOf(ok.y, 468)}, // no irises
        };
        Map<String, Float> partial = new HashMap<>();
        partial.put("eyeBlinkRight", 0.9f);
        partial.put("eyeBlinkLeft", null);
        partial.put("jawOpen", Float.NaN);
        for (float[][] f : faces) {
            for (float[] r : new float[][] {Face.head(f[0], f[1]), Face.gaze(f[0], f[1]),
                    Face.eyeOpenness(f[0], f[1]), Face.blinkScores(f[0], f[1], partial)}) {
                assertTrue(Math.abs(r[0]) < 10 && Math.abs(r[1]) < 10); // false for NaN
            }
            assertEquals("a broken eye is not a blink", 0f, Face.blinkScores(f[0], f[1], null)[0], 0.3f);
        }
        assertFalse(Face.usable(nan, nan));
        assertFalse(Face.usable(new float[478], new float[478]));
        assertTrue(Face.usable(ok.x, ok.y));
        assertEquals(0f, Face.blend(partial, "jawOpen"), 0f);
        partial.put("eyeBlinkLeft", Float.NaN);
        assertEquals(Face.blinkScores(ok.x, ok.y, null)[1], Face.blinkScores(ok.x, ok.y, partial)[1], 0f);
    }

    // ---------------------------------------------------------------- Stabilizer

    @Test
    public void leavingTheDeadZoneDoesNotJump() {
        Stabilizer st = new Stabilizer(16);
        st.update(0, 500, 500);
        float prev = 500, biggest = 0;
        for (int i = 1; i <= 60; i++) { // slow move, 2 px per frame
            float x = 500 + i * 2;
            float p = st.update(i * DT, x, 500)[0];
            biggest = Math.max(biggest, Math.abs(p - prev));
            assertTrue("never goes back", p >= prev);
            prev = p;
        }
        assertTrue("biggest step " + biggest, biggest < 10); // was 18: the whole dead zone at once
        assertEquals("caught up", 620, prev, 0.5f);
        float[] rest = null;
        for (int i = 61; i < 120; i++) {
            float[] p = st.update(i * DT, 620 + (i % 2) * 3, 500);
            if (!st.isMoving()) {
                if (rest == null) rest = p;
                assertEquals("perfectly still", rest[0], p[0], 0f);
            }
        }
        assertNotNull(rest);
    }

    @Test
    public void quickMoveIsNotHeldBack() {
        Stabilizer st = new Stabilizer(16);
        st.update(0, 500, 500);
        assertEquals(900, st.update(DT, 900, 500)[0], 16);
    }

    @Test
    public void stabilizerIgnoresNaN() {
        Stabilizer st = new Stabilizer(16);
        st.update(0, 500, 500);
        assertEquals(500, st.update(DT, Float.NaN, 500)[0], 0f);
        assertEquals(500, st.update(Double.NaN, 900, 500)[0], 0f);
        assertEquals(500, st.update(2 * DT, 503, 500)[0], 0f);
        float[] p = null;
        for (int i = 3; i < 40; i++) p = st.update(i * DT, 700, 500);
        assertEquals(700, p[0], 1f);
    }

    // ---------------------------------------------------------------- Snapper

    static Snapper snapper(float[]... rects) {
        Snapper s = new Snapper();
        s.setTargets(new ArrayList<>(java.util.Arrays.asList(rects)));
        return s;
    }

    /** Moves in small steps and returns the biggest step of the shown cursor. */
    static float glide(Snapper s, float x0, float y0, float x1, float y1, float step) {
        int n = Math.max(1, Math.round((float) Math.hypot(x1 - x0, y1 - y0) / step));
        float[] prev = s.apply(x0, y0, W, H);
        float biggest = 0;
        for (int i = 1; i <= n; i++) {
            float[] p = s.apply(x0 + (x1 - x0) * i / n, y0 + (y1 - y0) * i / n, W, H);
            biggest = Math.max(biggest, (float) Math.hypot(p[0] - prev[0], p[1] - prev[1]));
            prev = p;
        }
        return biggest;
    }

    @Test
    public void targetUnderTheCursorBeatsTheOldNeighbor() {
        Snapper s = snapper(new float[] {300, 300, 360, 360}, new float[] {370, 300, 430, 360});
        s.apply(330, 330, W, H);
        glide(s, 330, 330, 385, 330, 2); // now 15 px inside the second one
        float[] p = null;
        for (int i = 0; i < 30; i++) p = s.apply(385, 330, W, H);
        assertTrue("pulled to the target it is on: " + p[0], p[0] > 385);
    }

    @Test
    public void buttonInsideARowWins() {
        float[] row = {0, 300, 1080, 420}, button = {900, 330, 980, 390};
        for (Snapper s : new Snapper[] {snapper(row, button), snapper(button, row)}) {
            glide(s, 600, 400, 910, 380, 3);
            float[] p = null;
            for (int i = 0; i < 30; i++) p = s.apply(910, 380, W, H);
            assertTrue(p[0] > 925 && p[1] < 372);
            for (int i = 0; i < 30; i++) p = s.apply(600, 380, W, H);
            assertEquals("the row leaves x free", 600, p[0], 0.01f);
        }
    }

    @Test
    public void clickableBackgroundDoesNotTurnTheMagnetOff() {
        Snapper s = snapper(new float[] {0, 0, W, H}, new float[] {400, 400, 480, 460});
        float[] p = s.apply(380, 380, W, H); // next to the button, on the background
        assertTrue("" + p[0], p[0] > 385 && p[1] > 385);
        for (int i = 0; i < 30; i++) p = s.apply(800, 1500, W, H);
        assertEquals(800, p[0], 0f);
        assertEquals(1500, p[1], 0f);
    }

    @Test
    public void shownCursorNeverJumps() {
        float[] a = {300, 300, 400, 400}, b = {400, 300, 500, 400}, row = {0, 280, 1080, 420};
        for (Snapper s : new Snapper[] {snapper(a, b), snapper(a, b, row), snapper(a)}) {
            // through the radius edge, over both buttons and out again: 3 px steps
            assertTrue(glide(s, 100, 350, 800, 350, 3) < 14);
            assertTrue(glide(s, 800, 350, 100, 390, 3) < 14);
        }
    }

    @Test
    public void noFlickerOnTheBorderOfTwoButtons() {
        Snapper s = snapper(new float[] {300, 300, 400, 400}, new float[] {400, 300, 500, 400});
        glide(s, 350, 350, 399, 350, 2);
        for (int i = 0; i < 60; i++) {
            float[] p = s.apply(400 + (i % 2 == 0 ? 3 : -3), 350, W, H);
            if (i > 30) assertTrue("stays on the first: " + p[0], p[0] < 385);
        }
    }

    @Test
    public void newTargetsGlideAndBrokenOnesAreIgnored() {
        Snapper s = snapper(null, new float[] {1, 2}, new float[] {500, 500, 500, 600},
                new float[] {600, 600, 500, 700}, new float[] {Float.NaN, 0, 900, 900});
        assertEquals(0, s.targetCount());
        assertEquals(505, s.apply(505, 550, W, H)[0], 0f);
        s.setTargets(new ArrayList<>(List.of(new float[] {500, 500, 600, 600})));
        float[] p = s.apply(505, 550, W, H);
        assertTrue("starts gently: " + p[0], p[0] > 505 && p[0] < 512);
        for (int i = 0; i < 30; i++) p = s.apply(505, 550, W, H);
        assertEquals(532, p[0], 0.1f);
        assertEquals("NaN keeps the last place", 532, s.apply(Float.NaN, 550, W, H)[0], 0.1f);
        s.setTargets(null);
        for (int i = 0; i < 30; i++) p = s.apply(505, 550, W, H);
        assertEquals(505, p[0], 0f);
    }

    @Test
    public void fastWithManyTargets() {
        List<float[]> many = new ArrayList<>();
        for (int i = 0; i < 600; i++) many.add(new float[] {i % 20 * 54, i / 20 * 78, i % 20 * 54 + 50, i / 20 * 78 + 70});
        Snapper s = new Snapper();
        s.setTargets(many);
        long start = System.nanoTime();
        for (int i = 0; i < 20000; i++) s.apply(i % W, i * 7 % H, W, H);
        double us = (System.nanoTime() - start) / 20000 / 1000.0;
        assertTrue(us + " microseconds per frame", us < 500);
    }
}
