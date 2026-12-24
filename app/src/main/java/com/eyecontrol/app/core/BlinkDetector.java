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
 * One eye that stays closed (drooping lid, patch, facial palsy) while the other
 * is open: after soloAfter s the other eye alone decides, until both work again.
 */
public class BlinkDetector {
    public enum Event { CLICK, WINK, TOGGLE_PAUSE }

    private enum Kind { NONE, BOTH, RIGHT, LEFT }

    /** One eye's learned open / closed levels. */
    static final class Eye {
        float open = 0.15f, closed = 0.70f;

        float closeThr() { return open + 0.55f * (closed - open); }

        float openThr() { return open + 0.30f * (closed - open); }

        /** Clearly closed, not just heavy lids: needed for a pause. */
        float shutThr() { return open + 0.70f * (closed - open); }

        /** Half closed for long = that is how this eye rests: ~1.5 s to follow. */
        void learnResting(float v) {
            if (v < shutThr()) open += 0.02f * (v - open);
            closed = Math.min(1.0f, Math.max(closed, open + 0.25f));
        }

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
    private double lastT = Double.NaN;
    private boolean pauseFired, moving;
    /** One eye closed this long while the other is open = only the other one counts. */
    public double soloAfter = 3.0;
    /** One eye may be this much earlier or later than the other in the same blink. */
    static final double UNEVEN = 0.15;
    /** Eyes no longer closed for this long, even if not fully open = the closure is over. */
    static final double HALF_OPEN = 0.30;
    private Kind solo = Kind.NONE;                // the eye that decides alone
    private double rBadFrom = Double.NaN, lBadFrom = Double.NaN; // closed since, while the other one was seen open
    private double bothOpenFrom = Double.NaN;
    /** Quick blinks in a row of one eye only: a half drooping lid that never joins. (Winks are longer.) */
    static final int LONE_BLINKS = 4;
    private Kind lone = Kind.NONE;
    private int loneCount;
    private boolean soloByBlinks; // then only a blink of both eyes ends it
    private double lastBoth = -1e9, halfFrom = Double.NaN, shutFrom = Double.NaN;
    private boolean waitOpen = true; // ignore closed eyes until they were seen open (we missed when they closed)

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
        updateSolo(t, rOpen, lOpen, rClosed && lClosed);
        if (solo == Kind.RIGHT) { lClosed = rClosed; lOpen = rOpen; }
        if (solo == Kind.LEFT) { rClosed = lClosed; rOpen = lOpen; }
        right.learn(r, rOpen && lOpen, kind != Kind.NONE);
        left.learn(l, rOpen && lOpen, kind != Kind.NONE);
        if (rOpen || lOpen) shutFrom = Double.NaN; // both eyes half closed or more
        else if (Double.isNaN(shutFrom)) shutFrom = t;
        if (t - shutFrom >= pauseHold()) { // false while NaN
            right.learnResting(r);
            left.learnResting(l);
        }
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
                if (kind == Kind.NONE || t - since > UNEVEN) since = t; // a squint before it doesn't count
                kind = Kind.BOTH;
                pauseFired = false;
            }
            lastBoth = t;
        } else if (kind == Kind.NONE) {
            if (rClosed && lOpen) { kind = Kind.RIGHT; since = t; }
            else if (lClosed && rOpen) { kind = Kind.LEFT; since = t; }
        }

        boolean shut = (solo == Kind.LEFT || r > right.shutThr()) && (solo == Kind.RIGHT || l > left.shutThr());
        if (kind == Kind.BOTH && !pauseFired && shut && rClosed && lClosed && t - since >= pauseHold()) {
            pauseFired = true;
            events.add(Event.TOGGLE_PAUSE);
            lastEvent = t;
        }

        if (rClosed || lClosed) halfFrom = Double.NaN;
        else if (Double.isNaN(halfFrom)) halfFrom = t;
        boolean over = (rOpen && lOpen) || t - halfFrom >= HALF_OPEN;
        if (kind != Kind.NONE && over) {
            double dur = (rOpen && lOpen ? t : halfFrom) - since;
            if (kind == Kind.BOTH) dur = Math.min(dur, lastBoth + UNEVEN - since); // one eye slow to open
            boolean ok = t - lastEvent >= refractory;
            if (kind == Kind.BOTH && !pauseFired && dur >= minBlink && dur < pauseHold() && ok) {
                events.add(Event.CLICK);
                lastEvent = t;
            } else if (winks && kind != Kind.BOTH && dur >= winkMin && dur < pauseHold() && ok) {
                events.add(Event.WINK);
                lastEvent = t;
            }
            if (kind == Kind.BOTH || winks) {
                loneCount = 0;
            } else if (dur < winkMin) {
                loneCount = kind == lone ? loneCount + 1 : 1;
                lone = kind;
                if (loneCount >= LONE_BLINKS) {
                    solo = kind;
                    soloByBlinks = true;
                    loneCount = 0;
                }
            }
            kind = Kind.NONE;
            lastEnd = t;
        }
        return events;
    }

    /** Does one eye stay closed while the other one works? Then the other one decides alone. */
    private void updateSolo(double t, boolean rOpen, boolean lOpen, boolean bothClosed) {
        if (rOpen) rBadFrom = Double.NaN;
        else if (lOpen && Double.isNaN(rBadFrom)) rBadFrom = t;
        if (lOpen) lBadFrom = Double.NaN;
        else if (rOpen && Double.isNaN(lBadFrom)) lBadFrom = t;
        if (!rOpen || !lOpen) bothOpenFrom = Double.NaN;
        else if (Double.isNaN(bothOpenFrom)) bothOpenFrom = t;

        Kind before = solo;
        if (solo == Kind.NONE) {
            if (lOpen && t - rBadFrom >= soloAfter) solo = Kind.LEFT;
            else if (rOpen && t - lBadFrom >= soloAfter) solo = Kind.RIGHT;
        } else if (soloByBlinks ? bothClosed : t - bothOpenFrom >= 0.5) {
            solo = Kind.NONE;
            soloByBlinks = false;
        }
        if (solo != before) kind = Kind.NONE; // the long closed eye was not a blink
    }

    /** Drop a closure in progress; the eyes must be seen open before the next one counts. */
    public void reset() {
        kind = Kind.NONE;
        pauseFired = false;
        moving = false;
        waitOpen = true;
        halfFrom = shutFrom = rBadFrom = lBadFrom = bothOpenFrom = Double.NaN;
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
