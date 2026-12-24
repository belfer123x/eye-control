package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.Test;

/**
 * Cursor movement and calibration under phone-like conditions: landmark noise,
 * uneven / dropped frames, rotation, lost face, odd values.
 */
public class CursorTest {
    static final int W = 1080, H = 2340;
    /** Face size like a phone held at arm's length: ~110 px between the outer eye corners. */
    static final double SCALE = 0.6;

    // ---------------------------------------------------------------- helpers

    /** Synthetic face scaled to SCALE, plus independent gaussian pixel noise on every landmark. */
    static float[][] face(double yaw, double pitch, double noisePx, Random rnd) {
        SyntheticFace f = SyntheticFace.head(yaw, pitch);
        float[] x = new float[f.x.length], y = new float[f.y.length];
        for (int i = 0; i < x.length; i++) {
            x[i] = (float) (240 + (f.x[i] - 240) * SCALE + (noisePx > 0 ? rnd.nextGaussian() * noisePx : 0));
            y[i] = (float) (320 + (f.y[i] - 320) * SCALE + (noisePx > 0 ? rnd.nextGaussian() * noisePx : 0));
        }
        return new float[][] {x, y};
    }

    static Map<String, Float> eyes(float closed) {
        Map<String, Float> m = new HashMap<>();
        m.put("eyeBlinkRight", closed);
        m.put("eyeBlinkLeft", closed);
        return m;
    }

    static class Sim {
        final Controller c;
        final Random rnd = new Random(11);
        double t = 0, fps = 30, noise = 0, frameJitter = 0;
        int w = W, h = H;
        final List<Controller.Action> actions = new ArrayList<>();
        Controller.Output last;
        /** Total cursor travel and max frame step since the last resetPath(). */
        double path, maxStep;

        Sim(Controller.Config cfg) {
            cfg.snap = false;
            c = new Controller(cfg);
        }

        Sim() {
            this(new Controller.Config());
        }

        Controller.Output frame(double yaw, double pitch, float closed) {
            float[][] f = face(yaw, pitch, noise, rnd);
            Controller.Output o = c.update(t, f[0], f[1], eyes(closed), w, h);
            note(o);
            t += (1 + frameJitter * (rnd.nextDouble() - 0.5)) / fps;
            return o;
        }

        void note(Controller.Output o) {
            if (last != null) {
                double d = Math.hypot(o.x - last.x, o.y - last.y);
                path += d;
                maxStep = Math.max(maxStep, d);
            }
            last = o;
            actions.addAll(o.actions);
        }

        void run(double seconds, double yaw, double pitch) {
            for (int i = 0; i < Math.round(seconds * fps); i++) frame(yaw, pitch, 0.05f);
        }

        /** Turn the head smoothly from (y0,p0) to (y1,p1) over `seconds`. */
        void turn(double seconds, double y0, double p0, double y1, double p1) {
            int n = (int) Math.round(seconds * fps);
            for (int i = 1; i <= n; i++) frame(y0 + (y1 - y0) * i / n, p0 + (p1 - p0) * i / n, 0.05f);
        }

        void resetPath() {
            path = 0;
            maxStep = 0;
        }

        List<Controller.ActionType> types() {
            List<Controller.ActionType> out = new ArrayList<>();
            for (Controller.Action a : actions) out.add(a.type);
            return out;
        }

        /** Run the 5-dot calibration, pointing at each dot with poses[dot]. */
        void calibrate(double[][] poses) {
            c.startCalibration(t);
            int guard = 0;
            int i = 0;
            while (c.isCalibrating() && guard++ < 5000) {
                frame(poses[i][0], poses[i][1], 0.05f);
                if (last.calibIndex >= 0) i = last.calibIndex;
            }
        }
    }

    static void assertFinite(String what, Controller.Output o) {
        assertTrue(what + ": " + o.x + "," + o.y, Float.isFinite(o.x) && Float.isFinite(o.y));
    }

    // ---------------------------------------------------------------- jitter at rest

    @Test
    public void restingHeadKeepsCursorStillWithLandmarkNoise() {
        for (double noise : new double[] {0.5, 1.0, 1.5}) {
            Sim s = new Sim();
            s.noise = noise;
            s.frameJitter = 0.4;
            s.run(2, 0, 0);       // centering + settling in
            s.resetPath();
            s.run(20, 0, 0);      // just looking at the screen
            assertTrue("noise " + noise + ": cursor wandered " + Math.round(s.path) + " px in 20 s at rest",
                    s.path < 15);
        }
    }

