package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import org.junit.Test;

/** Records a simulated session, reads it back and runs it through the logic again. */
public class RecordingTest {
    static final int W = 1080, H = 2340;

    /** What the service does with every frame, with a slightly shaky head. */
    static class Session {
        final Controller.Config config = new Controller.Config();
        final Controller c = new Controller(config);
        final Recording rec = new Recording();
        final Random rnd = new Random(1);
        final Set<String> read = new TreeSet<>();
        boolean ownScreen = true;
        double t = 100;

        void run(double seconds, double yaw, double pitch, double eyes, double mouth, double brows) {
            for (int i = 0; i < Math.round(seconds * 30); i++) {
                SyntheticFace f = SyntheticFace.head(yaw + rnd.nextGaussian() * 0.1, pitch + rnd.nextGaussian() * 0.1);
                Map<String, Float> b = new HashMap<>();
                b.put("eyeBlinkRight", (float) eyes);
                b.put("eyeBlinkLeft", (float) eyes);
                b.put("jawOpen", (float) mouth);
                b.put("browInnerUp", (float) brows);
                b.put("cheekPuff", 0.123456f);
                Map<String, Float> watched = new HashMap<>(b) {
                    @Override public Float get(Object k) {
                        read.add((String) k);
                        return super.get(k);
                    }
                };
                Controller.Output o = c.update(t, f.x, f.y, watched, W, H);
                rec.frame(t, f.x, f.y, b, W, H, ownScreen, config, c.blink.levels(), o, 40);
                t += 1 / 30.0;
            }
        }

        void noFace(double seconds) {
            for (int i = 0; i < Math.round(seconds * 30); i++) {
                c.noFace(W, H);
                rec.noFace(t, W, H);
                t += 1 / 30.0;
            }
        }

        void rest(double seconds) {
            run(seconds, 0, 0, .08, 0, 0);
        }
    }

    static Session session() {
        Session s = new Session();
        s.rest(1);
        s.run(2, 5, -3, .08, 0, 0);
        s.run(.6, 5, -3, .9, 0, 0);      // tap
        s.run(1, 5, -3, .08, 0, 0);
        s.run(.8, 5, -3, .08, .8, 0);    // scroll down
        s.rest(1);
        s.run(.8, 0, 0, .08, 0, .9);     // scroll up
        s.noFace(1);
        s.rest(1);
        s.c.startCalibration(s.t);
        s.rec.command(s.t, Recording.CALIBRATE);
        double[][] dots = {{0, 0}, {-8, 0}, {8, 0}, {0, -6}, {0, 6}};
        for (double[] d : dots) s.run(2.3, d[0], d[1], .08, 0, 0);
        s.rest(1);
        s.run(2, 0, 0, .9, 0, 0);        // pause
        s.rest(1);
        s.run(2, 0, 0, .9, 0, 0);        // resume
        s.config.sensitivity = 1.3f;     // a setting changed on the way
        s.run(1, -4, 2, .08, 0, 0);
        s.c.requestCenter();
        s.rec.command(s.t, Recording.CENTER);
        s.rest(1);
        s.run(.6, 0, 0, .9, 0, 0);       // tap
        s.rest(1);
        return s;
    }

    /** Words from..to of every action: 0 = time, 1 = type. */
    static String words(List<String> actions, int from, int to) {
        StringBuilder b = new StringBuilder();
        for (String a : actions) {
            for (int i = from; i <= to; i++) b.append(a.split(" ")[i]).append(' ');
        }
        return b.toString().trim();
    }

    static String types(List<String> actions) {
        return words(actions, 1, 1);
    }

    @Test
    public void replayGivesTheSameActionsAndCursor() {
        Recording.Replay r = Recording.replay(session().rec.text(), null);
        assertEquals("CENTERED TAP SCROLL_DOWN SCROLL_UP CALIBRATED PAUSED RESUMED CENTERED TAP",
                types(r.recorded));
        assertEquals(r.recorded, r.replayed); // times and positions too
        assertEquals(0, r.maxCursorDiff, 0);
        assertEquals(30, r.noFaceFrames);
        assertEquals(0, r.dropped);
    }

