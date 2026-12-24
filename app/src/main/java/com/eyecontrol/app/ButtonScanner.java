package com.eyecontrol.app;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.graphics.Region;
import android.graphics.RegionIterator;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import com.eyecontrol.app.core.TargetFilter;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Finds the clickable things on screen for the magnet.
 *
 * All decisions (when to scan, whether control still runs) are made on the main
 * thread; only the walk through the windows runs on the background thread. So
 * there is no shared state between the threads and nothing starts after a stop.
 */
class ButtonScanner {
    interface Host {
        /** Main thread. False = control stopped or the magnet is off: don't scan. */
        boolean wantsButtons();

        /** Main thread. Rectangles {left, top, right, bottom} in screen pixels. */
        void onButtons(List<float[]> rects);

        /** Main thread. Full screen size in pixels for the current rotation. */
        int[] screenSize();
    }

    private static final int MAX_NODES = 3000;      // all windows together
    private static final int MAX_HIDDEN_NODES = 200; // of these, ones that say they are not visible
    private static final long MAX_MS = 120;         // for the whole scan
    private static final long FAST_MS = 40;         // a walk shorter than this came from Android's cache
    private static final long REFRESH_MS = 30;      // then spend up to this on reading the positions again

    private final AccessibilityService service;
    private final Handler main, background;
    private final Host host;
    private final TargetFilter.Pacer pacer = new TargetFilter.Pacer(); // main thread only
    private final Runnable start = this::startScan;

    ButtonScanner(AccessibilityService service, Handler main, Handler background, Host host) {
        this.service = service;
        this.main = main;
        this.background = background;
        this.host = host;
    }

    /** Something may have changed on screen. Cheap, call as often as you like from the main thread. */
    void request() {
        schedule(pacer.request(SystemClock.uptimeMillis()));
    }

    private void schedule(long delayMs) {
        if (delayMs >= 0) main.postDelayed(start, delayMs);
    }

    private void startScan() {
        if (!host.wantsButtons()) {
            pacer.cancelled();
            return;
        }
        int[] s = host.screenSize();
        float density = service.getResources().getDisplayMetrics().density;
        pacer.started(SystemClock.uptimeMillis());
        boolean posted = background.post(() -> {
            List<float[]> rects = scan(s[0], s[1], density);
            main.post(() -> finished(rects));
        });
        if (!posted) finished(null); // the thread is gone: the service is closing
    }

    private void finished(List<float[]> rects) {
        long next = pacer.finished(SystemClock.uptimeMillis());
        if (!host.wantsButtons()) {
            pacer.cancelled();
            return;
        }
        if (rects != null) host.onButtons(rects);
        schedule(next);
    }

    // ------------------------------------------------------------ background thread

    private List<float[]> scan(int screenW, int screenH, float density) {
        TargetFilter filter = new TargetFilter();
        filter.minSizePx = 8 * density;
        filter.samePx = 4 * density;
        List<Found> found = new ArrayList<>();
        try {
            List<AccessibilityWindowInfo> windows = new ArrayList<>(service.getWindows());
            // our own cursor (and other accessibility overlays) hide nothing and are no targets
            windows.removeIf(w -> w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY);
            // top window first: if the time runs out, what is in front was looked at
            Collections.sort(windows, (a, b) -> Integer.compare(b.getLayer(), a.getLayer()));
            for (AccessibilityWindowInfo w : windows) addCover(filter, w);
            long startMs = SystemClock.uptimeMillis();
            Budget budget = new Budget();
            for (AccessibilityWindowInfo w : windows) {
                if (budget.empty()) break;
                try {
                    walk(w.getRoot(), w.getLayer(), found, budget);
                } catch (Exception ignored) {
                    // this window vanished while we looked: go on with the others
                }
            }
            if (SystemClock.uptimeMillis() - startMs < FAST_MS) refresh(found);
        } catch (Exception ignored) {
            // the screen changed under us: just use what we found
        }
        for (Found f : found) {
            if (!f.gone) filter.addTarget(f.r.left, f.r.top, f.r.right, f.r.bottom, f.layer);
            recycle(f.node);
        }
        return filter.result(screenW, screenH);
    }

    private static void addCover(TargetFilter filter, AccessibilityWindowInfo w) {
        Rect r = new Rect();
        if (Build.VERSION.SDK_INT >= 30) {
            // the exact touchable shape: a window can take touches only at some edges
            Region region = new Region();
            w.getRegionInScreen(region);
            RegionIterator it = new RegionIterator(region);
            while (it.next(r)) filter.addCover(r.left, r.top, r.right, r.bottom, w.getLayer());
        } else {
            w.getBoundsInScreen(r);
            filter.addCover(r.left, r.top, r.right, r.bottom, w.getLayer());
        }
    }

    /** A clickable node. */
    private static class Found {
        final AccessibilityNodeInfo node;
        final int layer;
        final Rect r = new Rect();
        boolean gone;

        Found(AccessibilityNodeInfo node, int layer) {
            this.node = node;
            this.layer = layer;
            node.getBoundsInScreen(r);
        }
    }

    /** Some apps move things without telling: ask again where the buttons are, as far as the time allows. */
    private static void refresh(List<Found> found) {
        long endMs = SystemClock.uptimeMillis() + REFRESH_MS;
        for (Found f : found) {
            if (SystemClock.uptimeMillis() >= endMs) return;
            f.gone = !f.node.refresh() || !f.node.isVisibleToUser();
            if (!f.gone) f.node.getBoundsInScreen(f.r);
        }
    }

