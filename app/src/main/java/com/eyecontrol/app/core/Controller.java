package com.eyecontrol.app.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * All the decision logic, with no Android code: landmarks in, cursor position
 * and actions out. The accessibility service only draws the cursor and
 * performs the actions this returns.
 *
 * Pointing: the head (nose direction) moves the cursor. About a second after
 * start (or after requestCenter) the pose becomes "neutral" = screen center.
 * A 5-dot calibration (startCalibration) learns how far this user turns their
 * head each way. Optionally the eyes (iris position) add to it, and a magnet
 * (Snapper) pulls the cursor onto nearby buttons.
 */
public class Controller {

    public static class Config {
        /** Multiplies how far the cursor moves per degree of head turn. */
        public float sensitivity = 1.0f;
        /** 0 = raw and fast .. 1 = very smooth and slower. */
        public float smoothing = 0.75f;
        /** How long both eyes must stay closed for a tap, seconds. */
        public double blinkSeconds = 0.40;
        /** Let iris movement add to the head pointing (experimental, noisy with a phone camera). */
        public boolean useEyes = false;
        public boolean blinkClicks = true;
        /** Wink one eye = long press. Off by default: winks cause most false clicks. */
        public boolean winkLongPress = false;
        public boolean dwellClicks = false;
        public double dwellSeconds = 1.2;
        public float dwellRadiusPx = 60f;
        /** Open mouth = scroll down, raise eyebrows = scroll up. */
        public boolean faceScroll = true;
        /** About how far a resting cursor may be off before it moves; see deadZone(). */
        public float deadZonePx = 24f;
        /** Magnet toward nearby buttons. */
        public boolean snap = true;
        public float snapStrength = 0.6f;
        public float snapRadiusPx = 120f;
        /** From calibration; null = defaults. */
        public Calibrator.Gains gains = null;
        /** Short tones: "the click is ready, open your eyes", and pause / resume. */
        public boolean sounds = true;

        /** One Euro minimum cutoff (Hz) for the smoothing slider. */
        public double minCutoff() {
            return 3.0 * Math.pow(0.05, Math.max(0, Math.min(1, smoothing)));
        }

        /**
         * One Euro speed term: how much the smoothing lets go during a fast move.
         * Must shrink with the slider too, or camera noise in the dark counts as
         * speed and the slider does almost nothing. (0.0008 at the default.)
         */
        public double beta() {
            return 0.004 * Math.pow(0.125, Math.max(0, Math.min(1, smoothing)));
        }
    }

    public enum ActionType { TAP, LONG_PRESS, SCROLL_DOWN, SCROLL_UP, PAUSED, RESUMED, CENTERED, CALIBRATED, CALIBRATION_FAILED }

    public static class Action {
        public final ActionType type;
        public final float x, y;

        Action(ActionType type, float x, float y) {
            this.type = type;
            this.x = x;
            this.y = y;
        }

        @Override
        public String toString() {
            return type + "@" + Math.round(x) + "," + Math.round(y);
        }
    }

    public static class Output {
        public float x, y;
        public boolean hasFace, paused, centering;
        /** 0..1 for the ring on the cursor (held blink or dwell). */
        public float progress;
        /** True on one frame of a closure: the eyes were shut long enough, opening them now clicks. */
        public boolean clickReady;
        /** Calibration dot to show (screen px), or calibIndex = -1. */
        public int calibIndex = -1;
        public float calibX, calibY, calibProgress;
        public final List<Action> actions = new ArrayList<>();
    }

    // Default gains (screen fraction per unit of Face.head()) before calibration.
    static final float HEAD_GAIN_X = 5.5f, HEAD_GAIN_Y = 7.0f;
    static final float EYE_GAIN_X = 6.0f, EYE_GAIN_Y = 8.0f;
    /** Map slightly past the screen so edges and corners are reached before the head's limit. */
    static final float REACH = 1.15f;
    static final int CENTER_FRAMES = 10;
    /** Time to turn the head from the button that was pressed to the middle, seconds. */
    static final double CENTER_SETTLE = 0.6;
    /** A resting cursor ignores head movements smaller than this (units of Face.head; about 0.4 degrees). */
    static final float STILL = 0.0031f;
    /**
     * Lids on their way down shift the face points before the eyes look closed. So a closure
     * goes back to where the cursor was this long before, seconds.
     */
    static final double BEFORE_LIDS = 0.25;
    /** No face for longer than this = whatever was going on (blink, dwell, ...) is void, seconds. */
    static final double MAX_GAP = 0.5;

