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
 * Only a real closure counts: both eyes must go from open to deeply closed
 * quickly and stay near that depth (a slow squint, lids lowered to look down,
 * or a blink that ends in lowered lids don't). Frame gaps (dropped frames, face
 * lost) are not counted as closed time beyond a short slack, since the eyes may
 * have opened during them. Lids that stay half closed become the new "open"
 * level within about a second, and the cursor is not frozen meanwhile.
 *
 * A click counts only the time both eyes were really shut: lids that open
 * slowly, or stay half down, don't make a natural blink long. When one eye
 * opens and the other lags or stays shut, the closure is over a moment later
 * (and may still be a click). An eye that rests (nearly) shut, far more than
 * the other (a lid that doesn't open, an eye hidden by hair or glasses or
 * turned away from the camera), is left out: closures then go by the other
 * eye alone, so that eye can still click and pause.
 *
 * While an eye is closing, frozen() is true so the cursor doesn't jump.
 */
public class BlinkDetector {
    public enum Event { CLICK, WINK, TOGGLE_PAUSE }

    private enum Kind { NONE, BOTH, RIGHT, LEFT }

    /** A real closure goes from open to closed within this; slower = squint, smile, lowered lids. */
    static final double ONSET = 0.3;
    /** ...and gets deep within this of leaving open. */
    static final double DEEP_WITHIN = 0.2;
    /** No frames for longer than this (face lost): the gap doesn't count as closed time. */
    static final double MAX_GAP = 0.5;
    /** At most this much of a frame gap after the last closed frame counts as closed time. */
    static final double END_SLACK = 0.15;
    /** Not open, but no closure, for longer than this = the lids rest lower now: adapt, don't freeze. */
    static final double SETTLE = 0.3;
    /** An eye whose open level is this much above the other eye's stays shut: it is left out. */
    static final float STUCK = 0.4f;

    /** One eye's learned open / closed levels. */
    static final class Eye {
        float open = 0.15f, closed = 0.65f;
        /**
         * First frame this eye didn't look open (since it last did; MAX while open), and
         * the same but restarted after a frame gap (for "has it rested there a while").
         */
        double firstNotOpenT = 0, notOpenSince = 0;

        float closeThr() { return open + 0.55f * (closed - open); }

        float openThr() { return open + 0.30f * (closed - open); }

        /** A real closure gets this far; lids that hover near closeThr (looking down, smiling) don't. */
        float deepThr() { return open + 0.70f * (closed - open); }

        /**
         * A closure goes on while the eye stays this closed (short dips allowed): past the
         * thresholds and near this closure's own peak. Lids that drop back to a half-closed
         * level after a blink (looking down) end it.
         */
        boolean stays(float v, float peak) {
            return v > open + 0.62f * (closed - open) && v > open + 0.70f * (peak - open);
        }

        /**
         * @param dt seconds since the previous frame (rates are per second, not per frame)
         * @param inClosure this eye is part of a closure that may become a click / pause / wink
         */
        void learn(double t, double dt, float v, boolean bothLookOpen, boolean inClosure) {
            boolean isOpen = v < openThr();
            if (bothLookOpen && isOpen) open += rate(dt, 1.65) * (v - open);                   // ~1.5 s to follow
            else if (!inClosure && !isOpen && t - notOpenSince > SETTLE) open += rate(dt, 0.7) * (v - open); // lids rest lower
            else if (!inClosure && v < closeThr()) open += rate(dt, 6.7) * (v - open);        // ~7 s
            if (v > closed) closed += 0.25f * (v - closed);                                   // peaks of blinks
            else closed -= (float) (0.003 * dt);                                              // forget slowly
            closed = Math.max(closed, open + 0.25f);
            closed = Math.min(closed, 1.0f);
            if (isOpen) {
                firstNotOpenT = notOpenSince = Double.MAX_VALUE;
            } else {
                if (firstNotOpenT > t) firstNotOpenT = t;
                if (notOpenSince > t) notOpenSince = t;
            }
        }

        private static float rate(double dt, double tau) {
            return (float) (1 - Math.exp(-dt / tau));
        }
    }

    public double minBlink = 0.40, winkMin = 0.30, freezeAfter = 0.20, refractory = 0.30;
    public boolean winks = false;
    final Eye right = new Eye(), left = new Eye();

    private Kind kind = Kind.NONE;
    private double since, lastEnd = -1e9, lastEvent = -1e9, lastT = -1e9;
    private double lastClosedT, lastBothClosedT, lastShutT, movingSince, openEnd;
    private boolean pauseFired, moving, deep;
    private float peakR, peakL;

    /** Long close that pauses: always clearly longer than a click blink. */
    public double pauseHold() {
        return Math.max(1.5, minBlink + 0.9);
    }