    /** What one scan may spend. */
    private static class Budget {
        final long endMs = SystemClock.uptimeMillis() + MAX_MS;
        int nodes = MAX_NODES, hidden = MAX_HIDDEN_NODES;

        boolean empty() {
            return nodes <= 0 || SystemClock.uptimeMillis() >= endMs;
        }
    }

    /**
     * Breadth first, visible nodes before hidden ones: a long page has thousands
     * of nodes outside the screen, and they must not use up the budget.
     */
    private static void walk(AccessibilityNodeInfo root, int layer, List<Found> found, Budget budget) {
        ArrayDeque<AccessibilityNodeInfo> visible = new ArrayDeque<>(), hidden = new ArrayDeque<>();
        if (root != null) visible.add(root);
        try {
            while (!budget.empty()) {
                AccessibilityNodeInfo n = visible.poll();
                if (n == null) {
                    if (budget.hidden-- <= 0) break;
                    n = hidden.poll();
                }
                if (n == null) break;
                budget.nodes--;
                boolean target = n.isVisibleToUser()
                        && (n.isClickable() || n.isLongClickable() || n.isCheckable() || n.isEditable());
                int children = n.getChildCount();
                for (int i = 0; i < children && !budget.empty(); i++) {
                    AccessibilityNodeInfo c = n.getChild(i);
                    if (c != null) (c.isVisibleToUser() ? visible : hidden).add(c);
                }
                if (target) found.add(new Found(n, layer)); // recycled at the end of the scan
                else recycle(n);
            }
        } finally {
            for (AccessibilityNodeInfo n : visible) recycle(n);
            for (AccessibilityNodeInfo n : hidden) recycle(n);
        }
    }

    // ------------------------------------------------------------ the text under a tap (background thread)

    private static final int MAX_LABEL_NODES = 600; // on the way to the button
    private static final int MAX_TEXT_NODES = 40;   // inside the button
    private static final long MAX_LABEL_MS = 150;

    /**
     * The text of the button at this point, one line for each text in it; null if it can't be read.
     * Only for a check on the phone: never log or save it.
     */
    static String labelAt(AccessibilityService service, float x, float y) {
        int px = Math.round(x), py = Math.round(y);
        long endMs = SystemClock.uptimeMillis() + MAX_LABEL_MS;
        try {
            List<AccessibilityWindowInfo> windows = new ArrayList<>(service.getWindows());
            windows.removeIf(w -> w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY);
            Collections.sort(windows, (a, b) -> Integer.compare(b.getLayer(), a.getLayer()));
            DisplayMetrics m = service.getResources().getDisplayMetrics();
            long big = (long) m.widthPixels * m.heightPixels / 4;
            for (AccessibilityWindowInfo w : windows) {
                if (takesTouch(w, px, py)) return labelIn(w.getRoot(), px, py, big, endMs);
            }
        } catch (Exception ignored) {
            // windows can vanish while we look
        }
        return null;
    }

    private static boolean takesTouch(AccessibilityWindowInfo w, int x, int y) {
        if (Build.VERSION.SDK_INT >= 33) {
            Region region = new Region();
            w.getRegionInScreen(region);
            return region.contains(x, y);
        }
        Rect r = new Rect();
        w.getBoundsInScreen(r);
        return r.contains(x, y);
    }

    /**
     * The smallest clickable thing at the point; if nothing says it's clickable (web pages), the smallest thing with text.
     * A thing bigger than "big" is a whole page, not a button: the words on it say nothing about this tap.
     */
    private static String labelIn(AccessibilityNodeInfo root, int x, int y, long big, long endMs) {
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        if (root != null) queue.add(root);
        AccessibilityNodeInfo button = null, words = null;
        long buttonArea = big, wordsArea = big;
        Rect r = new Rect();
        for (int left = MAX_LABEL_NODES; left > 0 && !queue.isEmpty() && SystemClock.uptimeMillis() < endMs; left--) {
            AccessibilityNodeInfo n = queue.poll();
            n.getBoundsInScreen(r);
            if (!n.isVisibleToUser() || !r.contains(x, y)) continue;
            long area = (long) r.width() * r.height();
            if ((n.isClickable() || n.isLongClickable() || n.isCheckable() || n.isEditable()) && area <= buttonArea) {
                button = n;
                buttonArea = area;
            }
            if ((n.getText() != null || n.getContentDescription() != null) && area <= wordsArea) {
                words = n;
                wordsArea = area;
            }
            for (int i = 0; i < n.getChildCount() && SystemClock.uptimeMillis() < endMs; i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) queue.add(c);
            }
        }
        AccessibilityNodeInfo found = button != null ? button : words;
        if (found == null || found.isEditable()) return null; // what the user typed is not a button
        return textOf(found, endMs);
    }

    /** Its own text and the texts inside it, but not of other buttons inside it. */
    private static String textOf(AccessibilityNodeInfo button, long endMs) {
        StringBuilder out = new StringBuilder();
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(button);
        for (int left = MAX_TEXT_NODES; left > 0 && !queue.isEmpty(); left--) {
            AccessibilityNodeInfo n = queue.poll();
            if (n.isPassword() || (n != button && (n.isClickable() || n.isEditable()))) continue;
            if (n.getText() != null) out.append(n.getText()).append('\n');
            if (n.getContentDescription() != null) out.append(n.getContentDescription()).append('\n');
            for (int i = 0; i < n.getChildCount() && SystemClock.uptimeMillis() < endMs; i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) queue.add(c);
            }
        }
        return out.toString();
    }

    @SuppressWarnings("deprecation")
    private static void recycle(AccessibilityNodeInfo n) {
        if (Build.VERSION.SDK_INT < 33) n.recycle(); // does nothing from 33 on
    }
}
