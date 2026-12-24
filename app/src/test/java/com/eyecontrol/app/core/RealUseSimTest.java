package com.eyecontrol.app.core;

import static org.junit.Assert.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import org.junit.Test;

/**
 * Simulated real use (seeded, repeats exactly): uneven frame times, landmark
 * noise, a user who steers toward targets with a 200 ms reaction delay, natural
 * and deliberate blinks, talking, lowered lids. Prints the measured numbers;
 * the asserts are only loose bounds. See docs/simulation.md.
 */
public class RealUseSimTest {
    static final int W = 1080, H = 2340;
    static final double DP = 2.625, REACTION = 0.2;

    static final class Sim {
        final Random rnd;
        final Controller c;
        final NoisyFace face;
        final double fps;
        double t, yaw, pitch, fromY, fromP, toY, toP, moveStart, moveLen = 0.1, tremY, tremP;
        double lids = 0.08, talk, talkPhase;
        double blinkAt, blinkStart = -1, blinkLen, peakR, peakL, lagL;
        double lostAt = Double.MAX_VALUE, lossRate = 0.05;
        boolean naturalBlinks = true;
        final List<Double> tapTimes = new ArrayList<>(), pauseTimes = new ArrayList<>();
        double frozen;
        int lost, taps, scrolls, pauses, frames;
        float x = W / 2f, y = H / 2f, seenX = x, seenY = y;
        Controller.Action lastTap;
        final ArrayDeque<double[]> seen = new ArrayDeque<>();

        Sim(long seed, Controller.Config cfg) {
            rnd = new Random(seed * 0x9E3779B97F4A7C15L); // spread: small seeds start out alike
            c = new Controller(cfg);
            face = new NoisyFace(rnd);
            fps = 15 + 5 * (seed % 4); // seeds 1..4 = 20, 25, 30, 15 fps
            blinkAt = 2;
            run(1.5);
        }

        void moveHead(double y, double p, double len) {
            fromY = yaw;
            fromP = pitch;
            toY = y;
            toP = p;
            moveStart = t;
            moveLen = len;
        }

        boolean moving() {
            return t < moveStart + moveLen;
        }

        void blink(double len) {
            blinkStart = t;
            blinkLen = len;
            peakR = 0.75 + 0.23 * rnd.nextDouble();
            peakL = 0.75 + 0.23 * rnd.nextDouble();
            lagL = 0.03 * rnd.nextDouble();
        }

        /** Trapezoid: closes in 60 ms, opens in 100 ms, blinkLen long at half height. */
        double lid(double peak, double lag) {
            double s = t - blinkStart - lag;
            if (blinkStart < 0 || s < 0) return lids;
            double k = Math.min(1, s / 0.06);
            double open = s - (blinkLen - 0.02);
            if (open > 0) k = Math.min(k, 1 - open / 0.10);
            return lids + Math.max(0, k) * Math.max(0, peak - lids);
        }

        void run(double seconds) {
            for (double end = t + seconds; t < end; ) step();
        }

        void step() {
            double dt = Math.max(0.6, Math.min(1.8, 1 + 0.2 * rnd.nextGaussian())) / fps;
            if (rnd.nextDouble() < 0.01) dt *= 2 + rnd.nextDouble(); // dropped frames
            t += dt;
            frames++;
            double k = Math.max(0, Math.min(1, (t - moveStart) / moveLen));
            k = k * k * k * (10 - 15 * k + 6 * k * k); // minimum jerk
            yaw = fromY + k * (toY - fromY);
            pitch = fromP + k * (toP - fromP);
            double keep = Math.exp(-dt / 0.5), add = 0.06 * Math.sqrt(1 - keep * keep); // small sway, degrees
            tremY = keep * tremY + add * rnd.nextGaussian();
            tremP = keep * tremP + add * rnd.nextGaussian();
            if (naturalBlinks && t > blinkAt) {
                blink(0.10 + 0.15 * rnd.nextDouble());
                blinkAt = t + 3 + 2 * rnd.nextDouble();
                if (rnd.nextDouble() < lossRate) lostAt = t + 0.15 * rnd.nextDouble(); // the tracker loses the face
            }
            if (t > lostAt) {
                lost = 1 + rnd.nextInt(6);
                lostAt = Double.MAX_VALUE;
            }
            talkPhase += dt * 2 * Math.PI * 3.5; // syllables
            double jaw = 0.03 + talk * Math.abs(Math.sin(talkPhase / 2)) * (0.6 + 0.4 * rnd.nextDouble());
            Controller.Output o;
            if (lost > 0) {
                lost--;
                o = c.noFace(W, H);
            } else {
                face.frame(dt, yaw + tremY, pitch + tremP);
                o = c.update(t, face.x, face.y, face.blend(lid(peakR, 0), lid(peakL, lagL), jaw), W, H);
            }
            x = o.x;
            y = o.y;
            if (c.blink.frozen(t)) frozen += dt;
            for (Controller.Action a : o.actions) {
                if (a.type == Controller.ActionType.TAP) { taps++; lastTap = a; tapTimes.add(t); }
                if (a.type == Controller.ActionType.SCROLL_DOWN || a.type == Controller.ActionType.SCROLL_UP) scrolls++;
                if (a.type == Controller.ActionType.PAUSED) { pauses++; pauseTimes.add(t); c.setPaused(false); }
            }
            seen.add(new double[] {t, x, y});
            while (seen.size() > 1 && seen.peek()[0] < t - REACTION) seen.poll();
            seenX = (float) seen.peek()[1];
            seenY = (float) seen.peek()[2];
        }

