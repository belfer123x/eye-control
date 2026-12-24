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
 * Blink / pause / face-gesture tests with phone-like input: uneven frame times,
 * dropped frames, noisy scores, natural blinks, lowered lids, uneven eyes.
 */
public class BlinkTest {
    static final BlinkDetector.Event CLICK = BlinkDetector.Event.CLICK;
    static final BlinkDetector.Event PAUSE = BlinkDetector.Event.TOGGLE_PAUSE;

    /** Plays eye scores into a BlinkDetector like a phone camera would. */
    static class Feed {
        final BlinkDetector d;
        final Random rnd;
        double fps = 30, jitter = 0, noise = 0;
        /** Chance a frame is dropped, and chance of a longer camera hiccup (0.2-0.5 s). */
        double drop = 0, hiccup = 0;
        double t = 0;
        double baseR = 0.08, baseL = 0.08;
        final List<BlinkDetector.Event> events = new ArrayList<>();
        /** Longest stretch the cursor stayed frozen, seconds. */
        double longestFrozen = 0;
        private double frozenSince = -1;
        float maxProgress = 0;

        Feed(long seed) {
            this(new BlinkDetector(), seed);
        }

        Feed(BlinkDetector d, long seed) {
            this.d = d;
            this.rnd = new Random(seed);
        }

        interface Profile {
            double[] at(double s);
        }

        void play(double seconds, Profile p) {
            double t0 = t, end = t + seconds;
            while (t < end) {
                double[] v = p.at(t - t0);
                if (rnd.nextDouble() >= drop) sample(v[0], v[1]);
                t += (1 / fps) * (1 + jitter * (rnd.nextDouble() * 2 - 1));
                if (rnd.nextDouble() < hiccup) t += 0.2 + 0.3 * rnd.nextDouble();
            }
        }

        void sample(double r, double l) {
            float fr = clamp(r + noise * (rnd.nextDouble() * 2 - 1));
            float fl = clamp(l + noise * (rnd.nextDouble() * 2 - 1));
            events.addAll(d.update(t, fr, fl));
            maxProgress = Math.max(maxProgress, d.clickProgress(t));
            if (d.frozen(t)) {
                if (frozenSince < 0) frozenSince = t;
                longestFrozen = Math.max(longestFrozen, t - frozenSince);
            } else {
                frozenSince = -1;
            }
        }

        void open(double seconds) {
            play(seconds, s -> new double[] {baseR, baseL});
        }

        /** No frames at all (camera hiccup, or the face was lost). */
        void gap(double seconds) {
            t += seconds;
        }

        /** Lids drop in 50 ms, stay down `hold` s, come back up in 80 ms. */
        void blink(double hold, double peakR, double peakL) {
            final double down = 0.05, up = 0.08;
            play(down + hold + up, s -> {
                double k = s < down ? s / down : s < down + hold ? 1 : Math.max(0, 1 - (s - down - hold) / up);
                return new double[] {baseR + k * (peakR - baseR), baseL + k * (peakL - baseL)};
            });
        }

        /** A natural blink: 100-300 ms, peak 0.6-0.95. */
        void naturalBlink() {
            double peak = 0.6 + 0.35 * rnd.nextDouble();
            blink(0.0 + 0.17 * rnd.nextDouble(), peak, Math.min(1, peak + 0.1 * (rnd.nextDouble() - 0.5)));
        }

        /** Normal use: open with natural blinks every 2-5 s. */
        void use(double seconds) {
            double end = t + seconds;
            while (t < end) {
                open(2 + 3 * rnd.nextDouble());
                naturalBlink();
            }
        }

        void clear() {
            events.clear();
            maxProgress = 0;
            longestFrozen = 0;
        }

        static float clamp(double v) {
            return (float) Math.max(0, Math.min(1, v));
        }
    }

    static Feed phone(long seed, double fps) {
        Feed f = new Feed(seed);
        f.fps = fps;
        f.jitter = 0.3;
        f.noise = 0.04;
        return f;
    }

    // ------------------------------------------------------------ long sessions

    @Test
    public void tenMinutesOfNaturalBlinksThenAClickStillWorks() {
        for (double fps : new double[] {15, 30}) {
            Feed f = phone(7, fps);
            f.use(600);
            assertTrue(fps + " fps: no events from natural blinks: " + f.events, f.events.isEmpty());
            f.blink(0.6, 0.9, 0.9);
            f.open(1);
            assertEquals(fps + " fps", List.of(CLICK), f.events);
        }
    }

