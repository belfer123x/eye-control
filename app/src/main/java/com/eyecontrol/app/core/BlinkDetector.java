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
 *
 * Lids don't always open all the way again (people blink as they look down), and
 * some people have an eye that stays shut. So a closure also ends when the eyes
 * have not been shut for a moment, and only shut eyes freeze the cursor for long.
 * With the head turned, the far eye often looks half closed: one such eye alone
 * stops the cursor only for the moment that the other needs to start closing too.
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

        void openIs(float v) {
            if (v > MAX_OPEN) return;
            open = v;
            closed = Math.min(1f, Math.max(closed, open + 0.25f));
        }
    }

    public double minBlink = 0.40, winkMin = 0.30, freezeAfter = 0.20, refractory = 0.30;
    public boolean winks = false;
    /** One eye may start or finish a blink this much before the other, seconds. */
    static final double UNEVEN = 0.20;
    /** Opening the eyes normally takes about this long, seconds. */
    static final double OPENING = 0.10;
    /** Half-open lids freeze the cursor at most this long (with winks on, one shut eye may be a wink), seconds. */
    static final double MAX_HALF_FREEZE = 0.5, MAX_WINK_FREEZE = 1.5;
    /** Lids open for less than this in between = still the same half-closing, seconds. */
    static final double SAME_LIDS = 0.3;
    /** Eyes that look more closed than this are not taken for open ones. */
    static final float MAX_OPEN = 0.6f;
    final Eye right = new Eye(), left = new Eye();

    private Kind kind = Kind.NONE;
    private double since, lastShut = -1e9, lastEnd = -1e9, lastEvent = -1e9;
    private double movingSince = -1e9, lastMoving = -1e9, lastBothShut = -1e9;
    private boolean pauseFired, moving, bothShut, oneOpen;
    private boolean ignoreOneEye; // an eye is still shut from a closure that is already over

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
        boolean opened = rOpen && lOpen;
        if (!opened && t - lastMoving > SAME_LIDS) movingSince = t;
        if (!opened) lastMoving = t;
        moving = !opened;
        oneOpen = rOpen || lOpen;
        bothShut = rClosed && lClosed;
        if (!rClosed && !lClosed) ignoreOneEye = false;

        if (bothShut) {
            if (kind != Kind.BOTH) {
                // a blink often starts with one eye a bit early: keep that start time
                if (kind == Kind.NONE || t - since > UNEVEN) since = t;
                kind = Kind.BOTH;
                pauseFired = false;
            }
            lastShut = lastBothShut = t;
        } else if (kind == Kind.NONE) {
            if (!ignoreOneEye && ((rClosed && lOpen) || (lClosed && rOpen))) {
                kind = rClosed ? Kind.RIGHT : Kind.LEFT;
                since = lastShut = t;
            }
        } else if ((kind == Kind.RIGHT && rClosed) || (kind == Kind.LEFT && lClosed)) {
            lastShut = t;
        }

        if (kind == Kind.BOTH && bothShut && !pauseFired && t - since >= pauseHold()) {
            pauseFired = true;
            events.add(Event.TOGGLE_PAUSE);
            lastEvent = t;
        }

        // Over when both eyes are open, or when they stopped being shut without opening fully.
        boolean halfOpen = t - lastShut > UNEVEN;
        boolean notAWink = kind != Kind.BOTH && t - since > pauseHold();
        if (kind != Kind.NONE && (opened || halfOpen || notAWink)) {
            // time actually shut: slowly opening lids must not turn a quick blink into a click
            double dur = (opened ? Math.min(t, lastShut + OPENING) : lastShut) - since;
            boolean ok = t - lastEvent >= refractory;
            if (kind == Kind.BOTH && !pauseFired && dur >= minBlink && dur < pauseHold() && ok) {
                events.add(Event.CLICK);
                lastEvent = t;
            } else if (winks && kind != Kind.BOTH && dur >= winkMin && dur < pauseHold() && ok) {
                events.add(Event.WINK);
                lastEvent = t;
            }
            if (kind == Kind.BOTH || winks) lastEnd = t;
            kind = Kind.NONE;
            ignoreOneEye = rClosed || lClosed;
        }
        return events;
    }

    /** What open eyes look like right now: the user was asked to look at the screen. */
    public void openEyes(float r, float l) {
        right.openIs(r);
        left.openIs(l);
        if (r <= MAX_OPEN && l <= MAX_OPEN) reset(); // they were open, so no closure is going on
    }

    /** The face was gone for a while: forget a closure in progress, keep the learned levels. */
    public void reset() {
        kind = Kind.NONE;
        pauseFired = moving = bothShut = ignoreOneEye = false;
    }

    /** True while an eye is closing/closed and briefly after: don't move the cursor then. */
    public boolean frozen(double t) {
        if (bothShut || (t - lastEnd) < freezeAfter) return true;
        double most = winks ? MAX_WINK_FREEZE : oneOpen ? UNEVEN : MAX_HALF_FREEZE;
        return moving && (t - movingSince < most || t - lastBothShut < 2 * UNEVEN);
    }

    /** True while the eyes are shut (or one eye, when winks count). */
    public boolean closure() {
        return bothShut || (winks && kind != Kind.NONE);
    }

    /** 0..1 how far a held blink is toward a click (for drawing a ring). */
    public float clickProgress(double t) {
        if (kind != Kind.BOTH || pauseFired) return 0f;
        return (float) Math.min(1.0, (t - since) / minBlink);
    }

    /** True once the eyes were shut long enough: opening them now is a click. */
    public boolean clickReady(double t) {
        return kind == Kind.BOTH && bothShut && !pauseFired
                && t - since >= minBlink && t - since < pauseHold() && t - lastEvent >= refractory;
    }

    /** For the live readout: {right open, right closed, left open, left closed} learned levels. */
    public float[] levels() {
        return new float[] {right.open, right.closed, left.open, left.closed};
    }
}
