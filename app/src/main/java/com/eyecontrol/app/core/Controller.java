package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * All the decision logic, with no Android code: landmarks in, cursor position
 * and actions out. The accessibility service only draws the cursor and
 * performs the actions this returns.
 *
 * Pointing: the head (nose direction) moves the cursor. The first frames after
 * start (or after requestCenter) are the "neutral" pose = screen center.
 * A 5-dot calibration (startCalibration) learns how far this user turns their
 * head each way. Optionally the eyes (iris position) add to it, and a magnet
 * (Snapper) pulls the cursor onto nearby buttons.
 */
public class Controller {

    public static class Config {
        /** Multiplies how far the cursor moves per degree of head turn. */
        public float sensitivity = 1.0f;
        /** 0 = raw and fast .. 1 = very smooth and slower. */
        public float smoothing = 0.5f;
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
        public float deadZonePx = 16f;
        /** Magnet toward nearby buttons. */
        public boolean snap = true;
        public float snapStrength = 0.6f;
        public float snapRadiusPx = 120f;
        /** From calibration; null = defaults. */
        public Calibrator.Gains gains = null;

        /** One Euro minimum cutoff (Hz) for the smoothing slider. */
        public double minCutoff() {
            return 3.0 * Math.pow(0.05, Math.max(0, Math.min(1, smoothing)));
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
    /** Centering waits for a still head (yaw/pitch spread over the frames, ~3 degrees) and open eyes, but not longer than this. */
    static final float CENTER_STILL = 0.025f;
    static final double CENTER_MAX_SECONDS = 3.0;
    /** No frames for this long = the face was lost. */
    static final double MAX_GAP = 0.4;

    public final Config config;
    public final BlinkDetector blink = new BlinkDetector();
    public final Snapper snapper = new Snapper();
    private final HoldGesture mouth = new HoldGesture(0.45f, 0.25f, 0.35, 0.9);
    private final HoldGesture brows = new HoldGesture(0.60f, 0.35f, 0.35, 0.9);
    private final Calibrator calibrator = new Calibrator();
    private final DwellClicker dwell;
    private OneEuroFilter fx, fy;
    private Stabilizer stabilizer;
    private double appliedSmoothing = -1;

    private boolean paused;
    private boolean centering = true;
    private final float[][] centerFrames = new float[CENTER_FRAMES][]; // last good frames {yaw, pitch, gx, gy}
    private int centerCount;
    private double centerStart = Double.NaN;
    private boolean centered; // a neutral pose was learned
    private double lastT = Double.NaN;
    private int lastW, lastH;
    private float yaw0, pitch0, gx0, gy0;
    private float curX = -1, curY = -1;   // smoothed, before the magnet
    private float outX = -1, outY = -1;   // what is shown and where taps go
    private float[] lastBlinkScores = {0, 0};
    /** Mouth open longer than this = that is how it rests, not a yawn. */
    static final double YAWN_MAX = 8.0;
    private double jawFrom = Double.NaN;
    private boolean yawn;   // the mouth opened during this blink
    private boolean yawned; // still open after it

    public Controller(Config config) {
        this.config = config;
        dwell = new DwellClicker(config.dwellSeconds, config.dwellRadiusPx);
        resetFilters();
    }

    private void resetFilters() {
        appliedSmoothing = config.smoothing;
        fx = new OneEuroFilter(config.minCutoff(), 0.01);
        fy = new OneEuroFilter(config.minCutoff(), 0.01);
        stabilizer = new Stabilizer(config.deadZonePx);
    }

    /** After a pause, centering etc.: nothing that began before may still fire. */
    private void restartGestures() {
        mouth.reset();
        brows.reset();
        dwell.disarm();
    }

    /** Look straight at the middle of the screen; the next frames become the new center. */
    public void requestCenter() {
        if (calibrator.isRunning()) return; // it learns the middle anyway, and this would spoil its dots
        beginCenter();
    }

    private void beginCenter() {
        centering = true;
        centerCount = 0;
        centerStart = Double.NaN;
    }

    /** Start the 5-dot calibration (needs a face). */
    public void startCalibration(double t) {
        centering = false; // the calibration learns the middle too
        calibrator.begin(t);
    }

    public boolean isCalibrating() {
        return calibrator.isRunning();
    }

    public boolean isPaused() {
        return paused;
    }

    public void setPaused(boolean p) {
        if (p == paused) return;
        paused = p;
        blink.reset();
        resetFilters();
        restartGestures();
    }

    public float[] lastBlinkScores() {
        return lastBlinkScores;
    }

    /** Call when the camera sees no face this frame. */
    public Output noFace(int screenW, int screenH) {
        fitScreen(screenW, screenH);
        Output o = new Output();
        o.hasFace = false;
        o.centering = centering;
        return finish(o);
    }

    /** First frame: cursor in the middle. Screen turned: same relative place, and nothing from the old layout may fire. */
    private void fitScreen(int w, int h) {
        if (w == lastW && h == lastH) return;
        if (curX < 0) {
            curX = outX = w / 2f;
            curY = outY = h / 2f;
        } else {
            curX = clamp(curX * w / lastW, 0, w - 1);
            curY = clamp(curY * h / lastH, 0, h - 1);
            outX = clamp(outX * w / lastW, 0, w - 1);
            outY = clamp(outY * h / lastH, 0, h - 1);
            snapper.setTargets(null); // buttons of the old layout
            blink.reset();
            resetFilters();
            restartGestures();
        }
        lastW = w;
        lastH = h;
    }

    /** False for a frame that would poison the filters (missing or NaN landmarks). */
    private static boolean usable(double t, float[] x, float[] y) {
        return !Double.isNaN(t) && !Double.isInfinite(t) && x != null && y != null
                && x.length > Face.L_IRIS && y.length > Face.L_IRIS
                && Face.usable(x, y); // else head() answers {0, 0} = "straight", and the cursor would jump
    }

    private static boolean finite(float[] v) {
        for (float f : v) if (Float.isNaN(f) || Float.isInfinite(f)) return false;
        return true;
    }

    /**
     * @param t seconds (any steady clock)
     * @param x landmark x in pixels of the mirrored camera image (478 values)
     * @param y landmark y in pixels
     * @param blend MediaPipe blendshape scores by name, or null
     */
    public Output update(double t, float[] x, float[] y, Map<String, Float> blend, int screenW, int screenH) {
        if (!usable(t, x, y)) return noFace(screenW, screenH);
        float[] head = Face.head(x, y);
        float[] gaze = Face.gaze(x, y);
        float[] bs = Face.blinkScores(x, y, blend);
        if (!finite(head) || !finite(gaze) || !finite(bs)) return noFace(screenW, screenH);

        Output o = new Output();
        o.hasFace = true;
        fitScreen(screenW, screenH);
        if (centering && t - lastT > MAX_GAP) centerStart += t - lastT - MAX_GAP; // waiting for a face doesn't use up the time
        lastT = t;
        if (appliedSmoothing != config.smoothing) resetFilters();
        blink.minBlink = config.blinkSeconds;
        blink.winks = config.winkLongPress;
        stabilizer.deadZonePx = config.deadZonePx;
        snapper.strength = config.snap ? config.snapStrength : 0f;
        snapper.radiusPx = config.snapRadiusPx;
        dwell.seconds = config.dwellSeconds;
        dwell.radiusPx = config.dwellRadiusPx;
        if (!config.dwellClicks) dwell.disarm(); // switched on later: move first
        lastBlinkScores = bs;

        // 1. Centering: the median of a few frames of the neutral pose (eyes open, head still).
        if (centering) {
            blink.update(t, bs[0], bs[1]); // only to skip blinks, no clicks here
            if (!(t >= centerStart)) centerStart = t; // first frame (NaN)
            boolean late = t - centerStart >= CENTER_MAX_SECONDS; // always end
            if (!blink.frozen(t) || (late && centerCount == 0)) {
                centerFrames[centerCount++ % CENTER_FRAMES] = new float[] {head[0], head[1], gaze[0], gaze[1]};
            }
            int n = Math.min(centerCount, CENTER_FRAMES);
            if (late || (n == CENTER_FRAMES && centerSpread(0) <= CENTER_STILL && centerSpread(1) <= CENTER_STILL)) {
                yaw0 = centerMedian(0, n);
                pitch0 = centerMedian(1, n);
                gx0 = centerMedian(2, n);
                gy0 = centerMedian(3, n);
                centering = false;
                centered = true;
                resetFilters();
                restartGestures();
                if (blink.frozen(t)) blink.reset(); // eyes closed all along: not a click in the middle
                curX = outX = screenW / 2f;
                curY = outY = screenH / 2f;
                o.actions.add(new Action(ActionType.CENTERED, curX, curY));
                if (paused) o.actions.add(new Action(ActionType.PAUSED, curX, curY)); // still paused: say so
            }
            o.centering = centering;
            return finish(o);
        }

        // 2. Calibration: show dots, record head angles, no clicks.
        if (calibrator.isRunning()) {
            blink.update(t, bs[0], bs[1]); // keep learning the eyes
            calibrator.update(t, head[0], head[1], !blink.frozen(t));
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
                    // The head still points at the last dot, so centering now would learn a wrong
                    // middle. The first dot was in the middle: take the neutral pose from it.
                    float[] c = calibrator.center();
                    yaw0 = c[0];
                    pitch0 = c[1];
                    centered = true;
                    resetFilters();
                    restartGestures();
                    o.actions.add(new Action(ActionType.CALIBRATED, curX, curY));
                } else {
                    o.actions.add(new Action(ActionType.CALIBRATION_FAILED, curX, curY));
                    if (!centered) beginCenter(); // else the middle from before is still good
                }
            }
            return finish(o);
        }