    @Test
    public void restingEyesClosedForAMinuteThenClickStillWorks() {
        Feed f = phone(3, 20);
        f.use(20);
        f.blink(60, 0.9, 0.9);
        f.open(3);
        assertEquals(List.of(PAUSE), f.events);
        f.clear();
        f.use(5);
        f.blink(0.6, 0.9, 0.9);
        f.open(1);
        assertEquals(List.of(CLICK), f.events);
    }

    @Test
    public void noisyLongCloseTogglesPauseOnce() {
        Feed f = phone(5, 20);
        f.use(10);
        f.noise = 0.1;
        f.blink(5, 0.85, 0.85);
        f.noise = 0.04;
        f.open(2);
        assertEquals(List.of(PAUSE), f.events);
    }

    @Test
    public void quickBlinksAtFifteenFpsDoNothing() {
        Feed f = phone(11, 15);
        for (int i = 0; i < 40; i++) {
            f.open(1.5);
            f.blink(0.02 * (i % 4), 0.9, 0.9); // 1-3 frames
        }
        assertTrue(f.events.toString(), f.events.isEmpty());
    }

    @Test
    public void everyDeliberateBlinkClicksOnceEvenAtFifteenFpsWithNoise() {
        for (long seed = 0; seed < 30; seed++) {
            Feed f = phone(seed, 15);
            f.noise = 0.08;
            f.use(8);
            f.clear();
            f.blink(0.45 + 0.4 * f.rnd.nextDouble(), 0.85, 0.85);
            f.open(1.5);
            assertEquals("seed " + seed, List.of(CLICK), f.events);
        }
    }

    @Test
    public void droppedFramesAndHiccupsDoNotTurnNaturalBlinksIntoClicks() {
        for (double fps : new double[] {15, 30}) {
            Feed f = phone(13, fps);
            f.drop = 0.15;
            f.hiccup = 0.03;
            f.use(300);
            assertTrue(fps + " fps: " + f.events, f.events.isEmpty());
        }
    }

    @Test
    public void halfHourSessionLookingUpAndDownWithOccasionalClicks() {
        Feed f = phone(21, 20);
        int clicks = 0;
        for (int minute = 0; minute < 30; minute++) {
            double lids = minute % 3 == 2 ? 0.40 : 0.08;  // every third minute: looking down
            f.baseR = f.baseL = lids;
            f.use(50);
            f.blink(0.6, 0.92, 0.92);
            f.open(2);
            clicks++;
        }
        List<BlinkDetector.Event> want = new ArrayList<>();
        for (int i = 0; i < clicks; i++) want.add(CLICK);
        assertEquals(want, f.events);
    }

    // ------------------------------------------------------------ lids not fully open

    @Test
    public void lookingDownDoesNotFreezeTheCursorForLong() {
        // Looking at the bottom of the phone lowers the lids to ~0.42 and they stay there.
        Feed f = phone(1, 30);
        f.use(10);
        f.clear();
        f.play(4, s -> new double[] {0.42, 0.42});
        assertTrue("no events: " + f.events, f.events.isEmpty());
        assertTrue("cursor frozen for " + f.longestFrozen + " s", f.longestFrozen < 0.6);
        // and a deliberate blink from there clicks
        f.baseR = f.baseL = 0.42;
        f.blink(0.6, 0.95, 0.95);
        f.open(1);
        assertEquals(List.of(CLICK), f.events);
    }

    @Test
    public void blinkThatEndsInLoweredLidsIsNotAPause() {
        // people often blink while glancing down: the lids come back up only to ~0.45
        for (long seed = 0; seed < 10; seed++) {
            Feed f = phone(seed, 20);
            f.use(10);
            f.clear();
            f.blink(0.1, 0.9, 0.9);
            f.play(4, s -> new double[] {0.45, 0.45});
            assertTrue("seed " + seed + ": " + f.events, f.events.isEmpty());
            assertTrue("seed " + seed + " frozen " + f.longestFrozen, f.longestFrozen < 1.0);
        }
    }

    @Test
    public void slowSquintIsNotAClickOrAPause() {
        for (double hold : new double[] {0.8, 3.0}) {
            Feed f = phone(2, 30);
            f.use(10);
            f.clear();
            // squinting at small text: lids close slowly to 0.65, stay, relax slowly
            f.play(1.0, s -> new double[] {0.08 + 0.57 * s, 0.08 + 0.57 * s});
            f.play(hold, s -> new double[] {0.65, 0.65});
            f.play(1.0, s -> new double[] {0.65 - 0.57 * s, 0.65 - 0.57 * s});
            f.open(1);
            assertTrue("hold " + hold + ": " + f.events, f.events.isEmpty());
            assertEquals("no click ring", 0f, f.maxProgress, 0.3f);
        }
    }

