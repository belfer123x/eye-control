package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.eyecontrol.app.core.KeyboardLayout.Key;
import com.eyecontrol.app.core.KeyboardLayout.Mode;
import com.eyecontrol.app.core.KeyboardLayout.Type;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/** The on-screen keyboard: where the keys are and what they do to the text. */
public class KeyboardTest {
    static final int[][] SCREENS = {{1080, 2340}, {2340, 1080}, {720, 1280}, {1280, 720}, {1600, 2560}, {1000, 1000}, {320, 480}};
    static final String GRIN = "\uD83D\uDE00";                                   // one emoji, two chars
    static final String THUMB = "\uD83D\uDC4D\uD83C\uDFFD";                      // thumb + skin tone
    static final String FAMILY = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"; // three people glued
    static final String FLAG = "\uD83C\uDDEE\uD83C\uDDF1";                       // Israel
    static final String HEART = "\u2764\uFE0F";

    static KeyboardLayout layout(int[] s, Mode m) {
        return new KeyboardLayout(s[0], s[1], m, m == Mode.ENGLISH ? Mode.ENGLISH : Mode.HEBREW, false);
    }

    static Key key(KeyboardLayout l, Type t) {
        for (Key k : l.keys) if (k.type == t) return k;
        return null;
    }

    static Key letter(String s) {
        for (Mode m : Mode.values()) {
            for (Key k : layout(SCREENS[0], m).keys) if (k.type == Type.TEXT && k.text.equals(s)) return k;
        }
        throw new AssertionError("no key for " + s);
    }

    /** "ab|c" = text abc with the cursor after b; "a[b]c" = b selected. */
    static TextEdit.State state(String s) {
        int c = s.indexOf('|');
        if (c >= 0) return new TextEdit.State(s.replace("|", ""), c, c);
        int a = s.indexOf('['), b = s.indexOf(']') - 1;
        return new TextEdit.State(s.replace("[", "").replace("]", ""), a, b);
    }

    static String show(TextEdit.State s) {
        if (s.start == s.end) return s.text.substring(0, s.start) + "|" + s.text.substring(s.start);
        return s.text.substring(0, s.start) + "[" + s.text.substring(s.start, s.end) + "]" + s.text.substring(s.end);
    }

    static String press(Type t, String before) {
        TextEdit.State s = state(before);
        return show(TextEdit.apply(key(layout(SCREENS[0], Mode.HEBREW), t), s.text, s.start, s.end));
    }

    // ---------------------------------------------------------------- layout

    @Test
    public void keysStayOnScreenAndDontOverlap() {
        for (int[] s : SCREENS) {
            for (Mode m : Mode.values()) {
                KeyboardLayout l = layout(s, m);
                float share = (s[1] - l.top) / s[1];
                assertEquals(s[1] >= s[0] ? 0.45f : 0.60f, share, 0.01f);
                for (Key k : l.keys) {
                    assertTrue(k.left >= 0 && k.right <= s[0] && k.top >= l.previewBottom && k.bottom <= s[1]);
                    assertTrue("key has a size", k.right - k.left > 8 && k.bottom - k.top > 8);
                    for (Key o : l.keys) {
                        if (o == k) continue;
                        assertTrue(k.right <= o.left || o.right <= k.left || k.bottom <= o.top || o.bottom <= k.top);
                    }
                }
            }
        }
    }

    @Test
    public void hebrewIsInPhysicalOrderWithAllLetters() {
        KeyboardLayout l = layout(SCREENS[0], Mode.HEBREW);
        StringBuilder typed = new StringBuilder();
        for (Key k : l.keys) if (k.type == Type.TEXT) typed.append(k.text);
        assertEquals("קראטוןםפשדגכעיחלךףזסבהנמצתץ.", typed.toString());
        for (char c = 'א'; c <= 'ת'; c++) assertTrue("missing " + c, typed.indexOf(String.valueOf(c)) >= 0);
        assertTrue("kuf is left of pe", l.keys.get(0).left < l.keys.get(7).left);
    }