    @Test
    public void restingAfterAMoveStaysStill() {
        Sim s = new Sim();
        s.noise = 1.0;
        s.run(1, 0, 0);
        s.turn(0.3, 0, 0, 4, 3);
        s.run(1.5, 4, 3);
        s.resetPath();
        s.run(10, 4, 3);
        assertTrue("wandered " + Math.round(s.path) + " px", s.path < 15);
    }

    @Test
    public void cameraGettingNoisierDoesNotShakeTheCursorForGood() {
        // e.g. the room gets darker: the noise looks like movement at first, but the cursor
        // must learn it and come to rest again
        for (double factor : new double[] {2, 3}) {
            Sim s = new Sim();
            s.noise = 0.3;
            s.run(10, 0, 0);
            s.noise = 0.3 * factor;
            s.run(4, 0, 0);
            s.resetPath();
            s.run(5, 0, 0);
            assertTrue("noise x" + factor + ": wandered " + Math.round(s.path) + " px", s.path < 15);
        }
    }

    @Test
    public void restingAfterACalibrationStaysStill() {
        // a new calibration changes the noise in pixels: the cursor must still come to rest
        for (double noise : new double[] {0.5, 1.0}) {
            Sim s = new Sim();
            s.noise = noise;
            s.run(3, 0, 0);
            s.calibrate(new double[][] {{0, 0}, {-6, 0}, {6, 0}, {0, -5}, {0, 5}});
            assertTrue(s.types().toString(), s.types().contains(Controller.ActionType.CALIBRATED));
            s.turn(0.5, 0, 5, 0, 0);
            s.run(2, 0, 0);
            s.resetPath();
            s.run(5, 0, 0);
            assertTrue("noise " + noise + ": wandered " + Math.round(s.path) + " px", s.path < 15);
        }
    }

    @Test
    public void draggingTheSmoothingSliderDoesNotJumpTheCursor() {
        Controller.Config cfg = new Controller.Config();
        Sim s = new Sim(cfg);
        s.noise = 0.5;
        s.run(2, 0, 0);
        s.resetPath();
        for (int i = 0; i < 30; i++) {           // slider dragged for a second
            cfg.smoothing = 0.5f + i / 60f;
            s.run(1 / s.fps, 0, 0);
        }
        assertTrue("cursor moved " + Math.round(s.path) + " px while the slider moved", s.path < 10);
    }

    @Test
    public void raisingSensitivityDoesNotMakeTheRestingCursorWander() {
        Controller.Config cfg = new Controller.Config();
        Sim s = new Sim(cfg);
        s.noise = 0.5;
        s.run(12, 0, 0);          // long enough to know the noise well
        cfg.sensitivity = 2.2f;   // slider moved up
        s.run(1, 0, 0);
        s.resetPath();
        s.run(10, 0, 0);
        assertTrue("wandered " + Math.round(s.path) + " px", s.path < 15);
    }

    @Test
    public void reloadingTheSameSettingsKeepsTheCursorStill() {
        // the service reloads all settings (with a new but equal Gains object) on every slider change
        Controller.Config cfg = new Controller.Config();
        cfg.gains = new Calibrator.Gains(6f, 6f, 8f, 8f);
        Sim s = new Sim(cfg);
        s.noise = 0.5;
        s.run(12, 0, 0);
        s.resetPath();
        for (int i = 0; i < 10; i++) {
            cfg.gains = new Calibrator.Gains(6f, 6f, 8f, 8f);
            s.run(1, 0, 0);
        }
        assertTrue("wandered " + Math.round(s.path) + " px", s.path < 15);
    }

    @Test
    public void changingDwellTimeTakesEffect() {
        Controller.Config cfg = new Controller.Config();
        cfg.dwellClicks = true;
        cfg.blinkClicks = false;
        Sim s = new Sim(cfg);
        s.run(1, 0, 0);
        cfg.dwellSeconds = 3.0;                  // changed in the settings while running
        s.turn(0.3, 0, 0, 6, 0);
        s.run(2.0, 6, 0);                        // 2 s < 3 s: no tap yet
        assertFalse(s.types().toString(), s.types().contains(Controller.ActionType.TAP));
        s.run(1.5, 6, 0);
        assertTrue(s.types().toString(), s.types().contains(Controller.ActionType.TAP));
    }

