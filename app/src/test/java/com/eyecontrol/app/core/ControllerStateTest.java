package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.eyecontrol.app.core.Controller.ActionType;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/** State that must not survive a lost face, a pause, centering, a rotation or a bad frame. */
public class ControllerStateTest {
    static final int W = CoreTest.W, H = CoreTest.H;
    static final double FPS = CoreTest.FPS;

    private static CoreTest.Sim sim(boolean dwell) {
        Controller.Config cfg = new Controller.Config();
        cfg.dwellClicks = dwell;
        return new CoreTest.Sim(cfg);
    }

    private static Map<String, Float> open() {
        return CoreTest.eyes(0.05f);
    }

    private static Map<String, Float> shut() {
        return CoreTest.eyes(0.9f);
    }

    private static Map<String, Float> mouthOpen() {
        Map<String, Float> m = open();
        m.put("jawOpen", 0.8f);
        return m;
    }

    private static long count(CoreTest.Sim s, ActionType type) {
        return s.types().stream().filter(a -> a == type).count();
    }

    // ---------------------------------------------------------------- lost face

    @Test
    public void faceLostWhileEyesCloseIsNotATap() {
        CoreTest.Sim s = sim(false);
        s.run(1, 0, 0, open());
        s.run(0.1, 0, 0, shut());
        s.t += 0.8; // no frames
        s.run(1, 0, 0, open());
        assertEquals(List.of(ActionType.CENTERED), s.types());
    }

    @Test
    public void faceLostWhileEyesCloseDoesNotPause() {
        CoreTest.Sim s = sim(false);
        s.run(1, 0, 0, open());
        s.run(0.1, 0, 0, shut());
        s.t += 5;
        s.run(0.1, 0, 0, shut()); // still (or again) closed when the face is back
        s.run(1, 0, 0, open());
        assertFalse(s.c.isPaused());
        assertEquals(List.of(ActionType.CENTERED), s.types());
        s.run(0.6, 0, 0, shut()); // a full blink that we did see still taps
        s.run(0.3, 0, 0, open());
        assertEquals(1, count(s, ActionType.TAP));
    }

    @Test
    public void oneLostFrameDoesNotBreakABlink() {
        CoreTest.Sim s = sim(false);
        s.run(1, 0, 0, open());
        s.run(0.3, 0, 0, shut());
        s.t += 0.15;
        s.run(0.3, 0, 0, shut());
        s.run(0.3, 0, 0, open());
        assertEquals(1, count(s, ActionType.TAP));
    }

    @Test
    public void mouthOpenBeforeALostFaceNeedsANewHold() {
        CoreTest.Sim s = sim(false);
        s.run(1, 0, 0, open());
        s.run(0.2, 0, 0, mouthOpen());
        s.t += 3;
        s.run(0.2, 0, 0, mouthOpen());
        assertEquals(0, count(s, ActionType.SCROLL_DOWN));
        s.run(0.4, 0, 0, mouthOpen());
        assertEquals(1, count(s, ActionType.SCROLL_DOWN));
    }

    // ---------------------------------------------------------------- pause

    @Test
    public void mouthOpenAcrossAPauseNeedsANewHold() {
        CoreTest.Sim s = sim(false);
        s.run(1, 0, 0, open());
        s.run(0.2, 0, 0, mouthOpen());
        s.c.setPaused(true);
        s.run(2, 0, 0, mouthOpen());
        s.c.setPaused(false);
        s.run(0.2, 0, 0, mouthOpen());
        assertEquals(0, count(s, ActionType.SCROLL_DOWN));
    }

    @Test
    public void dwellDoesNotCountDuringAPause() {
        CoreTest.Sim s = sim(true);
        s.run(1, 0, 0, open());
        s.run(0.8, 6, 0, open());
        s.c.setPaused(true);
        s.run(10, 6, 0, open());
        s.c.setPaused(false);
        s.run(3, 6, 0, open());
        assertEquals("no tap without a move after resuming", 0, count(s, ActionType.TAP));
        s.run(2.5, -6, 0, open());
        assertEquals(1, count(s, ActionType.TAP));
    }

    // ---------------------------------------------------------------- dwell

    @Test
    public void dwellDoesNotTapTheMiddleAfterCentering() {
        CoreTest.Sim s = sim(true);
        s.run(5, 0, 0, open());
        assertEquals(0, count(s, ActionType.TAP));
        s.run(2.5, 6, 0, open());
        assertEquals(1, count(s, ActionType.TAP));
    }

