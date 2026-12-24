package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The action menu: a small handle on the right screen edge that opens big
 * buttons (back, home, long press, drag...). No Android code: taps go in, a
 * Result says what the service should do.
 *
 * "Armed" modes: after choosing long press, double tap or drag the menu closes
 * and the next tap does that instead of a normal tap (drag takes two taps:
 * where to pick up, where to drop). A tap on the handle cancels, and so does
 * waiting too long.
 */
public class ActionMenu {

    public enum Item {
        BACK("חזרה"), HOME("בית"), RECENTS("אפליקציות אחרונות"), NOTIFICATIONS("התראות"),
        LONG_PRESS("לחיצה ארוכה"), DOUBLE_TAP("לחיצה כפולה"), DRAG("גרירה"),
        SCROLL_UP("גלילה למעלה"), SCROLL_DOWN("גלילה למטה"),
        SWIPE_RIGHT("החלקה ימינה"), SWIPE_LEFT("החלקה שמאלה"),
        KEYBOARD("מקלדת"), CENTER("מרכוז"), PAUSE("השהיה"), CLOSE("סגירה");

        public final String label;

        Item(String label) {
            this.label = label;
        }
    }

    /** What the service should do. NOTHING = the menu used the tap, send nothing to the app below. */
    public enum Kind {
        NOTHING, TAP, LONG_PRESS, DOUBLE_TAP, DRAG, BACK, HOME, RECENTS, NOTIFICATIONS,
        SCROLL_UP, SCROLL_DOWN, SWIPE_RIGHT, SWIPE_LEFT, KEYBOARD, CENTER, PAUSE
    }

    public static class Result {
        public final Kind kind;
        /** Where to do it. For DRAG: from (x, y) to (x2, y2). */
        public final float x, y, x2, y2;

        Result(Kind kind, float x, float y, float x2, float y2) {
            this.kind = kind;
            this.x = x;
            this.y = y;
            this.x2 = x2;
            this.y2 = y2;
        }
    }

    private enum State { CLOSED, OPEN, LONG_PRESS, DOUBLE_TAP, DRAG_FROM, DRAG_TO }

    // Sizes in dp.
    static final float HANDLE_W = 32, HANDLE_H = 88;
    static final float MAX_BUTTON_W = 120, MAX_BUTTON_H = 88;
    static final float GAP = 8, MARGIN = 8;

    /** An armed mode is dropped after this many seconds without a tap. */
    public double armedSeconds = 15;

    private final Item[] items = Item.values();
    private final float[][] buttons = new float[items.length][4];
    private float[] handle = new float[4];
    private int screenW, screenH;
    private float density;
    private State state = State.CLOSED;
    private double armedAt;
    private float fromX, fromY;

    // ---------------------------------------------------------------- layout

    /** Call before tap() and before drawing. Cheap when nothing changed. Returns true if it moved things. */
    public boolean setScreen(int w, int h, float density) {
        if (w == screenW && h == screenH && density == this.density) return false;
        // The screen turned: the drag start point is not where it was.
        if (state == State.DRAG_TO) state = State.DRAG_FROM;
        screenW = w;
        screenH = h;
        this.density = density;
        float hw = Math.min(HANDLE_W * density, w * 0.2f), hh = Math.min(HANDLE_H * density, h * 0.5f);
        handle = new float[] {w - hw, (h - hh) / 2, w, (h + hh) / 2};

        // Pick the number of columns that gives the biggest buttons; when several do, the most compact grid.
        float gap = GAP * density, margin = MARGIN * density;
        float roomW = w - hw - 2 * margin, roomH = h - 2 * margin; // the handle stays free
        int cols = 1;
        float bw = 0, bh = 0, bestSide = 0, bestDiagonal = 0;
        for (int c = 1; c <= items.length; c++) {
            int r = (items.length + c - 1) / c;
            float cw = Math.min(MAX_BUTTON_W * density, (roomW - gap * (c - 1)) / c);
            float ch = Math.min(MAX_BUTTON_H * density, (roomH - gap * (r - 1)) / r);
            float side = Math.min(cw, ch);
            float diagonal = (float) Math.hypot(c * (cw + gap), r * (ch + gap));
            if (side > bestSide + 0.5f || (side > bestSide - 0.5f && diagonal < bestDiagonal)) {
                bestSide = side;
                bestDiagonal = diagonal;
                cols = c;
                bw = cw;
                bh = ch;
            }
        }
        int rows = (items.length + cols - 1) / cols;
        float gridW = cols * bw + gap * (cols - 1), gridH = rows * bh + gap * (rows - 1);
        float right = margin + (roomW + gridW) / 2, top = margin + (roomH - gridH) / 2;
        for (int i = 0; i < items.length; i++) { // Hebrew: the first button is at the top right
            float r = right - (i % cols) * (bw + gap), t = top + (i / cols) * (bh + gap);
            buttons[i] = new float[] {r - bw, t, r, t + bh};
        }
        return true;
    }