    // ---------------------------------------------------------------- moving

    @Test
    public void movesLandNearWhereTheHeadPointsWithNoise() {
        Random targets = new Random(4);
        Sim ideal = new Sim();
        Sim s = new Sim();
        s.noise = 0.5;
        s.frameJitter = 0.4;
        ideal.run(1, 0, 0);
        s.run(1, 0, 0);
        double py = 0, pp = 0, err = 0;
        int n = 8;
        for (int k = 0; k < n; k++) {
            double yaw = -7 + 14 * targets.nextDouble(), pitch = -6 + 12 * targets.nextDouble();
            ideal.run(2, yaw, pitch);
            s.turn(0.3, py, pp, yaw, pitch);
            s.run(1.6, yaw, pitch);
            s.resetPath();
            s.run(0.5, yaw, pitch);
            assertTrue("move " + k + ": still moving " + Math.round(s.path) + " px after stopping", s.path < 8);
            err += Math.hypot(s.last.x - ideal.last.x, s.last.y - ideal.last.y);
            py = yaw;
            pp = pitch;
        }
        assertTrue("average miss " + Math.round(err / n) + " px", err / n < 60);
    }

    @Test
    public void bigMoveIsQuick() {
        Sim s = new Sim();
        s.noise = 1.0;
        s.run(2, 0, 0);
        double t0 = s.t;
        s.turn(0.25, 0, 0, 8, 6);
        while (s.t - t0 < 2 && s.last.x < W * 0.85) s.run(1 / s.fps, 8, 6);
        assertTrue("took " + (s.t - t0) + " s", s.t - t0 < 0.6);
    }

    @Test
    public void horizontalTurnDoesNotDragTheCursorDown() {
        Sim s = new Sim();
        s.run(1, 0, 0);
        for (double yaw : new double[] {-9, 9}) {
            s.turn(0.3, 0, 0, yaw, 0);
            s.run(1, yaw, 0);
            assertTrue("yaw " + yaw + ": x " + s.last.x, yaw > 0 ? s.last.x > W - 40 : s.last.x < 40);
            assertEquals("yaw " + yaw + ": cursor should stay on the middle row", H / 2f, s.last.y, 25);
            s.turn(0.3, yaw, 0, 0, 0);
            s.run(1, 0, 0);
        }
    }

    @Test
    public void reachesAllEdgesAndCornersWithNoise() {
        double[][] calPoses = {{0, 0}, {-6, 0}, {6, 0}, {0, -5}, {0, 5}};
        for (boolean calibrated : new boolean[] {false, true}) {
            Sim s = new Sim();
            s.noise = 1.0;
            s.run(1, 0, 0);
            double ry = 10.5, rp = 8.5; // a bit past the default range
            if (calibrated) {
                s.calibrate(calPoses);
                assertTrue(s.types().toString(), s.types().contains(Controller.ActionType.CALIBRATED));
                s.run(1, 0, 0); // recenter after the dots
                ry = 8;   // ~30% past the dots (the gains carry some noise)
                rp = 6.5;
            }
            double[][] goals = {{-ry, 0}, {ry, 0}, {0, -rp}, {0, rp}, {-ry, -rp}, {ry, -rp}, {-ry, rp}, {ry, rp}};
            for (double[] g : goals) {
                s.turn(0.3, 0, 0, g[0], g[1]);
                s.run(1.5, g[0], g[1]);
                String m = (calibrated ? "calibrated " : "") + "head " + g[0] + "," + g[1] + " -> " + s.last.x + "," + s.last.y;
                if (g[0] < 0) assertEquals(m, 0, s.last.x, 0.5);
                if (g[0] > 0) assertEquals(m, W - 1, s.last.x, 0.5);
                if (g[1] < 0) assertEquals(m, 0, s.last.y, 0.5);
                if (g[1] > 0) assertEquals(m, H - 1, s.last.y, 0.5);
                s.turn(0.3, g[0], g[1], 0, 0);
                s.run(1, 0, 0);
            }
        }
    }

    // ---------------------------------------------------------------- frame timing and odd input

