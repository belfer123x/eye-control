package com.eyecontrol.app.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Log of a trial on a phone: what the logic saw and what it decided. Numbers
 * only: no images, no names of apps or buttons, no texts.
 *
 * It keeps the exact inputs of Controller, so replay() can run a log through
 * the logic again, also with other settings, to tune on real data.
 *
 * Privacy: where someone taps on a keyboard is what they type, and the head
 * position gives the place of the tap. So head and cursor positions are kept
 * only while one of our own screens is in front (positions = true). In other
 * apps only the blink, mouth and eyebrow scores and the time and kind of each
 * action are kept. The places of buttons are never kept.
 *
 * What a replay can promise: the same blinks and face gestures at the same
 * times. Positions are exact only in our own screens, from the start of the
 * log, without the magnet. Not while another app is in front: there the head
 * stands still in the replay, so dwell taps are missing, and a center taken
 * there is unknown (centerUnknown).
 *
 * One line per thing, the first letter says what it is:
 *   c time name=value ...                    settings, when they change
 *   f time width height points blend | levels x y state progress delay   a frame
 *   n time width height                      a frame with no face
 *   a time type x y                          an action of the frame before it
 *   m time center|calibrate|pause            asked for from outside
 */
public class Recording {
    static final String MAGIC = "eye-control-log 2"; // 1 had no points for the head direction of today
    /** The landmarks that Face reads (x and y of each are kept). */
    static final int[] POINTS = points();
    /** The blendshapes that Face and Controller read. */
    static final String[] BLEND = {
        "eyeBlinkRight", "eyeBlinkLeft", "jawOpen", "browInnerUp", "browOuterUpLeft", "browOuterUpRight",
    };
    public static final String CENTER = "center", CALIBRATE = "calibrate", PAUSE = "pause";

    private static final class Line {
        final double t;
        final String text;

        Line(double t, String text) {
            this.t = t;
            this.text = text;
        }
    }

    /** Older lines are dropped, first by time and in any case by number. A trial takes up to 20 minutes. */
    public double maxSeconds = 1200;
    public int maxLines = 40000;
    private final ArrayDeque<Line> lines = new ArrayDeque<>();
    private String lastConfig = "", droppedConfig;
    private int dropped;

    private static int[] points() {
        int[] eyes = {
            Face.R_EYE_OUT, Face.R_EYE_IN, Face.R_EYE_UP, Face.R_EYE_DOWN, Face.R_IRIS,
            Face.L_EYE_OUT, Face.L_EYE_IN, Face.L_EYE_UP, Face.L_EYE_DOWN, Face.L_IRIS,
        };
        int[] all = Arrays.copyOf(eyes, eyes.length + Face.RIGID.length);
        for (int i = 0; i < Face.RIGID.length; i++) all[eyes.length + i] = (int) Face.RIGID[i][0];
        return all;
    }

    // ------------------------------------------------------------ writing

    /**
     * Call after Controller.update, with what went in and what came out.
     * @param positions false = another app is in front: leave out everything that tells where the cursor is
     * @param delayMs from the camera frame until now
     */
    public void frame(double t, float[] x, float[] y, Map<String, Float> blend, int w, int h, boolean positions,
                      Controller.Config config, float[] levels, Controller.Output o, long delayMs) {
        String c = write(config);
        if (!c.equals(lastConfig)) add(t, "c " + t + c);
        lastConfig = c;
        StringBuilder b = new StringBuilder(400);
        b.append("f ").append(t).append(' ').append(w).append(' ').append(h);
        for (int p : POINTS) b.append(' ').append(positions ? x[p] : null).append(' ').append(positions ? y[p] : null);
        for (String name : BLEND) b.append(' ').append(blend == null ? null : blend.get(name));
        b.append(" |");
        for (float v : levels) b.append(' ').append(v);
        b.append(place(o.x, o.y, positions)).append(' ')
                .append(o.calibIndex >= 0 ? "calibrating" : o.centering ? "centering" : o.paused ? "paused" : "active")
                .append(' ').append(o.progress).append(' ').append(delayMs);
        add(t, b.toString());
        for (Controller.Action a : o.actions) add(t, "a " + t + ' ' + a.type + place(a.x, a.y, positions));
    }

