package com.eyecontrol.app.core;

import static com.eyecontrol.app.core.CoreTest.FPS;
import static com.eyecontrol.app.core.CoreTest.H;
import static com.eyecontrol.app.core.CoreTest.W;
import static com.eyecontrol.app.core.CoreTest.blinks;
import static com.eyecontrol.app.core.CoreTest.eyes;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.eyecontrol.app.core.CoreTest.Sim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/**
 * What goes wrong with real people and real phones: the camera loses the face, heads take
 * time to turn, lids stay low after a blink, the screen rotates.
 */
public class RealUseTest {
    static final Map<String, Float> OPEN = eyes(0.05f), SHUT = eyes(0.9f);

    static long count(Sim s, Controller.ActionType type) {
        return s.types().stream().filter(a -> a == type).count();
    }

    /** Head turns from one pose to another over `seconds`, like a person does. */
    static void turn(Sim s, double seconds, double yaw1, double pitch1, double yaw2, double pitch2) {
        int n = (int) Math.round(seconds * FPS);
        for (int i = 1; i <= n; i++) {
            double k = (double) i / n;
            s.run(1 / FPS, yaw1 + k * (yaw2 - yaw1), pitch1 + k * (pitch2 - pitch1), OPEN);
        }
    }

    static Sim started(Controller.Config cfg) {
        Sim s = new Sim(cfg);
        s.run(1.2, 0, 0, OPEN);
        return s;
    }

    // ---------------------------------------------------------------- the camera loses the face

    @Test
    public void losingTheFaceMidBlinkDoesNotTap() {
        Sim s = started(new Controller.Config());
        s.run(0.1, 0, 0, SHUT);
        s.t += 1.0; // no face for a second: we don't know what the eyes did
        s.run(0.5, 0, 0, OPEN);
        assertEquals(s.types().toString(), 0, count(s, Controller.ActionType.TAP));
    }

    @Test
    public void losingTheFaceMidBlinkDoesNotPause() {
        Sim s = started(new Controller.Config());
        s.run(0.1, 0, 0, SHUT);
        s.t += 3.0;
        s.run(0.1, 0, 0, SHUT);
        s.run(0.5, 0, 0, OPEN);
        assertFalse(s.types().toString(), s.c.isPaused());
    }

    @Test
    public void aFewDroppedFramesDoNotBreakAClick() {
        Sim s = started(new Controller.Config());
        s.run(0.3, 0, 0, SHUT);
        s.t += 0.2;
        s.run(0.2, 0, 0, SHUT);
        s.run(0.5, 0, 0, OPEN);
        assertEquals(1, count(s, Controller.ActionType.TAP));
    }

    @Test
    public void losingTheFaceDoesNotFinishADwell() {
        Controller.Config cfg = new Controller.Config();
        cfg.dwellClicks = true;
        Sim s = started(cfg);
        s.run(0.6, 6, 0, OPEN);
        long before = count(s, Controller.ActionType.TAP);
        s.t += 5;
        s.run(0.2, 6, 0, OPEN);
        assertEquals(before, count(s, Controller.ActionType.TAP));
    }

    @Test
    public void losingTheFaceDuringCalibrationWaitsForIt() {
        Sim s = started(new Controller.Config());
        s.c.startCalibration(s.t);
        double[][] pose = {{0, 0}, {-8, 0}, {8, 0}, {0, -6}, {0, 6}};
        boolean lost = false;
        for (int guard = 0; s.c.isCalibrating() && guard < 1000; guard++) {
            int i = Math.max(0, s.last.calibIndex);
            if (i == 2 && !lost) {
                lost = true;
                s.t += 4; // looked away in the middle
            }
            s.run(1 / FPS, pose[i][0], pose[i][1], OPEN);
        }
        assertEquals(s.types().toString(), 1, count(s, Controller.ActionType.CALIBRATED));
    }

    // ---------------------------------------------------------------- blinks

    @Test
    public void blinkWhileLookingDownDoesNotPauseOrFreeze() {
        // people blink as they look down: the lids open again only halfway
        BlinkDetector d = new BlinkDetector();
        List<BlinkDetector.Event> ev = blinks(d, new double[][] {
            {2, .05, .05}, {.12, .95, .95}, {2, .05, .05}, {.12, .95, .95}, {10, .40, .40}});
        assertTrue("one quick blink is never an event: " + ev, ev.isEmpty());
        assertFalse("cursor is not stuck", d.frozen(14.2));
    }

