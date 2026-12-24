package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/** The magnet (Snapper): which button pulls the cursor, and how. */
public class MagnetTest {
    static final int W = 1080, H = 2340;

    static Snapper snapper(float strength, float radius, float[]... rects) {
        Snapper s = new Snapper();
        s.strength = strength;
        s.radiusPx = radius;
        s.setTargets(list(rects));
        return s;
    }

    static List<float[]> list(float[]... rects) {
        return new ArrayList<>(Arrays.asList(rects));
    }

    static boolean inside(float[] r, float[] p) {
        return p[0] >= r[0] && p[0] <= r[2] && p[1] >= r[1] && p[1] <= r[3];
    }

    static String str(float[] p) {
        return Math.round(p[0]) + "," + Math.round(p[1]);
    }

    // ---------------------------------------------------------------- which target wins

    @Test
    public void buttonInsideClickableCardWinsOverTheCard() {
        // A card (in scan order the parent comes first) with a small button in its corner.
        float[] card = {100, 100, 700, 500};
        float[] button = {560, 420, 680, 480};
        Snapper s = snapper(0.6f, 120, card, button);
        float[] p = s.apply(570, 430, W, H); // on the button, near its corner
        assertTrue("tap must stay on the button, got " + str(p), inside(button, p));
        assertTrue("pulled toward the button's center", p[0] > 570 && p[1] > 430);
    }

    @Test
    public void insideCardNearItsButtonTheCursorMovesFreely() {
        // Not dragged toward the card's center (away from the button)...
        float[] card = {100, 100, 700, 500};
        float[] button = {560, 420, 680, 480};
        Snapper s = snapper(0.6f, 120, card, button);
        float[] p = s.apply(540, 400, W, H); // in the card, 20 px from the button
        assertEquals(540, p[0], 0.001);
        assertEquals(400, p[1], 0.001);
    }

    @Test
    public void insideListRowNearItsSwitchTheTapStaysOnTheRow() {
        // ...nor onto a switch in a list row when aiming at the row's text.
        float[] row = {0, 600, 1080, 780};
        float[] toggle = {900, 650, 1040, 730};
        Snapper s = snapper(0.6f, 130, row, toggle);
        float[] p = s.apply(860, 690, W, H); // on the row, 40 px left of the switch
        assertEquals(860, p[0], 0.001);
        assertEquals(690, p[1], 0.001);
        float[] q = s.apply(960, 690, W, H); // on the switch: it pulls
        assertTrue(q[0] > 960 - 0.001 && inside(toggle, q));
    }

    @Test
    public void frameAndButtonWithSameBoundsStillPull() {
        float[] frame = {300, 300, 360, 360};
        Snapper s = snapper(0.6f, 120, frame, new float[] {300, 300, 360, 360});
        assertEquals(1, s.targetCount());
        assertTrue(s.apply(310, 310, W, H)[0] > 310);
    }

    @Test
    public void smallerOfTwoOverlappingTargetsWins() {
        // A floating button drawn over a full-width list row.
        float[] row = {0, 1750, 1080, 1950};
        float[] fab = {900, 1780, 1040, 1920};
        Snapper s = snapper(0.6f, 120, row, fab);
        float[] p = s.apply(920, 1800, W, H);
        assertTrue("pulled toward the floating button's center, got " + str(p), p[0] > 930 && p[1] > 1810);
    }

    @Test
    public void smallButtonNextToLockedBigTargetCanBeReached() {
        float[] big = {100, 1000, 400, 1300};   // 300x300: pulls on both axes
        float[] small = {400, 1100, 440, 1140}; // 40x40, touching big's right side
        Snapper s = snapper(0.6f, 120, big, small);
        for (float x = 250; x <= 425; x += 5) s.apply(x, 1120, W, H); // from the big one into the small one
        float[] p = s.apply(425, 1120, W, H);
        assertTrue("cursor well inside the small button must stay on it, got " + str(p), inside(small, p));
    }