    private static String place(float x, float y, boolean positions) {
        return positions ? " " + x + ' ' + y : " null null";
    }

    public void noFace(double t, int w, int h) {
        add(t, "n " + t + ' ' + w + ' ' + h);
    }

    /** what = CENTER, CALIBRATE or PAUSE. */
    public void command(double t, String what) {
        add(t, "m " + t + ' ' + what);
    }

    private void add(double t, String text) {
        lines.add(new Line(t, text));
        while (t - lines.peek().t > maxSeconds || lines.size() > maxLines) {
            Line l = lines.poll();
            if (l.text.startsWith("c ")) droppedConfig = l.text; // still in force for the lines after it
            dropped++;
        }
    }

    public boolean isEmpty() {
        return lines.isEmpty();
    }

    public double seconds() {
        return lines.isEmpty() ? 0 : lines.peekLast().t - lines.peekFirst().t;
    }

    /** The whole log as text. */
    public String text() {
        StringBuilder b = new StringBuilder();
        try {
            writeTo(b);
        } catch (IOException e) {
            throw new UncheckedIOException(e); // memory doesn't fail like a file
        }
        return b.toString();
    }

    /** Line by line: a whole trial in one String could be too much for a small phone. */
    public void writeTo(Appendable out) throws IOException {
        out.append(MAGIC).append("\ndropped ").append(String.valueOf(dropped)).append("\npoints");
        for (int p : POINTS) out.append(' ').append(String.valueOf(p));
        out.append("\nblend");
        for (String s : BLEND) out.append(' ').append(s);
        out.append('\n');
        if (droppedConfig != null) out.append(droppedConfig).append('\n');
        for (Line l : lines) out.append(l.text).append('\n');
    }

    // ------------------------------------------------------------ reading

    public static class Replay {
        /** "time type x y" of every action: as recorded, and as the logic decides now. */
        public final List<String> recorded = new ArrayList<>(), replayed = new ArrayList<>();
        public int frames, noFaceFrames;
        /** More than 0: the start is missing, so the center (and with it every position) is a guess. */
        public int dropped;
        /** Largest distance between the recorded cursor and the replayed one, pixels. */
        public double maxCursorDiff;
        /** The cursor was centered while another app was in front: don't compare positions. */
        public boolean centerUnknown;
        private final float[] x = new float[Face.NUM_LANDMARKS], y = new float[Face.NUM_LANDMARKS];
    }

    /**
     * Runs a log through a new Controller.
     * @param tune changes the recorded settings, to see what they would have done; or null
     */
    public static Replay replay(String text, Consumer<Controller.Config> tune) {
        String[] all = text.split("\r?\n");
        if (!all[0].equals(MAGIC)) throw new IllegalArgumentException("not a log: " + all[0]);
        Replay r = new Replay();
        Controller.Config config = new Controller.Config();
        Controller c = new Controller(config);
        int[] points = {};
        String[] blendNames = {};
        // a landmark that isn't in the log must not look like a real one
        Arrays.fill(r.x, Float.NaN);
        Arrays.fill(r.y, Float.NaN);
        for (String line : all) {
            String[] p = line.split(" ");
            switch (p[0]) {
                case "dropped":
                    r.dropped = Integer.parseInt(p[1]);
                    break;
                case "points":
                    points = new int[p.length - 1];
                    for (int i = 0; i < points.length; i++) {
                        points[i] = Integer.parseInt(p[i + 1]);
                        r.x[points[i]] = r.y[points[i]] = 0;
                    }
                    break;
                case "blend":
                    blendNames = Arrays.copyOfRange(p, 1, p.length);
                    break;
                case "c":
                    read(p, config);
                    if (tune != null) tune.accept(config);
                    break;
                case "m":
                    if (p[2].equals(CENTER)) c.requestCenter();
                    else if (p[2].equals(CALIBRATE)) c.startCalibration(Double.parseDouble(p[1]));
                    else if (p[2].equals(PAUSE)) c.setPaused(true);
                    break;
                case "n":
                    c.noFace(Integer.parseInt(p[2]), Integer.parseInt(p[3]));
                    r.noFaceFrames++;
                    break;
                case "a":
                    r.recorded.add(line.substring(2));
                    break;
                case "f":
                    frame(p, points, blendNames, c, r);
                    break;
                default: // the first line, or something a newer version added
            }
        }
        return r;
    }

