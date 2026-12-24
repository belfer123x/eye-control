package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * All the decision logic, with no Android code: landmarks in, cursor position
 * and actions out. The accessibility service only draws the cursor and
 * performs the actions this returns.
 *
 * Pointing: the head (nose direction) moves the cursor. Shortly after start
 * (or about a second after requestCenter, or after the screen rotates) the pose
 * becomes "neutral" = screen center. A 5-dot calibration (startCalibration)
 * learns how far this user turns their head each way, and its center dot gives
 * the neutral pose. Optionally the eyes (iris position) add to it, and a magnet
 * (Snapper) pulls the cursor onto nearby buttons.
 *
 * When the face is gone for a while (MAX_GAP), nothing that was in progress
 * (a dwell, a mouth or brow hold, a blink, centering, a calibration dot) may
 * finish from what happened before the gap.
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
        /** Short tones: "the click is ready, open your eyes", and pause / resume. */
        public boolean sounds = true;

        /** One Euro minimum cutoff (Hz) for the smoothing slider. */
        public double minCutoff() {
            return 3.0 * Math.pow(0.05, Math.max(0, Math.min(1, smoothing)));
        }

        /**
         * One Euro speed coefficient (per px/s): how much the smoothing lets go during a
         * fast move. Small, and it shrinks with the slider too: with phone-camera landmark
         * noise the measured speed of a still head is already hundreds of px/s, so a
         * bigger value would switch the smoothing off and the slider would do almost
         * nothing. (0.0014 at the default.)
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
    /**
     * After requestCenter or a rotation: time (s) to look back at the middle from the
     * button or the notification. (At start there is no wait: the camera takes about
     * that long to start anyway.)
     */
    static final double CENTER_DELAY = 1.0;
    /** No face for longer than this (s) = whatever was going on (dwell, hold, centering) is void. */
    static final double MAX_GAP = 0.5;
    /** The unsmoothed target may go this far (screen fraction) past an edge. */
    static final float EDGE_MARGIN = 0.08f;
    /** How far the nose tip sticks out in front of the outer eye corners, in eye-corner distances (typical face). */
    static final float NOSE_DEPTH = 0.45f;

    public final Config config;
    public final BlinkDetector blink = new BlinkDetector();
    public final Snapper snapper = new Snapper();
    private final HoldGesture mouth = new HoldGesture(0.45f, 0.25f, 0.35, 0.9);
    private final HoldGesture brows = new HoldGesture(0.60f, 0.35f, 0.35, 0.9);
    private final Calibrator calibrator = new Calibrator();
    private DwellClicker dwell;
    private OneEuroFilter fx, fy;
    private final Stabilizer stabilizer;
    private double appliedSmoothing = -1;

    private boolean paused, readySaid;
    private int centerLeft = CENTER_FRAMES;
    private double centerWait = 0;             // this centering waits so long before it collects
    private double centerSince = Double.NaN;   // its first frame
    private double lastT = Double.NaN;
    private float[] sum = new float[4];
    private float yaw0, pitch0, gx0, gy0;
    private float[] first = new float[4];
    private float curX = -1, curY = -1;   // smoothed, before the magnet
    private float outX = -1, outY = -1;   // what is shown and where taps go
    private float[] lastBlinkScores = {0, 0};
    private int lastW, lastH;
    private float appliedSensitivity;
    private Calibrator.Gains appliedGains;
    /** jawOpen above this while the eyes are closed = yawn. */
    static final float YAWN_JAW = 0.6f;
    private boolean yawning;

    public Controller(Config config) {
        this.config = config;
        stabilizer = new Stabilizer(config.deadZonePx);
        appliedSensitivity = config.sensitivity;
        appliedGains = config.gains;
        resetFilters();
    }

    private void resetFilters() {
        appliedSmoothing = config.smoothing;
        fx = new OneEuroFilter(config.minCutoff(), config.beta());
        fy = new OneEuroFilter(config.minCutoff(), config.beta());
        stabilizer.reset(); // keeps the measured landmark noise
        dwell = new DwellClicker(config.dwellSeconds, config.dwellRadiusPx);
        dwell.disarm(); // no dwell tap where the cursor starts: it has to be aimed first
    }

    /**
     * Look straight at the middle of the screen; the pose about a second from now
     * becomes the new center. During the calibration dots: center first, then the
     * dots start again.
     */
    public void requestCenter() {
        restartCentering();
        centerWait = CENTER_DELAY;
    }

    private void restartCentering() {
        centerLeft = CENTER_FRAMES;
        centerSince = Double.NaN;
        sum = new float[4];
    }

    /** Start the 5-dot calibration (needs a face). If centering is going on, the dots come after it. */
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
        if (checkScreen(screenW, screenH)) rotated(screenW, screenH);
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
        if (checkScreen(screenW, screenH)) rotated(screenW, screenH);
        if (curX < 0) {
            curX = outX = screenW / 2f;
            curY = outY = screenH / 2f;
        }
        if (t - lastT > MAX_GAP) afterGap();
        lastT = t;
        if (appliedSmoothing != config.smoothing) {
            // slider moved: change the filters' strength in place (a reset would jump)
            appliedSmoothing = config.smoothing;
            fx.setParams(config.minCutoff(), config.beta());
            fy.setParams(config.minCutoff(), config.beta());
        }
        if (!sameGains(appliedGains, config.gains)) {
            // New calibration: the noise in pixels changes with the gains. Unevenly between
            // the two sides of an axis, so scale by the average; it keeps learning at rest.
            // (Not cleared: with no estimate at all, noise would look like moves and the
            // cursor would never rest to learn it again.)
            float[] before = axisGains(appliedGains), after = axisGains(config.gains);
            float sx = after[0] / before[0], sy = after[1] / before[1];
            if (finite(sx) && finite(sy) && sx > 0 && sy > 0) stabilizer.scaleNoise(sx, sy);
            else stabilizer.clearNoise();
            appliedGains = config.gains;
        }
        if (appliedSensitivity != config.sensitivity) {
            // the noise in pixels grows and shrinks with the sensitivity
            if (appliedSensitivity > 0 && config.sensitivity > 0) {
                stabilizer.scaleNoise(config.sensitivity / appliedSensitivity);
            } else {
                stabilizer.clearNoise();
            }
            appliedSensitivity = config.sensitivity;
        }
        dwell.seconds = config.dwellSeconds;
        dwell.radiusPx = config.dwellRadiusPx;
        blink.minBlink = config.blinkSeconds;
        blink.winks = config.winkLongPress;
        stabilizer.deadZonePx = config.deadZonePx;
        snapper.strength = config.snap ? config.snapStrength : 0f;
        snapper.radiusPx = config.snapRadiusPx;

        float[] head = Face.head(x, y);
        float[] gaze = Face.gaze(x, y);
        float[] bs = Face.blinkScores(x, y, blend);
        lastBlinkScores = bs;
        // a frame with broken landmarks (NaN, Infinity, collapsed eyes) must not reach the
        // averages and filters: one NaN there would freeze the cursor for good
        boolean headOk = finite(head[0]) && finite(head[1])
                && (!config.useEyes || (finite(gaze[0]) && finite(gaze[1])));
        // the neutral pose and the calibration also keep the eyes' pose
        boolean poseOk = headOk && finite(gaze[0]) && finite(gaze[1]);

        // Blinks, on every frame: the detector also keeps learning the eyes.
        // Eyes closed with the mouth wide open is a yawn: no click, no pause.
        float jaw = Face.blend(blend, "jawOpen");
        if (blink.closing() && jaw > YAWN_JAW) yawning = true;
        List<BlinkDetector.Event> events = blink.update(t, bs[0], bs[1]);
        if (blink.closing() && jaw > YAWN_JAW) yawning = true;
        boolean yawn = yawning;
        if (!blink.closing()) yawning = false;

        // Long close = pause / resume, also while centering (not during the calibration dots).
        if (!yawn && !calibrator.isRunning() && events.contains(BlinkDetector.Event.TOGGLE_PAUSE)) {
            paused = !paused;
            o.actions.add(new Action(paused ? ActionType.PAUSED : ActionType.RESUMED, outX, outY));
        }

        if (centerLeft > 0 || calibrator.isRunning()) {
            // no dwell or scroll from what the head does meanwhile, nor from holds before it
            dwell.disarm();
            mouth.reset();
            brows.reset();
        }

        // 1. Centering: wait for the head to get to the middle, then average a few frames.
        if (centerLeft > 0) {
            o.centering = true;
            if (calibrator.isRunning()) calibrator.begin(t); // its dots come after this
            if (Double.isNaN(centerSince)) centerSince = t;
            if (t - centerSince < centerWait || !poseOk) return finish(o);
            sum[0] += head[0];
            sum[1] += head[1];
            sum[2] += gaze[0];
            sum[3] += gaze[1];
            // learn the landmark noise while the head is still (only frame-to-frame changes
            // count, so any fixed center will do: the first frame's)
            if (centerLeft == CENTER_FRAMES) first = new float[] {head[0], head[1], gaze[0], gaze[1]};
            float[] p = target(head, gaze, first[0], first[1], first[2], first[3], screenW, screenH);
            stabilizer.observe(p[0], p[1]);
            if (--centerLeft == 0) {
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
            calibrator.update(t, head[0], head[1], gaze[0], gaze[1], poseOk && !blink.frozen(t));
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
                    // The filters keep running: the cursor glides from where it stood to where
                    // the head points now, like any move. (A fresh start at the last dot would
                    // take part of the turn back to the middle as a resting point.)
                    dwell.disarm();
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
        for (BlinkDetector.Event e : events) {
            if (e != BlinkDetector.Event.TOGGLE_PAUSE && !yawn && !paused && config.blinkClicks) {
                o.actions.add(new Action(e == BlinkDetector.Event.CLICK ? ActionType.TAP : ActionType.LONG_PRESS, outX, outY));
                dwell.disarm(); // this spot was just clicked: dwell must not click it again
            }
        }
        if (paused || !config.dwellClicks) dwell.disarm();

        // 4. Move the cursor (not while paused or while the eyes are closing).
        float[] p = headOk ? target(head, gaze, yaw0, pitch0, gx0, gy0, screenW, screenH) : null;
        if (!paused && !blink.frozen(t) && p != null && finite(p[0]) && finite(p[1])) {
            float tx = p[0], ty = p[1];
            float[] s = stabilizer.update(t, tx, ty, (float) fx.filter(t, tx), (float) fy.filter(t, ty));
            curX = edgeSnap(s[0], screenW - 1);
            curY = edgeSnap(s[1], screenH - 1);
            float[] m = snapper.apply(curX, curY, screenW, screenH);
            outX = clamp(m[0], 0, screenW - 1);
            outY = clamp(m[1], 0, screenH - 1);
            if (config.dwellClicks && dwell.update(t, curX, curY)) {
                o.actions.add(new Action(ActionType.TAP, outX, outY));
            }
        }

        // 5. Face gestures -> scroll. Not while the eyes are closed (a click blink,
        //    a pause, a yawn): those often move the jaw or brows too.
        if (!paused && config.faceScroll && !blink.closing()) {
            if (mouth.update(t, jaw)) {
                o.actions.add(new Action(ActionType.SCROLL_DOWN, outX, outY));
            }
            float browUp = Math.max(Face.blend(blend, "browInnerUp"),
                    (Face.blend(blend, "browOuterUpLeft") + Face.blend(blend, "browOuterUpRight")) / 2f);
            if (brows.update(t, browUp)) {
                o.actions.add(new Action(ActionType.SCROLL_UP, outX, outY));
            }
        } else {
            // start over afterwards: a hold must be fresh, not one that began before
            mouth.reset();
            brows.reset();
        }

        float blinkP = blink.clickProgress(t);
        float dwellP = config.dwellClicks && !paused ? dwell.progress(t) : 0f;
        o.progress = Math.max(blinkP, dwellP);
        return finish(o);
    }

    /**
     * The face was gone for a while: nobody saw what it did, so nothing half done may
     * finish. (The blink detector counts only the closed time it saw, and a
     * calibration dot starts again by itself.)
     */
    private void afterGap() {
        dwell.disarm();
        mouth.reset();
        brows.reset();
        if (centerLeft > 0) centerSince = Double.NaN; // wait for the head again
    }

    /**
     * The screen rotated: the camera is now at another side of the screen, so the old
     * "straight ahead" is wrong. Show the cursor in the middle and center again.
     */
    private void rotated(int w, int h) {
        curX = outX = w / 2f;
        curY = outY = h / 2f;
        requestCenter();
    }

    /**
     * Screen rotated (or resized): scale what is kept in pixels (filters, noise) so
     * the cursor stays on it. Returns true if the size changed.
     */
    private boolean checkScreen(int w, int h) {
        if (w <= 0 || h <= 0) return false;
        boolean changed = lastW > 0 && (w != lastW || h != lastH);
        if (changed) {
            float sx = w / (float) lastW, sy = h / (float) lastH;
            if (curX >= 0) {
                curX = clamp(curX * sx, 0, w - 1);
                curY = clamp(curY * sy, 0, h - 1);
                outX = clamp(outX * sx, 0, w - 1);
                outY = clamp(outY * sy, 0, h - 1);
            }
            fx.scale(sx);
            fy.scale(sy);
            stabilizer.rescale(sx, sy);
            dwell.reset();
        }
        lastW = w;
        lastH = h;
        return changed;
    }

    /**
     * Turning sideways shrinks the eye distance in the image (cos yaw) but not the
     * nose's drop below the eyes, so the resting pitch grows with the turn: expect it.
     * Without this the cursor sags down when it goes left or right.
     */
    private static float restPitch(float yaw, float y0, float p0) {
        double tan = yaw / NOSE_DEPTH, tan0 = y0 / NOSE_DEPTH;
        return p0 * (float) Math.sqrt((1 + tan * tan) / (1 + tan0 * tan0));
    }

    /**
     * Face.head measures along the eye line to ignore head roll, but turning AND
     * tilting the head also tilts the eye line in the image (by about -tan(yaw)
     * * sin(pitch)), which is not a roll. Undo that part, so left/right reach doesn't
     * depend on up/down (and the other way round).
     */
    private static float[] unwarp(float[] head, float y0, float p0) {
        double tanA = head[0] / NOSE_DEPTH;
        double sinB = Math.max(-1, Math.min(1, (head[1] - restPitch(head[0], y0, p0)) / NOSE_DEPTH));
        double th = -tanA * sinB;
        double c = Math.cos(th), sn = Math.sin(th);
        return new float[] {(float) (head[0] * c - head[1] * sn), (float) (head[0] * sn + head[1] * c)};
    }

    /** Where the head (and eyes) point on the screen, before smoothing. */
    private float[] target(float[] head, float[] gaze, float y0, float p0, float g0x, float g0y, int screenW, int screenH) {
        float[] hc = unwarp(head, y0, p0);
        float u = hc[0] - y0, v = hc[1] - restPitch(hc[0], y0, p0);
        Calibrator.Gains g = config.gains;
        float fxr = u * (g == null ? HEAD_GAIN_X : (u < 0 ? g.left : g.right));
        float fyr = v * (g == null ? HEAD_GAIN_Y : (v < 0 ? g.up : g.down));
        if (config.useEyes) {
            fxr += (gaze[0] - g0x) * EYE_GAIN_X;
            fyr += (gaze[1] - g0y) * EYE_GAIN_Y;
        }
        float tx = screenW / 2f + fxr * config.sensitivity * REACH * screenW;
        float ty = screenH / 2f + fyr * config.sensitivity * REACH * screenH;
        // Pointing past the edge = at the edge, but keep a little room outside: noise
        // clamped right at the edge would average to a point inside it.
        float mx = EDGE_MARGIN * screenW, my = EDGE_MARGIN * screenH;
        stabilizer.minX = -mx;
        stabilizer.maxX = screenW - 1 + mx;
        stabilizer.minY = -my;
        stabilizer.maxY = screenH - 1 + my;
        return new float[] {clamp(tx, -mx, screenW - 1 + mx), clamp(ty, -my, screenH - 1 + my)};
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

    /** Average gain per axis {x, y} (the defaults before calibration). */
    private static float[] axisGains(Calibrator.Gains g) {
        if (g == null) return new float[] {HEAD_GAIN_X, HEAD_GAIN_Y};
        return new float[] {(g.left + g.right) / 2f, (g.up + g.down) / 2f};
    }

    private static boolean sameGains(Calibrator.Gains a, Calibrator.Gains b) {
        if (a == null || b == null) return a == b;
        return a.left == b.left && a.right == b.right && a.up == b.up && a.down == b.down;
    }

    private static boolean finite(float v) {
        return !Float.isNaN(v) && !Float.isInfinite(v);
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