    @Test
    public void keyboardKeysSwitchAfterAQuarterKeyButNotOnJitter() {
        float[][] keys = new float[10][];
        for (int i = 0; i < 10; i++) keys[i] = new float[] {i * 108, 1800, (i + 1) * 108, 1960};
        Snapper s = snapper(0.6f, 130, keys);
        float edge = 3 * 108; // between key 2 and key 3
        for (float x = 270; x <= edge; x += 6) s.apply(x, 1880, W, H); // on key 2, toward key 3
        // A few pixels of wobble across the edge: the cursor stays on key 2.
        for (int i = 0; i < 20; i++) {
            float[] p = s.apply(edge + (i % 2 == 0 ? 3 : -3), 1880, W, H);
            assertTrue("jitter flipped to the next key: " + str(p), p[0] < edge);
        }
        // Clearly onto key 3 (a third of the key): now key 3.
        float[] p = s.apply(edge + 36, 1880, W, H);
        assertTrue("should be on key 3 now: " + str(p), inside(keys[3], p));
    }

    @Test
    public void lockSurvivesRescanWithNewArrays() {
        float[] a = {300, 300, 360, 360}, b = {380, 300, 440, 360};
        Snapper s = snapper(0.6f, 120, a, b);
        s.apply(330, 330, W, H); // on a
        // The service sends fresh arrays every second.
        s.setTargets(list(new float[] {300, 300, 360, 360}, new float[] {380, 300, 440, 360}));
        float[] p = s.apply(372, 330, W, H); // in the gap, a bit closer to b
        assertTrue("still on a: " + str(p), p[0] < 372);
    }

    @Test
    public void lockDroppedWhenItsButtonIsGone() {
        float[] a = {300, 300, 360, 360}, b = {380, 300, 440, 360};
        Snapper s = snapper(0.6f, 120, a, b);
        s.apply(330, 330, W, H);
        s.setTargets(list(new float[] {380, 300, 440, 360})); // a disappeared
        float[] p = s.apply(365, 330, W, H);
        assertTrue("pulled toward b: " + str(p), p[0] > 365);
    }

    @Test
    public void farLockedTargetDoesNotBlockANearerOne() {
        float[] a = {0, 0, 50, 50};
        float[] b = {235, 0, 285, 50};
        Snapper s = snapper(0.6f, 100, a, b);
        s.apply(25, 25, W, H); // lock a
        // a is now 105 px away (out of reach), b 80 px (in reach)
        float[] p = s.apply(155, 25, W, H);
        assertTrue("b should pull on this very frame: " + str(p), p[0] > 156);
    }

    // ---------------------------------------------------------------- how it pulls

    @Test
    public void sameInputGivesSameOutput() {
        float[] a = {300, 300, 360, 360}, b = {380, 300, 440, 360};
        Snapper s = snapper(0.6f, 120, a, b);
        float[] first = s.apply(368, 330, W, H);
        for (int i = 0; i < 30; i++) {
            float[] p = s.apply(368, 330, W, H);
            assertEquals(first[0], p[0], 0.001f);
            assertEquals(first[1], p[1], 0.001f);
        }
    }

    @Test
    public void pullNeverReversesTheCursorEvenWithTooMuchStrength() {
        float[] small = {600, 600, 610, 610};
        for (float strength : new float[] {0.6f, 1f, 1.5f}) {
            Snapper s = snapper(strength, 120, small);
            float prev = -1;
            for (float x = 400; x <= 605; x += 1) {
                float out = s.apply(x, 605, W, H)[0];
                assertTrue("strength " + strength + ": moving right moved the cursor left at x=" + x,
                        out >= prev - 0.001f);
                assertTrue("past the center at x=" + x, out <= 605.001f);
                prev = out;
            }
        }
    }

    @Test
    public void bigAxisIsNotPulled() {
        float[] row = {0, 1000, 1080, 1100}; // full width
        Snapper s = snapper(0.6f, 120, row);
        float[] p = s.apply(200, 1080, W, H);
        assertEquals(200, p[0], 0.01);
        assertTrue(p[1] < 1080 && p[1] > 1040);
    }

