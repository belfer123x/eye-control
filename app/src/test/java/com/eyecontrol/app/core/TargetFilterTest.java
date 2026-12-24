package com.eyecontrol.app.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import org.junit.Test;

/** Which rectangles the magnet gets, and when the screen is scanned. */
public class TargetFilterTest {
    static final int W = 1080, H = 2340;
    static final int APP = 1, DIALOG = 2, KEYBOARD = 3, SHADE = 4;

    private static void check(TargetFilter f, float[]... expected) {
        List<float[]> got = f.result(W, H);
        assertEquals("number of targets", expected.length, got.size());
        for (int i = 0; i < expected.length; i++) assertArrayEquals("target " + i, expected[i], got.get(i), 0.01f);
    }

    private static float[] r(float l, float t, float r, float b) {
        return new float[] {l, t, r, b};
    }

    // ---------------------------------------------------------------- windows on top

    @Test
    public void nothingFoundGivesEmptyList() {
        check(new TargetFilter());
    }

    @Test
    public void buttonUnderDialogIsDropped() {
        TargetFilter f = new TargetFilter();
        f.addCover(0, 0, W, H, APP);
        f.addCover(100, 800, 980, 1500, DIALOG);
        f.addTarget(400, 1000, 600, 1100, APP);    // behind the dialog
        f.addTarget(400, 200, 600, 300, APP);      // above it on the screen, still visible
        f.addTarget(700, 1380, 900, 1480, DIALOG); // the dialog's own button
        check(f, r(400, 200, 600, 300), r(700, 1380, 900, 1480));
    }

    @Test
    public void keyboardHidesAppButtonsButKeepsItsKeys() {
        TargetFilter f = new TargetFilter();
        f.addCover(0, 0, W, H, APP);
        f.addCover(0, 1500, W, H, KEYBOARD);
        f.addTarget(900, 2200, 1040, 2320, APP);
        f.addTarget(100, 1600, 200, 1740, KEYBOARD);
        check(f, r(100, 1600, 200, 1740));
    }

    @Test
    public void openShadeHidesEverythingBelow() {
        TargetFilter f = new TargetFilter();
        f.addCover(0, 0, W, H, APP);
        f.addCover(0, 1500, W, H, KEYBOARD);
        f.addCover(0, 0, W, H, SHADE);
        f.addTarget(100, 300, 300, 400, APP);
        f.addTarget(100, 1600, 200, 1740, KEYBOARD);
        f.addTarget(50, 500, 1000, 700, SHADE);
        check(f, r(50, 500, 1000, 700));
    }

    @Test
    public void onlyTheCenterDecides() {
        TargetFilter f = new TargetFilter();
        f.addCover(0, 1500, W, H, KEYBOARD);
        f.addTarget(100, 1380, 300, 1580, APP); // center 1480: a press there still reaches the app
        f.addTarget(500, 1420, 700, 1620, APP); // center 1520: under the keyboard
        check(f, r(100, 1380, 300, 1580));
    }

    @Test
    public void ownWindowAndLowerWindowsDoNotCover() {
        TargetFilter f = new TargetFilter();
        f.addTarget(100, 100, 300, 200, DIALOG);
        f.addCover(0, 0, W, H, DIALOG);
        f.addCover(0, 0, W, H, APP);
        check(f, r(100, 100, 300, 200));
    }

    @Test
    public void orderOfAddingDoesNotMatter() {
        TargetFilter f = new TargetFilter();
        f.addTarget(400, 1000, 600, 1100, APP);
        f.addCover(100, 800, 980, 1500, DIALOG); // added later, still on top
        check(f);
    }

    @Test
    public void emptyCoverHidesNothing() {
        TargetFilter f = new TargetFilter();
        f.addCover(200, 150, 200, 150, SHADE);
        f.addCover(500, 500, 100, 100, SHADE);
        f.addTarget(100, 100, 300, 200, APP);
        check(f, r(100, 100, 300, 200));
    }

    @Test
    public void centerIsTakenAfterClippingToTheScreen() {
        TargetFilter f = new TargetFilter();
        f.addCover(0, 0, 100, H, SHADE);
        f.addTarget(-300, 500, 260, 600, APP); // visible part 0..260, center 130: not under the strip
        check(f, r(0, 500, 260, 600));
    }

    // ---------------------------------------------------------------- shape and size

    @Test
    public void clipsToScreenAndDropsOutside() {
        TargetFilter f = new TargetFilter();
        f.addTarget(-50, -40, 100, 100, APP);
        f.addTarget(1000, 2300, 1200, 2500, APP);
        f.addTarget(1100, 100, 1300, 200, APP);  // right of the screen
        f.addTarget(100, -300, 300, -100, APP);  // above it
        f.addTarget(100, 2340, 300, 2500, APP);  // starts where the screen ends
        check(f, r(1000, 2300, 1080, 2340), r(0, 0, 100, 100));
    }

    @Test
    public void dropsTinyAndThinAndBroken() {
        TargetFilter f = new TargetFilter();
        f.minSizePx = 20;
        f.addTarget(100, 100, 119, 200, APP);   // too narrow
        f.addTarget(100, 300, 200, 319, APP);   // too flat
        f.addTarget(500, 500, 500, 500, APP);   // empty
        f.addTarget(700, 700, 600, 600, APP);   // upside down
        f.addTarget(1070, 900, 1300, 1000, APP); // only a sliver is on the screen
        f.addTarget(Float.NaN, 100, 200, 200, APP);
        f.addTarget(100, 500, 120, 520, APP);   // exactly the minimum
        check(f, r(100, 500, 120, 520));
    }