    @Test
    public void smilingIsNotAPause() {
        // a smile raises the scores to ~0.5 within 0.3 s and keeps them there, noisy
        Feed f = phone(4, 30);
        f.use(10);
        f.clear();
        f.noise = 0.07;
        f.play(0.3, s -> new double[] {0.08 + 1.4 * s, 0.08 + 1.4 * s});
        f.play(5, s -> new double[] {0.5, 0.5});
        f.play(0.3, s -> new double[] {0.5 - 1.4 * s, 0.5 - 1.4 * s});
        f.open(1);
        assertTrue(f.events.toString(), f.events.isEmpty());
    }

    @Test
    public void droopyEyeDoesNotStickTheCursorOrTurnBlinksIntoClicks() {
        // the left eye sits half closed (0.62) for a while, the right is normal
        Feed f = phone(6, 30);
        f.use(10);
        f.clear();
        f.baseL = 0.62;
        for (int i = 0; i < 4; i++) {
            f.open(1.5);
            f.blink(0.12, 0.9, 0.9); // natural blinks
        }
        f.open(1.5);
        assertTrue("natural blinks are not clicks: " + f.events, f.events.isEmpty());
        assertFalse("cursor not frozen", f.d.frozen(f.t));
        assertTrue("cursor frozen for " + f.longestFrozen + " s", f.longestFrozen < 1.0);
        f.blink(0.6, 0.9, 0.9);
        f.open(1);
        assertEquals(List.of(CLICK), f.events);
    }

    @Test
    public void weakAndUnevenEyesStillClick() {
        // right eye reaches 0.9 when closed, the left only 0.45
        Feed f = phone(8, 20);
        f.noise = 0.03;
        for (int i = 0; i < 10; i++) {
            f.open(3);
            f.blink(0.1, 0.9, 0.45);
        }
        assertTrue(f.events.toString(), f.events.isEmpty());
        f.blink(0.6, 0.9, 0.45);
        f.open(1);
        assertEquals(List.of(CLICK), f.events);
    }

    // ------------------------------------------------------------ dropped frames / face lost

    @Test
    public void droppedFramesDuringANaturalBlinkAreNotAClick() {
        Feed f = new Feed(1);
        f.open(2);
        f.play(0.1, s -> new double[] {0.9, 0.9}); // 3 closed frames
        f.gap(0.4);                                  // camera drops frames
        f.open(1);
        assertTrue(f.events.toString(), f.events.isEmpty());
    }

    @Test
    public void faceLostMidBlinkDoesNotPauseOrClick() {
        Feed f = new Feed(1);
        f.open(2);
        f.play(0.1, s -> new double[] {0.9, 0.9});
        f.gap(2.0); // MediaPipe lost the face; no samples
        f.open(1);
        assertTrue(f.events.toString(), f.events.isEmpty());
        assertFalse(f.d.frozen(f.t));
        assertEquals(0f, f.d.clickProgress(f.t), 0f);
    }

    @Test
    public void shortGapInsideADeliberateBlinkStillClicks() {
        Feed f = new Feed(1);
        f.open(2);
        f.play(0.3, s -> new double[] {0.9, 0.9});
        f.gap(0.25);
        f.play(0.3, s -> new double[] {0.9, 0.9});
        f.open(1);
        assertEquals(List.of(CLICK), f.events);
    }

    @Test
    public void longGapCountsOnlyTheClosedTimeSeen() {
        // face lost for 0.8 s in the middle of a held blink: only the seen 0.3 + 0.3 s count
        Feed f = new Feed(1);
        f.open(2);
        f.play(0.3, s -> new double[] {0.9, 0.9});
        f.gap(0.8);
        f.play(0.3, s -> new double[] {0.9, 0.9});
        f.open(1);
        assertEquals(List.of(CLICK), f.events);
        // ...so a pause still needs 1.5 s of closed eyes actually seen
        f.clear();
        f.open(1);
        f.play(1.0, s -> new double[] {0.9, 0.9});
        f.gap(1.0);
        f.play(0.3, s -> new double[] {0.9, 0.9});
        assertTrue(f.events.toString(), f.events.isEmpty());
        f.play(0.3, s -> new double[] {0.9, 0.9});
        assertEquals(List.of(PAUSE), f.events);
    }