    @Test
    public void oddTimestampsKeepWorking() {
        Sim s = new Sim();
        s.noise = 0.5;
        s.run(1, 0, 0);
        float[][] f = face(5, 0, 0.5, s.rnd);
        for (int i = 0; i < 5; i++) s.note(s.c.update(s.t, f[0], f[1], eyes(0.05f), W, H)); // same timestamp
        assertFinite("same timestamp", s.last);
        s.note(s.c.update(s.t - 0.5, f[0], f[1], eyes(0.05f), W, H));                    // goes backwards
        assertFinite("backwards", s.last);
        s.t += 3;                                                                        // 3 s of dropped frames
        s.run(1.5, 6, 0);
        assertFinite("after a gap", s.last);
        assertTrue("still follows the head: " + s.last.x, s.last.x > W * 0.8);
    }

    @Test
    public void badLandmarksDoNotBreakTheCursor() {
        Sim s = new Sim();
        s.run(0.1, 0, 0); // a few centering frames
        float[][] f = face(0, 0, 0, null);
        f[0][Face.NOSE_TIP] = Float.NaN;
        s.note(s.c.update(s.t, f[0], f[1], eyes(0.05f), W, H)); // NaN while centering
        s.t += 1 / 30.0;
        s.run(1, 0, 0);
        assertFinite("after NaN while centering", s.last);
        assertEquals(W / 2f, s.last.x, 5);
        assertEquals(H / 2f, s.last.y, 5);

        float[][] g = face(0, 0, 0, null);
        g[1][Face.R_EYE_OUT] = Float.POSITIVE_INFINITY;
        s.note(s.c.update(s.t, g[0], g[1], eyes(0.05f), W, H)); // Infinity while moving
        s.t += 1 / 30.0;
        float[][] d = face(0, 0, 0, null);                       // both eye corners on one point
        d[0][Face.L_EYE_OUT] = d[0][Face.R_EYE_OUT];
        d[1][Face.L_EYE_OUT] = d[1][Face.R_EYE_OUT];
        s.note(s.c.update(s.t, d[0], d[1], eyes(0.05f), W, H));
        s.t += 1 / 30.0;
        assertFinite("after bad frames", s.last);
        assertEquals("a bad frame doesn't move the cursor", H / 2f, s.last.y, 5);
        s.turn(0.3, 0, 0, 6, 0);
        s.run(1, 6, 0);
        assertFinite("later", s.last);
        assertTrue("still follows the head: " + s.last.x, s.last.x > W * 0.8);
    }

    @Test
    public void rotatingTheScreenRecentersAndKeepsTheCursorOnIt() {
        // The camera moves to another side of the screen, so the old "straight ahead" is
        // wrong: the cursor waits in the middle of the new screen while it centers again.
        Sim s = new Sim();
        s.noise = 0.5;
        s.run(1, 0, 0);
        s.turn(0.3, 0, 0, 5, 5);
        s.run(1.5, 5, 5);
        assertTrue(s.last.y > H * 0.75);
        s.w = H;                                // rotate to landscape
        s.h = W;
        for (int i = 0; i < 60; i++) {
            s.frame(5, 5, 0.05f);
            assertTrue("x on screen: " + s.last.x, s.last.x >= 0 && s.last.x <= s.w - 1);
            assertTrue("y on screen: " + s.last.y, s.last.y >= 0 && s.last.y <= s.h - 1);
        }
        long centered = s.types().stream().filter(a -> a == Controller.ActionType.CENTERED).count();
        assertEquals(s.types().toString(), 2, centered);
        assertEquals("middle of the new screen (x)", s.w / 2f, s.last.x, s.w * 0.05f);
        assertEquals("middle of the new screen (y)", s.h / 2f, s.last.y, s.h * 0.05f);
        s.turn(0.3, 5, 5, 12, 5);               // and it follows the head from there
        s.run(1, 12, 5);
        assertTrue("follows the head: " + s.last.x, s.last.x > s.w * 0.75);
        // rotated while paused (eyes closed long): the cursor must still be on the screen
        s.turn(0.3, 12, 5, 5, 5);
        s.run(1.5, 5, 5);
        for (int i = 0; i < 60; i++) s.frame(5, 5, 0.95f);
        s.run(0.5, 5, 5);
        assertTrue(s.c.isPaused());
        s.w = W;
        s.h = H;
        s.run(0.2, 5, 5);
        assertTrue("x on screen while paused: " + s.last.x, s.last.x <= W - 1);
        assertTrue("y on screen while paused: " + s.last.y, s.last.y <= H - 1);
        assertTrue("still paused", s.c.isPaused());
        Controller.Output nf = s.c.noFace(W, H);
        assertTrue("noFace on screen: " + nf.x + "," + nf.y, nf.x <= W - 1 && nf.y <= H - 1);
    }