    @Test
    public void dwellDoesNotTapAgainAfterABlinkTap() {
        CoreTest.Sim s = sim(true);
        s.run(1, 0, 0, open());
        s.run(0.7, 6, 0, open());
        s.run(0.6, 6, 0, shut());
        s.run(4, 6, 0, open());
        assertEquals("one tap, not a double tap", 1, count(s, ActionType.TAP));
    }

    @Test
    public void dwellWaitsWhileABlinkFreezesTheCursor() {
        Controller.Config cfg = new Controller.Config();
        cfg.dwellClicks = true;
        cfg.blinkClicks = false;
        CoreTest.Sim s = new CoreTest.Sim(cfg);
        s.run(1, 0, 0, open());
        s.run(0.7, 6, 0, open());
        s.run(1.2, 6, 0, shut());
        s.run(0.3, 6, 0, open());
        assertEquals("closed eyes are not resting on a target", 0, count(s, ActionType.TAP));
        s.run(1.5, 6, 0, open());
        assertEquals(1, count(s, ActionType.TAP));
    }

    // ---------------------------------------------------------------- centering

    @Test
    public void centeringSkipsBlinkFrames() {
        CoreTest.Sim s = sim(false);
        s.run(0.4, 4, 4, shut()); // the head features jump while blinking
        assertTrue(s.types().isEmpty());
        s.run(1.5, 0, 0, open());
        assertEquals(List.of(ActionType.CENTERED), s.types());
        assertEquals(W / 2f, s.last.x, 15);
        assertEquals(H / 2f, s.last.y, 15);
    }

    @Test
    public void centeringWaitsForAStillHead() {
        CoreTest.Sim s = sim(false);
        for (int i = 0; i < 20; i++) s.run(1 / FPS, -15 + i * 0.75, 0, open()); // still turning to the phone
        assertTrue(s.types().isEmpty());
        s.run(1.5, 0, 0, open());
        assertEquals(List.of(ActionType.CENTERED), s.types());
        assertEquals(W / 2f, s.last.x, 15);
    }

    @Test
    public void centeringAlwaysEnds() {
        CoreTest.Sim s = sim(false);
        for (int i = 0; i < 4 * FPS; i++) s.run(1 / FPS, i % 2 == 0 ? 5 : -5, 0, open()); // shaking
        assertEquals(1, count(s, ActionType.CENTERED));
        CoreTest.Sim closed = sim(false);
        closed.run(4, 0, 0, shut());
        closed.run(0.5, 0, 0, open());
        assertEquals("no tap or pause from the eyes that were closed all along",
                List.of(ActionType.CENTERED), closed.types());
    }

    @Test
    public void centeringWhilePausedStaysPaused() {
        CoreTest.Sim s = sim(false);
        s.run(1, 0, 0, open());
        s.c.setPaused(true);
        s.c.requestCenter();
        s.run(1, 3, 0, open());
        assertTrue(s.last.paused);
        // the app shows the last action as its status
        assertEquals(List.of(ActionType.CENTERED, ActionType.CENTERED, ActionType.PAUSED), s.types());
    }

    @Test
    public void centeringRequestDoesNotSpoilTheCalibration() {
        CoreTest.Sim s = sim(false);
        s.c.startCalibration(s.t); // right at the start, before centering is done
        double[][] pose = {{0, 0}, {-8, 0}, {8, 0}, {0, -6}, {0, 6}};
        int guard = 0;
        while (s.c.isCalibrating() && guard++ < 1000) {
            int i = s.last == null || s.last.calibIndex < 0 ? 0 : s.last.calibIndex;
            if (guard % 50 == 0) s.c.requestCenter();
            s.run(1 / FPS, pose[i][0], pose[i][1], open());
            assertTrue("the dot stays on screen", !s.c.isCalibrating() || s.last.calibIndex >= 0);
        }
        assertEquals(List.of(ActionType.CALIBRATED), s.types());
    }

    @Test
    public void centeringEndsOnASlowCamera() {
        CoreTest.Sim s = sim(false);
        for (int i = 0; i < 12; i++) {
            s.run(1 / FPS, 0, 0, open());
            s.t += 0.5;
        }
        assertEquals(1, count(s, ActionType.CENTERED));
    }

    // ---------------------------------------------------------------- blinks

    @Test
    public void lidsHalfWayAfterABlinkDoNotPauseOrFreeze() {
        BlinkDetector d = new BlinkDetector();
        // a natural blink, then looking down at the phone: the lids stay lower
        List<BlinkDetector.Event> ev = CoreTest.blinks(d, new double[][] {
            {2, .08, .08}, {.12, .95, .95}, {10, .40, .40}});
        assertTrue("" + ev, ev.isEmpty());
        assertFalse("cursor not stuck frozen", d.frozen(100));
    }

