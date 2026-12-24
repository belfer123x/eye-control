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

/** Unit tests for the pure logic. In Android Studio: right-click this file > Run. */
public class CoreTest {
    static final int W = 1080, H = 2340;
    static final double FPS = 30;

    // ---------------------------------------------------------------- Face

    @Test
    public void headFeaturesFollowRotation() {
        float[] c = Face.head(new SyntheticFace().x, new SyntheticFace().y);
        float[] right = Face.head(SyntheticFace.head(10, 0).x, SyntheticFace.head(10, 0).y);
        float[] left = Face.head(SyntheticFace.head(-10, 0).x, SyntheticFace.head(-10, 0).y);
        float[] down = Face.head(SyntheticFace.head(0, 8).x, SyntheticFace.head(0, 8).y);
        assertEquals(0f, c[0], 1e-5f);
        assertTrue("turn right -> yaw up", right[0] > c[0] + 0.05f);
        assertTrue("turn left -> yaw down", left[0] < c[0] - 0.05f);
        assertTrue("tilt down -> pitch up", down[1] > c[1] + 0.03f);
    }

    @Test
    public void headFeaturesIgnoreTilt() {
        // rolling the whole image 15 degrees shouldn't change yaw much
        SyntheticFace f = SyntheticFace.head(8, 0);
        float[] rx = new float[f.x.length], ry = new float[f.y.length];
        double r = Math.toRadians(15);
        for (int i = 0; i < f.x.length; i++) {
            rx[i] = (float) (f.x[i] * Math.cos(r) - f.y[i] * Math.sin(r));
            ry[i] = (float) (f.x[i] * Math.sin(r) + f.y[i] * Math.cos(r));
        }
        assertEquals(Face.head(f.x, f.y)[0], Face.head(rx, ry)[0], 1e-4f);
        assertEquals(Face.head(f.x, f.y)[1], Face.head(rx, ry)[1], 1e-4f);
    }

    @Test
    public void gazeFollowsIris() {
        SyntheticFace f = new SyntheticFace(0, 0, 0.1, 0.05, 0.3);
        float[] g = Face.gaze(f.x, f.y);
        assertEquals(0.1f, g[0], 1e-4f);
        assertEquals(0.05f, g[1], 1e-4f);
    }

    @Test
    public void blinkScoresFromBlendshapesOrEyelids() {
        Map<String, Float> b = new HashMap<>();
        b.put("eyeBlinkRight", 0.9f);
        b.put("eyeBlinkLeft", 0.1f);
        SyntheticFace open = new SyntheticFace();
        float[] s = Face.blinkScores(open.x, open.y, b);
        // the image is mirrored, so MediaPipe's "right" is the user's left ({right, left} here)
        assertEquals(0.1f, s[0], 1e-6f);
        assertEquals(0.9f, s[1], 1e-6f);
        float[] so = Face.blinkScores(open.x, open.y, null);
        assertTrue(so[0] < 0.1f && so[1] < 0.1f);
        SyntheticFace shut = new SyntheticFace(0, 0, 0, 0, 0.04);
        float[] sc = Face.blinkScores(shut.x, shut.y, null);
        assertTrue(sc[0] > 0.9f && sc[1] > 0.9f);
    }

    // ---------------------------------------------------------------- Blinks

    /** steps: {seconds, right, left}. */
    static List<BlinkDetector.Event> blinks(BlinkDetector d, double[][] steps) {
        List<BlinkDetector.Event> out = new ArrayList<>();
        double t = 0;
        for (double[] s : steps) {
            for (int i = 0; i < Math.round(s[0] * FPS); i++) {
                out.addAll(d.update(t, (float) s[1], (float) s[2]));
                t += 1 / FPS;
            }
        }
        return out;
    }

    @Test
    public void quickBlinkDoesNothing() {
        assertTrue(blinks(new BlinkDetector(), new double[][] {{1, .05, .05}, {.15, .9, .9}, {1, .05, .05}}).isEmpty());
    }

    @Test
    public void longBlinkClicksOnce() {
        assertEquals(List.of(BlinkDetector.Event.CLICK),
                blinks(new BlinkDetector(), new double[][] {{1, .05, .05}, {.6, .9, .9}, {1, .05, .05}}));
    }