        /** The user starts a (not perfect) head move that should fix the error they saw. */
        void steer(double tx, double ty) {
            double ex = tx - seenX, ey = ty - seenY, dist = Math.hypot(ex, ey);
            double noise = 1 + 0.10 * rnd.nextGaussian();
            moveHead(yaw + ex / 58.3 * noise, pitch + ey / 160.9 * noise, 0.25 + 0.35 * Math.min(1, dist / 1200));
        }
    }

    static double median(List<Double> v) {
        if (v.isEmpty()) return Double.NaN;
        Collections.sort(v);
        return v.get(v.size() / 2);
    }

    /** 10 minutes of looking around with no intent to act. */
    static Sim natural(long seed, Controller.Config cfg, double talk, double lids, double lossRate) {
        Sim s = new Sim(seed, cfg);
        s.lossRate = lossRate;
        s.talk = talk;
        s.lids = lids;
        while (s.t < 600) {
            s.moveHead(-8 + 16 * s.rnd.nextDouble(), -6 + 12 * s.rnd.nextDouble(), 0.5);
            s.run(1 + 3 * s.rnd.nextDouble());
        }
        return s;
    }

    static final StringBuilder missed = new StringBuilder();

    /** {tapped once, not at all, more than once} for n deliberate 0.5-0.7 s blinks. */
    static int[] deliberate(long seed, Controller.Config cfg, int n, double lids) {
        Sim s = new Sim(seed, cfg);
        s.lids = lids;
        s.run(10);
        int one = 0, none = 0, more = 0;
        for (int i = 0; i < n; i++) {
            s.naturalBlinks = true;
            s.run(4);
            s.naturalBlinks = false;
            s.run(0.5);
            int before = s.taps;
            s.blink(0.5 + 0.2 * s.rnd.nextDouble());
            s.run(1.3);
            int got = s.taps - before;
            if (got == 1) one++; else if (got == 0) { none++; missed.append(' ').append(seed).append(':').append(i); } else more++;
        }
        return new int[] {one, none, more};
    }

    /** {rms px, largest distance from the mean px, share of frames where the cursor moved, mean step px per frame} over 60 s at rest. */
    static double[] rest(long seed, Controller.Config cfg, double noise) {
        Sim s = new Sim(seed, cfg);
        s.face.noisePx = noise;
        s.face.driftPx = noise * 1.4;
        s.moveHead(3, 2, 0.5);
        s.run(3);
        List<double[]> p = new ArrayList<>();
        int moved = 0;
        double shake = 0;
        for (double end = s.t + 60; s.t < end; ) {
            float px = s.x, py = s.y;
            s.step();
            if (s.x != px || s.y != py) moved++;
            shake += Math.hypot(s.x - px, s.y - py);
            p.add(new double[] {s.x, s.y});
        }
        double mx = 0, my = 0, sq = 0, max = 0;
        for (double[] q : p) { mx += q[0] / p.size(); my += q[1] / p.size(); }
        for (double[] q : p) {
            double d = Math.hypot(q[0] - mx, q[1] - my);
            sq += d * d / p.size();
            max = Math.max(max, d);
        }
        return new double[] {Math.sqrt(sq), max, moved / (double) p.size(), shake / p.size()};
    }