    @Test
    public void deliberateBlinkEndingHalfWayStillClicks() {
        assertEquals(List.of(BlinkDetector.Event.CLICK), CoreTest.blinks(new BlinkDetector(), new double[][] {
            {2, .08, .08}, {.6, .95, .95}, {4, .40, .40}}));
    }

    @Test
    public void blinkAfterALongWinkDoesNotPauseAtOnce() {
        assertTrue(CoreTest.blinks(new BlinkDetector(), new double[][] {
            {1, .05, .05}, {2, .05, .9}, {.15, .9, .9}, {1, .05, .05}}).isEmpty());
    }

    @Test
    public void dwellDoesNotTapAfterAScroll() {
        CoreTest.Sim s = sim(true);
        s.run(1, 0, 0, open());
        s.run(0.7, 6, 0, open());
        s.run(0.5, 6, 0, mouthOpen());
        s.run(3, 6, 0, open());
        assertEquals(1, count(s, ActionType.SCROLL_DOWN));
        assertEquals(0, count(s, ActionType.TAP));
    }

    // ---------------------------------------------------------------- rotation

    @Test
    public void rotationKeepsCursorAndTapsOnTheNewScreen() {
        CoreTest.Sim s = sim(false);
        s.run(1, 0, 0, open());
        s.run(1.5, 0, 20, open()); // bottom of the portrait screen
        s.c.setPaused(true);
        SyntheticFace f = SyntheticFace.head(0, 20);
        Controller.Output o = s.c.update(s.t, f.x, f.y, open(), H, W);
        assertTrue("on the landscape screen: " + o.y, o.y >= 0 && o.y <= W - 1);
        assertEquals("same relative place", W - 1, o.y, 2);
        o = s.c.noFace(W, H);
        assertTrue(o.x >= 0 && o.x <= W - 1);
    }

    @Test
    public void blinkAcrossARotationDoesNotTap() {
        CoreTest.Sim s = sim(false);
        s.run(1, 0, 0, open());
        s.run(0.4, 0, 0, shut());
        for (int i = 0; i < 15; i++) {
            SyntheticFace f = SyntheticFace.head(0, 0);
            s.last = s.c.update(s.t, f.x, f.y, i < 6 ? shut() : open(), H, W);
            s.actions.addAll(s.last.actions);
            s.t += 1 / FPS;
        }
        assertEquals(List.of(ActionType.CENTERED), s.types());
    }

    // ---------------------------------------------------------------- bad frames

    @Test
    public void badLandmarksDoNotPoisonTheCursor() {
        CoreTest.Sim s = sim(true);
        s.run(1, 0, 0, open());
        float[] nan = new float[Face.NUM_LANDMARKS];
        Arrays.fill(nan, Float.NaN);
        SyntheticFace f = SyntheticFace.head(0, 0);
        Controller.Output o = s.c.update(s.t, nan, nan, open(), W, H);
        assertFalse(o.hasFace);
        assertFalse(Float.isNaN(o.x) || Float.isNaN(o.y));
        o = s.c.update(s.t + 0.01, Arrays.copyOf(f.x, 10), Arrays.copyOf(f.y, 10), open(), W, H);
        assertFalse(o.hasFace);
        o = s.c.update(s.t + 0.02, f.x, f.y, CoreTest.eyes(Float.NaN), W, H);
        assertFalse(Float.isNaN(o.x) || Float.isNaN(o.y));
        s.t += 1 / FPS;
        s.run(1.5, 6, 0, open());
        assertTrue("still follows the head: " + s.last.x, s.last.x > W * 0.75);
    }

    @Test
    public void badFrameDuringCenteringIsIgnored() {
        CoreTest.Sim s = sim(false);
        float[] nan = new float[Face.NUM_LANDMARKS];
        Arrays.fill(nan, Float.NaN);
        s.run(0.1, 0, 0, open());
        s.c.update(s.t, nan, nan, open(), W, H);
        s.t += 1 / FPS;
        s.run(1, 0, 0, open());
        assertEquals(W / 2f, s.last.x, 15);
        assertEquals(H / 2f, s.last.y, 15);
    }

    @Test
    public void badMouthValueDoesNotKeepScrolling() {
        CoreTest.Sim s = sim(false);
        s.run(1, 0, 0, open());
        s.run(0.2, 0, 0, mouthOpen());
        Map<String, Float> bad = open();
        bad.put("jawOpen", Float.NaN);
        s.run(3, 0, 0, bad);
        assertEquals(0, count(s, ActionType.SCROLL_DOWN));
    }
}
