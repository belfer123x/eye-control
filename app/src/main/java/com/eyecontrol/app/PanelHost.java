package com.eyecontrol.app;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;

import com.eyecontrol.app.core.Panel;

import java.util.List;

/** The one panel that is open over the apps (menu or keyboard). Main thread only. */
public class PanelHost {
    /** What is on a panel and what its keys do. */
    public interface Content {
        /** Build the panel for this screen: on open, on refresh(), and when the phone is turned. */
        Panel layout(int screenW, int screenH, float density);

        void onKey(Panel.Key key);

        default void onClosed() {
        }
    }

    private final Context context;
    private final WindowManager wm;
    /** A new window is above the cursor: put the cursor back on top. */
    private final Runnable opened;
    /** The keys changed: update the magnet targets. */
    private final Runnable changed;
    private Content content;
    private Panel panel;
    private PanelView view;
    private WindowManager.LayoutParams params;
    private int screenW, screenH;
    private long lastUseMs;

    public PanelHost(Context context, WindowManager wm, Runnable opened, Runnable changed) {
        this.opened = opened;
        this.context = context;
        this.wm = wm;
        this.changed = changed;
    }

    public Content content() {
        return content;
    }

    /** When it was opened or the cursor last went to another key. */
    public long lastUseMs() {
        return lastUseMs;
    }

    /** Opens a panel; another one that is open closes first. p = the same overlay params as the cursor. */
    public void open(Content c, WindowManager.LayoutParams p, int w, int h) {
        close();
        content = c;
        params = p;
        params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE; // a finger must not fall through
        screenW = w;
        screenH = h;
        lastUseMs = SystemClock.uptimeMillis();
        view = new PanelView(context, this::click);
        try {
            layout();
            wm.addView(view, params);
            opened.run();
        } catch (RuntimeException e) { // a panel nobody sees must not take clicks
            Log.w("PanelHost", "open failed", e);
            close();
            return;
        }
        changed.run();
    }

    public void close() {
        if (content == null) return;
        Content c = content;
        View v = view;
        content = null; // closed first, so nothing below can leave a dead panel that eats clicks
        panel = null;
        view = null;
        try {
            wm.removeViewImmediate(v);
        } catch (Exception ignored) {
        }
        try {
            c.onClosed();
        } catch (RuntimeException e) {
            Log.w("PanelHost", "onClosed failed", e);
        }
        changed.run();
    }

    /** Labels changed: ask the content for its panel again. */
    public void refresh() {
        if (content == null) return;
        layout();
        if (view.isAttachedToWindow()) wm.updateViewLayout(view, params);
        changed.run();
    }

    private void layout() {
        panel = content.layout(screenW, screenH, context.getResources().getDisplayMetrics().density);
        params.x = Math.round(panel.bounds[0]);
        params.y = Math.round(panel.bounds[1]);
        params.width = Math.round(panel.bounds[2] - panel.bounds[0]);
        params.height = Math.round(panel.bounds[3] - panel.bounds[1]);
        view.setPanel(panel);
    }

    /** Every frame: light the key under the cursor, follow rotation, hide while centering. */
    public void frame(float x, float y, int w, int h, boolean hidden) {
        if (content == null) return;
        if (w != screenW || h != screenH) {
            screenW = w;
            screenH = h;
            refresh();
        }
        view.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
        if (view.hover(x, y)) lastUseMs = SystemClock.uptimeMillis();
    }

    /** true = the panel took this click and nothing may be sent to the app. */
    public boolean click(float x, float y) {
        if (!covers(x, y)) return false;
        Panel.Key k = panel.hit(x, y);
        try {
            if (k != null) content.onKey(k);
            else if (!panel.contains(x, y)) close(); // modal: a click outside only closes
        } catch (RuntimeException e) {
            Log.w("PanelHost", "key failed", e);
            close();
        }
        return true;
    }

    /** Would a click here be taken by the panel? */
    public boolean covers(float x, float y) {
        return panel != null && (panel.modal || panel.contains(x, y));
    }

    public List<float[]> targets(List<float[]> app) {
        return Panel.targets(panel, app);
    }
}
