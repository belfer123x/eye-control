package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

/** The large-key keyboard: layout, side of the screen, and text editing. */
public class KeyboardTest {
    static final int W = 1080, H = 2340;     // 360 x 780 dp
    static final float D = 3f;
    static final int TOP = 72, BOTTOM = 144;

    static List<KeyboardLayout.Key> keys(KeyboardLayout.Page p, int w, int h) {
        return KeyboardLayout.keys(p, KeyboardLayout.place(w, h, TOP, BOTTOM, D, null), w, h);
    }

    static String typed(KeyboardLayout.Page p) {
        StringBuilder s = new StringBuilder();
        for (KeyboardLayout.Key k : keys(p, W, H)) if (k.types()) s.append(k.id);
        return s.toString();
    }

    static KeyboardLayout.Key find(KeyboardLayout.Page p, String id) {
        for (KeyboardLayout.Key k : keys(p, W, H)) if (k.id.equals(id)) return k;
        throw new AssertionError("no key");
    }

    // ---------------------------------------------------------------- layout

    @Test
    public void everyLetterAndDigitHasAKey() {
        String he = typed(KeyboardLayout.Page.HEBREW), en = typed(KeyboardLayout.Page.ENGLISH);
        for (char c = 'א'; c <= 'ת'; c++) assertTrue("missing " + c, he.indexOf(c) >= 0); // with final letters
        for (char c = 'a'; c <= 'z'; c++) assertTrue("missing " + c, en.indexOf(c) >= 0);
        for (char c = 'A'; c <= 'Z'; c++) assertTrue(typed(KeyboardLayout.Page.ENGLISH_CAPS).indexOf(c) >= 0);
        for (char c = '0'; c <= '9'; c++) assertTrue(typed(KeyboardLayout.Page.SYMBOLS).indexOf(c) >= 0);
        for (String c : new String[] {".", ",", "?", "!", ":", "-", "(", ")", "\"", "'", "@", "₪"}) {
            assertTrue("missing " + c, typed(KeyboardLayout.Page.SYMBOLS).contains(c));
        }
    }

    @Test
    public void keysFillTheKeyboardWithoutOverlap() {
        for (int[] s : new int[][] {{W, H}, {H, W}}) {
            float[] a = KeyboardLayout.place(s[0], s[1], TOP, BOTTOM, D, null);
            for (KeyboardLayout.Page p : KeyboardLayout.Page.values()) {
                List<KeyboardLayout.Key> ks = keys(p, s[0], s[1]);
                Set<String> ids = new HashSet<>();
                double area = 0;
                for (KeyboardLayout.Key k : ks) {
                    assertTrue("same key twice on " + p, ids.add(k.id));
                    assertTrue(k.left >= a[0] - 1 && k.top >= a[1] - 1 && k.right <= a[2] + 1 && k.bottom <= a[3] + 1);
                    area += (k.right - k.left) * (k.bottom - k.top);
                    for (KeyboardLayout.Key o : ks) {
                        if (o == k) continue;
                        float w = Math.min(k.right, o.right) - Math.max(k.left, o.left);
                        float h = Math.min(k.bottom, o.bottom) - Math.max(k.top, o.top);
                        assertFalse(p + ": two keys overlap", w > 1 && h > 1);
                    }
                }
                double all = (a[2] - a[0]) * (a[3] - a[1]);
                assertEquals("no dead gaps", 1.0, area / all, 0.001);
            }
        }
    }

    @Test
    public void portraitKeysAreBigAndLeaveHalfTheScreen() {
        float[] a = KeyboardLayout.place(W, H, TOP, BOTTOM, D, null);
        assertTrue("less than half the screen", a[3] - a[1] < H / 2f);
        for (KeyboardLayout.Key k : keys(KeyboardLayout.Page.HEBREW, W, H)) {
            assertTrue("width " + (k.right - k.left) / D, (k.right - k.left) / D >= 59.9f);
            assertTrue("height " + (k.bottom - k.top) / D, (k.bottom - k.top) / D >= 59.9f);
        }
    }

    @Test
    public void specialKeysStayInPlaceOnEveryPage() {
        for (String id : new String[] {KeyboardLayout.DELETE, KeyboardLayout.ENTER, KeyboardLayout.CLOSE,
                KeyboardLayout.LANGUAGE, KeyboardLayout.NUMBERS, " "}) {
            KeyboardLayout.Key first = find(KeyboardLayout.Page.HEBREW, id);
            for (KeyboardLayout.Page p : KeyboardLayout.Page.values()) {
                assertEquals(first.left, find(p, id).left, 0.01);
                assertEquals(first.top, find(p, id).top, 0.01);
            }
        }
    }

    @Test
    public void hebrewRunsFromTheRight() {
        assertTrue(find(KeyboardLayout.Page.HEBREW, "א").left > find(KeyboardLayout.Page.HEBREW, "ב").left);
        assertTrue(find(KeyboardLayout.Page.ENGLISH, "a").left < find(KeyboardLayout.Page.ENGLISH, "b").left);
    }