    private static void frame(String[] p, int[] points, String[] blendNames, Controller c, Replay r) {
        int i = 4;
        for (int point : points) { // left out (another app in front) = the head stays where it was
            if (!p[i].equals("null")) {
                r.x[point] = Float.parseFloat(p[i]);
                r.y[point] = Float.parseFloat(p[i + 1]);
            }
            i += 2;
        }
        Map<String, Float> blend = new HashMap<>();
        for (String name : blendNames) {
            String v = p[i++];
            if (!v.equals("null")) blend.put(name, Float.parseFloat(v));
        }
        i++; // the "|"
        if (r.dropped > 0 && r.frames == 0) { // the start is missing: at least begin with the learned eyes
            c.blink.right.open = Float.parseFloat(p[i]);
            c.blink.right.closed = Float.parseFloat(p[i + 1]);
            c.blink.left.open = Float.parseFloat(p[i + 2]);
            c.blink.left.closed = Float.parseFloat(p[i + 3]);
            c.setPaused(p[i + 6].equals("paused"));
        }
        double t = Double.parseDouble(p[1]);
        Controller.Output o = c.update(t, r.x, r.y, blend, Integer.parseInt(p[2]), Integer.parseInt(p[3]));
        r.frames++;
        if (p[i + 4].equals("null") && p[i + 6].equals("centering")) r.centerUnknown = true;
        if (!p[i + 4].equals("null")) {
            r.maxCursorDiff = Math.max(r.maxCursorDiff,
                    Math.hypot(o.x - Float.parseFloat(p[i + 4]), o.y - Float.parseFloat(p[i + 5])));
        }
        for (Controller.Action a : o.actions) r.replayed.add(t + " " + a.type + place(a.x, a.y, true));
    }

    // ------------------------------------------------------------ settings, by field name so new ones are included

    private static String write(Controller.Config c) {
        StringBuilder b = new StringBuilder();
        try {
            for (Field f : Controller.Config.class.getFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                Object v = f.get(c);
                if (v instanceof Calibrator.Gains) {
                    Calibrator.Gains g = (Calibrator.Gains) v;
                    v = g.left + "," + g.right + "," + g.up + "," + g.down;
                }
                b.append(' ').append(f.getName()).append('=').append(v);
            }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e); // can't happen: getFields() gives public fields
        }
        return b.toString();
    }

    private static void read(String[] parts, Controller.Config c) {
        for (int i = 2; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            String v = parts[i].substring(eq + 1);
            try {
                Field f = Controller.Config.class.getField(parts[i].substring(0, eq));
                Class<?> type = f.getType();
                if (type == float.class) f.setFloat(c, Float.parseFloat(v));
                else if (type == double.class) f.setDouble(c, Double.parseDouble(v));
                else if (type == int.class) f.setInt(c, Integer.parseInt(v));
                else if (type == boolean.class) f.setBoolean(c, Boolean.parseBoolean(v));
                else if (type == Calibrator.Gains.class) f.set(c, v.equals("null") ? null : gains(v.split(",")));
            } catch (NoSuchFieldException e) {
                // a setting this version doesn't have
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static Calibrator.Gains gains(String[] g) {
        return new Calibrator.Gains(Float.parseFloat(g[0]), Float.parseFloat(g[1]),
                Float.parseFloat(g[2]), Float.parseFloat(g[3]));
    }
}
