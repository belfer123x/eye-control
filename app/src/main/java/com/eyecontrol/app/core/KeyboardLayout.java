package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The large-key keyboard: which keys each page has, where they are on the
 * screen, and on which side the keyboard goes so it doesn't cover the field.
 *
 * A normal phone keyboard has 8-10 keys in a row, about 36 dp each: too small
 * for a cursor moved by the head. Here a portrait row has 6 keys (60 dp on a
 * 360 dp wide phone), so letters need 5 rows, plus one row of special keys.
 * That is still less than half the screen. Letters are in alphabetical order,
 * because the usual order can't be kept with 6 keys in a row.
 *
 * Delete and the bottom row stay in the same place on every page.
 */
public final class KeyboardLayout {
    public enum Page { HEBREW, ENGLISH, ENGLISH_CAPS, SYMBOLS }

    /** Ids of the special keys. Any other id is the text the key types. */
    public static final String DELETE = "\u0001delete", ENTER = "\u0001enter", CLOSE = "\u0001close",
            LANGUAGE = "\u0001language", NUMBERS = "\u0001numbers", CAPS = "\u0001caps";

    public static final class Key {
        public final String id, label;
        /** Screen pixels. */
        public final float left, top, right, bottom;

        Key(String id, String label, float left, float top, float right, float bottom) {
            this.id = id;
            this.label = label;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        /** True if the key types its id, false if it is one of the special keys. */
        public boolean types() {
            return id.charAt(0) != '\u0001';
        }
    }

    static final int SLOTS = 30; // letters and signs per page, with delete
    static final float KEY_HEIGHT_DP = 60f, MIN_KEY_HEIGHT_DP = 48f, MAX_SCREEN_PART = 0.47f;
    private static final String HEBREW = "אבגדהוזחטיכלמנסעפצקרשתךםןףץ.,";
    private static final String ENGLISH = "abcdefghijklmnopqrstuvwxyz\u0002.,";
    private static final String SYMBOLS = "1234567890.,?!:;-()\"'@#₪%&+=/";

    private KeyboardLayout() {}

    /** Letters per row: more in landscape, where there is width but no height. */
    static int columns(int screenW, int screenH) {
        return screenW > screenH ? 10 : 6;
    }

    /**
     * Where the keyboard goes: {left, top, right, bottom} in screen pixels.
     * At the bottom, unless that would cover the field being typed in and there
     * is more room above it (in a chat the field is at the bottom).
     *
     * @param topInset    status bar height, kept free
     * @param bottomInset navigation bar height, kept free: back and home must stay reachable
     * @param field       the field on screen {left, top, right, bottom}, or null
     */
    public static float[] place(int screenW, int screenH, int topInset, int bottomInset, float density, float[] field) {
        int rows = SLOTS / columns(screenW, screenH) + 1;
        float h = Math.min(rows * KEY_HEIGHT_DP * density, screenH * MAX_SCREEN_PART);
        float bottom = screenH - bottomInset;
        if (field == null) return new float[] {0, bottom - h, screenW, bottom};
        float below = bottom - field[3], above = field[1] - topInset;
        float min = Math.min(h, rows * MIN_KEY_HEIGHT_DP * density);
        // a tall field (a note, a mail) leaves no room on either side: then keep its first lines visible
        boolean low = below >= h || (above < h && below >= above) || above < min;
        // a field in the middle: slightly lower keys, rather than hiding what is being written
        h = Math.max(Math.min(h, low ? below : above), min);
        return low ? new float[] {0, bottom - h, screenW, bottom} : new float[] {0, topInset, screenW, topInset + h};
    }

    /** How many pixels of the field's height the area hides. */
    static float covered(float[] area, float[] field) {
        return Math.max(0, Math.min(area[3], field[3]) - Math.max(area[1], field[1]));
    }

    /** The keys of a page inside `area` (from place()). They touch each other: no dead gaps to hit. */
    public static List<Key> keys(Page page, float[] area, int screenW, int screenH) {
        int cols = columns(screenW, screenH), rows = SLOTS / cols;
        float w = (area[2] - area[0]) / cols, h = (area[3] - area[1]) / (rows + 1);
        String chars = page == Page.HEBREW ? HEBREW : page == Page.SYMBOLS ? SYMBOLS : ENGLISH;
        List<Key> out = new ArrayList<>();
        for (int i = 0; i < SLOTS - 1; i++) {
            int row = i / cols, col = i % cols;
            boolean lastRow = row == rows - 1;
            // Hebrew runs from the right. In the last row the right corner is taken by delete.
            if (page == Page.HEBREW) col = (lastRow ? cols - 2 : cols - 1) - col;
            char c = chars.charAt(i);
            String id = String.valueOf(c), label = id;
            if (c == '\u0002') {
                id = CAPS;
                label = page == Page.ENGLISH_CAPS ? "abc" : "ABC";
            } else if (page == Page.ENGLISH_CAPS && c >= 'a' && c <= 'z') {
                id = label = String.valueOf((char) (c - 'a' + 'A'));
            }
            out.add(key(id, label, area, col * w, row * h, w, h));
        }
        out.add(key(DELETE, "מחיקה", area, (cols - 1) * w, (rows - 1) * h, w, h));

        // bottom row: 6 units on every screen, space is the widest
        float u = (area[2] - area[0]) / 6, y = rows * h;
        out.add(key(CLOSE, "סגירה", area, 0, y, u, h));
        out.add(key(NUMBERS, "123", area, u, y, u, h));
        out.add(key(LANGUAGE, page == Page.HEBREW ? "ABC" : "אבג", area, 2 * u, y, u, h));
        out.add(key(" ", "רווח", area, 3 * u, y, 2 * u, h));
        out.add(key(ENTER, "שורה חדשה", area, 5 * u, y, u, h));
        return out;
    }

    /** The page after a switching key, or the same page for any other key. */
    public static Page next(Page page, String id) {
        if (NUMBERS.equals(id)) return Page.SYMBOLS;
        if (LANGUAGE.equals(id)) return page == Page.HEBREW ? Page.ENGLISH : Page.HEBREW;
        if (CAPS.equals(id)) return page == Page.ENGLISH ? Page.ENGLISH_CAPS : Page.ENGLISH;
        if (page == Page.ENGLISH_CAPS && id.length() == 1 && Character.isLetter(id.charAt(0))) return Page.ENGLISH;
        return page;
    }

    private static Key key(String id, String label, float[] area, float x, float y, float w, float h) {
        return new Key(id, label, area[0] + x, area[1] + y, area[0] + x + w, area[1] + y + h);
    }
}