    public final Config config;
    public final BlinkDetector blink = new BlinkDetector();
    public final Snapper snapper = new Snapper();
    private final HoldGesture mouth = new HoldGesture(0.45f, 0.25f, 0.35, 0.9);
    private final HoldGesture brows = new HoldGesture(0.60f, 0.35f, 0.35, 0.9);
    private final Calibrator calibrator = new Calibrator();
    private DwellClicker dwell;
    private OneEuroFilter fx, fy;
    private Stabilizer stabilizer;
    private double appliedSmoothing = -1;

    private boolean paused, readySaid;
    private int centerLeft = CENTER_FRAMES;
    private double centerSince = Double.NaN; // first frame after the request
    private float[] sum = new float[4];
    private double lastT = Double.NaN;
    private int lastW, lastH;
    private float yaw0, pitch0, gx0, gy0;
    private float curX = -1, curY = -1;   // smoothed, before the magnet
    private float outX = -1, outY = -1;   // what is shown and where taps go
    private float[] lastBlinkScores = {0, 0};
    private final float[] openR = new float[CENTER_FRAMES], openL = new float[CENTER_FRAMES]; // while centering

    /** The cursor at one frame, with the filters behind it. */
    private static final class Moment {
        double t;
        OneEuroFilter fx, fy;
        Stabilizer stabilizer;
        float curX, curY, outX, outY;
    }

    private final ArrayDeque<Moment> trail = new ArrayDeque<>(); // the last BEFORE_LIDS seconds of moving

    public Controller(Config config) {
        this.config = config;
        resetFilters();
    }

    private void resetFilters() {
        appliedSmoothing = config.smoothing;
        fx = new OneEuroFilter(config.minCutoff(), config.beta());
        fy = new OneEuroFilter(config.minCutoff(), config.beta());
        stabilizer = new Stabilizer(config.deadZonePx);
        dwell = new DwellClicker(config.dwellSeconds, config.dwellRadiusPx);
        dwell.disarm();
        trail.clear();
    }

    /** Look straight at the middle of the screen; the next frames become the new center. */
    public void requestCenter() {
        centerLeft = CENTER_FRAMES;
        centerSince = Double.NaN;
        sum = new float[4];
        trail.clear();
    }

    /** Start the 5-dot calibration (needs a face). */
    public void startCalibration(double t) {
        calibrator.begin(t);
    }

    public boolean isCalibrating() {
        return calibrator.isRunning();
    }

    public boolean isPaused() {
        return paused;
    }

    public void setPaused(boolean p) {
        paused = p;
    }

    public float[] lastBlinkScores() {
        return lastBlinkScores;
    }

    /** Call when the camera sees no face this frame. */
    public Output noFace(int screenW, int screenH) {
        Output o = new Output();
        o.hasFace = false;
        o.paused = paused;
        o.x = outX < 0 ? screenW / 2f : outX;
        o.y = outY < 0 ? screenH / 2f : outY;
        return o;
    }