        // A yawn shuts the eyes too. A mouth that always rests open is not a yawn.
        float jaw = Face.blend(blend, "jawOpen");
        if (jaw < 0.45f) jawFrom = Double.NaN;
        else if (Double.isNaN(jawFrom)) jawFrom = t;
        if (!blink.frozen(t)) yawn = false;
        if (t - jawFrom < YAWN_MAX) yawn = true;

        // 3. Blinks -> click / long press / pause. Taps go where the cursor is shown.
        for (BlinkDetector.Event e : blink.update(t, bs[0], bs[1])) {
            if (e == BlinkDetector.Event.TOGGLE_PAUSE) {
                paused = !paused;
                resetFilters();
                restartGestures();
                o.actions.add(new Action(paused ? ActionType.PAUSED : ActionType.RESUMED, outX, outY));
            } else if (!paused && config.blinkClicks && !yawn) {
                o.actions.add(new Action(e == BlinkDetector.Event.CLICK ? ActionType.TAP : ActionType.LONG_PRESS, outX, outY));
                dwell.clicked(curX, curY);
            }
        }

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
            tx = clamp(tx, 0, screenW - 1); // pointing past the edge = at the edge
            ty = clamp(ty, 0, screenH - 1);
            float[] s = stabilizer.update(t, (float) fx.filter(t, tx), (float) fy.filter(t, ty));
            curX = edgeSnap(s[0], screenW - 1);
            curY = edgeSnap(s[1], screenH - 1);
            float[] m = snapper.apply(curX, curY, screenW, screenH);
            outX = clamp(m[0], 0, screenW - 1);
            outY = clamp(m[1], 0, screenH - 1);
            if (config.dwellClicks && dwell.update(t, curX, curY)) {
                o.actions.add(new Action(ActionType.TAP, outX, outY));
            }
        } else if (!paused) {
            dwell.hold(t);
        }

