package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** Eyes that don't behave like the textbook: one eye always closed, heavy lids, squints, yawns. */
public class RealEyesTest {
    private static final BlinkDetector.Event CLICK = BlinkDetector.Event.CLICK, PAUSE = BlinkDetector.Event.TOGGLE_PAUSE;

    private final BlinkDetector d = new BlinkDetector();
    private double t = 0;

    /** steps: {seconds, right, left}; 30 frames per second. */
    private List<BlinkDetector.Event> run(double[]... steps) {
        List<BlinkDetector.Event> out = new ArrayList<>();
        for (double[] s : steps) {
            for (int i = 0, n = (int) Math.round(s[0] * 30); i < n; i++, t += 1 / 30.0) {
                out.addAll(d.update(t, (float) s[1], (float) s[2]));
            }
        }
        return out;
    }

    private static double[] s(double sec, double r, double l) {
        return new double[] {sec, r, l};
    }

    @Test
    public void oneEyeAlwaysClosedTheOtherWorksAlone() {
        for (double bad : new double[] {0.55, 0.9}) {
            for (boolean right : new boolean[] {true, false}) {
                RealEyesTest e = new RealEyesTest();
                double b = bad;
                java.util.function.BiFunction<Double, Double, double[]> st =
                        (sec, good) -> right ? s(sec, b, good) : s(sec, good, b);
                assertTrue(e.run(st.apply(3.0, .05), st.apply(.15, .9), st.apply(2.0, .05)).isEmpty());
                assertFalse("cursor moves, bad eye " + bad, e.d.frozen(e.t));
                assertTrue("quick blink", e.run(st.apply(.15, .9), st.apply(1.0, .05)).isEmpty());
                assertEquals(List.of(CLICK), e.run(st.apply(.6, .9), st.apply(1.0, .05)));
                assertEquals(List.of(PAUSE), e.run(st.apply(2.0, .9), st.apply(1.0, .05)));
            }
        }
    }

    @Test
    public void bothEyesCountAgainWhenTheOtherOpens() {
        run(s(5, .9, .05), s(1, .05, .05));
        assertTrue("a wink is not a click", run(s(.6, .05, .9), s(1, .05, .05)).isEmpty());
        assertEquals(List.of(CLICK), run(s(.6, .9, .9), s(1, .05, .05)));
    }

    @Test
    public void halfDroopingEyeThatNeverBlinks() {
        for (double bad : new double[] {.30, .35, .40, .45}) {
            RealEyesTest e = new RealEyesTest();
            e.run(s(8, bad, .08));
            for (int i = 0; i < 5; i++) assertTrue(e.run(s(.15, bad, .9), s(2, bad, .08)).isEmpty());
            assertEquals("" + bad, List.of(CLICK), e.run(s(.6, bad, .9), s(1, bad, .08)));
            e.run(s(1, .08, .08), s(.15, .9, .9), s(1, .08, .08)); // it works again
            assertTrue("a wink is not a click", e.run(s(.6, .08, .9), s(1, .08, .08)).isEmpty());
        }
    }

    @Test
    public void winksOfTwoEyesNeverClick() {
        for (double sec : new double[] {.3, .6, 1.2, 2, 2.9, 3.1, 5}) {
            assertTrue("" + sec, run(s(1, .05, .05), s(sec, .9, .05), s(1, .05, .05), s(sec, .05, .9), s(1, .05, .05)).isEmpty());
        }
    }

    @Test
    public void lowLidsAfterABlinkDontPause() {
        for (double rest : new double[] {.35, .40, .45}) {
            RealEyesTest e = new RealEyesTest();
            assertTrue("" + rest, e.run(s(2, .05, .05), s(.15, .9, .9), s(30, rest, rest)).isEmpty());
            assertFalse("" + rest, e.d.frozen(e.t));
        }
    }

    @Test
    public void lowLidsWithNoBlinkYetDontPause() {
        for (double open : new double[] {0, 2}) {
            RealEyesTest e = new RealEyesTest();
            assertTrue("" + open, e.run(s(open, .05, .05), s(10, .50, .50)).isEmpty());
            assertFalse("" + open, e.d.frozen(e.t));
            assertEquals(List.of(CLICK), e.run(s(.6, .95, .95), s(1, .50, .50)));
        }
    }

    @Test
    public void squintThenQuickBlinkIsNotALongBlink() {
        assertTrue(run(s(1, .05, .05), s(.5, .9, .05), s(.15, .9, .9), s(1, .05, .05)).isEmpty());
        assertTrue(run(s(.15, .9, .9), s(.5, .9, .05), s(1, .05, .05)).isEmpty());
    }

    private static List<Controller.ActionType> face(double[][] steps) {
        Controller c = new Controller(new Controller.Config());
        List<Controller.ActionType> out = new ArrayList<>();
        double t = 0;
        for (double[] st : steps) { // {seconds, eyes closed, jaw open}
            Map<String, Float> m = new HashMap<>();
            m.put("eyeBlinkRight", (float) st[1]);
            m.put("eyeBlinkLeft", (float) st[1]);
            m.put("jawOpen", (float) st[2]);
            SyntheticFace f = new SyntheticFace(0, 0, 0, 0, 0);
            for (int i = 0; i < Math.round(st[0] * 30); i++, t += 1 / 30.0) {
                for (Controller.Action a : c.update(t, f.x, f.y, m, 1080, 2400).actions) out.add(a.type);
            }
        }
        out.remove(Controller.ActionType.CENTERED);
        return out;
    }

    @Test
    public void yawnDoesNotScrollAndClick() {
        assertTrue(face(new double[][] {{2, .05, 0}, {.2, .9, .3}, {.9, .9, .8}, {1, .05, 0}}).isEmpty());
        assertTrue("eyes open before the mouth closes",
                face(new double[][] {{2, .05, 0}, {.2, .9, .3}, {.9, .9, .8}, {1, .05, .8}, {1, .05, 0}}).isEmpty());
        assertTrue("scrolling still works after it", face(new double[][] {{2, .05, 0}, {.2, .9, .3}, {.9, .9, .8},
                {1, .05, 0}, {.6, .05, .8}}).contains(Controller.ActionType.SCROLL_DOWN));
    }

    @Test
    public void mouthThatRestsOpenCanStillClick() {
        assertTrue(face(new double[][] {{12, .05, .6}, {.6, .9, .6}, {1, .05, .6}}).contains(Controller.ActionType.TAP));
    }
}
