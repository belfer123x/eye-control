package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns how-closed-each-eye-is over time into events, adapting to the user's eyes.
 *
 *  - normal quick blinks (shorter than minBlink) do nothing
 *  - both eyes closed minBlink..pauseHold s, then open -> CLICK
 *  - one eye closed (wink) at least winkMin s, then open -> WINK (only if winks = true)
 *  - both eyes closed pauseHold s -> TOGGLE_PAUSE (fires while still closed)
 *
 * Adapting: every person (and every head angle: looking down at a phone lowers
 * the lids) gives different "open" and "closed" scores. Each eye keeps a slowly
 * updated "open" level (average while open) and "closed" level (learned from
 * normal blinks, which close the eye fully), and the thresholds sit between them.
 *
 * While an eye is closing, frozen() is true so the cursor doesn't jump.
 */
public class BlinkDetector {
    public enum Event { CLICK, WINK, TOGGLE_PAUSE }

    private enum Kind { NONE, BOTH, RIGHT, LEFT }

    /** One eye's learned open / closed levels. */
    static final class Eye {
        float open = 0.15f, closed = 0.70f;

        float closeThr() { return open + 0.55f * (closed - open); }

        float openThr() { return open + 0.30f * (closed - open); }

        void learn(float v, boolean bothLookOpen, boolean inClosure) {
            if (bothLookOpen && v < openThr()) open += 0.02f * (v - open);   // ~1.5 s to follow
            else if (!inClosure && v < closeThr()) open += 0.005f * (v - open); // lids lower (looking down): ~7 s
            if (v > closed) closed += 0.25f * (v - closed);                    // peaks of blinks
            else closed -= 0.00005f;                                           // forget slowly
            closed = Math.max(closed, open + 0.25f);
            closed = Math.min(closed, 1.0f);
        }
    }

    public double minBlink = 0.40, winkMin = 0.30, freezeAfter = 0.20, refractory = 0.30;
    public boolean winks = false;
    /** No frames for this long (face lost) = nobody knows what the eyes did: drop the closure in progress. */
    public double maxGap = 0.4;
    final Eye right = new Eye(), left = new Eye();

    private Kind kind = Kind.NONE;
    private double since, lastEnd = -1e9, lastEvent = -1e9;
    private double lastT = Double.NaN, lastShut;
    private boolean pauseFired, moving;
    private boolean waitOpen; // ignore closed eyes until they were seen open (we missed when they closed)

    /** Long close that pauses: always clearly longer than a click blink. */
    public double pauseHold() {
        return Math.max(1.5, minBlink + 0.9);
    }

    public List<Event> update(double t, float r, float l) {
        List<Event> events = new ArrayList<>();
        if (Float.isNaN(r) || Float.isNaN(l)) return events; // bad frame = no frame
        if (Math.abs(t - lastT) > maxGap) { // never true on the first frame (NaN)
            boolean clockWentBack = t < lastT, inClosure = kind != Kind.NONE;
            reset();
            if (clockWentBack) {
                waitOpen = inClosure;
                lastEnd = lastEvent = -1e9;
            }
        }
        lastT = t;
        boolean rClosed = r > right.closeThr(), lClosed = l > left.closeThr();
        boolean rOpen = r < right.openThr(), lOpen = l < left.openThr();
        right.learn(r, rOpen && lOpen, kind != Kind.NONE);
        left.learn(l, rOpen && lOpen, kind != Kind.NONE);
        if (waitOpen && !rClosed && !lClosed) {
            waitOpen = false;
            if (moving) lastEnd = t;
        }
        moving = !(rOpen && lOpen);

        if (waitOpen) {
            return events;
        } else if (rClosed && lClosed) {
            if (kind != Kind.BOTH) {
                // a blink often starts with one eye a frame early: keep that start time
                // (but not that of a long wink: that would pause at once)
                if (kind == Kind.NONE || t - since > 0.25) since = t;
                kind = Kind.BOTH;
                pauseFired = false;
            }
        } else if (kind == Kind.NONE) {
            if (rClosed && lOpen) { kind = Kind.RIGHT; since = t; }
            else if (lClosed && rOpen) { kind = Kind.LEFT; since = t; }
        }

        if (kind == Kind.BOTH && !pauseFired && rClosed && lClosed && t - since >= pauseHold()) {
            pauseFired = true;
            events.add(Event.TOGGLE_PAUSE);
            lastEvent = t;
        }

        // Over when both are open, or when the lids stay half way (looking down after the blink).
        if (rClosed || lClosed) lastShut = t;
        boolean open = rOpen && lOpen;
        if (kind != Kind.NONE && (open || t - lastShut > 0.15)) {
            double dur = (open ? t : lastShut) - since;
            boolean ok = t - lastEvent >= refractory;
            if (kind == Kind.BOTH && !pauseFired && dur >= minBlink && dur < pauseHold() && ok) {
                events.add(Event.CLICK);
                lastEvent = t;
            } else if (winks && kind != Kind.BOTH && dur >= winkMin && dur < pauseHold() && ok) {
                events.add(Event.WINK);
                lastEvent = t;
            }
            kind = Kind.NONE;
            lastEnd = t;
        }
        return events;
    }

    /** Drop a closure in progress; the eyes must be seen open before the next one counts. */
    public void reset() {
        kind = Kind.NONE;
        pauseFired = false;
        moving = false;
        waitOpen = true;
    }

    /** True while an eye is closing/closed and briefly after: don't move the cursor then. */
    public boolean frozen(double t) {
        return moving || (t - lastEnd) < freezeAfter;
    }

    /** 0..1 how far a held blink is toward a click (for drawing a ring). */
    public float clickProgress(double t) {
        if (kind != Kind.BOTH || pauseFired) return 0f;
        return (float) Math.min(1.0, (t - since) / minBlink);
    }

    /** For the live readout: {right open, right closed, left open, left closed} learned levels. */
    public float[] levels() {
        return new float[] {right.open, right.closed, left.open, left.closed};
    }
}
