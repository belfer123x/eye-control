package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

public class ActionMenuTest {
    static final int W = 1080, H = 2340;
    static final float D = 3f;
    /** {width px, height px, density}: phones, a small phone, a tablet, and each one turned. */
    static final float[][] SCREENS = {
            {1080, 2340, 3f}, {1440, 3200, 3.5f}, {720, 1600, 2f}, {640, 960, 2f}, {1600, 2560, 2f},
            {2340, 1080, 3f}, {3200, 1440, 3.5f}, {1600, 720, 2f}, {960, 640, 2f}, {2560, 1600, 2f}};

    private static ActionMenu menu() {
        ActionMenu m = new ActionMenu();
        m.setScreen(W, H, D);
        return m;
    }

    private static ActionMenu.Result tap(ActionMenu m, double t, float[] r) {
        return m.tap(t, (r[0] + r[2]) / 2, (r[1] + r[3]) / 2);
    }

    private static ActionMenu.Result choose(ActionMenu m, double t, ActionMenu.Item item) {
        assertFalse(m.isOpen());
        assertEquals(ActionMenu.Kind.NOTHING, tap(m, t, m.handle()).kind);
        assertTrue(m.isOpen());
        return tap(m, t, m.button(item.ordinal()));
    }

    @Test
    public void buttonsAreBigAndInsideEveryScreen() {
        for (float[] s : SCREENS) {
            ActionMenu m = new ActionMenu();
            m.setScreen((int) s[0], (int) s[1], s[2]);
            String name = (int) s[0] + "x" + (int) s[1];
            for (int i = 0; i < m.count(); i++) {
                float[] b = m.button(i);
                assertTrue(name + " inside", b[0] >= 0 && b[1] >= 0 && b[2] <= s[0] && b[3] <= s[1]);
                assertTrue(name + " width " + (b[2] - b[0]) / s[2], b[2] - b[0] >= 64 * s[2]);
                assertTrue(name + " height " + (b[3] - b[1]) / s[2], b[3] - b[1] >= 64 * s[2]);
                assertFalse(name + " covers the handle", overlap(b, m.handle()));
                for (int j = 0; j < i; j++) assertFalse(name + " overlap", overlap(b, m.button(j)));
            }
            float[] h = m.handle();
            assertEquals(name + " handle on the right edge", s[0], h[2], 0.01f);
            assertEquals(name + " handle in the middle", s[1] / 2, (h[1] + h[3]) / 2, 0.01f);
        }
    }

