package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/** Which clickable nodes become magnet targets (rules taken out of EyeControlService). */
public class TargetFilterTest {
    static final int W = 1080, H = 2340;

    static boolean has(List<float[]> l, float a, float b, float c, float d) {
        for (float[] r : l) if (r[0] == a && r[1] == b && r[2] == c && r[3] == d) return true;
        return false;
    }

    @Test
    public void plainButtonsAreKept() {
        TargetFilter f = new TargetFilter(W, H);
        f.beginWindow(0, 0, W, H, false);
        f.addNode(100, 100, 300, 200, true, true);
        f.addNode(400, 100, 600, 200, true, true);
        List<float[]> t = f.finish();
        assertEquals(2, t.size());
        assertTrue(has(t, 100, 100, 300, 200));
    }

    @Test
    public void invisibleNotClickableTinyAndHugeAreDropped() {
        TargetFilter f = new TargetFilter(W, H);
        f.beginWindow(0, 0, W, H, false);
        f.addNode(100, 100, 300, 200, false, true);  // not visible
        f.addNode(100, 300, 300, 400, true, false);  // not clickable
        f.addNode(100, 500, 103, 600, true, true);   // 3 px wide
        f.addNode(0, 0, W, H * 0.5f, true, true);    // half the screen
        f.addNode(500, 500, 500, 600, true, true);   // empty
        f.addNode(Float.NaN, 0, 10, 10, true, true);
        assertEquals(0, f.finish().size());
    }

    @Test
    public void ourCursorOverlayNeitherAddsNorHides() {
        TargetFilter f = new TargetFilter(W, H);
        f.beginWindow(480, 1100, 600, 1220, true);   // the cursor overlay, on top
        f.addNode(480, 1100, 600, 1220, true, true);
        f.beginWindow(0, 0, W, H, false);            // the app under it
        f.addNode(500, 1120, 580, 1200, true, true); // a button right under the cursor
        List<float[]> t = f.finish();
        assertEquals(1, t.size());
        assertTrue(has(t, 500, 1120, 580, 1200));
    }

    @Test
    public void buttonsHiddenByAHigherWindowAreDropped() {
        TargetFilter f = new TargetFilter(W, H);
        f.beginWindow(0, 0, W, 900, false);          // notification shade pulled half down
        f.addNode(100, 700, 300, 800, true, true);   // a button in the shade
        f.beginWindow(0, 0, W, H, false);            // the app below
        f.addNode(100, 400, 300, 500, true, true);   // under the shade: dropped
        f.addNode(100, 1400, 300, 1500, true, true); // below the shade: kept
        f.addNode(100, 850, 300, 1000, true, true);  // center (925) below the shade: kept
        List<float[]> t = f.finish();
        assertEquals(3, t.size());
        assertTrue(has(t, 100, 700, 300, 800));
        assertTrue(has(t, 100, 1400, 300, 1500));
        assertTrue(has(t, 100, 850, 300, 1000));
    }

    @Test
    public void clickableCardAndItsButtonAreBothKept() {
        // Snapper decides that the card doesn't pull (MagnetTest).
        TargetFilter f = new TargetFilter(W, H);
        f.beginWindow(0, 0, W, H, false);
        f.addNode(40, 400, 1040, 700, true, true);   // card (scan order: parent first)
        f.addNode(880, 600, 1020, 680, true, true);  // its "more" button
        assertEquals(2, f.finish().size());
    }

    @Test
    public void sameBoundsParentAndChildCountOnce() {
        TargetFilter f = new TargetFilter(W, H);
        f.beginWindow(0, 0, W, H, false);
        f.addNode(100, 100, 300, 200, true, true);   // clickable frame
        f.addNode(100, 100, 300, 200, true, true);   // clickable button filling it
        List<float[]> t = f.finish();
        assertEquals(1, t.size());
    }

    @Test
    public void rectsAreClippedToWindowAndScreen() {
        TargetFilter f = new TargetFilter(W, H);
        f.beginWindow(0, 200, W, 2000, false);
        f.addNode(-50, 150, 100, 260, true, true);   // sticks out of the window and screen
        f.addNode(100, 2100, 300, 2200, true, true); // outside its window
        List<float[]> t = f.finish();
        assertEquals(1, t.size());
        assertTrue(has(t, 0, 200, 100, 260));
    }

    @Test
    public void containerInOtherWindowIsNotACard() {
        // A popup's button over a big target of the app: different windows, both kept
        // unless the popup covers the target's center.
        TargetFilter f = new TargetFilter(W, H);
        f.beginWindow(600, 300, 1000, 500, false);   // popup
        f.addNode(620, 320, 980, 400, true, true);
        f.beginWindow(0, 0, W, H, false);
        f.addNode(100, 200, 700, 600, true, true);   // center 400,400 not under the popup
        List<float[]> t = f.finish();
        assertEquals(2, t.size());
    }

    @Test
    public void nodesWithoutWindowUseTheWholeScreen() {
        TargetFilter f = new TargetFilter(W, H);
        f.addNode(100, 100, 300, 200, true, true);
        assertEquals(1, f.finish().size());
    }
}