    @Test
    public void everyPageHasTheControlKeys() {
        for (int[] s : SCREENS) {
            for (Mode m : Mode.values()) {
                for (Type t : Type.values()) {
                    if (t == Type.SHIFT && m != Mode.ENGLISH) continue;
                    assertNotNull(m + " " + t, key(layout(s, m), t));
                }
            }
        }
        KeyboardLayout shifted = new KeyboardLayout(1080, 2340, Mode.ENGLISH, Mode.ENGLISH, true);
        assertEquals("Q", shifted.keys.get(0).text);
    }

    @Test
    public void tapFindsKeyAlsoInGaps() {
        for (int[] s : SCREENS) {
            KeyboardLayout l = layout(s, Mode.ENGLISH);
            for (Key k : l.keys) assertSame(k, l.hit((k.left + k.right) / 2, (k.top + k.bottom) / 2));
            for (float x = 0; x <= s[0]; x += 7) {
                for (float y = l.previewBottom; y <= s[1]; y += 7) assertNotNull(l.hit(x, y));
            }
            Key a = l.keys.get(0), b = l.keys.get(1);
            assertSame(a, l.hit(a.right + 0.1f, a.top + 5));
            assertSame(b, l.hit(b.left - 0.1f, b.top + 5));
            assertNull("the text strip is not a key", l.hit(s[0] / 2f, (l.top + l.previewBottom) / 2));
            assertTrue("but it is on the keyboard", l.contains(s[0] / 2f, (l.top + l.previewBottom) / 2));
            assertNull(l.hit(s[0] / 2f, l.top - 1));
            assertFalse(l.contains(s[0] / 2f, l.top - 1));
        }
    }

    @Test
    public void magnetGetsKeysAndOnlyUncoveredButtons() {
        KeyboardLayout l = layout(SCREENS[0], Mode.HEBREW);
        assertEquals(l.keys.size(), l.targets().size());
        List<float[]> buttons = new ArrayList<>();
        buttons.add(new float[] {100, 100, 300, 200});
        buttons.add(new float[] {100, 2000, 300, 2100}); // under the keyboard
        assertEquals(l.keys.size() + 1, l.targetsWith(buttons).size());
    }

    // ---------------------------------------------------------------- typing

    @Test
    public void typesAtTheCursorAndReplacesSelection() {
        assertEquals("ש|", show(TextEdit.apply(letter("ש"), "", 0, 0)));
        assertEquals("שa|ל", show(TextEdit.apply(letter("a"), "של", 1, 1)));
        assertEquals("a|d", show(TextEdit.apply(letter("a"), "bcd", 0, 2)));
        assertEquals("a|", show(TextEdit.apply(letter("a"), "bcd", 0, 3)));
        assertEquals("ab |c", press(Type.SPACE, "ab|c"));
        assertEquals("ab\n|c", press(Type.ENTER, "ab|c"));
        assertEquals("a |c", press(Type.SPACE, "a[b]c"));
    }

    @Test
    public void unknownOrBrokenSelectionIsSafe() {
        assertEquals("aba|", show(TextEdit.apply(letter("a"), "ab", -1, -1)));
        assertEquals("a|", show(TextEdit.apply(letter("a"), null, -1, -1)));
        assertEquals("aba|", show(TextEdit.apply(letter("a"), "ab", 99, 99)));
        assertEquals("a|d", show(TextEdit.apply(letter("a"), "bcd", 2, 0)));  // reversed
        assertEquals("ba|cd", show(TextEdit.apply(letter("a"), "bcd", 1, -1))); // one side known
        assertEquals("ba|cd", show(TextEdit.apply(letter("a"), "bcd", -1, 1)));
        assertEquals("a|" + GRIN, show(TextEdit.apply(letter("a"), GRIN, 1, 1))); // middle of an emoji
    }

