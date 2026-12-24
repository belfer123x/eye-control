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
 * Optionally the eyes (iris position) add to it.
 */
public class Controller {

    public static class Config {
        /** Multiplies how far the cursor moves per degree of head turn. */
        public float sensitivity = 1.0f;
        /** Let iris movement add to the head pointing (experimental, noisy with a phone camera). */
        public boolean useEyes = false;
        public boolean blinkClicks = true;
        public boolean dwellClicks = false;
        public double dwellSeconds = 1.2;
        public float dwellRadiusPx = 60f;
        /** Open mouth = scroll down, raise eyebrows = scroll up. */
        public boolean faceScroll = true;
        public float deadZonePx = 10f;
        public double smoothMinCutoff = 1.0, smoothBeta = 0.004;
    }

    public enum ActionType { TAP, LONG_PRESS, SCROLL_DOWN, SCROLL_UP, PAUSED, RESUMED, CENTERED }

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
        public final List<Action> actions = new ArrayList<>();
    }

    // Screen fraction moved per unit of the Face.head() / Face.gaze() features.
    // About 10 degrees of head turn reaches the screen edge at sensitivity 1.
    static final float HEAD_GAIN_X = 5.5f, HEAD_GAIN_Y = 7.0f;
    static final float EYE_GAIN_X = 6.0f, EYE_GAIN_Y = 8.0f;
    static final int CENTER_FRAMES = 10;

    public final Config config;
    private final BlinkDetector blink = new BlinkDetector();
    private final HoldGesture mouth = new HoldGesture(0.45f, 0.25f, 0.35, 0.9);
    private final HoldGesture brows = new HoldGesture(0.60f, 0.35f, 0.35, 0.9);
    private DwellClicker dwell;
    private OneEuroFilter fx, fy;

    private boolean paused;
    private int centerLeft = CENTER_FRAMES;
    private float[] sum = new float[4];
    private float yaw0, pitch0, gx0, gy0;
    private float curX = -1, curY = -1;

    public Controller(Config config) {
        this.config = config;
        resetFilters();
    }

    private void resetFilters() {
        fx = new OneEuroFilter(config.smoothMinCutoff, config.smoothBeta);
        fy = new OneEuroFilter(config.smoothMinCutoff, config.smoothBeta);
        dwell = new DwellClicker(config.dwellSeconds, config.dwellRadiusPx);
    }

    /** Look straight at the middle of the screen; the next frames become the new center. */
    public void requestCenter() {
        centerLeft = CENTER_FRAMES;
        sum = new float[4];
    }

    public boolean isPaused() {
        return paused;
    }

    public void setPaused(boolean p) {
        paused = p;
    }

    /** Call when the camera sees no face this frame. */
    public Output noFace(int screenW, int screenH) {
        Output o = new Output();
        o.hasFace = false;
        o.paused = paused;
        o.x = curX < 0 ? screenW / 2f : curX;
        o.y = curY < 0 ? screenH / 2f : curY;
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
        if (curX < 0) {
            curX = screenW / 2f;
            curY = screenH / 2f;
        }
        float[] head = Face.head(x, y);
        float[] gaze = Face.gaze(x, y);

        // 1. Centering: average a few frames of the neutral pose.
        if (centerLeft > 0) {
            sum[0] += head[0];
            sum[1] += head[1];
            sum[2] += gaze[0];
            sum[3] += gaze[1];
            if (--centerLeft == 0) {
                yaw0 = sum[0] / CENTER_FRAMES;
                pitch0 = sum[1] / CENTER_FRAMES;
                gx0 = sum[2] / CENTER_FRAMES;
                gy0 = sum[3] / CENTER_FRAMES;
                resetFilters();
                curX = screenW / 2f;
                curY = screenH / 2f;
                o.actions.add(new Action(ActionType.CENTERED, curX, curY));
            }
            o.centering = centerLeft > 0;
            o.x = curX;
            o.y = curY;
            o.paused = paused;
            return o;
        }

        // 2. Blinks -> click / long press / pause.
        float[] bs = Face.blinkScores(x, y, blend);
        for (BlinkDetector.Event e : blink.update(t, bs[0], bs[1])) {
            if (e == BlinkDetector.Event.TOGGLE_PAUSE) {
                paused = !paused;
                o.actions.add(new Action(paused ? ActionType.PAUSED : ActionType.RESUMED, curX, curY));
            } else if (!paused && config.blinkClicks) {
                o.actions.add(new Action(e == BlinkDetector.Event.CLICK ? ActionType.TAP : ActionType.LONG_PRESS, curX, curY));
            }
        }
        o.paused = paused;

        // 3. Move the cursor (not while paused or while the eyes are closing).
        if (!paused && !blink.frozen(t)) {
            float u = (head[0] - yaw0) * HEAD_GAIN_X;
            float v = (head[1] - pitch0) * HEAD_GAIN_Y;
            if (config.useEyes) {
                u += (gaze[0] - gx0) * EYE_GAIN_X;
                v += (gaze[1] - gy0) * EYE_GAIN_Y;
            }
            float tx = screenW / 2f + u * config.sensitivity * screenW;
            float ty = screenH / 2f + v * config.sensitivity * screenH;
            float sx = (float) fx.filter(t, tx), sy = (float) fy.filter(t, ty);
            if (Math.hypot(sx - curX, sy - curY) > config.deadZonePx) {
                curX = clamp(sx, 0, screenW - 1);
                curY = clamp(sy, 0, screenH - 1);
            }
            if (config.dwellClicks && dwell.update(t, curX, curY)) {
                o.actions.add(new Action(ActionType.TAP, curX, curY));
            }
        }

        // 4. Face gestures -> scroll.
        if (!paused && config.faceScroll) {
            if (mouth.update(t, Face.blend(blend, "jawOpen"))) {
                o.actions.add(new Action(ActionType.SCROLL_DOWN, curX, curY));
            }
            float browUp = Math.max(Face.blend(blend, "browInnerUp"),
                    (Face.blend(blend, "browOuterUpLeft") + Face.blend(blend, "browOuterUpRight")) / 2f);
            if (brows.update(t, browUp)) {
                o.actions.add(new Action(ActionType.SCROLL_UP, curX, curY));
            }
        }

        o.x = curX;
        o.y = curY;
        float blinkP = blink.clickProgress(t);
        float dwellP = config.dwellClicks && !paused ? dwell.progress(t) : 0f;
        o.progress = Math.max(blinkP, dwellP);
        return o;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