    @Test
    public void unevenBlinkIsStillOneClick() {
        assertEquals(List.of(BlinkDetector.Event.CLICK), blinks(new BlinkDetector(),
                new double[][] {{1, .05, .05}, {.1, .9, .2}, {.5, .9, .9}, {.1, .9, .2}, {1, .05, .05}}));
    }

    @Test
    public void winkIsWinkOnlyWhenEnabled() {
        double[][] wink = {{1, .05, .05}, {.5, .05, .9}, {1, .05, .05}};
        assertTrue(blinks(new BlinkDetector(), wink).isEmpty());
        BlinkDetector d = new BlinkDetector();
        d.winks = true;
        assertEquals(List.of(BlinkDetector.Event.WINK), blinks(d, wink));
    }

    @Test
    public void blinkLengthSetting() {
        BlinkDetector d = new BlinkDetector();
        d.minBlink = 0.7;
        double[][] half = {{1, .05, .05}, {.5, .9, .9}, {1, .05, .05}};
        assertTrue("0.5 s is too short when the setting is 0.7 s", blinks(d, half).isEmpty());
        assertEquals(List.of(BlinkDetector.Event.CLICK),
                blinks(d, new double[][] {{1, .05, .05}, {.9, .9, .9}, {1, .05, .05}}));
        assertTrue(d.pauseHold() >= 1.6);
    }

    @Test
    public void adaptsToLowerLidsWhenLookingDown() {
        BlinkDetector d = new BlinkDetector();
        // normal for 2 s with a few natural blinks, then lids drop to 0.40 (looking down) for 10 s
        List<BlinkDetector.Event> ev = blinks(d, new double[][] {
            {2, .08, .08}, {.12, .95, .95}, {2, .08, .08}, {.12, .95, .95}, {1, .08, .08},
            {10, .40, .40}});
        assertTrue("no clicks or pauses from lowered lids: " + ev, ev.isEmpty());
        assertFalse("cursor not stuck frozen", d.frozen(100));
        // a deliberate blink from the lowered position still clicks
        ev = blinks(d, new double[][] {{.6, .95, .95}, {.5, .40, .40}});
        assertEquals(List.of(BlinkDetector.Event.CLICK), ev);
    }

    @Test
    public void weakBlinkerStillClicks() {
        // this person's lids only reach 0.55 when closed
        BlinkDetector d = new BlinkDetector();
        List<BlinkDetector.Event> ev = blinks(d, new double[][] {
            {2, .05, .05}, {.12, .55, .55}, {2, .05, .05}, {.6, .55, .55}, {1, .05, .05}});
        assertEquals(List.of(BlinkDetector.Event.CLICK), ev);
    }

    @Test
    public void longCloseTogglesPauseOnce() {
        assertEquals(List.of(BlinkDetector.Event.TOGGLE_PAUSE),
                blinks(new BlinkDetector(), new double[][] {{1, .05, .05}, {2.5, .9, .9}, {1, .05, .05}}));
    }

    @Test
    public void frozenWhileClosing() {
        BlinkDetector d = new BlinkDetector();
        d.update(0, .05f, .05f);
        assertFalse(d.frozen(0));
        d.update(0.1, .45f, .45f);
        assertTrue(d.frozen(0.1));
        d.update(0.2, .9f, .9f);
        d.update(0.3, .05f, .05f);
        assertTrue(d.frozen(0.35));
        assertFalse(d.frozen(0.6));
    }

    // ---------------------------------------------------------------- Smoothing etc.

    @Test
    public void oneEuroReducesJitterAndFollowsJumps() {
        OneEuroFilter f = new OneEuroFilter(1.0, 0.004);
        Random rnd = new Random(1);
        double rawVar = 0, outVar = 0;
        int n = 0;
        for (int i = 0; i < 90; i++) {
            double raw = 500 + rnd.nextGaussian() * 15;
            double out = f.filter(i / FPS, raw);
            if (i >= 30) {
                rawVar += (raw - 500) * (raw - 500);
                outVar += (out - 500) * (out - 500);
                n++;
            }
        }
        assertTrue(Math.sqrt(outVar / n) < Math.sqrt(rawVar / n) / 2);
        double last = 0;
        for (int i = 90; i < 120; i++) last = f.filter(i / FPS, 1200);
        assertEquals(1200, last, 30);
    }