    // ---------------------------------------------------------------- calibration

    static final double[][] POSES = {{0, 0}, {-7, 0}, {7, 0}, {0, -6}, {0, 6}};

    @Test
    public void calibrationSurvivesLosingTheFaceAtADot() {
        Sim s = new Sim();
        s.noise = 0.5;
        s.run(1, 0, 0);
        s.c.startCalibration(s.t);
        int i = 0, guard = 0;
        boolean lost = false;
        while (s.c.isCalibrating() && guard++ < 5000) {
            // at the right dot the head turns too far and the camera loses the face for 2 s
            if (i == 2 && !lost && s.last.calibProgress > 0.5) {
                lost = true;
                for (int k = 0; k < 60; k++) {
                    s.c.noFace(W, H); // (the service may not even call this)
                    s.t += 1 / 30.0;
                }
            }
            s.frame(POSES[i][0], POSES[i][1], 0.05f);
            if (s.last.calibIndex >= 0) i = s.last.calibIndex;
        }
        assertTrue(lost);
        assertTrue(s.types().toString(), s.types().contains(Controller.ActionType.CALIBRATED));
    }

    @Test
    public void calibrationWorksAtLowFrameRateWithBlinks() {
        Sim s = new Sim();
        s.fps = 10;
        s.noise = 0.5;
        s.run(1, 0, 0);
        s.c.startCalibration(s.t);
        int i = 0, guard = 0;
        boolean[] blinked = new boolean[5];
        while (s.c.isCalibrating() && guard++ < 2000) {
            if (s.last.calibIndex >= 0 && s.last.calibProgress >= 1 && !blinked[i]) {
                blinked[i] = true; // a normal blink just as the dot starts recording
                for (int k = 0; k < 3; k++) s.frame(POSES[i][0], POSES[i][1], 0.95f);
            }
            s.frame(POSES[i][0], POSES[i][1], 0.05f);
            if (s.last.calibIndex >= 0) i = s.last.calibIndex;
        }
        assertTrue(s.types().toString(), s.types().contains(Controller.ActionType.CALIBRATED));
    }

    @Test
    public void calibrationRejectsEyesOnlyPointing() {
        // the user follows the dots with their eyes and the head moves only ~1.7 degrees:
        // that would make the cursor several times more sensitive (and jittery)
        Sim s = new Sim();
        s.run(1, 0, 0);
        s.calibrate(new double[][] {{0, 0}, {-1.7, 0}, {1.7, 0}, {0, -1.7}, {0, 1.7}});
        assertTrue(s.types().toString(), s.types().contains(Controller.ActionType.CALIBRATION_FAILED));
        assertTrue(s.c.config.gains == null);
    }

    @Test
    public void calibratedGainsStayReasonable() {
        Calibrator c = new Calibrator();
        c.begin(0);
        double t = 0;
        // one dot barely moved (2.2 deg), the others normally
        double[][] pose = {{0, 0}, {-8, 0}, {2.2, 0}, {0, -6}, {0, 6}};
        while (c.isRunning()) {
            SyntheticFace f = SyntheticFace.head(pose[c.target()][0], pose[c.target()][1]);
            float[] h = Face.head(f.x, f.y);
            c.update(t, h[0], h[1], true);
            t += 1 / 30.0;
        }
        Calibrator.Gains g = c.result();
        assertTrue(g != null);
        assertTrue("right gain " + g, g.right <= Controller.HEAD_GAIN_X * Calibrator.MAX_GAIN_RATIO + 1e-3);
    }

    @Test
    public void recenterDuringCalibrationStillCalibrates() {
        Sim s = new Sim();
        s.run(1, 0, 0);
        s.c.startCalibration(s.t);
        int i = 0, guard = 0;
        boolean recentered = false;
        while (s.c.isCalibrating() && guard++ < 5000) {
            if (i == 1 && !recentered && s.last.calibProgress >= 1) {
                s.c.requestCenter();
                recentered = true;
            }
            s.frame(POSES[i][0], POSES[i][1], 0.05f);
            if (s.last.calibIndex >= 0) i = s.last.calibIndex;
        }
        assertTrue(s.types().toString(), s.types().contains(Controller.ActionType.CALIBRATED));
        s.run(1, 0, 0);
        assertEquals(W / 2f, s.last.x, 10);
        assertEquals(H / 2f, s.last.y, 10);
    }
}
