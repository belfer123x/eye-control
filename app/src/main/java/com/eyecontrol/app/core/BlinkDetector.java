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
 * While an eye is closing, frozen() is true so the cursor doesn't jump. One eye
 * that stays half or fully "closed" (common when the head turns far) only freezes
 * the cursor for a moment, so it can't get stuck.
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
    /** The two eyes of one blink start closing within this time. */
    static final double PAIR = 0.25;
    /** A real closing is over by then; longer = the eye just looks like that now. */
    static final double MAX_PARTIAL_FREEZE = 0.8;
    public boolean winks = false;
    final Eye right = new Eye(), left = new Eye();

    private Kind kind = Kind.NONE;
    private double since, movingSince, lastEnd = -1e9, lastEvent = -1e9;
    private boolean pauseFired, moving, waitBothOpen;

    /** Long close that pauses: always clearly longer than a click blink. */
    public double pauseHold() {
        return Math.max(1.5, minBlink + 0.9);
    }

    public List<Event> update(double t, float r, float l) {
        List<Event> events = new ArrayList<>();
        boolean rClosed = r > right.closeThr(), lClosed = l > left.closeThr();
        boolean rOpen = r < right.openThr(), lOpen = l < left.openThr();
        right.learn(r, rOpen && lOpen, kind != Kind.NONE);
        left.learn(l, rOpen && lOpen, kind != Kind.NONE);
        boolean nowMoving = !(rOpen && lOpen);
        if (nowMoving && !moving) movingSince = t;
        moving = nowMoving;
        if (!moving) waitBothOpen = false;

        if (rClosed && lClosed) {
            if (kind != Kind.BOTH) {
                // a blink often starts with one eye a frame early: keep that start time
                // (but not if that eye was already closed long before)
                if (kind == Kind.NONE || t - since > PAIR) since = t;
                kind = Kind.BOTH;
                pauseFired = false;
            }
        } else if (kind == Kind.NONE && !waitBothOpen) {
            if (rClosed && lOpen) { kind = Kind.RIGHT; since = t; }
            else if (lClosed && rOpen) { kind = Kind.LEFT; since = t; }
        }

        if (kind == Kind.BOTH && !pauseFired && t - since >= pauseHold()) {
            pauseFired = true;
            events.add(Event.TOGGLE_PAUSE);
            lastEvent = t;
        }

        // a two-eye blink ends when either eye opens; the other may lag or stay "closed"
        if (kind == Kind.BOTH ? rOpen || lOpen : kind != Kind.NONE && !moving) {
            double dur = t - since;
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
            waitBothOpen = moving; // the lagging eye is not a wink
        }
        return events;
    }

    /** Forget a blink in progress (the face was lost, so its length is unknown). */
    public void cancel() {
        kind = Kind.NONE;
        moving = false;
        waitBothOpen = false;
    }

    /** True while an eye is closing/closed and briefly after: don't move the cursor then. */
    public boolean frozen(double t) {
        double limit = winks ? pauseHold() : MAX_PARTIAL_FREEZE;
        return kind == Kind.BOTH || (moving && t - movingSince < limit) || (t - lastEnd) < freezeAfter;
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
