package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.eyecontrol.app.core.CoreTest.Sim;

import java.util.Arrays;
import java.util.Map;
import java.util.Random;

import org.junit.Test;

/**
 * What a trial of version 0.1 on a phone complained about: clicks next to the button, a cursor that
 * never rests, sticks on the way to the side, or stops. The sizes come from the app's face model on
 * photos of three faces, with the lids lowered, the head turned and camera noise added.
 */
public class LidsTest {
    static final int W = CoreTest.W, H = CoreTest.H;

    static Map<String, Float> eyes(double right, double left) { // the user's own right and left
        Map<String, Float> m = CoreTest.eyes((float) left);
        m.put("eyeBlinkLeft", (float) right);
        return m;
    }

    private static void frame(Sim s, double yaw, double pitch, double right, double left) {
        s.run(1 / CoreTest.FPS, yaw, pitch, eyes(right, left));
    }

    /** The lids come down in n frames; before they look closed the face already looks tilted up. */
    private static void clickWithLids(int n) {
        Sim s = new Sim(new Controller.Config());
        s.run(3, 2, 3, eyes(.1, .1));
        float x = s.last.x, y = s.last.y;
        s.actions.clear();
        for (int i = 1; i <= n; i++) frame(s, 2, 3 - 3.0 * i / n, .1 + .4 * i / n, .1 + .4 * i / n);
        s.run(.6, 2, 0, eyes(.85, .85));
        for (int i = n; i > 0; i--) frame(s, 2, 3 - 3.0 * i / n, .1 + .4 * i / n, .1 + .4 * i / n);
        s.run(1, 2, 3, eyes(.1, .1));
        assertEquals("[TAP]", s.types().toString());
        assertEquals("tap beside the place", 0, Math.hypot(s.actions.get(0).x - x, s.actions.get(0).y - y), 10);
        assertEquals("and the cursor is back there", 0, Math.hypot(s.last.x - x, s.last.y - y), 60);
    }

    @Test
    public void aClickLandsWhereTheCursorWasBeforeTheLidsMoved() {
        clickWithLids(3);  // 0.1 s
        clickWithLids(9);  // 0.3 s
    }

    @Test
    public void aFarEyeThatLooksHalfClosedDoesNotHoldTheCursor() {
        for (double far : new double[] {.36, .5, .6}) {
            Sim s = new Sim(new Controller.Config());
            s.run(5, 0, 0, eyes(.12, .12));
            for (int i = 1; i <= 12; i++) frame(s, i, 0, .12, .12 + (far - .12) * i / 12);
            s.run(.4, 12, 0, eyes(.12, far));
            assertTrue("0.8 s after the start, eye " + far + ": " + s.last.x, s.last.x > W * 0.95);
        }
    }

    @Test
    public void anEyeAtTheEdgeOfHalfClosedDoesNotKeepStoppingTheCursor() {
        Sim s = new Sim(new Controller.Config());
        s.run(5, 0, 0, eyes(.12, .12));
        int still = 0;
        float x = 0;
        for (int i = 0; i < 300; i++) { // above and below the limit in turns, while the head moves slowly
            frame(s, 6 * Math.sin(i / 30.0), 0, .12, i % 8 < 4 ? .40 : .25);
            if (s.last.x == x) still++;
            x = s.last.x;
        }
        assertTrue("stood still in " + still + " of 300 frames", still < 60);
    }

    @Test
    public void openEyesThatLookHalfClosedStillWork() {
        Sim s = new Sim(new Controller.Config());
        s.run(3, 0, 0, eyes(.5, .5)); // narrow eyes, or a phone held low
        s.run(1, 6, 0, eyes(.5, .5));
        assertTrue("cursor follows the head: " + s.last.x, s.last.x > W * 0.7);
        assertEquals("[CENTERED]", s.types().toString()); // no pause, no tap
        s.run(.6, 6, 0, eyes(.85, .85));
        s.run(1, 6, 0, eyes(.5, .5));
        assertEquals("[CENTERED, TAP]", s.types().toString());
    }

    @Test
    public void aBlinkWhileCenteringIsNotTakenForOpenEyes() {
        BlinkDetector d = new BlinkDetector();
        d.openEyes(.9f, .9f);
        assertEquals(.15f, d.levels()[0], 0f);
        Sim s = new Sim(new Controller.Config());
        s.run(.75, 0, 0, eyes(.1, .1)); // the frames of the center start after 0.6 s
        s.run(.1, 0, 0, eyes(.55, .55));
        s.run(1, 0, 0, eyes(.1, .1));
        assertTrue("open level " + s.c.blink.levels()[0], s.c.blink.levels()[0] < .15f);
    }

    /** Shake as the face model makes it in the evening: slow, 0.2 degrees. */
    @Test
    public void aRestingCursorRests() {
        Sim s = new Sim(new Controller.Config());
        s.run(3, 0, 0, eyes(.1, .1));
        Random r = new Random(4);
        double a = 0, b = 0;
        int moved = 0, n = 1800;
        float x = s.last.x, y = s.last.y, far = 0;
        for (int i = 0; i < n; i++) {
            a = .8 * a + .6 * .2 * r.nextGaussian();
            b = .8 * b + .6 * .2 * r.nextGaussian();
            frame(s, a, b, .1, .1);
            if (Math.hypot(s.last.x - x, s.last.y - y) > .5) moved++;
            x = s.last.x;
            y = s.last.y;
            far = Math.max(far, Math.max(Math.abs(x - W / 2f), Math.abs(y - H / 2f)));
        }
        assertTrue("moved in " + moved + " of " + n + " frames", moved < n * 0.15); // version 0.3: about 0.88
        assertTrue("went " + far + " px away", far < 150);
    }

    @Test
    public void aCursorRestingNearTheEdgeCanStillGetThere() {
        Sim s = new Sim(new Controller.Config());
        s.run(3, 0, 0, eyes(.1, .1));
        double pitch = 0;
        while (s.last.y > 45) frame(s, 0, pitch -= .1, .1, .1);
        s.run(2, 0, pitch, eyes(.1, .1));
        assertTrue("rests near the top: " + s.last.y, s.last.y < 45);
        s.run(1, 0, pitch - 4, eyes(.1, .1));
        assertEquals("the head points above the screen", 0, s.last.y, 0f);
    }

    @Test
    public void theHeadIsReadFromPointsThatLidsAndMouthDoNotMove() {
        SyntheticFace f = SyntheticFace.head(7, 4);
        float[] before = Face.head(f.x, f.y);
        int[] rigid = new int[Face.RIGID.length];
        float side = 0;
        for (int i = 0; i < rigid.length; i++) {
            rigid[i] = (int) Face.RIGID[i][0];
            side += Face.RIGID[i][1];
        }
        assertEquals("both sides must match", 0f, side, 0f);
        Arrays.sort(rigid);
        for (int i = 0; i < f.y.length; i++) if (Arrays.binarySearch(rigid, i) < 0) f.y[i] += 9; // lids, lips, chin
        for (int eye : new int[] {33, 133, 145, 159, 263, 362, 374, 386, 13, 14, 152}) {
            assertTrue("point " + eye, Arrays.binarySearch(rigid, eye) < 0);
        }
        assertEquals(before[0], Face.head(f.x, f.y)[0], 0f);
        assertEquals(before[1], Face.head(f.x, f.y)[1], 0f);
    }
}