    /**
     * @param t seconds (any steady clock)
     * @param x landmark x in pixels of the mirrored camera image (478 values)
     * @param y landmark y in pixels
     * @param blend MediaPipe blendshape scores by name, or null
     */
    public Output update(double t, float[] x, float[] y, Map<String, Float> blend, int screenW, int screenH) {
        Output o = new Output();
        o.hasFace = true;
        boolean resized = lastW != 0 && (screenW != lastW || screenH != lastH);
        if (curX < 0 || resized) {
            curX = outX = screenW / 2f;
            curY = outY = screenH / 2f;
        }
        if (resized) { // rotated: the camera is now at another side of the screen
            requestCenter();
            if (calibrator.isRunning()) calibrator.begin(t);
        }
        lastW = screenW;
        lastH = screenH;
        if (t - lastT > MAX_GAP) afterGap(t);
        lastT = t;
        if (appliedSmoothing != config.smoothing) resetFilters();
        blink.minBlink = config.blinkSeconds;
        blink.winks = config.winkLongPress;
        setDeadZone(screenW, screenH);
        snapper.strength = config.snap ? config.snapStrength : 0f;
        snapper.radiusPx = config.snapRadiusPx;

        float[] head = Face.head(x, y);
        float[] gaze = Face.gaze(x, y);
        float[] bs = Face.blinkScores(x, y, blend);
        lastBlinkScores = bs;
        List<BlinkDetector.Event> blinkEvents = blink.update(t, bs[0], bs[1]); // always: it also learns the eyes
        if (blink.closure()) beforeTheLids();

        // Long close = pause / resume, also while centering.
        if (!calibrator.isRunning() && blinkEvents.contains(BlinkDetector.Event.TOGGLE_PAUSE)) {
            paused = !paused;
            o.actions.add(new Action(paused ? ActionType.PAUSED : ActionType.RESUMED, outX, outY));
        }

        if (centerLeft > 0 || calibrator.isRunning()) { // a hold from before must not finish after
            mouth.reset();
            brows.reset();
        }

        // 1. Centering: wait for the head to get there, then average a few frames.
        if (centerLeft > 0) {
            if (calibrator.isRunning()) calibrator.begin(t); // its dots come after this
            o.centering = true;
            if (Double.isNaN(centerSince)) centerSince = t;
            if (t - centerSince < CENTER_SETTLE) return finish(o);
            sum[0] += head[0];
            sum[1] += head[1];
            sum[2] += gaze[0];
            sum[3] += gaze[1];
            openR[centerLeft - 1] = bs[0];
            openL[centerLeft - 1] = bs[1];
            if (--centerLeft == 0) {
                Arrays.sort(openR); // a blink in between must not count: take one of the most open frames
                Arrays.sort(openL);
                blink.openEyes(openR[CENTER_FRAMES / 4], openL[CENTER_FRAMES / 4]);
                yaw0 = sum[0] / CENTER_FRAMES;
                pitch0 = sum[1] / CENTER_FRAMES;
                gx0 = sum[2] / CENTER_FRAMES;
                gy0 = sum[3] / CENTER_FRAMES;
                resetFilters();
                curX = outX = screenW / 2f;
                curY = outY = screenH / 2f;
                o.actions.add(new Action(ActionType.CENTERED, curX, curY));
            }
            o.centering = centerLeft > 0;
            return finish(o);
        }

        // 2. Calibration: show dots, record head angles, no clicks.
        if (calibrator.isRunning()) {
            calibrator.update(t, head[0], head[1], gaze[0], gaze[1], !blink.frozen(t));
            if (calibrator.isRunning()) {
                int i = calibrator.target();
                o.calibIndex = i;
                o.calibX = Calibrator.TARGETS[i][0] * screenW;
                o.calibY = Calibrator.TARGETS[i][1] * screenH;
                o.calibProgress = calibrator.settleProgress(t);
            } else {
                Calibrator.Gains g = calibrator.result();
                if (g != null) {
                    config.gains = g;
                    // The head is still at the last dot now, so don't center here:
                    // the center dot already told us what "straight ahead" is.
                    float[] c = calibrator.center();
                    yaw0 = c[0];
                    pitch0 = c[1];
                    gx0 = c[2];
                    gy0 = c[3];
                    resetFilters();
                    o.actions.add(new Action(ActionType.CALIBRATED, curX, curY));
                } else {
                    o.actions.add(new Action(ActionType.CALIBRATION_FAILED, curX, curY));
                }
            }
            return finish(o);
        }

        // The ring fills while the eyes are shut, so nobody sees it: say it once, with a tone.
        if (blink.clickProgress(t) == 0f) readySaid = false; // no closure, or it already paused
        else if (!readySaid && !paused && config.blinkClicks && blink.clickReady(t)) {
            o.clickReady = readySaid = true;
        }

        // 3. Blinks -> click / long press. Taps go where the cursor is shown.
        for (BlinkDetector.Event e : blinkEvents) {
            if (e != BlinkDetector.Event.TOGGLE_PAUSE && !paused && config.blinkClicks) {
                o.actions.add(new Action(e == BlinkDetector.Event.CLICK ? ActionType.TAP : ActionType.LONG_PRESS, outX, outY));
                dwell.disarm(); // this spot was just clicked
            }
        }

        if (paused || !config.dwellClicks) dwell.disarm();

        // 4. Move the cursor (not while paused or while the eyes are closing).
        if (!paused && !blink.frozen(t)) {
            float u = head[0] - yaw0, v = head[1] - pitch0;
            Calibrator.Gains g = config.gains;
            float fxr = u * (g == null ? HEAD_GAIN_X : (u < 0 ? g.left : g.right));
            float fyr = v * (g == null ? HEAD_GAIN_Y : (v < 0 ? g.up : g.down));
            if (config.useEyes) {
                fxr += (gaze[0] - gx0) * EYE_GAIN_X;
                fyr += (gaze[1] - gy0) * EYE_GAIN_Y;
            }
            float tx = screenW / 2f + fxr * config.sensitivity * REACH * screenW;
            float ty = screenH / 2f + fyr * config.sensitivity * REACH * screenH;
            // Pointing past the edge = at the edge. The dead zone more, or a cursor resting near the edge couldn't get there.
            tx = clamp(tx, -stabilizer.deadX, screenW - 1 + stabilizer.deadX);
            ty = clamp(ty, -stabilizer.deadY, screenH - 1 + stabilizer.deadY);
            float[] s = stabilizer.update(t, (float) fx.filter(t, tx), (float) fy.filter(t, ty));
            curX = edgeSnap(s[0], screenW - 1);
            curY = edgeSnap(s[1], screenH - 1);
            float[] m = snapper.apply(curX, curY, screenW, screenH);
            outX = clamp(m[0], 0, screenW - 1);
            outY = clamp(m[1], 0, screenH - 1);
            remember(t);
            if (config.dwellClicks && dwell.update(t, curX, curY)) {
                o.actions.add(new Action(ActionType.TAP, outX, outY));
            }
        }

        // 5. Face gestures -> scroll. Not while the eyes are closing: the page must not move under a click.
        if (!paused && config.faceScroll && !blink.frozen(t)) {
            if (mouth.update(t, Face.blend(blend, "jawOpen"))) {
                o.actions.add(new Action(ActionType.SCROLL_DOWN, outX, outY));
            }
            float browUp = Math.max(Face.blend(blend, "browInnerUp"),
                    (Face.blend(blend, "browOuterUpLeft") + Face.blend(blend, "browOuterUpRight")) / 2f);
            if (brows.update(t, browUp)) {
                o.actions.add(new Action(ActionType.SCROLL_UP, outX, outY));
            }
        } else {
            mouth.reset();
            brows.reset();
        }

        float blinkP = blink.clickProgress(t);
        float dwellP = config.dwellClicks && !paused ? dwell.progress(t) : 0f;
        o.progress = Math.max(blinkP, dwellP);
        return finish(o);
    }

