package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ClickModesTest {
    @Test
    public void armedModeIsUsedOnce() {
        ClickModes m = new ClickModes();
        assertEquals(ClickModes.Mode.TAP, m.use());
        m.arm(ClickModes.Mode.LONG_PRESS);
        assertEquals(ClickModes.Mode.LONG_PRESS, m.mode());
        assertEquals(ClickModes.Mode.LONG_PRESS, m.use());
        assertEquals(ClickModes.Mode.TAP, m.use());
    }

    @Test
    public void cancelGoesBackToTap() {
        ClickModes m = new ClickModes();
        m.arm(ClickModes.Mode.DOUBLE_TAP);
        m.cancel();
        assertEquals(ClickModes.Mode.TAP, m.use());
    }

    @Test
    public void swipeStaysAwayFromEveryEdge() {
        int w = 1080, h = 2340;
        for (float x = 0; x <= w; x += 90) for (float y = 0; y <= h; y += 90) for (boolean down : new boolean[] {true, false}) {
            float[] p = Swipe.vertical(x, y, w, h, down);
            assertTrue(p[0] >= 0.119f * w && p[0] <= 0.881f * w && p[0] == p[2]);
            assertTrue(Math.min(p[1], p[3]) >= 0.119f * h && Math.max(p[1], p[3]) <= 0.881f * h);
            assertEquals(down ? -0.35f * h : 0.35f * h, p[3] - p[1], 1f);
        }
        assertEquals(700f, Swipe.vertical(700, 1200, w, h, true)[0], 0.01f);
    }
}