    @Test
    public void backspaceRemovesOneVisibleCharacter() {
        assertEquals("|", press(Type.BACKSPACE, "|"));
        assertEquals("|ab", press(Type.BACKSPACE, "|ab"));
        assertEquals("a|c", press(Type.BACKSPACE, "ab|c"));
        assertEquals("a|c", press(Type.BACKSPACE, "a[b]c"));
        for (String e : new String[] {GRIN, THUMB, FAMILY, FLAG, HEART, "שׁ"}) {
            assertEquals("a|b", press(Type.BACKSPACE, "a" + e + "|b"));
            assertEquals(e + "|", press(Type.BACKSPACE, e + e + "|"));
        }
    }

    @Test
    public void deleteWord() {
        assertEquals("|", press(Type.DELETE_WORD, "|"));
        assertEquals("|", press(Type.DELETE_WORD, "שלום|"));
        assertEquals("שלום |", press(Type.DELETE_WORD, "שלום עולם|"));
        assertEquals("שלום |", press(Type.DELETE_WORD, "שלום עולם  |"));
        assertEquals("one |ree", press(Type.DELETE_WORD, "one th|ree"));
        assertEquals("a|c", press(Type.DELETE_WORD, "a[b b]c"));
        assertEquals("a |", press(Type.DELETE_WORD, "a " + FAMILY + GRIN + "|"));
        assertEquals("one|", press(Type.DELETE_WORD, "one\n|"));
        assertEquals("one\n|", press(Type.DELETE_WORD, "one\ntwo|"));
    }

    @Test
    public void arrowsFollowTheScreen() {
        assertEquals("a|bc", press(Type.LEFT, "ab|c"));
        assertEquals("abc|", press(Type.RIGHT, "ab|c"));
        assertEquals("שלו|ם", press(Type.LEFT, "של|ום")); // Hebrew: left is forward
        assertEquals("ש|לום", press(Type.RIGHT, "של|ום"));
        assertEquals("|ab", press(Type.LEFT, "|ab"));
        assertEquals("ab|", press(Type.RIGHT, "ab|"));
        assertEquals("|", press(Type.LEFT, "|"));
        assertEquals("a|bc", press(Type.LEFT, "a[b]c"));
        assertEquals("ab|c", press(Type.RIGHT, "a[b]c"));
        assertEquals("של|ום", press(Type.LEFT, "ש[ל]ום"));
        assertEquals("|" + FAMILY, press(Type.LEFT, FAMILY + "|"));
        assertEquals(FLAG + "|" + FLAG, press(Type.LEFT, FLAG + FLAG + "|"));
    }

    @Test
    public void arrowsCrossMixedTextWithoutGettingStuck() {
        String t = "שלום abc 12 " + GRIN + " עולם";
        TextEdit.State s = new TextEdit.State(t, 0, 0);
        int steps = 0;
        while (s.start < t.length() && steps++ < 50) s = TextEdit.move(s, true);
        assertEquals(t.length(), s.start);
        assertEquals(t.length() - 1, steps); // the emoji is one step
    }

    @Test
    public void keyboardKeysLeaveTextAlone() {
        for (Type t : new Type[] {Type.LANGUAGE, Type.SYMBOLS, Type.CLOSE}) assertEquals("a[b]c", press(t, "a[b]c"));
    }

    @Test
    public void hiddenPasswordIsRecognized() {
        assertTrue(TextEdit.isMasked("\u2022\u2022\u2022"));
        assertTrue(TextEdit.isMasked("\u25CF"));
        assertFalse(TextEdit.isMasked("\u2022 milk"));
        assertFalse(TextEdit.isMasked("*"));
        assertFalse(TextEdit.isMasked(""));
        assertFalse(TextEdit.isMasked(null));
    }

    @Test
    public void previewShowsTextNearTheCursor() {
        assertEquals("|", TextEdit.preview(state("|"), 20));
        assertEquals("ab|c", TextEdit.preview(state("ab|c"), 20));
        assertEquals("two|", TextEdit.preview(state("one\ntwo|\nthree"), 20));
        assertEquals("…ghij|", TextEdit.preview(state("abcdefghij|"), 4));
        assertEquals("…|", TextEdit.preview(state("abc" + FAMILY + "|"), 4)); // never half an emoji
    }
}
