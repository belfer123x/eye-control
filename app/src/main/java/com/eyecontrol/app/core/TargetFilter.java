package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns the raw clickable rectangles of all windows into a clean list for the magnet.
 *
 * Removes what a finger could not press: parts outside the screen, tiny things,
 * huge things, and buttons whose center is under a higher window (dialog,
 * keyboard, notification shade). Of several rectangles that are practically the
 * same (a wrapper and the button in it) only one stays.
 *
 * A row and a smaller button inside it both stay. The result is sorted from
 * small to big, because the magnet takes the first one when the cursor is inside
 * several: the button wins inside the button, the row wins in the rest of the row.
 */
public class TargetFilter {
    public float minSizePx = 20f;         // a visible side shorter than this is not a target (about 8dp)
    public float samePx = 10f;            // all four sides closer than this = the same button (about 4dp)
    public float maxAreaFraction = 0.35f; // bigger than this fraction of the screen = background

    private final List<float[]> covers = new ArrayList<>();
    private final List<Integer> coverLayers = new ArrayList<>();
    private final List<float[]> found = new ArrayList<>();
    private final List<Integer> foundLayers = new ArrayList<>();

    /** An area that takes the touches of everything below it. Higher layer = closer to the finger. */
    public void addCover(float left, float top, float right, float bottom, int layer) {
        if (!(right > left) || !(bottom > top)) return;
        covers.add(new float[] {left, top, right, bottom});
        coverLayers.add(layer);
    }

    /** Something clickable in the window with this layer. */
    public void addTarget(float left, float top, float right, float bottom, int layer) {
        found.add(new float[] {left, top, right, bottom});
        foundLayers.add(layer);
    }

    /** What the magnet should use, as {left, top, right, bottom} inside the screen, small to big. */
    public List<float[]> result(int screenW, int screenH) {
        float maxArea = maxAreaFraction * screenW * screenH;
        List<float[]> ok = new ArrayList<>();
        for (int i = 0; i < found.size(); i++) {
            float[] r = clip(found.get(i), screenW, screenH);
            if (!(r[2] - r[0] >= minSizePx) || !(r[3] - r[1] >= minSizePx)) continue;
            if (area(r) >= maxArea) continue;
            if (covered(r, foundLayers.get(i))) continue;
            ok.add(r);
        }
        ok.sort((a, b) -> {
            int c = Float.compare(area(a), area(b));
            // a fixed order for equal sizes: the result must not depend on the scan order
            for (int i = 1; c == 0 && i >= 0; i--) c = Float.compare(a[i], b[i]);
            return c;
        });
        List<float[]> out = new ArrayList<>();
        for (float[] r : ok) if (!hasSame(out, r)) out.add(r);
        return out;
    }

    private boolean covered(float[] r, int layer) {
        float cx = (r[0] + r[2]) / 2f, cy = (r[1] + r[3]) / 2f;
        for (int i = 0; i < covers.size(); i++) {
            if (coverLayers.get(i) <= layer) continue;
            float[] c = covers.get(i);
            if (cx >= c[0] && cx < c[2] && cy >= c[1] && cy < c[3]) return true;
        }
        return false;
    }

    private boolean hasSame(List<float[]> list, float[] r) {
        for (float[] o : list) {
            if (Math.abs(o[0] - r[0]) <= samePx && Math.abs(o[1] - r[1]) <= samePx
                    && Math.abs(o[2] - r[2]) <= samePx && Math.abs(o[3] - r[3]) <= samePx) return true;
        }
        return false;
    }

    private static float[] clip(float[] r, int screenW, int screenH) {
        return new float[] {Math.max(0, r[0]), Math.max(0, r[1]),
                Math.min(screenW, r[2]), Math.min(screenH, r[3])};
    }

    private static float area(float[] r) {
        return (r[2] - r[0]) * (r[3] - r[1]);
    }

    /**
     * When to look at the screen again. Many changes in a row become one scan, a
     * change during a scan always gets another scan after it, and a screen that never
     * stops changing (video) is scanned only once per interval. Slow screens get
     * longer breaks. Not thread safe: use from one thread.
     */
    public static class Pacer {
        public long settleMs = 250;       // let the screen settle after a change
        public long minIntervalMs = 600;  // from the end of one scan to the start of the next
        public long maxIntervalMs = 2000;
        public int restFactor = 8;        // rest at least this many times the length of the last scan
        private boolean waiting, scanning, again;
        private long startMs, endMs, lastLengthMs;
        private boolean scannedBefore;

        /** Something changed. Returns the delay until the scan to schedule, or -1 for nothing to do. */
        public long request(long now) {
            if (waiting) return -1;
            if (scanning) {
                again = true;
                return -1;
            }
            waiting = true;
            return delay(now);
        }

        /** The scheduled scan starts now. */
        public void started(long now) {
            waiting = false;
            scanning = true;
            again = false;
            startMs = now;
        }

        /** The scan ended. Returns the delay until the next one to schedule, or -1 if nothing changed meanwhile. */
        public long finished(long now) {
            scanning = false;
            scannedBefore = true;
            endMs = now;
            lastLengthMs = Math.max(0, now - startMs);
            if (!again) return -1;
            again = false;
            waiting = true;
            return delay(now);
        }

        /** The scheduled scan will not run (control stopped). */
        public void cancelled() {
            waiting = false;
            again = false;
        }

        private long delay(long now) {
            if (!scannedBefore) return settleMs;
            long rest = Math.min(maxIntervalMs, Math.max(minIntervalMs, restFactor * lastLengthMs));
            return Math.max(settleMs, endMs + rest - now);
        }
    }
}