    private void remember(double t) {
        Moment m = new Moment();
        m.t = t;
        m.fx = fx.copy();
        m.fy = fy.copy();
        m.stabilizer = stabilizer.copy();
        m.curX = curX;
        m.curY = curY;
        m.outX = outX;
        m.outY = outY;
        trail.add(m);
        while (t - trail.peek().t > BEFORE_LIDS) trail.poll();
    }

    /** The eyes are shut: the last moves were the lids', not the head's. Take them back. */
    private void beforeTheLids() {
        Moment m = trail.poll();
        if (m == null) return; // already done in this closure
        fx = m.fx;
        fy = m.fy;
        stabilizer = m.stabilizer;
        curX = m.curX;
        curY = m.curY;
        outX = m.outX;
        outY = m.outY;
        trail.clear();
    }

    private void setDeadZone(int screenW, int screenH) {
        Calibrator.Gains g = config.gains;
        stabilizer.deadX = deadZone(g == null ? HEAD_GAIN_X : (g.left + g.right) / 2f, screenW);
        stabilizer.deadY = deadZone(g == null ? HEAD_GAIN_Y : (g.up + g.down) / 2f, screenH);
    }

    /** The same small shake of the head goes further along the long side of the screen, and with a higher gain. */
    private float deadZone(float gain, int side) {
        return clamp(STILL * gain * config.sensitivity * REACH * side, config.deadZonePx / 2f, config.deadZonePx * 3f);
    }

    /** The face is back after a while: nobody saw what it did, so nothing half-done may finish. */
    private void afterGap(double t) {
        blink.reset();
        dwell.reset();
        mouth.reset();
        brows.reset();
        calibrator.restartDot(t);
        if (centerLeft > 0) requestCenter();
    }

    private Output finish(Output o) {
        o.x = outX;
        o.y = outY;
        o.paused = paused;
        return o;
    }

    /** Close to a screen edge = on it, so edges and corners are easy to hit. */
    private float edgeSnap(float v, float max) {
        float m = config.deadZonePx;
        if (v < m) return 0;
        if (v > max - m) return max;
        return clamp(v, 0, max);
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
