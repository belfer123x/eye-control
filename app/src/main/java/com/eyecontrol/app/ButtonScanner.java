package com.eyecontrol.app;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.graphics.Region;
import android.graphics.RegionIterator;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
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
    private static final int MAX_HIDDEN_NODES = 200; // of these, under a parent that says it's not visible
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
     * Breadth first, visible branches before hidden ones: a long page has thousands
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
                boolean shown = n.isVisibleToUser();
                boolean target = shown
                        && (n.isClickable() || n.isLongClickable() || n.isCheckable() || n.isEditable());
                int children = n.getChildCount();
                for (int i = 0; i < children && !budget.empty(); i++) {
                    AccessibilityNodeInfo c = n.getChild(i);
                    if (c != null) (shown ? visible : hidden).add(c);
                }
                if (target) found.add(new Found(n, layer)); // recycled at the end of the scan
                else recycle(n);
            }
        } finally {
            for (AccessibilityNodeInfo n : visible) recycle(n);
            for (AccessibilityNodeInfo n : hidden) recycle(n);
        }
    }

    @SuppressWarnings("deprecation")
    private static void recycle(AccessibilityNodeInfo n) {
        if (Build.VERSION.SDK_INT < 33) n.recycle(); // does nothing from 33 on
    }
}