    @Test
    public void slowlyOpeningLidsDoNotTurnABlinkIntoAClick() {
        List<BlinkDetector.Event> ev = blinks(new BlinkDetector(), new double[][] {
            {1, .05, .05}, {.22, .9, .9}, {.19, .40, .40}, {1, .05, .05}});
        assertTrue("shut only 0.22 s: " + ev, ev.isEmpty());
    }

    @Test
    public void quickBlinkAfterAWinkIsNotAClick() {
        BlinkDetector d = new BlinkDetector();
        List<BlinkDetector.Event> ev = blinks(d, new double[][] {
            {1, .05, .05}, {1.0, .9, .05}, {.12, .9, .9}, {1, .05, .05}});
        assertTrue("both eyes were shut only 0.12 s: " + ev, ev.isEmpty());
    }

    @Test
    public void oneEyeThatStaysShutDoesNotKillTheCursor() {
        // an eye that doesn't open, or that hair or glasses hide
        Map<String, Float> m = new HashMap<>();
        m.put("eyeBlinkRight", 0.8f);
        m.put("eyeBlinkLeft", 0.05f);
        Sim s = new Sim(new Controller.Config());
        s.run(6, 0, 0, m);
        s.run(2, 6, 0, m);
        assertTrue("cursor follows the head: " + s.last.x, s.last.x > W * 0.7);
        assertEquals(0, count(s, Controller.ActionType.TAP));
        Map<String, Float> shut = new HashMap<>(m);
        shut.put("eyeBlinkLeft", 0.9f);
        s.run(0.6, 6, 0, shut); // and the working eye can still click
        s.run(1, 6, 0, m);
        assertEquals(1, count(s, Controller.ActionType.TAP));
    }

    // ---------------------------------------------------------------- dwell

    @Test
    public void blinkAndDwellTogetherTapOnce() {
        Controller.Config cfg = new Controller.Config();
        cfg.dwellClicks = true;
        Sim s = started(cfg);
        turn(s, 0.4, 0, 0, 6, 0);
        long before = count(s, Controller.ActionType.TAP);
        s.run(0.5, 6, 0, OPEN);
        s.run(0.6, 6, 0, SHUT);
        s.run(2.0, 6, 0, OPEN);
        assertEquals("one button, one tap", before + 1, count(s, Controller.ActionType.TAP));
    }

    @Test
    public void resumingDoesNotDwellTap() {
        Controller.Config cfg = new Controller.Config();
        cfg.dwellClicks = true;
        Sim s = started(cfg);
        turn(s, 0.4, 0, 0, 6, 0);
        s.run(0.4, 6, 0, OPEN);
        s.run(2, 6, 0, SHUT); // pause
        s.run(5, 6, 0, OPEN);
        s.run(2, 6, 0, SHUT); // resume
        long before = count(s, Controller.ActionType.TAP);
        s.run(3, 6, 0, OPEN);
        assertFalse(s.c.isPaused());
        assertEquals("nobody aimed at anything yet", before, count(s, Controller.ActionType.TAP));
    }

    @Test
    public void startingDoesNotDwellTapTheMiddle() {
        Controller.Config cfg = new Controller.Config();
        cfg.dwellClicks = true;
        Sim s = new Sim(cfg);
        s.run(5, 0, 0, OPEN); // just looking at the middle, as asked
        assertEquals(0, count(s, Controller.ActionType.TAP));
    }

    @Test
    public void noDwellTapRightAfterTheCalibrationDots() {
        // the cursor stands still during the dots, so a dwell begun before them must not
        // finish the moment they are over (failed or not)
        for (boolean moveHead : new boolean[] {false, true}) {
            Controller.Config cfg = new Controller.Config();
            cfg.dwellClicks = true;
            Sim s = started(cfg);
            turn(s, 0.4, 0, 0, 6, 0);
            s.run(0.6, 6, 0, OPEN);              // dwelling, not yet a tap
            long before = count(s, Controller.ActionType.TAP);
            s.c.startCalibration(s.t);
            double[][] pose = {{6, 0}, {-2, 0}, {14, 0}, {6, -6}, {6, 6}};
            for (int guard = 0; s.c.isCalibrating() && guard < 1000; guard++) {
                int i = Math.max(0, s.last.calibIndex);
                s.run(1 / FPS, moveHead ? pose[i][0] : 6, moveHead ? pose[i][1] : 0, OPEN);
            }
            assertTrue(s.types().toString(), s.types().contains(moveHead
                    ? Controller.ActionType.CALIBRATED : Controller.ActionType.CALIBRATION_FAILED));
            s.run(0.6, 6, 0, OPEN);
            assertEquals(s.types().toString(), before, count(s, Controller.ActionType.TAP));
        }
    }

