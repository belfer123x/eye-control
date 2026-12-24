package com.eyecontrol.app.core;

import java.util.ArrayList;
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
    /** The unsmoothed target may go this far (screen fraction) past an edge. */
    static final float EDGE_MARGIN = 0.08f;
    /** How far the nose tip sticks out in front of the outer eye corners, in eye-corner distances (typical face). */
    static final float NOSE_DEPTH = 0.45f;
    /**
     * One Euro speed coefficient (per px/s). Small: with phone-camera landmark
     * noise the measured speed of a resting head is already hundreds of px/s,
     * and a bigger value would switch the smoothing off at rest.
     */
    static final double BETA = 0.001;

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

    private boolean paused;
    private int centerLeft = CENTER_FRAMES;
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
        fx = new OneEuroFilter(config.minCutoff(), BETA);
        fy = new OneEuroFilter(config.minCutoff(), BETA);
        stabilizer.reset(); // keeps the measured landmark noise
        dwell = new DwellClicker(config.dwellSeconds, config.dwellRadiusPx);
    }

    /** Look straight at the middle of the screen; the next frames become the new center. */
    public void requestCenter() {
        centerLeft = CENTER_FRAMES;
        sum = new float[4];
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
        checkScreen(screenW, screenH);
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
        checkScreen(screenW, screenH);
        if (curX < 0) {
            curX = outX = screenW / 2f;
            curY = outY = screenH / 2f;
        }
        if (appliedSmoothing != config.smoothing) {
            // slider moved: change the filters' strength in place (a reset would jump)
            appliedSmoothing = config.smoothing;
            fx.setMinCutoff(config.minCutoff());
            fy.setMinCutoff(config.minCutoff());
        }
        if (!sameGains(appliedGains, config.gains)) {
            // new calibration: the pixel noise per axis changes unevenly, learn it again
            appliedGains = config.gains;
            appliedSensitivity = config.sensitivity;
            stabilizer.clearNoise();
        } else if (appliedSensitivity != config.sensitivity) {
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

        // 1. Centering: average a few frames of the neutral pose.
        if (centerLeft > 0) {
            o.centering = true;
            if (!headOk) return finish(o);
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
            blink.update(t, bs[0], bs[1]); // keep learning the eyes
            calibrator.update(t, head[0], head[1], headOk && !blink.frozen(t));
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
                    o.actions.add(new Action(ActionType.CALIBRATED, curX, curY));
                } else {
                    o.actions.add(new Action(ActionType.CALIBRATION_FAILED, curX, curY));
                }
                requestCenter(); // dots done: look at the middle again
            }
            return finish(o);
        }

        // 3. Blinks -> click / long press / pause. Taps go where the cursor is shown.
        //    Eyes closed with the mouth wide open is a yawn: no click, no pause.
        float jaw = Face.blend(blend, "jawOpen");
        if (blink.closing() && jaw > YAWN_JAW) yawning = true;
        List<BlinkDetector.Event> events = blink.update(t, bs[0], bs[1]);
        if (blink.closing() && jaw > YAWN_JAW) yawning = true;
        for (BlinkDetector.Event e : events) {
            if (yawning) continue;
            if (e == BlinkDetector.Event.TOGGLE_PAUSE) {
                paused = !paused;
                o.actions.add(new Action(paused ? ActionType.PAUSED : ActionType.RESUMED, outX, outY));
            } else if (!paused && config.blinkClicks) {
                o.actions.add(new Action(e == BlinkDetector.Event.CLICK ? ActionType.TAP : ActionType.LONG_PRESS, outX, outY));
            }
        }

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

        if (!blink.closing()) yawning = false;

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

    /** Screen rotated (or resized): keep the cursor at the same place relative to the screen. */
    private void checkScreen(int w, int h) {
        if (w <= 0 || h <= 0) return;
        if (lastW > 0 && (w != lastW || h != lastH)) {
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