    @Test
    public void holdGestureFiresAfterHoldAndRepeats() {
        HoldGesture g = new HoldGesture(0.45f, 0.25f, 0.35, 0.9);
        int fires = 0;
        for (int i = 0; i < 60; i++) if (g.update(i / FPS, 0.7f)) fires++; // 2 s held
        assertEquals(2, fires); // at 0.35 s and 1.25 s
        g.update(2.1, 0.1f);
        assertFalse(g.isActive());
        assertFalse(g.update(2.2, 0.7f)); // new hold starts, no instant fire
    }

    @Test
    public void dwellClicksOnceUntilMoved() {
        DwellClicker d = new DwellClicker(1.0, 30);
        int clicks = 0;
        for (int i = 0; i < 90; i++) if (d.update(i / FPS, 500 + (i % 3), 500)) clicks++;
        assertEquals(1, clicks);
        d.update(3.0, 900, 500);
        boolean again = false;
        for (int i = 0; i < 40; i++) again |= d.update(3.0 + i / FPS, 900, 500);
        assertTrue(again);
    }

    @Test
    public void stabilizerHoldsStillButMovesSmoothly() {
        Stabilizer st = new Stabilizer(16);
        Random rnd = new Random(3);
        float[] first = st.update(0, 500, 500);
        float[] settled = null;
        for (int i = 1; i < 60; i++) {
            float[] p = st.update(i / FPS, 500 + (float) rnd.nextGaussian() * 4, 500 + (float) rnd.nextGaussian() * 4);
            // the first second it may ease onto the average (within the noise), then it is frozen
            assertEquals(first[0], p[0], 4f);
            assertEquals(first[1], p[1], 4f);
            if (i == 45) settled = p;
            if (i > 45) {
                assertEquals(settled[0], p[0], 0.01f);
                assertEquals(settled[1], p[1], 0.01f);
            }
        }
        // slow steady move: positions follow with no jump bigger than the step
        float prev = 500;
        for (int i = 60; i < 120; i++) {
            float x = 500 + (i - 60) * 3f;
            float[] p = st.update(i / FPS, x, 500);
            assertTrue("jump " + (p[0] - prev), Math.abs(p[0] - prev) <= 20);
            prev = p[0];
        }
        assertEquals(677, prev, 20);
    }

    @Test
    public void calibratorLearnsAsymmetricRange() {
        Calibrator c = new Calibrator();
        c.begin(0);
        double t = 0;
        // this user turns 12 deg left, only 7 right, tilts 6 up, 9 down for the dots
        double[][] pose = {{0, 0}, {-12, 0}, {7, 0}, {0, -6}, {0, 9}};
        while (c.isRunning()) {
            double[] p = pose[c.target()];
            SyntheticFace f = SyntheticFace.head(p[0], p[1]);
            float[] h = Face.head(f.x, f.y);
            c.update(t, h[0], h[1], true);
            t += 1 / FPS;
        }
        Calibrator.Gains g = c.result();
        assertTrue(g != null);
        assertTrue("right turn is shorter, so its gain is bigger: " + g, g.right > g.left * 1.4);
        assertTrue("" + g, g.up > g.down);
    }

    @Test
    public void calibratorRejectsNoMovement() {
        Calibrator c = new Calibrator();
        c.begin(0);
        double t = 0;
        SyntheticFace f = SyntheticFace.head(0, 0);
        float[] h = Face.head(f.x, f.y);
        while (c.isRunning()) {
            c.update(t, h[0], h[1], true);
            t += 1 / FPS;
        }
        assertTrue(c.result() == null);
    }

    @Test
    public void snapperPullsTowardSmallButtonOnly() {
        Snapper s = new Snapper();
        s.strength = 0.6f;
        s.radiusPx = 120;
        float[] button = {400, 400, 480, 460};       // small, center 440,430
        float[] row = {0, 1000, 1080, 1100};         // full-width list row
        s.setTargets(new ArrayList<>(List.of(button, row)));
        float[] p = s.apply(380, 380, W, H);         // near the button, outside it
        assertTrue(p[0] > 380 && p[1] > 380);
        float[] far = s.apply(100, 100, W, H);
        assertEquals(100, far[0], 0.01);
        float[] onRow = s.apply(200, 1080, W, H);    // inside the row: y pulled, x free
        assertEquals(200, onRow[0], 0.01);
        assertTrue(onRow[1] < 1080 && onRow[1] > 1040);
        s.strength = 0;
        assertEquals(380, s.apply(380, 380, W, H)[0], 0.01);
    }