    /** {hits, wrong place, no tap in 12 s, median s to reach, median s to tap, median tap error px}. */
    static double[] targets(long seed, Controller.Config cfg, double sizeDp, int n, boolean magnet, double noise) {
        Sim s = new Sim(seed, cfg);
        s.face.noisePx = noise;
        s.face.driftPx = noise * 1.4;
        double half = sizeDp * DP / 2;
        int hit = 0, wrong = 0, timeout = 0;
        List<Double> reach = new ArrayList<>(), tap = new ArrayList<>(), err = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double tx = half + (W - 2 * half) * s.rnd.nextDouble(), ty = 150 + (H - 300) * s.rnd.nextDouble();
            List<float[]> rects = new ArrayList<>();
            rects.add(new float[] {(float) (tx - half), (float) (ty - half), (float) (tx + half), (float) (ty + half)});
            if (magnet) s.c.snapper.setTargets(rects);
            double start = s.t + REACTION, insideSince = -1, reached = -1;
            int before = s.taps;
            boolean blinking = false;
            s.run(REACTION);
            s.steer(tx, ty);
            while (s.taps == before && s.t < start + 12) {
                s.step();
                boolean in = Math.abs(s.seenX - tx) < half && Math.abs(s.seenY - ty) < half;
                insideSince = in ? (insideSince < 0 ? s.t : insideSince) : -1;
                if (blinking && s.t > s.blinkStart + s.blinkLen + 0.6) { blinking = false; s.naturalBlinks = true; }
                if (blinking) continue;
                if (insideSince > 0 && s.t - insideSince > 0.3 && s.t > s.blinkStart + 0.6) {
                    if (reached < 0) reached = insideSince - REACTION - start;
                    s.naturalBlinks = false;
                    s.blink(0.5 + 0.2 * s.rnd.nextDouble());
                    blinking = true;
                } else if (!in && s.t > s.moveStart + s.moveLen + REACTION + 0.1) {
                    s.steer(tx, ty);
                }
            }
            s.naturalBlinks = true;
            if (reached >= 0) reach.add(reached);
            if (s.taps == before) { timeout++; continue; }
            double ex = s.lastTap.x - tx, ey = s.lastTap.y - ty;
            if (Math.abs(ex) <= half && Math.abs(ey) <= half) hit++; else wrong++;
            tap.add(s.t - start);
            err.add(Math.hypot(ex, ey));
            s.run(0.5);
        }
        return new double[] {hit, wrong, timeout, median(reach), median(tap), median(err)};
    }

    /** 40 targets for each of 4 seeds: counts are summed, medians averaged. */
    static double[] targets4(Controller.Config cfg, double sizeDp, boolean magnet, double noise) {
        double[] sum = new double[6];
        for (long seed = 1; seed <= 4; seed++) {
            double[] r = targets(seed, cfg, sizeDp, 40, magnet, noise);
            for (int i = 0; i < 6; i++) sum[i] += i < 3 ? r[i] : r[i] / 4;
        }
        return sum;
    }

    static Controller.Config cfg(double smoothing, double blink, double dead) {
        Controller.Config c = new Controller.Config();
        c.smoothing = (float) smoothing;
        c.blinkSeconds = blink;
        c.deadZonePx = (float) dead;
        return c;
    }

    @Test
    public void naturalBehaviorRarelyActs() {
        double[][] cases = {{0, 0.08, 0}, {0, 0.08, 0.05}, {0.35, 0.08, 0}, {0, 0.25, 0}, {0, 0.40, 0}};
        for (double[] k : cases) for (long seed = 1; seed <= 4; seed++) {
            Sim r = natural(seed, new Controller.Config(), k[0], k[1], k[2]);
            System.out.printf("natural talk=%.2f lids=%.2f loss=%.2f seed=%d fps=%.0f: taps=%d %.1f scrolls=%d pauses=%d %.1f frozen=%.0fs%n",
                    k[0], k[1], k[2], seed, r.fps, r.taps, first(r.tapTimes), r.scrolls, r.pauses, first(r.pauseTimes), r.frozen);
            assertTrue("taps in 10 min: " + r.taps, r.taps <= 10);
            assertTrue("scrolls in 10 min: " + r.scrolls, r.scrolls <= 2);
            assertTrue("pauses in 10 min: " + r.pauses, r.pauses <= 5);
        }
        for (double b : new double[] {0.25, 0.3, 0.35, 0.4, 0.5}) {
            double loss = 0.05;
            int taps = 0;
            for (long seed = 1; seed <= 4; seed++) taps += natural(seed, cfg(0.5, b, 16), 0, 0.08, loss).taps;
            System.out.printf("natural blinkSeconds=%.2f loss=%.2f: taps=%d in 40 min%n", b, loss, taps);
        }
    }

    static double first(List<Double> v) {
        return v.isEmpty() ? -1 : v.get(0);
    }

    @Test
    public void deliberateBlinks() {
        for (double lids : new double[] {0.08, 0.25, 0.40}) for (double b : new double[] {0.3, 0.35, 0.4, 0.5}) {
            int[] sum = new int[3];
            missed.setLength(0);
            for (long seed = 1; seed <= 4; seed++) {
                int[] r = deliberate(seed, cfg(0.5, b, 16), 50, lids);
                for (int i = 0; i < 3; i++) sum[i] += r[i];
            }
            System.out.printf("deliberate lids=%.2f blinkSeconds=%.2f: one=%d none=%d more=%d of 200%n", lids, b, sum[0], sum[1], sum[2]);
            if (sum[1] > 0) System.out.println("  missed seed:index" + missed);
            if (lids < 0.3 && b < 0.45) assertTrue("worked: " + sum[0], sum[0] >= 180);
        }
    }

    @Test
    public void restingCursor() {
        double[][] settings = {{0.5, 16}, {0.3, 16}, {0.7, 16}, {0.5, 8}, {0.5, 24}};
        for (double n : new double[] {0.05, 0.1, 0.2, 0.35}) for (double[] k : settings) {
            double[] sum = new double[4];
            for (long seed = 1; seed <= 4; seed++) {
                double[] r = rest(seed, cfg(k[0], 0.4, k[1]), n);
                for (int i = 0; i < 4; i++) sum[i] += r[i] / 4;
            }
            System.out.printf("rest noise=%.2f smoothing=%.1f deadZone=%.0f: rms=%.1f max=%.1f movedFrames=%.0f%% step=%.1f%n", n, k[0], k[1], sum[0], sum[1], 100 * sum[2], sum[3]);
            assertTrue("rms " + sum[0], sum[0] < 200);
        }
    }

    /** The user blinks once (natural) and the camera loses the face during it, e.g. while turning away. */
    @Test
    public void faceLostDuringABlink() {
        for (double gone : new double[] {0.2, 0.5, 1.0, 2.0}) {
            int taps = 0, pauses = 0;
            for (long seed = 1; seed <= 4; seed++) {
                Sim s = new Sim(seed, new Controller.Config());
                s.naturalBlinks = false;
                for (int i = 0; i < 50; i++) {
                    s.run(2);
                    s.blink(0.10 + 0.15 * s.rnd.nextDouble());
                    s.run(0.15 * s.rnd.nextDouble());
                    s.lost = (int) Math.round(gone * s.fps);
                    s.run(gone + 1);
                }
                taps += s.taps;
                pauses += s.pauses;
            }
            System.out.printf("lost %.1fs during a natural blink: taps=%d pauses=%d of 200%n", gone, taps, pauses);
            assertTrue(taps + pauses <= 200);
        }
    }

    @Test
    public void reachingTargets() {
        for (double n : new double[] {0.35, 0.1}) for (double size : new double[] {48, 72, 120}) for (boolean m : new boolean[] {true, false}) {
            double[] r = targets4(new Controller.Config(), size, m, n);
            assertTrue("hits " + r[0], r[0] >= 80);
            System.out.printf("targets noise=%.2f %.0fdp magnet=%b: hit=%.0f wrong=%.0f timeout=%.0f reach=%.2fs tap=%.2fs err=%.1fpx%n", n, size, m, r[0], r[1], r[2], r[3], r[4], r[5]);
        }
        for (double sm : new double[] {0.3, 0.7}) for (double dz : new double[] {8, 24}) {
            double[] r = targets4(cfg(sm, 0.4, dz), 48, true, 0.35);
            System.out.printf("sweep 48dp smoothing=%.1f deadZone=%.0f: hit=%.0f wrong=%.0f timeout=%.0f reach=%.2fs tap=%.2fs err=%.1fpx%n", sm, dz, r[0], r[1], r[2], r[3], r[4], r[5]);
        }
    }

    /** Why the smoothing slider hardly matters with a noisy camera: noise looks like speed to the filter. */
    @Test
    public void smoothingUnderNoise() {
        for (double sigma : new double[] {5, 20, 44}) for (double beta : new double[] {0.01, 0.003, 0.001}) for (double sm : new double[] {0.3, 0.7}) {
            Random rnd = new Random(7);
            OneEuroFilter f = new OneEuroFilter(cfg(sm, 0.4, 16).minCutoff(), beta);
            double sq = 0, arrive = -1, t = 0;
            int n = 5000;
            for (int i = 0; i < n; i++, t += 0.04) {
                double v = f.filter(t, sigma * rnd.nextGaussian());
                sq += v * v / n;
            }
            double start = t;
            for (int i = 0; i < 100; i++, t += 0.04) { // then a clean 600 px move in 0.5 s
                double k = Math.min(1, (t - start) / 0.5);
                double v = f.filter(t, 600 * k * k * k * (10 - 15 * k + 6 * k * k));
                if (arrive < 0 && v > 570) arrive = t - start;
            }
            System.out.printf("filter noise=%.0fpx beta=%.3f smoothing=%.1f: rms left=%.1fpx, 600px move in 0.5s arrives after %.2fs%n", sigma, beta, sm, Math.sqrt(sq), arrive);
            assertTrue(Math.sqrt(sq) < sigma);
        }
    }
}