    public List<Event> update(double t, float r, float l) {
        List<Event> events = new ArrayList<>();
        double dt = t - lastT;
        if (dt > MAX_GAP) {
            // No frames for a while (face lost): the eyes may have opened and closed meanwhile,
            // so a closure in progress counts only the time we saw, before and after the gap.
            since += dt;
            movingSince = t;
        }
        if (dt > END_SLACK) {
            // a half-closed eye must be seen half closed for SETTLE s before it counts as resting there
            if (right.notOpenSince < t) right.notOpenSince = t;
            if (left.notOpenSince < t) left.notOpenSince = t;
            // time limits within a closure count only time we saw; the gap itself is no evidence
            openEnd += dt;
            lastBothClosedT += dt;
        }
        dt = Math.max(0, Math.min(dt, 0.1)); // a long gap is not a long time of learning
        lastT = t;

        // Each eye learns from its own scores, but an eye that stays shut is left out of the
        // closures: the other eye then stands for both (er/el and vr/vl below).
        boolean bothLookOpen = r < right.openThr() && l < left.openThr();
        Eye er = right, el = left;
        float vr = r, vl = l;
        if (right.open > left.open + STUCK) {
            er = left;
            vr = l;
        } else if (left.open > right.open + STUCK) {
            el = right;
            vl = r;
        }
        boolean rClosed = vr > er.closeThr(), lClosed = vl > el.closeThr();
        boolean rOpen = vr < er.openThr(), lOpen = vl < el.openThr();
        boolean bothOpen = rOpen && lOpen;
        // an eye that was already half closed before this closure began (droopy lid) keeps adapting
        boolean gesture = kind == Kind.BOTH || (winks && kind != Kind.NONE);
        right.learn(t, dt, r, bothLookOpen, gesture && right.notOpenSince >= since - ONSET);
        left.learn(t, dt, l, bothLookOpen, gesture && left.notOpenSince >= since - ONSET);
        if (!bothOpen && !moving) movingSince = t;
        moving = !bothOpen;

        // A one-eye closure that lasts is not a gesture (winks off), or a stuck wink.
        if ((kind == Kind.RIGHT || kind == Kind.LEFT) && t - since >= (winks ? pauseHold() : SETTLE)) {
            kind = Kind.NONE;
        }
        // Both eyes not shut together for a while, but not both open either: one eye opened
        // and the other lags or stays shut, or the lids stay half down (squint, smile,
        // looking down). The closure is over; only the time both were shut counts.
        if (kind == Kind.BOTH && !bothOpen && t - lastBothClosedT > SETTLE) {
            end(t, events, false); // the cursor waited long enough: no extra freeze
        }

        if (rClosed && lClosed) {
            // both eyes must have been open just now: a fast close, not a slow squint
            // (counted from the first frame not open, so dropped frames don't make it slow)
            double leftOpen = Math.min(er.firstNotOpenT, el.firstNotOpenT);
            boolean fast = t - leftOpen <= ONSET;
            if (kind != Kind.BOTH && fast) {
                // a blink often starts with one eye a frame early: keep that start time
                if (kind == Kind.NONE || t - since > ONSET) since = t;
                kind = Kind.BOTH;
                pauseFired = false;
                deep = false;
                lastBothClosedT = lastShutT = t;
                peakR = peakL = 0;
                openEnd = leftOpen;
            }
            if (vr > er.deepThr() && vl > el.deepThr()) deep = true;
        } else if (kind == Kind.NONE) {
            if (rClosed && lOpen && t - er.firstNotOpenT <= ONSET) { kind = Kind.RIGHT; since = t; }
            else if (lClosed && rOpen && t - el.firstNotOpenT <= ONSET) { kind = Kind.LEFT; since = t; }
        }
        if (kind == Kind.BOTH) {
            peakR = Math.max(peakR, vr);
            peakL = Math.max(peakL, vl);
            if (er.stays(vr, peakR) && el.stays(vl, peakL)) lastBothClosedT = lastShutT = t;
        }
        // Must get from open to deep quickly; shallow or slow (lids lowered, squint): not a closure.
        if (kind == Kind.BOTH && !deep && t - openEnd > DEEP_WITHIN) kind = Kind.NONE;
        if (kind != Kind.NONE && !bothOpen) lastClosedT = t;

        if (kind == Kind.BOTH && !pauseFired && !bothOpen && t - since >= pauseHold()) {
            pauseFired = true;
            events.add(Event.TOGGLE_PAUSE);
            lastEvent = t;
        }

        if (kind != Kind.NONE && bothOpen) end(t, events, true);
        return events;
    }

    /** The closure is over: a click or a wink if it was one. opened = both eyes just opened. */
    private void end(double t, List<Event> events, boolean opened) {
        // Only the time the eyes were seen shut counts, plus a little for the gap to the
        // next frame (after a frame gap the eyes may have opened any time during it).
        // For both eyes "shut" means near this closure's peak, so lids that open slowly or
        // stay half down don't make a quick blink long.
        double last = kind == Kind.BOTH ? lastShutT : lastClosedT;
        double dur = Math.min(t, last + END_SLACK) - since;
        boolean ok = t - lastEvent >= refractory;
        if (kind == Kind.BOTH && deep && !pauseFired && dur >= minBlink && dur < pauseHold() && ok) {
            events.add(Event.CLICK);
            lastEvent = t;
        } else if (winks && kind != Kind.BOTH && dur >= winkMin && dur < pauseHold() && ok) {
            events.add(Event.WINK);
            lastEvent = t;
        }
        kind = Kind.NONE;
        if (opened) lastEnd = t; // the cursor waits a moment while the eyes open
    }

    /** True while both eyes are in a closure (a possible click or pause). */
    public boolean closing() {
        return kind == Kind.BOTH;
    }

    /** True while an eye is closing/closed and briefly after: don't move the cursor then. */
    public boolean frozen(double t) {
        if (kind == Kind.BOTH || (winks && kind != Kind.NONE)) return true;
        if (moving && t - movingSince < SETTLE) return true; // closing, or lids lowering: wait and see
        return t - lastEnd < freezeAfter;
    }

    /** 0..1 how far a held blink is toward a click (for drawing a ring). */
    public float clickProgress(double t) {
        if (kind != Kind.BOTH || pauseFired || !deep) return 0f;
        return (float) Math.min(1.0, (t - since) / minBlink);
    }

    /** True once the eyes were shut long enough: opening them now is a click. */
    public boolean clickReady(double t) {
        return clickProgress(t) >= 1f && t - since < pauseHold() && t - lastEvent >= refractory;
    }

    /** For the live readout: {right open, right closed, left open, left closed} learned levels. */
    public float[] levels() {
        return new float[] {right.open, right.closed, left.open, left.closed};
    }
}