    @Test
    public void replayShowsWhatOtherSettingsWouldDo() {
        Recording.Replay r = Recording.replay(session().rec.text(), c -> c.blinkSeconds = 0.9);
        assertTrue(types(r.recorded).contains("TAP"));
        assertFalse("0.6 s blinks are too short now: " + r.replayed, types(r.replayed).contains("TAP"));
    }

    @Test
    public void everythingTheLogicReadsIsRecorded() {
        // A missing landmark comes back as NaN and would break the exact replay above.
        Session s = session();
        assertFalse(s.read.isEmpty());
        assertTrue("add to Recording.BLEND: " + s.read, List.of(Recording.BLEND).containsAll(s.read));
        assertFalse("nothing else of the face is kept", s.rec.text().contains("0.123456"));
    }

    @Test
    public void inOtherAppsNothingTellsWhereTheCursorIs() {
        Session s = new Session();
        s.rest(1);
        s.ownScreen = false;
        for (int i = 0; i < 3; i++) {
            s.run(1, 4 * i - 4, 2 * i, .08, 0, 0);
            s.run(.6, 4 * i - 4, 2 * i, .9, 0, 0);
        }
        s.run(.3, 0, 0, .08, 0, 0);  // eyes open first: a mouth opening as they open reads as a yawn
        s.run(.5, 0, 0, .08, .8, 0);
        s.ownScreen = true;
        s.rest(1);
        String text = s.rec.text();
        int away = 0;
        for (String line : text.split("\n")) {
            String[] p = line.split(" ");
            if (p[0].equals("a") && !p[2].equals("CENTERED")) assertTrue(line, line.endsWith(" null null"));
            if (!p[0].equals("f") || !p[4].equals("null")) continue;
            away++;
            int bar = List.of(p).indexOf("|");
            for (int i = 4; i < 4 + 2 * Recording.POINTS.length; i++) assertEquals(line, "null", p[i]);
            assertEquals(line, "null", p[bar + 5]);
            assertEquals(line, "null", p[bar + 6]);
        }
        assertEquals(168, away);
        // blinks and face gestures can still be replayed
        Recording.Replay r = Recording.replay(text, null);
        assertEquals("CENTERED TAP TAP TAP SCROLL_DOWN", types(r.recorded));
        assertEquals(words(r.recorded, 0, 1), words(r.replayed, 0, 1));
    }

    /** docs/ROADMAP.md asks for a trial of up to 20 minutes, and the cursor comes first in it. */
    @Test
    public void aWholeTrialIsKept() {
        Session s = new Session();
        s.rest(20 * 60 - 1);
        assertTrue("kept " + s.rec.seconds(), s.rec.seconds() > 20 * 60 - 2);
        String text = s.rec.text();
        assertTrue(text.contains("\ndropped 0\n"));
        assertTrue("characters in memory: " + text.length(), text.length() < 16_000_000);
    }

    @Test
    public void onlyTheLastMinutesAreKept() {
        Session s = new Session();
        s.rec.maxSeconds = 10;
        s.config.blinkSeconds = 0.5;
        s.rest(40);
        s.run(.7, 0, 0, .9, 0, 0);
        s.rest(1);
        assertTrue("kept " + s.rec.seconds(), s.rec.seconds() <= 10 && s.rec.seconds() > 9.9);
        Recording.Replay r = Recording.replay(s.rec.text(), null);
        assertTrue(r.dropped > 800);
        assertTrue("frames " + r.frames, r.frames <= 301);
        assertTrue("settings of the dropped part still count", s.rec.text().contains(" blinkSeconds=0.5 "));
        assertEquals("TAP", types(r.recorded));
        assertEquals("CENTERED TAP", types(r.replayed));
        s.rec.maxLines = 50;
        s.rest(1);
        assertTrue(s.rec.text().split("\n").length < 60);
    }

    @Test
    public void withTheMagnetOnlyThePlaceOfATapDiffers() {
        Session s = new Session();
        s.c.snapper.setTargets(List.of(new float[] {560, 1150, 700, 1250}));
        s.rest(2);
        s.run(.6, 0, 0, .9, 0, 0);
        s.rest(1);
        Recording.Replay r = Recording.replay(s.rec.text(), null);
        assertEquals("CENTERED TAP", types(r.recorded));
        assertEquals(words(r.recorded, 0, 1), words(r.replayed, 0, 1));
        assertTrue("the magnet was on: " + r.maxCursorDiff, r.maxCursorDiff > 5);
    }
}
