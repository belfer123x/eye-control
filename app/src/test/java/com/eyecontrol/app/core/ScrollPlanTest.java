package com.eyecontrol.app.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ScrollPlanTest {

    private static final int NONE = ScrollPlan.NO_KEYBOARD;

    /** Phone, phone turned, small phone, tablet, tiny screens, square, very long. */
    private static final int[][] SCREENS = {
            {1080, 2400}, {2400, 1080}, {720, 1280}, {1600, 2560}, {240, 320}, {320, 240}, {48, 48}, {500, 3000}};

    @Test
    public void theFingerGoesDownOnTheCursor() {
        float[] down = ScrollPlan.scroll(true, 1080, 2400, 300, 1200, NONE);
        float[] up = ScrollPlan.scroll(false, 1080, 2400, 300, 1200, NONE);
        for (float[] p : new float[][] {down, up}) {
            assertEquals(300, p[0], 0.01);
            assertEquals(1200, p[1], 0.01);
            assertEquals("straight", 300, p[2], 0.01);
            assertEquals(350, p[4], 0.01);
        }
        assertTrue("finger up = content down", down[3] < down[1]);
        assertTrue(up[3] > up[1]);
    }

    @Test
    public void withoutRoomTheStrokeStartsAsNearAsPossible() {
        // cursor near the top, scrolling down: the finger must go up, so it starts lower and ends at the top zone
        float edge = ScrollPlan.EDGE * 1080;
        assertEquals(edge, ScrollPlan.scroll(true, 1080, 2400, 500, 200, NONE)[3], 0.01);
        assertEquals(200, ScrollPlan.scroll(false, 1080, 2400, 500, 200, NONE)[1], 0.01);
        // and the other way round near the bottom
        assertEquals(2400 - edge, ScrollPlan.scroll(false, 1080, 2400, 500, 2200, NONE)[3], 0.01);
        assertEquals(2200, ScrollPlan.scroll(true, 1080, 2400, 500, 2200, NONE)[1], 0.01);
    }

    @Test
    public void everyCursorPlaceIsSafeOnEveryScreen() {
        for (int[] s : SCREENS) {
            int w = s[0], h = s[1];
            float edge = 0.10f * Math.min(w, h); // a bit less than the plan keeps, on purpose
            float usable = h - 2 * ScrollPlan.EDGE * Math.min(w, h);
            float[][] cursors = {
                    {0, 0}, {w - 1, 0}, {0, h - 1}, {w - 1, h - 1}, // corners
                    {w / 2f, h / 2f}, {0, h / 2f}, {w / 2f, 0}, {w / 2f, h - 1},
                    {-500, -500}, {w * 9f, h * 9f}, {Float.NaN, Float.NaN}};
            for (float[] c : cursors) {
                for (boolean way : new boolean[] {true, false}) {
                    String msg = w + "x" + h + " cursor " + c[0] + "," + c[1];
                    float[] p = ScrollPlan.scroll(way, w, h, c[0], c[1], NONE);
                    assertInside(msg, p, edge, edge, w - edge, h - edge);
                    float len = Math.abs(p[1] - p[3]) / usable;
                    assertTrue(msg + " length " + len, len >= 0.35f && len <= 0.40f);
                    assertInside(msg, ScrollPlan.swipe(way, w, h, c[1], NONE), edge, edge, w - edge, h - edge);
                }
            }
        }
    }

    @Test
    public void staysAboveAnOpenKeyboard() {
        // portrait and landscape; the old stroke started at 70% of the height, on the keyboard
        int[][] open = {{1080, 2400, 1500}, {2400, 1080, 480}, {720, 1280, 760}, {240, 320, 170}};
        for (int[] s : open) {
            int w = s[0], h = s[1], keyboard = s[2];
            assertTrue(h * 0.70f > keyboard);
            float edge = 0.10f * Math.min(w, h);
            for (float[] c : new float[][] {{0, 0}, {w - 1, 0}, {0, h - 1}, {w - 1, h - 1}, {w / 2f, keyboard}}) {
                for (boolean way : new boolean[] {true, false}) {
                    String msg = w + "x" + h + " cursor " + c[0] + "," + c[1];
                    float[] p = ScrollPlan.scroll(way, w, h, c[0], c[1], keyboard);
                    assertInside(msg, p, edge, edge, w - edge, keyboard - 1);
                    float len = Math.abs(p[1] - p[3]) / (keyboard - ScrollPlan.EDGE * Math.min(w, h));
                    assertTrue(msg + " length " + len, len >= 0.33f && len <= 0.40f);
                    assertInside(msg, ScrollPlan.swipe(way, w, h, c[1], keyboard), edge, edge, w - edge, keyboard - 1);
                }
            }
        }
    }

    @Test
    public void nothingIsSentWhenTheKeyboardLeavesNoRoom() {
        for (int top : new int[] {-10, 0, 100, 200}) {
            assertNull(ScrollPlan.scroll(true, 2400, 1080, 1200, 540, top));
            assertNull(ScrollPlan.swipe(true, 2400, 1080, 540, top));
        }
        assertNotNull(ScrollPlan.scroll(true, 2400, 1080, 1200, 540, 480));
    }

    @Test
    public void aKeyboardBelowTheUsedAreaChangesNothing() {
        assertArrayEquals(ScrollPlan.scroll(true, 1080, 2400, 300, 2300, NONE),
                ScrollPlan.scroll(true, 1080, 2400, 300, 2300, 2400), 0.01f);
    }

    @Test
    public void noScreenNoStroke() {
        assertNull(ScrollPlan.scroll(true, 0, 0, 0, 0, NONE));
        assertNull(ScrollPlan.swipe(true, 0, 2400, 0, NONE));
    }

    @Test
    public void swipeGoesSidewaysOnTheRowOfTheCursor() {
        float[] right = ScrollPlan.swipe(true, 1000, 2000, 700, NONE);
        assertArrayEquals(new float[] {200, 700, 800, 700, 250}, right, 0.01f);
        assertArrayEquals(new float[] {800, 700, 200, 700, 250}, ScrollPlan.swipe(false, 1000, 2000, 700, NONE), 0.01f);
    }

    private static void assertInside(String msg, float[] p, float left, float top, float right, float bottom) {
        assertNotNull(msg, p);
        for (int i = 0; i < 4; i += 2) {
            assertTrue(msg + " x " + p[i], p[i] >= left && p[i] <= right);
            assertTrue(msg + " y " + p[i + 1], p[i + 1] >= top && p[i + 1] <= bottom);
        }
    }
}