        // 5. Face gestures -> scroll.
        if (!paused && config.faceScroll) {
            if (Double.isNaN(jawFrom)) yawned = false;
            else if (yawn && blink.clickProgress(t) >= 0.5f) yawned = true;
            if (yawned) mouth.reset(); // no scroll until the mouth closes
            else if (mouth.update(t, jaw)) {
                o.actions.add(new Action(ActionType.SCROLL_DOWN, outX, outY));
                dwell.clicked(curX, curY); // something else is under the cursor now
            }
            float browUp = Math.max(Face.blend(blend, "browInnerUp"),
                    (Face.blend(blend, "browOuterUpLeft") + Face.blend(blend, "browOuterUpRight")) / 2f);
            if (brows.update(t, browUp)) {
                o.actions.add(new Action(ActionType.SCROLL_UP, outX, outY));
                dwell.clicked(curX, curY);
            }
        }

        float blinkP = blink.clickProgress(t);
        float dwellP = config.dwellClicks && !paused ? dwell.progress(t) : 0f;
        o.progress = Math.max(blinkP, dwellP);
        return finish(o);
    }

    /** How much value k (0 yaw, 1 pitch) changed over the centering frames. */
    private float centerSpread(int k) {
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (float[] f : centerFrames) {
            lo = Math.min(lo, f[k]);
            hi = Math.max(hi, f[k]);
        }
        return hi - lo;
    }

    /** Middle value over the centering frames: the end of a head turn doesn't shift the center. */
    private float centerMedian(int k, int n) {
        float[] v = new float[n];
        for (int i = 0; i < n; i++) v[i] = centerFrames[i][k];
        Arrays.sort(v);
        return (v[(n - 1) / 2] + v[n / 2]) / 2f;
    }

    private Output finish(Output o) {
        o.x = outX;
        o.y = outY;
        o.paused = paused;
        return o;
    }

    /** Close to a screen edge = on it, so edges and corners are easy to hit. */
    private float edgeSnap(float v, float max) {
        float m = config.deadZonePx * 1.5f;
        if (v < m) return 0;
        if (v > max - m) return max;
        return clamp(v, 0, max);
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