    @Test
    public void snapperStaysOnLockedNeighbor() {
        Snapper s = new Snapper();
        float[] a = {300, 300, 360, 360}, b = {380, 300, 440, 360};
        s.setTargets(new ArrayList<>(List.of(a, b)));
        s.apply(330, 330, W, H);                     // on a: locks a
        float[] p = s.apply(372, 330, W, H);         // just past a's edge, closer to b
        assertTrue("still pulled toward a: " + p[0], p[0] < 372);
    }

    // ---------------------------------------------------------------- Controller

    static class Sim {
        final Controller c;
        double t = 0;
        final List<Controller.Action> actions = new ArrayList<>();
        Controller.Output last;

        Sim(Controller.Config cfg) {
            c = new Controller(cfg);
        }

        void run(double seconds, double yaw, double pitch, Map<String, Float> blend) {
            for (int i = 0; i < Math.round(seconds * FPS); i++) {
                SyntheticFace f = SyntheticFace.head(yaw, pitch);
                last = c.update(t, f.x, f.y, blend, W, H);
                actions.addAll(last.actions);
                t += 1 / FPS;
            }
        }

        List<Controller.ActionType> types() {
            List<Controller.ActionType> out = new ArrayList<>();
            for (Controller.Action a : actions) out.add(a.type);
            return out;
        }
    }

    static Map<String, Float> eyes(float closed) {
        Map<String, Float> m = new HashMap<>();
        m.put("eyeBlinkRight", closed);
        m.put("eyeBlinkLeft", closed);
        return m;
    }

