package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns how-closed-each-eye-is over time into events.
 *
 *  - normal quick blinks (shorter than longBlink) do nothing
 *  - both eyes closed longBlink..pauseHold s, then open -> CLICK
 *  - one eye closed (wink) at least winkMin s, then open -> WINK
 *  - both eyes closed pauseHold s -> TOGGLE_PAUSE (fires while still closed)
 *
 * While an eye is closing, frozen() is true so the cursor doesn't jump.
 */
public class BlinkDetector {
    public enum Event { CLICK, WINK, TOGGLE_PAUSE }

    private enum Kind { NONE, BOTH, RIGHT, LEFT }

    public float closeThr = 0.55f, openThr = 0.35f;
    public double longBlink = 0.35, winkMin = 0.30, pauseHold = 1.5, freezeAfter = 0.20, refractory = 0.30;

    private Kind kind = Kind.NONE;
    private double since, lastEnd = -1e9, lastEvent = -1e9;
    private boolean pauseFired, moving;

    public List<Event> update(double t, float right, float left) {
        List<Event> events = new ArrayList<>();
        boolean rClosed = right > closeThr, lClosed = left > closeThr;
        boolean rOpen = right < openThr, lOpen = left < openThr;
        moving = !(rOpen && lOpen);

        if (rClosed && lClosed) {
            if (kind != Kind.BOTH) {
                // a blink often starts with one eye a frame early: keep that start time
                if (kind == Kind.NONE) since = t;
                kind = Kind.BOTH;
                pauseFired = false;
            }
        } else if (kind == Kind.NONE) {
            if (rClosed && lOpen) { kind = Kind.RIGHT; since = t; }
            else if (lClosed && rOpen) { kind = Kind.LEFT; since = t; }
        }

        if (kind == Kind.BOTH && !pauseFired && t - since >= pauseHold) {
            pauseFired = true;
            events.add(Event.TOGGLE_PAUSE);
            lastEvent = t;
        }

        if (kind != Kind.NONE && rOpen && lOpen) {
            double dur = t - since;
            boolean ok = t - lastEvent >= refractory;
            if (kind == Kind.BOTH && !pauseFired && dur >= longBlink && dur < pauseHold && ok) {
                events.add(Event.CLICK);
                lastEvent = t;
            } else if (kind != Kind.BOTH && dur >= winkMin && dur < pauseHold && ok) {
                events.add(Event.WINK);
                lastEvent = t;
            }
            kind = Kind.NONE;
            lastEnd = t;
        }
        return events;
    }

    /** True while an eye is closing/closed and briefly after: don't move the cursor then. */
    public boolean frozen(double t) {
        return moving || (t - lastEnd) < freezeAfter;
    }

    /** 0..1 how far a held blink is toward a click (for drawing a ring). */
    public float clickProgress(double t) {
        if (kind != Kind.BOTH || pauseFired) return 0f;
        return (float) Math.min(1.0, (t - since) / longBlink);
    }
}
