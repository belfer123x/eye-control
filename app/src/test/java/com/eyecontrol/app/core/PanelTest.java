package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/** The shared panel: hit test, layout and magnet targets. */
public class PanelTest {
    private static Panel panel(boolean modal) {
        return new Panel(100, 1000, 700, 1400, modal)
                .grid(3, 20, true, new String[][] {{"a", "א"}, {"b", "ב"}, {"c", "ג"}, {"d", "ד"}});
    }

    @Test
    public void firstKeyIsAtTheRightAndKeysDontOverlap() {
        Panel p = panel(true);
        assertTrue(p.keys.get(0).rect[0] > p.keys.get(1).rect[0]);
        assertTrue(p.keys.get(3).rect[1] > p.keys.get(0).rect[3]);
        for (Panel.Key k : p.keys) {
            assertTrue(p.contains(k.rect[0], k.rect[1]) && p.contains(k.rect[2], k.rect[3]));
            assertSame(k, p.hit((k.rect[0] + k.rect[2]) / 2, (k.rect[1] + k.rect[3]) / 2));
        }
    }

    @Test
    public void betweenKeysIsOnThePanelButOnNoKey() {
        Panel p = panel(true);
        assertNull(p.hit(105, 1005));
        assertTrue(p.contains(105, 1005));
        assertFalse(p.contains(50, 1005));
    }

    @Test
    public void magnetSkipsAppButtonsUnderThePanel() {
        float[] under = {200, 1100, 300, 1200}, away = {200, 100, 300, 200};
        List<float[]> app = List.of(under, away);
        assertSame(app, Panel.targets(null, app));
        List<float[]> keyboard = Panel.targets(panel(false), app);
        assertEquals(5, keyboard.size());
        assertTrue(keyboard.contains(away));
        assertFalse(keyboard.contains(under));
        assertEquals("under a modal panel only its keys", 4, Panel.targets(panel(true), app).size());
    }

    @Test
    public void menuKeysAreBigAndOnScreenOnEveryScreen() {
        int[][] screens = {{320, 480}, {360, 640}, {360, 780}, {411, 891}, {640, 320}, {780, 360}, {800, 1280}};
        for (int[] s : screens) {
            for (float d : new float[] {1f, 2.75f}) {
                int w = Math.round(s[0] * d), h = Math.round(s[1] * d);
                String name = s[0] + "x" + s[1];
                Panel p = MenuLayout.menu(w, h, d);
                assertTrue(p.modal);
                assertEquals(MenuLayout.ITEMS.length, p.keys.size());
                for (Panel.Key k : p.keys) {
                    float[] r = k.rect;
                    assertTrue(name, r[0] >= 0 && r[1] >= 0 && r[2] <= w && r[3] <= h);
                    assertTrue(name + " " + k.id, r[2] - r[0] >= 64 * d && r[3] - r[1] >= 64 * d);
                }
                Panel tab = MenuLayout.tab(w, h, d);
                assertTrue("reached with the cursor at the edge", tab.hit(0, h * 0.3f) != null);
                assertTrue(tab.bounds[1] >= 0 && tab.bounds[3] <= h);
                Panel.Key again = p.hit(20 * d, h * 0.3f);
                assertTrue(name + ": a second click where the tab was", again == null || again.id.equals("close"));
            }
        }
    }

    @Test
    public void menuClosesByItself() {
        assertFalse(MenuLayout.expired(10000, 9000, 9900));
        assertTrue("nobody uses it", MenuLayout.expired(40000, 9000, 39900));
        assertTrue("face gone", MenuLayout.expired(20000, 19000, 14000));
    }
}