    public int count() {
        return items.length;
    }

    public Item item(int i) {
        return items[i];
    }

    /** {left, top, right, bottom} in screen pixels. */
    public float[] button(int i) {
        return buttons[i];
    }

    public float[] handle() {
        return handle;
    }

    /** For the magnet: the handle, and the buttons while the menu is open. */
    public List<float[]> targets() {
        List<float[]> out = new ArrayList<>();
        out.add(handle);
        if (isOpen()) for (float[] b : buttons) out.add(b);
        return out;
    }

    // ---------------------------------------------------------------- state

    public boolean isOpen() {
        return state == State.OPEN;
    }

    public boolean isArmed() {
        return state != State.CLOSED && state != State.OPEN;
    }

    /** Short text for the armed mode, or null. */
    public String hint() {
        switch (state) {
            case LONG_PRESS: return "לחיצה ארוכה: איפה?";
            case DOUBLE_TAP: return "לחיצה כפולה: איפה?";
            case DRAG_FROM: return "גרירה: מאיפה?";
            case DRAG_TO: return "גרירה: לאן?";
            default: return null;
        }
    }

    /** Close the menu and forget any armed mode. */
    public void reset() {
        state = State.CLOSED;
    }

    /** True if a tap here belongs to the menu and not to the app below. */
    public boolean covers(float x, float y) {
        return isOpen() || in(handle, x, y);
    }

    /** Call now and then. Returns true when an armed mode just ran out of time. */
    public boolean tick(double t) {
        if (!isArmed() || t - armedAt < armedSeconds) return false;
        state = State.CLOSED;
        return true;
    }

    /** The user tapped at (x, y). */
    public Result tap(double t, float x, float y) {
        tick(t);
        if (in(handle, x, y)) { // opens, closes, or cancels an armed mode
            state = state == State.CLOSED ? State.OPEN : State.CLOSED;
            return at(Kind.NOTHING, x, y);
        }
        switch (state) {
            case OPEN:
                return choose(t, x, y);
            case LONG_PRESS:
                state = State.CLOSED;
                return at(Kind.LONG_PRESS, x, y);
            case DOUBLE_TAP:
                state = State.CLOSED;
                return at(Kind.DOUBLE_TAP, x, y);
            case DRAG_FROM:
                fromX = x;
                fromY = y;
                arm(State.DRAG_TO, t);
                return at(Kind.NOTHING, x, y);
            case DRAG_TO:
                state = State.CLOSED;
                return new Result(Kind.DRAG, fromX, fromY, x, y);
            default:
                return at(Kind.TAP, x, y);
        }
    }

    private Result choose(double t, float x, float y) {
        int i = hit(x, y);
        if (i < 0) {
            // Between two buttons: a near miss, keep the menu. Far from all of them: close it.
            if (!nearButtons(x, y)) state = State.CLOSED;
            return at(Kind.NOTHING, x, y);
        }
        state = State.CLOSED;
        switch (items[i]) {
            case LONG_PRESS:
                arm(State.LONG_PRESS, t);
                return at(Kind.NOTHING, x, y);
            case DOUBLE_TAP:
                arm(State.DOUBLE_TAP, t);
                return at(Kind.NOTHING, x, y);
            case DRAG:
                arm(State.DRAG_FROM, t);
                return at(Kind.NOTHING, x, y);
            case CLOSE:
                return at(Kind.NOTHING, x, y);
            default:
                return at(Kind.valueOf(items[i].name()), x, y);
        }
    }

    private void arm(State s, double t) {
        state = s;
        armedAt = t;
    }

    /** Index of the button at this point, or -1. */
    int hit(float x, float y) {
        for (int i = 0; i < buttons.length; i++) if (in(buttons[i], x, y)) return i;
        return -1;
    }

    private boolean nearButtons(float x, float y) {
        for (float[] b : buttons) if (Snapper.distance(b, x, y) <= GAP * density) return true;
        return false;
    }

    private static Result at(Kind k, float x, float y) {
        return new Result(k, x, y, x, y);
    }

    private static boolean in(float[] r, float x, float y) {
        return x >= r[0] && x < r[2] && y >= r[1] && y < r[3];
    }
}