    @Test
    public void dropsBackgrounds() {
        TargetFilter f = new TargetFilter();
        f.addTarget(0, 0, W, H, APP);
        f.addTarget(0, 0, W, H / 2f, APP);
        f.addTarget(0, 300, W, 600, APP);
        check(f, r(0, 300, W, 600));
    }

    // ---------------------------------------------------------------- duplicates and nesting

    @Test
    public void wrapperWithSameBoundsCountsOnce() {
        TargetFilter f = new TargetFilter();
        for (int i = 0; i < 3; i++) f.addTarget(100, 100, 300, 200, APP);
        check(f, r(100, 100, 300, 200));
    }

    @Test
    public void nearDuplicateKeepsTheInnerOne() {
        TargetFilter f = new TargetFilter();
        f.samePx = 10;
        f.addTarget(100, 100, 300, 200, APP);
        f.addTarget(106, 106, 294, 194, APP);
        check(f, r(106, 106, 294, 194));
    }

    @Test
    public void neighborsAreNotDuplicates() {
        TargetFilter f = new TargetFilter();
        f.addTarget(100, 100, 200, 200, APP);
        f.addTarget(200, 100, 300, 200, APP);
        check(f, r(100, 100, 200, 200), r(200, 100, 300, 200));
    }

    @Test
    public void rowAndButtonInsideBothStayButtonFirst() {
        TargetFilter f = new TargetFilter();
        f.addTarget(0, 500, W, 700, APP);
        f.addTarget(900, 540, 1020, 660, APP);
        check(f, r(900, 540, 1020, 660), r(0, 500, W, 700));
    }

    @Test
    public void magnetPrefersTheButtonInsideTheRow() {
        TargetFilter f = new TargetFilter();
        f.addTarget(0, 500, W, 700, APP);
        f.addTarget(900, 540, 1020, 660, APP);
        Snapper s = new Snapper();
        s.strength = 1f;
        s.setTargets(f.result(W, H));
        assertArrayEquals(new float[] {960, 600}, s.apply(930, 560, W, H), 0.5f);
        // elsewhere in the row: only up/down, free to move along the row
        assertArrayEquals(new float[] {300, 600}, s.apply(300, 560, W, H), 0.5f);
    }

    @Test
    public void sameResultWhateverTheScanOrder() {
        List<float[]> in = new ArrayList<>();
        Random rnd = new Random(7);
        for (int i = 0; i < 60; i++) {
            float x = rnd.nextInt(20) * 50, y = rnd.nextInt(40) * 50;
            in.add(r(x, y, x + 60 + rnd.nextInt(4) * 40, y + 60));
        }
        TargetFilter a = new TargetFilter();
        for (float[] t : in) a.addTarget(t[0], t[1], t[2], t[3], APP);
        for (int k = 0; k < 20; k++) {
            Collections.shuffle(in, rnd);
            TargetFilter b = new TargetFilter();
            for (float[] t : in) b.addTarget(t[0], t[1], t[2], t[3], APP);
            check(b, a.result(W, H).toArray(new float[0][]));
        }
    }

    // ---------------------------------------------------------------- when to scan

    @Test
    public void manyChangesBecomeOneScan() {
        TargetFilter.Pacer p = new TargetFilter.Pacer();
        assertEquals(250, p.request(1000));
        for (int i = 0; i < 50; i++) assertEquals(-1, p.request(1000 + i));
        p.started(1250);
        assertEquals("nothing changed during the scan", -1, p.finished(1260));
    }

    @Test
    public void changeDuringScanGetsAnotherScan() {
        TargetFilter.Pacer p = new TargetFilter.Pacer();
        p.request(1000);
        p.started(1250);
        assertEquals(-1, p.request(1255));
        assertEquals(400, p.finished(1260));
        assertEquals("already scheduled", -1, p.request(1300));
        p.started(1660);
        assertEquals("only one extra scan", -1, p.finished(1670));
    }

    @Test
    public void quietScreenReactsFast() {
        TargetFilter.Pacer p = new TargetFilter.Pacer();
        p.request(1000);
        p.started(1250);
        p.finished(1260);
        assertEquals(250, p.request(9000));
    }

    @Test
    public void videoIsScannedOncePerInterval() {
        TargetFilter.Pacer p = new TargetFilter.Pacer();
        long now = 0, due = -1, end = -1;
        int scans = 0;
        long last = -10000;
        for (; now < 60000; now += 10) { // a change every 10 ms for a minute, 30 ms per scan
            if (end >= 0 && now >= end) {
                end = -1;
                long d = p.finished(now);
                if (d >= 0) due = now + d;
            }
            if (due >= 0 && now >= due) {
                due = -1;
                p.started(now);
                assertTrue("too close", now - last >= 400);
                last = now;
                end = now + 30;
                scans++;
            }
            long d = p.request(now);
            if (d >= 0) due = now + d;
        }
        assertTrue("scans: " + scans, scans >= 125 && scans <= 145);
    }

    @Test
    public void slowScreenGetsLongerBreaksUpToALimit() {
        TargetFilter.Pacer p = new TargetFilter.Pacer();
        p.request(0);
        p.started(250);
        p.request(260);
        assertEquals(8 * 120, p.finished(370));
        p.started(1330);
        p.request(1340);
        assertEquals(2000, p.finished(3330));
    }

    @Test
    public void stopDuringScanLeavesNothingWaiting() {
        TargetFilter.Pacer p = new TargetFilter.Pacer();
        p.request(1000);
        p.started(1250);
        p.request(1255);
        p.finished(1260);
        p.cancelled(); // control was stopped while the scan ran
        assertEquals("a new start is not blocked", 250, p.request(5000));
    }

    @Test
    public void canStartAgainAfterCancel() {
        TargetFilter.Pacer p = new TargetFilter.Pacer();
        p.request(1000);
        p.cancelled();
        assertEquals(250, p.request(2000));
    }
}