    private static boolean overlap(float[] a, float[] b) {
        return a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3];
    }

    @Test
    public void tapsOutsideTheHandleAreNormalWhileClosed() {
        ActionMenu m = menu();
        ActionMenu.Result r = m.tap(0, 500, 700);
        assertEquals(ActionMenu.Kind.TAP, r.kind);
        assertEquals(500, r.x, 0);
        assertEquals(700, r.y, 0);
        assertFalse(m.covers(500, 700));
    }

    @Test
    public void cursorPushedToTheEdgeHitsTheHandle() {
        ActionMenu m = menu();
        assertEquals(ActionMenu.Kind.NOTHING, m.tap(0, W - 1, H / 2f).kind);
        assertTrue(m.isOpen());
        assertEquals(ActionMenu.Kind.NOTHING, m.tap(1, W - 1, H / 2f).kind); // again = close
        assertFalse(m.isOpen());
    }

    @Test
    public void everyButtonDoesItsActionAndClosesTheMenu() {
        Set<ActionMenu.Kind> seen = new HashSet<>();
        for (ActionMenu.Item item : ActionMenu.Item.values()) {
            ActionMenu m = menu();
            ActionMenu.Result r = choose(m, 0, item);
            assertFalse(item + " closes the menu", m.isOpen());
            boolean oneShot = item == ActionMenu.Item.LONG_PRESS || item == ActionMenu.Item.DOUBLE_TAP
                    || item == ActionMenu.Item.DRAG;
            assertEquals(item + " armed", oneShot, m.isArmed());
            if (oneShot || item == ActionMenu.Item.CLOSE) {
                assertEquals(ActionMenu.Kind.NOTHING, r.kind);
            } else {
                assertEquals(item.name(), r.kind.name());
                seen.add(r.kind);
            }
        }
        assertEquals(11, seen.size());
    }

    @Test
    public void tapBesideTheButtonsClosesButANearMissDoesNot() {
        ActionMenu m = menu();
        tap(m, 0, m.handle());
        float[] a = m.button(0);
        assertEquals(ActionMenu.Kind.NOTHING, m.tap(1, a[0] - 4 * D, a[1] + 5).kind); // the gap
        assertTrue(m.isOpen());
        assertEquals(ActionMenu.Kind.NOTHING, m.tap(2, W / 2f, 5).kind); // far away: never sent to the app
        assertFalse(m.isOpen());
    }

    @Test
    public void longPressAndDoubleTapWorkOnce() {
        ActionMenu m = menu();
        choose(m, 0, ActionMenu.Item.LONG_PRESS);
        assertNotNull(m.hint());
        ActionMenu.Result r = m.tap(3, 200, 300);
        assertEquals(ActionMenu.Kind.LONG_PRESS, r.kind);
        assertEquals(200, r.x, 0);
        assertEquals(300, r.y, 0);
        assertNull(m.hint());
        assertEquals(ActionMenu.Kind.TAP, m.tap(4, 200, 300).kind);
        choose(m, 5, ActionMenu.Item.DOUBLE_TAP);
        assertEquals(ActionMenu.Kind.DOUBLE_TAP, m.tap(6, 200, 300).kind);
        assertEquals(ActionMenu.Kind.TAP, m.tap(7, 200, 300).kind);
    }

    @Test
    public void dragTakesTwoTaps() {
        ActionMenu m = menu();
        choose(m, 0, ActionMenu.Item.DRAG);
        assertEquals(ActionMenu.Kind.NOTHING, m.tap(10, 100, 200).kind);
        assertTrue(m.isArmed());
        ActionMenu.Result r = m.tap(20, 600, 900); // each step has its own 15 seconds
        assertEquals(ActionMenu.Kind.DRAG, r.kind);
        assertEquals(100, r.x, 0);
        assertEquals(200, r.y, 0);
        assertEquals(600, r.x2, 0);
        assertEquals(900, r.y2, 0);
        assertFalse(m.isArmed());
    }

    @Test
    public void armedModeIsCancelledFromTheHandle() {
        ActionMenu m = menu();
        choose(m, 0, ActionMenu.Item.DRAG);
        m.tap(1, 100, 200);
        assertEquals(ActionMenu.Kind.NOTHING, tap(m, 2, m.handle()).kind);
        assertFalse(m.isArmed());
        assertFalse(m.isOpen());
        assertEquals(ActionMenu.Kind.TAP, m.tap(3, 600, 900).kind);
    }

    @Test
    public void armedModeTimesOut() {
        ActionMenu m = menu();
        choose(m, 0, ActionMenu.Item.LONG_PRESS);
        assertFalse(m.tick(14.9));
        assertTrue(m.tick(15.1));
        assertFalse(m.tick(15.2)); // told once
        assertFalse(m.isArmed());
        choose(m, 20, ActionMenu.Item.LONG_PRESS);
        assertEquals("late tap is a normal tap even without tick()",
                ActionMenu.Kind.TAP, m.tap(40, 200, 300).kind);
    }

    @Test
    public void turningTheScreenAsksForTheDragStartAgain() {
        ActionMenu m = menu();
        choose(m, 0, ActionMenu.Item.DRAG);
        m.tap(1, 100, 2200);
        assertFalse(m.setScreen(W, H, D));
        assertTrue(m.setScreen(H, W, D)); // y = 2200 is now off the screen
        assertEquals(ActionMenu.Kind.NOTHING, m.tap(2, 300, 400).kind);
        ActionMenu.Result r = m.tap(3, 500, 600);
        assertEquals(ActionMenu.Kind.DRAG, r.kind);
        assertEquals(400, r.y, 0);
    }

    @Test
    public void magnetGetsTheButtonsOnlyWhileOpen() {
        ActionMenu m = menu();
        assertEquals(1, m.targets().size()); // the handle
        tap(m, 0, m.handle());
        assertEquals(1 + m.count(), m.targets().size());
        assertTrue(m.covers(5, 5));
        Snapper s = new Snapper();
        s.strength = 0.6f;
        s.setTargets(m.targets());
        float[] b = m.button(4);
        float[] p = s.apply(b[0] + 10, b[1] + 10, W, H); // corner of a button: pulled toward its middle
        assertTrue(p[0] > b[0] + 50 && p[1] > b[1] + 50);
        assertEquals(4, m.hit(p[0], p[1]));
    }
}