    @Test
    public void controllerCentersThenFollowsHead() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 3, 2, eyes(0.05f)); // neutral pose is not exactly straight
        assertEquals(List.of(Controller.ActionType.CENTERED), s.types());
        assertEquals(W / 2f, s.last.x, 15);
        assertEquals(H / 2f, s.last.y, 15);
        s.run(1.5, 3 + 6, 2, eyes(0.05f)); // turn right
        assertTrue("cursor goes right: " + s.last.x, s.last.x > W * 0.75);
        s.run(1.5, 3 - 6, 2 + 5, eyes(0.05f)); // turn left and down
        assertTrue("cursor goes left: " + s.last.x, s.last.x < W * 0.25);
        assertTrue("cursor goes down: " + s.last.y, s.last.y > H * 0.7);
        s.run(1.5, 3 + 30, 2 - 30, eyes(0.05f)); // way too far: stays on screen
        assertTrue(s.last.x <= W - 1 && s.last.y >= 0);
    }

    @Test
    public void longBlinkTapsWhereTheCursorWas() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 0, 0, eyes(0.05f));
        s.run(1.5, 5, 0, eyes(0.05f));
        float x = s.last.x, y = s.last.y;
        s.run(0.6, 5, 3, eyes(0.9f)); // eyes closed (and head drifts): cursor must not move
        s.run(0.1, 5, 3, eyes(0.05f));
        Controller.Action tap = null;
        for (Controller.Action a : s.actions) if (a.type == Controller.ActionType.TAP) tap = a;
        assertTrue(s.types().toString(), tap != null);
        assertEquals(x, tap.x, 1);
        assertEquals(y, tap.y, 1);
    }

    @Test
    public void pauseStopsEverythingUntilResumed() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 0, 0, eyes(0.05f));
        s.run(2.0, 0, 0, eyes(0.9f));
        s.run(0.5, 0, 0, eyes(0.05f));
        assertTrue(s.c.isPaused());
        float x = s.last.x;
        s.run(1.0, 8, 0, eyes(0.05f));
        assertEquals("cursor stays while paused", x, s.last.x, 0.5);
        s.run(0.6, 8, 0, eyes(0.9f)); // a normal click blink while paused: nothing
        s.run(0.3, 8, 0, eyes(0.05f));
        assertFalse(s.types().contains(Controller.ActionType.TAP));
        s.run(2.0, 8, 0, eyes(0.9f));
        s.run(0.5, 8, 0, eyes(0.05f));
        assertFalse(s.c.isPaused());
        assertEquals(List.of(Controller.ActionType.CENTERED, Controller.ActionType.PAUSED,
                Controller.ActionType.RESUMED), s.types());
    }

    @Test
    public void openMouthScrollsWithoutMovingCursor() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 0, 0, eyes(0.05f));
        float x = s.last.x, y = s.last.y;
        Map<String, Float> mouth = eyes(0.05f);
        mouth.put("jawOpen", 0.8f);
        s.run(0.6, 0, 0, mouth);
        s.run(0.3, 0, 0, eyes(0.05f));
        assertTrue(s.types().contains(Controller.ActionType.SCROLL_DOWN));
        assertEquals(x, s.last.x, 1);
        assertEquals(y, s.last.y, 1);
        Map<String, Float> brow = eyes(0.05f);
        brow.put("browInnerUp", 0.9f);
        s.run(0.6, 0, 0, brow);
        assertTrue(s.types().contains(Controller.ActionType.SCROLL_UP));
    }

    @Test
    public void dwellTapWhenEnabled() {
        Controller.Config cfg = new Controller.Config();
        cfg.dwellClicks = true;
        cfg.blinkClicks = false;
        Sim s = new Sim(cfg);
        s.run(1, 0, 0, eyes(0.05f));
        s.run(1.0, 6, 0, eyes(0.05f)); // move away from center
        s.run(2.0, 6, 0, eyes(0.05f)); // rest
        long taps = s.types().stream().filter(a -> a == Controller.ActionType.TAP).count();
        assertEquals(1, taps);
    }

    @Test
    public void calibrationLetsSmallHeadTurnsReachTheCorners() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 0, 0, eyes(0.05f));
        s.c.startCalibration(s.t);
        double[][] pose = {{0, 0}, {-5, 0}, {5, 0}, {0, -4}, {0, 4}}; // small comfortable range
        int guard = 0;
        while (s.c.isCalibrating() && guard++ < 1000) {
            Controller.Output o = s.last;
            int i = o == null || o.calibIndex < 0 ? 0 : o.calibIndex;
            s.run(1 / FPS, pose[i][0], pose[i][1], eyes(0.05f));
        }
        assertTrue(s.types().toString(), s.types().contains(Controller.ActionType.CALIBRATED));
        assertTrue(s.c.config.gains != null);
        s.run(2, 0, 0, eyes(0.05f));               // recenter after the dots
        s.run(2, 5.5, 4.5, eyes(0.05f));           // just past the calibrated range
        assertTrue("x " + s.last.x, s.last.x >= W - 2);
        assertTrue("y " + s.last.y, s.last.y >= H - 2);
        s.run(2, -5.5, -4.5, eyes(0.05f));
        assertTrue(s.last.x <= 1 && s.last.y <= 1);
    }

    @Test
    public void tapLandsOnSnappedButton() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 0, 0, eyes(0.05f));
        float cx = W / 2f, cy = H / 2f;
        s.c.snapper.setTargets(new ArrayList<>(List.of(new float[] {cx + 20, cy + 20, cx + 80, cy + 60})));
        s.run(1, 0.3, 0.2, eyes(0.05f));
        s.run(0.6, 0.3, 0.2, eyes(0.9f));
        s.run(0.2, 0.3, 0.2, eyes(0.05f));
        Controller.Action tap = null;
        for (Controller.Action a : s.actions) if (a.type == Controller.ActionType.TAP) tap = a;
        assertTrue(tap != null);
        assertTrue("pulled toward the button: " + tap, tap.x > cx + 10 && tap.y > cy + 10);
    }

    @Test
    public void recenterMakesCurrentPoseTheMiddle() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 0, 0, eyes(0.05f));
        s.run(1, 7, 0, eyes(0.05f));
        assertTrue(s.last.x > W * 0.75);
        s.c.requestCenter();
        s.run(1.5, 7, 0, eyes(0.05f));
        assertEquals(W / 2f, s.last.x, 15);
    }

    // ---------------------------------------------------------------- Real-life interruptions

    static long count(Sim s, Controller.ActionType type) {
        return s.types().stream().filter(a -> a == type).count();
    }

    @Test
    public void losingTheFaceWithEyesClosedDoesNothing() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 0, 0, eyes(0.05f));
        s.run(0.1, 0, 0, eyes(0.9f));
        s.t += 0.8;                       // no face for 0.8 s
        s.run(0.5, 0, 0, eyes(0.05f));
        assertEquals(List.of(Controller.ActionType.CENTERED), s.types());
        s.run(0.1, 0, 0, eyes(0.9f));
        s.t += 3;                         // no face for 3 s
        s.run(0.1, 0, 0, eyes(0.9f));
        s.run(0.5, 0, 0, eyes(0.05f));
        assertEquals(List.of(Controller.ActionType.CENTERED), s.types());
    }

    @Test
    public void oneEyeStuckClosedDoesNotPauseOrFreeze() {
        BlinkDetector d = new BlinkDetector();
        // the far eye reads "closed" on a big head turn; then one natural blink
        List<BlinkDetector.Event> ev = blinks(d, new double[][] {
            {1, .05, .05}, {1.4, .9, .05}, {.15, .9, .9}, {3, .9, .05}});
        assertTrue("" + ev, ev.isEmpty());
        assertFalse("cursor must not stay frozen", d.frozen(5.5));
    }

    @Test
    public void longBlinkClicksEvenIfOneEyeStaysShutAfter() {
        BlinkDetector d = new BlinkDetector();
        d.winks = true;
        assertEquals(List.of(BlinkDetector.Event.CLICK), blinks(d, new double[][] {
            {1, .05, .05}, {.6, .9, .9}, {.6, .9, .05}, {1, .05, .05}}));
    }

    @Test
    public void noDwellTapWithoutMovingAfterCenteringPauseOrLostFace() {
        Controller.Config cfg = new Controller.Config();
        cfg.dwellClicks = true;
        Sim s = new Sim(cfg);
        s.run(3, 0, 0, eyes(0.05f));      // looking at the middle to center
        assertEquals(0, count(s, Controller.ActionType.TAP));
        s.run(0.5, 6, 0, eyes(0.05f));    // on the way: no tap yet
        s.t += 2;                         // face lost
        s.run(0.3, 6, 0, eyes(0.05f));
        assertEquals(0, count(s, Controller.ActionType.TAP));
        s.run(2, 6, 0, eyes(0.9f));       // pause
        s.run(1, 6, 0, eyes(0.05f));
        s.run(2, 6, 0, eyes(0.9f));       // resume
        s.run(3, 6, 0, eyes(0.05f));
        assertEquals(1, count(s, Controller.ActionType.RESUMED));
        assertEquals(0, count(s, Controller.ActionType.TAP));
        s.run(3, -4, 0, eyes(0.05f));     // moved: dwell works again
        assertEquals(1, count(s, Controller.ActionType.TAP));
    }

    @Test
    public void blinkTapIsNotRepeatedByDwell() {
        Controller.Config cfg = new Controller.Config();
        cfg.dwellClicks = true;
        Sim s = new Sim(cfg);
        s.run(1, 0, 0, eyes(0.05f));
        s.run(0.9, 6, 0, eyes(0.05f));
        s.run(0.5, 6, 0, eyes(0.9f));
        s.run(3, 6, 0, eyes(0.05f));
        assertEquals(1, count(s, Controller.ActionType.TAP));
    }

    /** Runs the dots like a person would. Leaves the head pointing at the last dot. */
    static void dots(Sim s, double lostFaceAtDot3) {
        double[][] pose = {{0, 0}, {-8, 0}, {8, 0}, {0, -6}, {0, 6}};
        s.c.startCalibration(s.t);
        boolean lost = false;
        for (int guard = 0; s.c.isCalibrating() && guard < 2000; guard++) {
            int i = s.last.calibIndex < 0 ? 0 : s.last.calibIndex;
            if (i == 3 && !lost) {
                lost = true;
                s.t += lostFaceAtDot3;
            }
            s.run(1 / FPS, pose[i][0], pose[i][1], eyes(0.05f));
        }
    }

    @Test
    public void centerAfterCalibrationIsNotTheLastDot() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 0, 0, eyes(0.05f));
        dots(s, 0);
        s.run(0.7, 0, 6, eyes(0.05f));    // it takes a moment to look back from the bottom dot
        s.run(2, 0, 0, eyes(0.05f));
        assertEquals(H / 2f, s.last.y, 20);
    }

    @Test
    public void recenterWaitsForTheHeadToComeBack() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 0, 0, eyes(0.05f));
        s.run(1, 7, 0, eyes(0.05f));      // pointing at the recenter button
        s.c.requestCenter();
        s.run(0.7, 7, 0, eyes(0.05f));
        s.run(2, 0, 0, eyes(0.05f));
        assertEquals(W / 2f, s.last.x, 20);
    }

    @Test
    public void calibrationSurvivesLosingTheFace() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 0, 0, eyes(0.05f));
        dots(s, 4);
        assertTrue(s.types().toString(), s.types().contains(Controller.ActionType.CALIBRATED));
    }

    @Test
    public void cursorStaysOnScreenAfterRotation() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 0, 0, eyes(0.05f));
        s.run(2, 0, 12, eyes(0.05f));     // bottom of the tall screen
        s.c.setPaused(true);
        Controller.Output o = s.c.update(s.t, SyntheticFace.head(0, 12).x, SyntheticFace.head(0, 12).y,
                eyes(0.05f), H, W);
        assertTrue("y " + o.y, o.y <= W - 1);
    }

    /** Average cursor movement per frame (px) with the head still and a noisy camera. */
    static double shake(float smoothing) {
        Controller.Config cfg = new Controller.Config();
        cfg.smoothing = smoothing;
        Sim s = new Sim(cfg);
        Random rnd = new Random(5);
        double path = 0;
        float px = 0, py = 0;
        for (int i = 0; i < 300; i++) {
            s.run(1 / FPS, rnd.nextGaussian() * 0.3, rnd.nextGaussian() * 0.3, eyes(0.05f));
            if (i > 60) path += Math.hypot(s.last.x - px, s.last.y - py);
            px = s.last.x;
            py = s.last.y;
        }
        return path / 239;
    }

    /** Average jitter (px, |change of the change| per frame) while the head turns slowly, noisy camera. */
    static double jitterWhileMoving(float smoothing) {
        Controller.Config cfg = new Controller.Config();
        cfg.smoothing = smoothing;
        Sim s = new Sim(cfg);
        Random rnd = new Random(5);
        s.run(1, 0, 0, eyes(0.05f));
        double sum = 0;
        float x1 = s.last.x, x2 = s.last.x;
        for (int i = 0; i < 120; i++) { // 4 s to turn 4 degrees
            s.run(1 / FPS, 4.0 * i / 120 + rnd.nextGaussian() * 0.3, rnd.nextGaussian() * 0.3, eyes(0.05f));
            if (i >= 2) sum += Math.abs(s.last.x - 2 * x1 + x2);
            x2 = x1;
            x1 = s.last.x;
        }
        return sum / 118;
    }

    @Test
    public void smoothingSliderReallySteadiesTheCursor() {
        // A still head: the stabilizer holds the cursor still at any setting (it used to shake
        // the same at any setting, see the One Euro speed term in Controller.Config.beta).
        for (float smoothing : new float[] {0f, 0.5f, 1f}) {
            assertEquals("still head, smoothing " + smoothing, 0, shake(smoothing), 0.1);
        }
        // A moving head: more smoothing = clearly less jitter.
        double low = jitterWhileMoving(0f), mid = jitterWhileMoving(0.5f), high = jitterWhileMoving(1f);
        assertTrue(low + " " + mid + " " + high, mid < low * 0.6 && high < mid * 0.6);
    }

    @Test
    public void defaultSmoothingStillFollowsQuickly() {
        Sim s = new Sim(new Controller.Config());
        s.run(1, 0, 0, eyes(0.05f));
        s.run(0.25, 5, 0, eyes(0.05f));
        float soon = s.last.x;
        s.run(2, 5, 0, eyes(0.05f));
        assertEquals(s.last.x, soon, 0.1f * (s.last.x - W / 2f));
    }
}
