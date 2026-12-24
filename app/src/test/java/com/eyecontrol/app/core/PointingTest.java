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
}
