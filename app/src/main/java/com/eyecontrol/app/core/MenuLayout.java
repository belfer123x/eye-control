package com.eyecontrol.app.core;

/**
 * Where the menu and the tab that opens it are, and when the menu closes by itself.
 * To open the menu from another place, change tab().
 */
public final class MenuLayout {
    private MenuLayout() {}

    /**
     * id, label. Nothing here can lock the person out: no stop, no screen lock, no power menu.
     * "close" is third so that in portrait it is where the tab was: clicking twice there does nothing.
     */
    public static final String[][] ITEMS = {
        {"back", "חזרה"}, {"home", "בית"}, {"close", "סגירה"},
        {"recents", "אפליקציות פתוחות"}, {"notifications", "התראות"}, {"quick", "הגדרות מהירות"},
        {"long_press", "לחיצה ארוכה"}, {"recenter", "מרכוז"}, {"pause", "השהיה"},
    };

    static final long IDLE_MS = 20000, NO_FACE_MS = 5000;

    /** In the middle of the screen, away from the camera hole at the short sides. */
    public static Panel menu(int w, int h, float d) {
        boolean wide = w > h;
        int cols = wide ? 5 : 3, rows = (ITEMS.length + cols - 1) / cols;
        float gap = 8 * d;
        float pw = Math.min(w - (wide ? 96 : 16) * d, cols * 110 * d + (cols + 1) * gap);
        float ph = Math.min(h - 32 * d, rows * 88 * d + (rows + 1) * gap);
        float l = (w - pw) / 2, t = (h - ph) / 2;
        return new Panel(l, t, l + pw, t + ph, true).grid(cols, gap, true, ITEMS);
    }

    /**
     * A small tab on the left edge: the cursor stops at the edge, so it is easy to reach. Above the
     * middle, because corners hold app buttons and a sideways phone has its camera hole in the middle.
     */
    public static Panel tab(int w, int h, float d) {
        float cy = h * 0.3f;
        Panel p = new Panel(0, cy - 32 * d, 40 * d, cy + 32 * d, false);
        p.keys.add(new Panel.Key("menu", "תפריט", p.bounds[0], p.bounds[1], p.bounds[2], p.bounds[3]));
        return p;
    }

    /** Close an open menu: nobody uses it, or the face is gone. */
    public static boolean expired(long now, long lastUse, long lastFace) {
        return now - lastUse > IDLE_MS || now - lastFace > NO_FACE_MS;
    }
}