    @Test
    public void switchingPages() {
        KeyboardLayout.Page he = KeyboardLayout.Page.HEBREW, en = KeyboardLayout.Page.ENGLISH;
        assertEquals(en, KeyboardLayout.next(he, KeyboardLayout.LANGUAGE));
        assertEquals(he, KeyboardLayout.next(en, KeyboardLayout.LANGUAGE));
        assertEquals(KeyboardLayout.Page.SYMBOLS, KeyboardLayout.next(he, KeyboardLayout.NUMBERS));
        assertEquals(he, KeyboardLayout.next(KeyboardLayout.Page.SYMBOLS, KeyboardLayout.LANGUAGE));
        assertEquals(KeyboardLayout.Page.ENGLISH_CAPS, KeyboardLayout.next(en, KeyboardLayout.CAPS));
        assertEquals("one capital, then small again", en, KeyboardLayout.next(KeyboardLayout.Page.ENGLISH_CAPS, "A"));
        assertEquals(he, KeyboardLayout.next(he, "א"));
    }

    @Test
    public void neverCoversAOneLineField() {
        for (int y = TOP; y <= H - BOTTOM - 150; y += 10) { // a chat box, a search box, anywhere on the screen
            float[] field = {0, y, W, y + 150};
            float[] a = KeyboardLayout.place(W, H, TOP, BOTTOM, D, field);
            assertEquals("field at " + y, 0, KeyboardLayout.covered(a, field), 0);
        }
        float[] a = KeyboardLayout.place(W, H, TOP, BOTTOM, D, new float[] {0, 2000, W, 2150});
        assertEquals("field at the bottom: keyboard at the top", TOP, a[1], 0);
        a = KeyboardLayout.place(W, H, TOP, BOTTOM, D, new float[] {0, 200, W, H - BOTTOM});
        assertEquals("a whole-screen note: its first lines stay visible", H - BOTTOM, a[3], 0);
    }

    // ---------------------------------------------------------------- editing

    static void check(String text, int cursor, TextEdit e) {
        assertEquals(text, e.text);
        assertEquals(cursor, e.start);
        assertEquals(cursor, e.end);
    }

    @Test
    public void typingInTheMiddleAndOverASelection() {
        check("שלום", 4, new TextEdit("", 0, 0).insert("ש").insert("ל").insert("ו").insert("ם"));
        check("שאלום", 2, new TextEdit("שלום", 1, 1).insert("א"));
        check("x", 1, new TextEdit("hello", 0, 5).insert("x"));
        check("hxo", 2, new TextEdit("hello", 4, 1).insert("x")); // selected backwards
    }

    @Test
    public void unknownCursorMeansTheEnd() {
        check("שלום!", 5, new TextEdit("שלום", -1, -1).insert("!"));
        check("abc", 3, new TextEdit("ab", 9, 9).insert("c"));
    }

    @Test
    public void deleteOneLetterOrTheSelection() {
        check("שלו", 3, new TextEdit("שלום", 4, 4).deleteBack());
        check("שום", 1, new TextEdit("שלום", 2, 2).deleteBack());
        check("שם", 1, new TextEdit("שלום", 1, 3).deleteBack());
        check("", 0, new TextEdit("", 0, 0).deleteBack());
        check("abc", 0, new TextEdit("abc", 0, 0).deleteBack());
    }

    @Test
    public void deleteTakesAWholeCharacter() {
        check("a", 1, new TextEdit("a\uD83D\uDE00", 3, 3).deleteBack());                   // smile
        check("a", 1, new TextEdit("a\u2764\uFE0F", 3, 3).deleteBack());                   // red heart
        check("a", 1, new TextEdit("a\uD83D\uDC4D\uD83C\uDFFD", 5, 5).deleteBack());       // thumb, skin tone
        String family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67";                // joined
        check("a", 1, new TextEdit("a" + family, 1 + family.length(), 1 + family.length()).deleteBack());
        check("\uD83D\uDE00", 2, new TextEdit("\uD83D\uDE00\uD83D\uDE00", 4, 4).deleteBack()); // only one of two
        check("א", 1, new TextEdit("אשׁ\u05B8", 4, 4).deleteBack());                        // letter with nikud
    }

    @Test
    public void theHintIsNotText() {
        check("ש", 1, TextEdit.ofField("הודעה", false, true, "הודעה", 0, 0).insert("ש"));
        check("ש", 1, TextEdit.ofField("הודעה", false, false, "הודעה", -1, -1).insert("ש"));
        check("ש", 1, TextEdit.ofField(null, false, false, null, -1, -1).insert("ש"));
        // the person really wrote the same word as the hint: the cursor is after it
        check("הודעה!", 6, TextEdit.ofField("הודעה", false, false, "הודעה", 5, 5).insert("!"));
    }

    @Test
    public void passwordDotsAreNeverTakenAsText() {
        assertNull(TextEdit.ofField("••••", true, false, null, 4, 4));
    }
}