    @Test
    public void clickRingFillsDuringADeliberateBlink() {
        Feed f = new Feed(1);
        f.open(2);
        f.play(0.2, s -> new double[] {0.9, 0.9});
        float half = f.d.clickProgress(f.t);
        assertTrue("about half way: " + half, half > 0.35f && half < 0.65f);
        f.play(0.3, s -> new double[] {0.9, 0.9});
        assertEquals(1f, f.d.clickProgress(f.t), 0f);
        f.open(0.5);
        assertEquals(0f, f.d.clickProgress(f.t), 0f);
    }

    // ------------------------------------------------------------ face gestures

    @Test
    public void talkingDoesNotScroll() {
        // speech: the jaw goes 0.5 / 0.3 a few times a second, never closing fully
        HoldGesture g = new HoldGesture(0.45f, 0.25f, 0.35, 0.9);
        boolean fired = false;
        for (int i = 0; i < 90; i++) {
            double t = i / 30.0;
            float jaw = (i % 8) < 5 ? 0.5f : 0.3f;
            fired |= g.update(t, jaw);
        }
        assertFalse(fired);
    }

    static Map<String, Float> face(float eyes) {
        Map<String, Float> m = new HashMap<>();
        m.put("eyeBlinkRight", eyes);
        m.put("eyeBlinkLeft", eyes);
        return m;
    }

    static List<Controller.ActionType> run(CoreTest.Sim s) {
        List<Controller.ActionType> out = new ArrayList<>();
        for (Controller.Action a : s.actions) out.add(a.type);
        return out;
    }

    @Test
    public void yawnIsNotAClickOrPause() {
        for (double closed : new double[] {0.8, 2.0}) {
            CoreTest.Sim s = new CoreTest.Sim(new Controller.Config());
            s.run(1, 0, 0, face(0.05f));
            s.actions.clear();
            Map<String, Float> yawnOpen = face(0.05f);
            yawnOpen.put("jawOpen", 0.85f);
            Map<String, Float> yawnShut = face(0.9f);
            yawnShut.put("jawOpen", 0.9f);
            s.run(0.4, 0, 0, yawnOpen);
            s.run(closed, 0, 0, yawnShut);
            s.run(0.3, 0, 0, yawnOpen);
            s.run(1, 0, 0, face(0.05f));
            List<Controller.ActionType> types = run(s);
            assertFalse(types.toString(), types.contains(Controller.ActionType.TAP));
            assertFalse(types.toString(), types.contains(Controller.ActionType.PAUSED));
        }
    }

    @Test
    public void raisedBrowsDuringAClickBlinkDoNotScroll() {
        CoreTest.Sim s = new CoreTest.Sim(new Controller.Config());
        s.run(1, 0, 0, face(0.05f));
        s.actions.clear();
        Map<String, Float> m = face(0.9f);
        m.put("browInnerUp", 0.8f);
        s.run(0.6, 0, 0, m);
        s.run(0.5, 0, 0, face(0.05f));
        assertEquals(List.of(Controller.ActionType.TAP), run(s));
    }

    @Test
    public void faceLostMidBlinkInControllerDoesNothing() {
        CoreTest.Sim s = new CoreTest.Sim(new Controller.Config());
        s.run(2, 0, 0, face(0.05f));
        s.actions.clear();
        s.run(0.1, 0, 0, face(0.9f));
        for (int i = 0; i < 60; i++) { // 2 s without a face
            s.c.noFace(CoreTest.W, CoreTest.H);
            s.t += 1 / 30.0;
        }
        s.run(1, 0, 0, face(0.05f));
        assertTrue(run(s).toString(), run(s).isEmpty());
        assertFalse(s.c.isPaused());
    }

    @Test
    public void resumingWithMouthOpenDoesNotScrollAtOnce() {
        CoreTest.Sim s = new CoreTest.Sim(new Controller.Config());
        s.run(1, 0, 0, face(0.05f));
        Map<String, Float> mouth = face(0.05f);
        mouth.put("jawOpen", 0.8f);
        s.run(0.2, 0, 0, mouth);  // mouth starts opening (talking to someone)...
        s.c.setPaused(true);      // ...and the user pauses from the app
        s.run(2.0, 0, 0, mouth);
        s.actions.clear();
        s.c.setPaused(false);     // resumed while the mouth is still open
        s.run(0.1, 0, 0, mouth);
        assertFalse(run(s).toString(), run(s).contains(Controller.ActionType.SCROLL_DOWN));
    }
}
