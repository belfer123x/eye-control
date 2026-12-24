package com.eyecontrol.app.core;

/**
 * What the next click does. Normally a tap; the menu can arm something else,
 * which is used once. There is no timeout: running out while the person aims
 * would turn that blink into a plain tap.
 */
public class ClickModes {
    public enum Mode { TAP, DOUBLE_TAP, LONG_PRESS }

    private Mode mode = Mode.TAP;

    public void arm(Mode m) {
        mode = m;
    }

    /** Back to a tap: pause, stop, screen off, or the menu was opened. */
    public void cancel() {
        mode = Mode.TAP;
    }

    public Mode mode() {
        return mode;
    }

    /** A click on the app (not on our own buttons): what it does. After it, a click is a tap again. */
    public Mode use() {
        Mode m = mode;
        mode = Mode.TAP;
        return m;
    }
}