    @Test
    public void strengthZeroIsOff() {
        float[] a = {300, 300, 360, 360};
        Snapper s = snapper(0f, 120, a);
        float[] p = s.apply(320, 320, W, H);
        assertEquals(320, p[0], 0.001);
        assertEquals(320, p[1], 0.001);
    }

    @Test
    public void badRectsAreIgnored() {
        List<float[]> l = new ArrayList<>();
        l.add(null);
        l.add(new float[] {10, 10, 10, 10});            // zero size
        l.add(new float[] {50, 50, 40, 40});            // upside down
        l.add(new float[] {Float.NaN, 0, 20, 20});
        l.add(new float[] {1, 2});                      // too short
        Snapper s = new Snapper();
        s.setTargets(l);
        assertEquals(0, s.targetCount());
        float[] p = s.apply(45, 45, W, H);
        assertEquals(45, p[0], 0.001);
        assertEquals(45, p[1], 0.001);
    }

    @Test
    public void zeroRadiusNeverGivesNaN() {
        Snapper s = snapper(0.6f, 0f, new float[] {300, 300, 360, 360});
        float[] p = s.apply(310, 310, W, H);
        assertFalse(Float.isNaN(p[0]) || Float.isNaN(p[1]));
        assertEquals(310, p[0], 0.001);
    }

    @Test
    public void changingTheCallersListLaterDoesNotChangeTheTargets() {
        List<float[]> l = list(new float[] {300, 300, 360, 360});
        Snapper s = new Snapper();
        s.setTargets(l);
        l.clear(); // e.g. a list reused by the caller
        assertEquals(1, s.targetCount());
        assertTrue(s.apply(310, 310, W, H)[0] > 310);
    }

    @Test
    public void targetsPreparedOnTheScanThreadWork() throws Exception {
        List<float[]> found = list(new float[] {40, 400, 1040, 700}, new float[] {880, 600, 1020, 680});
        Snapper.Targets[] box = new Snapper.Targets[1];
        Thread scan = new Thread(() -> box[0] = Snapper.prepare(found));
        scan.start();
        scan.join();
        found.clear();
        Snapper s = new Snapper();
        s.setPrepared(box[0]);
        assertEquals(2, s.targetCount());
        float[] p = s.apply(870, 640, W, H); // just left of the button, inside the card: free
        assertEquals(870, p[0], 0.001);
        float[] q = s.apply(1030, 640, W, H); // right of the button, still in the card: free
        assertEquals(1030, q[0], 0.001);
        float[] r = s.apply(950, 640, W, H); // on the button
        assertTrue(inside(new float[] {880, 600, 1020, 680}, r));
    }

    // ---------------------------------------------------------------- through the Controller

    @Test
    public void stillHeadNearButtonGivesStillCursor() {
        // The pulled point must not feed back into the next frame (no creeping or wobble).
        Controller c = new Controller(new Controller.Config());
        Map<String, Float> open = new HashMap<>();
        open.put("eyeBlinkRight", 0.05f);
        open.put("eyeBlinkLeft", 0.05f);
        double t = 0;
        for (int i = 0; i < 30; i++, t += 1 / 30.0) c.update(t, SyntheticFace.head(0, 0).x, SyntheticFace.head(0, 0).y, open, W, H);
        SyntheticFace f = SyntheticFace.head(3, 2);
        Controller.Output o = null;
        for (int i = 0; i < 60; i++, t += 1 / 30.0) o = c.update(t, f.x, f.y, open, W, H);
        float rx = o.x, ry = o.y; // resting point without a button
        float[] button = {rx + 15, ry - 30, rx + 75, ry + 30};
        c.snapper.setTargets(list(button));
        o = c.update(t, f.x, f.y, open, W, H);
        t += 1 / 30.0;
        float px = o.x, py = o.y;
        assertTrue("pulled toward the button: " + px, px > rx + 1);
        for (int i = 0; i < 60; i++, t += 1 / 30.0) {
            o = c.update(t, f.x, f.y, open, W, H);
            assertEquals(px, o.x, 0.5f);
            assertEquals(py, o.y, 0.5f);
        }
    }
}