    // ---------------------------------------------------------------- centering takes a moment

    @Test
    public void calibrationKeepsTheRightCenter() {
        Sim s = started(new Controller.Config());
        s.c.startCalibration(s.t);
        double[][] pose = {{0, 0}, {-8, 0}, {8, 0}, {0, -6}, {0, 6}};
        for (int guard = 0; s.c.isCalibrating() && guard < 1000; guard++) {
            int i = Math.max(0, s.last.calibIndex);
            s.run(1 / FPS, pose[i][0], pose[i][1], OPEN);
        }
        s.run(0.4, 0, 6, OPEN);      // still at the last dot until the user notices it is over
        turn(s, 0.4, 0, 6, 0, 0);
        s.run(2, 0, 0, OPEN);
        assertEquals("looking at the middle = middle", H / 2f, s.last.y, H * 0.05f);
        assertEquals(W / 2f, s.last.x, W * 0.05f);
    }

    @Test
    public void recenterGivesTimeToLookAtTheMiddle() {
        // the head points at the "recenter" button when it is pressed, not at the middle
        Sim s = started(new Controller.Config());
        s.run(1, 0, 4, OPEN);
        s.c.requestCenter();
        s.run(0.2, 0, 4, OPEN);
        turn(s, 0.3, 0, 4, 0, 0);
        s.run(2, 0, 0, OPEN);
        assertEquals(H / 2f, s.last.y, H * 0.05f);
    }

    @Test
    public void recenterDuringABlinkDoesNotTapTheMiddle() {
        Sim s = started(new Controller.Config());
        s.run(0.1, 0, 0, SHUT);
        s.c.requestCenter();
        s.run(0.05, 0, 0, SHUT);
        s.run(2, 0, 0, OPEN);
        assertEquals(s.types().toString(), 0, count(s, Controller.ActionType.TAP));
    }

    @Test
    public void rotatingTheScreenRecenters() {
        // the camera moves to the side of the screen, so the old "straight ahead" is wrong
        Sim s = started(new Controller.Config());
        s.run(1, 7, 0, OPEN);
        for (int i = 0; i < 60; i++) {
            SyntheticFace f = SyntheticFace.head(7, 0);
            s.last = s.c.update(s.t, f.x, f.y, OPEN, H, W); // landscape
            s.t += 1 / FPS;
            assertTrue("on screen", s.last.x < H && s.last.y < W);
        }
        assertEquals(H / 2f, s.last.x, 30);
        assertEquals(W / 2f, s.last.y, 30);
    }

    @Test
    public void closingTheEyesToPauseWorksWhileCentering() {
        Sim s = started(new Controller.Config());
        s.run(1.2, 0, 0, SHUT);
        s.c.requestCenter(); // for example the screen rotated just then
        s.run(0.6, 0, 0, SHUT);
        s.run(1.5, 0, 0, OPEN);
        assertTrue(s.types().toString(), s.c.isPaused());
    }

    /** Whatever comes in, the cursor and the taps stay on the screen. */
    @Test
    public void nothingEverLeavesTheScreen() {
        for (int seed = 0; seed < 200; seed++) {
            java.util.Random r = new java.util.Random(seed);
            Controller.Config cfg = new Controller.Config();
            Controller c = new Controller(cfg);
            double t = 0;
            int w = W, h = H;
            List<float[]> buttons = new ArrayList<>();
            for (int i = 0; i < 1500; i++) {
                int dice = r.nextInt(400);
                if (dice == 0) { int k = w; w = h; h = k; }
                if (dice == 1) c.requestCenter();
                if (dice == 2) c.startCalibration(t);
                if (dice == 3) t += r.nextDouble() * 5;
                if (dice == 4) cfg.smoothing = r.nextFloat();
                if (dice == 5) cfg.sensitivity = 0.4f + 2 * r.nextFloat();
                if (dice == 6) { cfg.dwellClicks = r.nextBoolean(); cfg.useEyes = r.nextBoolean(); }
                if (dice == 7) cfg.snapStrength = r.nextFloat();
                if (dice < 12) { // buttons may hang over the edge
                    buttons = new ArrayList<>();
                    for (int k = r.nextInt(8); k > 0; k--) {
                        float l = r.nextInt(w) - 60, y = r.nextInt(h) - 60;
                        buttons.add(new float[] {l, y, l + 5 + r.nextInt(300), y + 5 + r.nextInt(300)});
                    }
                    c.snapper.setTargets(buttons);
                }
                SyntheticFace f = dice == 13 ? new SyntheticFace(90, 90, 5, 5, 0)
                        : SyntheticFace.head(r.nextGaussian() * 15, r.nextGaussian() * 15);
                if (dice == 14) { java.util.Arrays.fill(f.x, 0); java.util.Arrays.fill(f.y, 0); }
                Controller.Output o = c.update(t, f.x, f.y, dice == 15 ? null : eyes(r.nextFloat()), w, h);
                assertTrue("seed " + seed + ": " + o.x + "," + o.y, o.x >= 0 && o.x < w && o.y >= 0 && o.y < h);
                assertTrue(o.progress >= 0 && o.progress <= 1);
                for (Controller.Action a : o.actions) {
                    assertTrue("seed " + seed + ": " + a, a.x >= 0 && a.x < w && a.y >= 0 && a.y < h);
                }
                t += 0.02 + r.nextDouble() * 0.05;
            }
        }
    }

