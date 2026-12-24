package com.eyecontrol.app.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Where every key of the on-screen keyboard is, in screen pixels.
 *
 * Few, big keys on the lower part of the screen: 45% of the height in portrait,
 * 60% in landscape. A strip on top of the keys shows the text being written.
 * Hebrew letters sit left to right as on a physical keyboard, with the final
 * letters in their usual places. Every row fills the whole width, so rows with
 * fewer keys get wider keys.
 */
public class KeyboardLayout {
    public enum Mode { HEBREW, ENGLISH, SYMBOLS }

    public enum Type {
        TEXT, SPACE, BACKSPACE, DELETE_WORD, ENTER, LEFT, RIGHT, // change the text or the cursor
        SHIFT, LANGUAGE, SYMBOLS, CLOSE                          // change the keyboard itself
    }

    public static class Key {
        public final Type type;
        public final String label; // what is drawn on the key
        public final String text;  // what it types ("" for keys that type nothing)
        public float left, top, right, bottom;
        final float weight;        // width compared to the other keys of the row

        Key(Type type, String label, String text, float weight) {
            this.type = type;
            this.label = label;
            this.text = text;
            this.weight = weight;
        }

        public float[] rect() {
            return new float[] {left, top, right, bottom};
        }
    }

    private static final String[] HEBREW = {"קראטוןםפ", "שדגכעיחלךף", "זסבהנמצתץ."};
    private static final String[] ENGLISH = {"qwertyuiop", "asdfghjkl", "zxcvbnm."};
    private static final String[] SYMBOLS = {"1234567890", ".,?!:-_@'\"", "()/+*=%&#₪"};

    public final int screenW, screenH;
    public final Mode mode;
    public final float top;           // the keyboard covers everything from here to the bottom
    public final float previewBottom; // text strip: top .. previewBottom, keys below it
    public final List<Key> keys;

    /**
     * @param letters the language to go back to from the symbols page (HEBREW or ENGLISH)
     * @param shift   capital letters (English only)
     */
    public KeyboardLayout(int screenW, int screenH, Mode mode, Mode letters, boolean shift) {
        this.screenW = Math.max(1, screenW);
        this.screenH = Math.max(1, screenH);
        this.mode = mode;
        boolean portrait = this.screenH >= this.screenW;
        float height = this.screenH * (portrait ? 0.45f : 0.60f);
        top = this.screenH - height;
        previewBottom = top + height * 0.13f;

        List<List<Key>> rows = new ArrayList<>();
        String[] page = mode == Mode.HEBREW ? HEBREW : mode == Mode.ENGLISH ? ENGLISH : SYMBOLS;
        for (String letterRow : page) {
            List<Key> row = new ArrayList<>();
            for (int i = 0; i < letterRow.length(); i++) {
                String s = letterRow.substring(i, i + 1);
                if (shift && mode == Mode.ENGLISH) s = s.toUpperCase(java.util.Locale.ROOT);
                row.add(new Key(Type.TEXT, s, s, 1f));
            }
            rows.add(row);
        }
        if (mode == Mode.ENGLISH) rows.get(2).add(0, new Key(Type.SHIFT, shift ? "abc" : "ABC", "", 1.4f));

        boolean backToHebrew = letters != Mode.ENGLISH;
        Key symbols = new Key(Type.SYMBOLS,
                mode != Mode.SYMBOLS ? "123?" : backToHebrew ? "אבג" : "abc", "", 1.2f);
        // on the symbols page it goes to the other language, as on the letters page
        Key language = new Key(Type.LANGUAGE, backToHebrew ? "English" : "עברית", "", 1.2f);
        Key space = new Key(Type.SPACE, "רווח", " ", portrait ? 2.6f : 2f);
        Key backspace = new Key(Type.BACKSPACE, "מחיקה", "", 1.5f);
        Key word = new Key(Type.DELETE_WORD, "מחיקת מילה", "", 1.5f);
        Key enter = new Key(Type.ENTER, "שורה חדשה", "\n", 1.4f);
        Key close = new Key(Type.CLOSE, "סגירה", "", 1.2f);
        Key moveLeft = new Key(Type.LEFT, "◀", "", 1f);
        Key moveRight = new Key(Type.RIGHT, "▶", "", 1f);
        if (portrait) { // narrow: two rows, so the keys stay wide
            rows.add(row(symbols, language, space, backspace));
            rows.add(row(close, moveLeft, moveRight, word, enter));
        } else {        // low: one row, so the keys stay high
            rows.add(row(close, symbols, language, moveLeft, space, moveRight, word, backspace, enter));
        }

        List<Key> all = new ArrayList<>();
        float rowH = (this.screenH - previewBottom) / rows.size();
        float gap = Math.min(this.screenW, this.screenH) * 0.004f; // on each side of a key
        for (int r = 0; r < rows.size(); r++) {
            float total = 0;
            for (Key k : rows.get(r)) total += k.weight;
            float x = 0;
            for (Key k : rows.get(r)) {
                float w = this.screenW * k.weight / total;
                k.left = x + gap;
                k.right = Math.min(this.screenW, x + w) - gap;
                k.top = previewBottom + r * rowH + gap;
                k.bottom = Math.min(this.screenH, previewBottom + (r + 1) * rowH) - gap;
                x += w;
                all.add(k);
            }
        }
        keys = Collections.unmodifiableList(all);
    }

    private static List<Key> row(Key... keys) {
        List<Key> out = new ArrayList<>();
        Collections.addAll(out, keys);
        return out;
    }

    /** True anywhere on the keyboard, including the text strip and the gaps. */
    public boolean contains(float x, float y) {
        return x >= 0 && x <= screenW && y >= top && y <= screenH;
    }

    /** The key at this point, or the nearest one for a tap in a gap. Null off the keys. */
    public Key hit(float x, float y) {
        if (!contains(x, y) || y < previewBottom) return null;
        Key best = null;
        float bestD = Float.MAX_VALUE;
        for (Key k : keys) {
            float d = Snapper.distance(k.rect(), x, y);
            if (d < bestD) {
                bestD = d;
                best = k;
            }
        }
        return best;
    }

    /** All keys as {left, top, right, bottom}, for the magnet. */
    public List<float[]> targets() {
        List<float[]> out = new ArrayList<>();
        for (Key k : keys) out.add(k.rect());
        return out;
    }

    /** The magnet's targets while the keyboard is open: buttons it doesn't cover, and the keys. */
    public List<float[]> targetsWith(List<float[]> buttons) {
        List<float[]> out = targets();
        for (float[] b : buttons) {
            if ((b[1] + b[3]) / 2f < top) out.add(new float[] {b[0], b[1], b[2], Math.min(b[3], top)});
        }
        return out;
    }
}