    // ---------------------------------------------------------------- magnet

    @Test
    public void magnetPrefersTheButtonInsideARow() {
        // a list row that is clickable, with a small "more" button in it
        Snapper s = new Snapper();
        float[] row = {0, 1000, 1080, 1200}, more = {960, 1010, 1060, 1070};
        s.setTargets(new ArrayList<>(List.of(row, more)));
        s.apply(500, 1100, W, H); // coming from the row
        float[] p = s.apply(1000, 1030, W, H);
        assertTrue("toward the button (1040), not the middle of the row (1100): " + p[1], p[1] < 1045);
    }

    @Test
    public void magnetLetsYouReachTheNextSmallKey() {
        // keys side by side, like a keyboard, at 3x density
        Snapper s = new Snapper();
        s.radiusPx = 144;
        List<float[]> keys = new ArrayList<>();
        for (int i = 0; i < 6; i++) keys.add(new float[] {100 + i * 80, 1500, 180 + i * 80, 1600});
        s.setTargets(keys);
        for (int i = 0; i < 6; i++) {
            float center = 140 + i * 80;
            float[] p = s.apply(center, 1550, W, H);
            assertEquals("pointing at the middle of key " + i, center, p[0], 1f);
        }
    }

    // ---------------------------------------------------------------- smoothing

    /** How far (px) the cursor wanders in 20 s when only the hand and the camera shake. */
    static double wander(float smoothing) {
        Controller.Config cfg = new Controller.Config();
        cfg.smoothing = smoothing;
        cfg.snap = false;
        Sim s = started(cfg);
        java.util.Random r = new java.util.Random(4);
        double shake = 0;
        float lo = H, hi = 0;
        for (int i = 0; i < 600; i++) {
            shake = 0.5 * shake + 0.2 * r.nextGaussian(); // degrees
            s.run(1 / FPS, 0, shake, OPEN);
            lo = Math.min(lo, s.last.y);
            hi = Math.max(hi, s.last.y);
        }
        return hi - lo;
    }

    @Test
    public void smoothingSettingReallySteadiesTheCursor() {
        double none = wander(0f), middle = wander(0.5f), max = wander(1f);
        assertTrue(none + " > " + middle + " > " + max, middle < 0.9 * none && max < 0.6 * none);
    }

    @Test
    public void defaultSmoothingStillFollowsQuickTurns() {
        Sim s = started(new Controller.Config());
        turn(s, 0.3, 0, 0, 4, 0);
        s.run(0.15, 4, 0, OPEN);
        float soon = s.last.x;
        s.run(2, 4, 0, OPEN);
        assertEquals("there within 0.15 s of the turn", s.last.x, soon, W * 0.03f);
        assertTrue(soon > W * 0.65);
    }

    // ---------------------------------------------------------------- slow phone

    @Test
    public void worksAtTenFramesPerSecond() {
        Controller c = new Controller(new Controller.Config());
        List<Controller.Action> actions = new ArrayList<>();
        double t = 0;
        double[][] steps = {{3, 0, .05}, {2, 6, .05}, {.6, 6, .9}, {1, 6, .05}}; // seconds, yaw, eyes
        Controller.Output o = null;
        for (double[] st : steps) {
            for (int i = 0; i < Math.round(st[0] * 10); i++) {
                SyntheticFace f = SyntheticFace.head(st[1], 0);
                o = c.update(t, f.x, f.y, eyes((float) st[2]), W, H);
                actions.addAll(o.actions);
                t += 0.1;
            }
        }
        assertTrue(o.x > W * 0.75);
        assertEquals(1, actions.stream().filter(a -> a.type == Controller.ActionType.TAP).count());
    }
}
