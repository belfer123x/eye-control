package com.eyecontrol.app.core;

/**
 * What a key does to a text field: (text, selection) -> new (text, selection).
 * Pure functions, nothing is kept.
 *
 * A selection of -1 (the field doesn't say where the cursor is) means the end
 * of the text. One step is one visible character: an emoji with its skin tone,
 * a flag, or a letter with its points is never cut in half.
 */
public final class TextEdit {
    private TextEdit() {}

    private static final int ZWJ = 0x200D; // glues emoji together (families, professions)

    public static final class State {
        public final String text;
        public final int start, end; // selection, start <= end; equal = just a cursor

        /** Fixes whatever the field reported: no text, no selection, reversed, too long. */
        public State(CharSequence text, int start, int end) {
            this.text = text == null ? "" : text.toString();
            int n = this.text.length();
            int s = start < 0 || start > n ? n : start;
            int e = end < 0 || end > n ? n : end;
            if (start < 0 && end >= 0) s = e; // only one side known
            if (end < 0 && start >= 0) e = s;
            int lo = Math.min(s, e), hi = Math.max(s, e);
            boolean cursor = lo == hi;
            if (insidePair(this.text, lo)) lo--;
            if (cursor) hi = lo;
            else if (insidePair(this.text, hi)) hi++;
            this.start = lo;
            this.end = hi;
        }
    }

    /** Applies a key. Keys that only change the keyboard leave the text as it is. */
    public static State apply(KeyboardLayout.Key key, CharSequence text, int start, int end) {
        State s = new State(text, start, end);
        switch (key.type) {
            case TEXT:
            case SPACE:
            case ENTER: return insert(s, key.text);
            case BACKSPACE: return backspace(s);
            case DELETE_WORD: return deleteWord(s);
            case LEFT: return move(s, true);
            case RIGHT: return move(s, false);
            default: return s;
        }
    }

    /** Types at the cursor; a selection is replaced. */
    public static State insert(State s, String what) {
        int at = s.start + what.length();
        return new State(s.text.substring(0, s.start) + what + s.text.substring(s.end), at, at);
    }

    /** Deletes the selection, or one visible character before the cursor. */
    public static State backspace(State s) {
        return cut(s, s.start != s.end ? s.start : previous(s.text, s.start));
    }

    /** Deletes the selection, or back to the start of the word (with the spaces after it). */
    public static State deleteWord(State s) {
        if (s.start != s.end) return cut(s, s.start);
        String t = s.text;
        int i = s.start;
        while (i > 0 && isSpace(t.charAt(i - 1)) && !isNewLine(t.charAt(i - 1))) i--;
        if (i > 0 && isNewLine(t.charAt(i - 1))) return cut(s, previous(t, i)); // only up to the line above
        while (i > 0 && !isSpace(t.charAt(i - 1))) i--;
        return cut(s, i);
    }

    /**
     * Moves the cursor one visible character to the left or right side of the screen.
     * In a Hebrew line left is forward, in an English line it is back. The whole
     * line goes by its first letter, so the cursor never gets stuck in mixed text.
     */
    public static State move(State s, boolean left) {
        boolean forward = left == isRtlLine(s.text, s.start);
        int i;
        if (s.start != s.end) i = forward ? s.end : s.start; // leave the selection by its side
        else i = forward ? next(s.text, s.start) : previous(s.text, s.start);
        return new State(s.text, i, i);
    }

    /**
     * One short line for the strip above the keys: the text around the cursor,
     * with a | where the cursor is and … where it was cut.
     */
    public static String preview(State s, int maxChars) {
        String t = s.text;
        int from = s.end, to = s.end;
        while (from > 0 && !isNewLine(t.charAt(from - 1))) from--;
        while (to < t.length() && !isNewLine(t.charAt(to))) to++;
        int after = Math.min(to - s.end, Math.max(0, maxChars / 4));
        int before = Math.min(s.end - from, Math.max(0, maxChars - after));
        int a = s.end - before, b = s.end + after;
        while (a < s.end && !isBoundary(t, a)) a++;
        while (b > s.end && !isBoundary(t, b)) b--;
        return (a > from ? "…" : "") + t.substring(a, s.end) + "|" + t.substring(s.end, b) + (b < to ? "…" : "");
    }

    /** Only dots: a hidden password, also when the app doesn't say so. Never write such text back. */
    public static boolean isMasked(CharSequence text) {
        if (text == null || text.length() == 0) return false;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) != '\u2022' && text.charAt(i) != '\u25CF') return false;
        }
        return true;
    }

    // ------------------------------------------------------------ helpers

    private static State cut(State s, int from) {
        return new State(s.text.substring(0, from) + s.text.substring(s.end), from, from);
    }

    static int previous(String t, int i) {
        if (i <= 0) return 0;
        do i--; while (!isBoundary(t, i));
        return i;
    }

    static int next(String t, int i) {
        if (i >= t.length()) return t.length();
        do i++; while (!isBoundary(t, i));
        return i;
    }

    /** False in the middle of one visible character. */
    static boolean isBoundary(String t, int i) {
        if (i <= 0 || i >= t.length()) return true;
        if (insidePair(t, i)) return false;
        int before = t.codePointBefore(i), after = t.codePointAt(i);
        if (before == '\r' && after == '\n') return false;
        if (before == '\n' || before == '\r') return true;
        if (joinsPrevious(after)) return false;
        if (before == ZWJ && after >= 0x2000) return false;
        if (isFlagHalf(before) && isFlagHalf(after)) { // flags are pairs: count from the first one
            int n = 0;
            for (int p = i; p > 0 && isFlagHalf(t.codePointBefore(p)); p -= 2) n++;
            return n % 2 == 0;
        }
        return true;
    }

    private static boolean insidePair(String t, int i) {
        return i > 0 && i < t.length() && Character.isSurrogatePair(t.charAt(i - 1), t.charAt(i));
    }

    /** Points and accents, emoji style and skin tone marks, the glue itself, tag letters of some flags. */
    private static boolean joinsPrevious(int cp) {
        int type = Character.getType(cp);
        return type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                || type == Character.COMBINING_SPACING_MARK || cp == ZWJ
                || (cp >= 0x1F3FB && cp <= 0x1F3FF) || (cp >= 0xE0020 && cp <= 0xE007F);
    }

    private static boolean isFlagHalf(int cp) {
        return cp >= 0x1F1E6 && cp <= 0x1F1FF;
    }

    private static boolean isNewLine(char c) {
        return c == '\n' || c == '\r';
    }

    private static boolean isSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    /** Direction of the line the cursor is in: by its first letter. */
    static boolean isRtlLine(String t, int i) {
        while (i > 0 && !isNewLine(t.charAt(i - 1))) i--;
        while (i < t.length() && !isNewLine(t.charAt(i))) {
            int cp = t.codePointAt(i);
            byte d = Character.getDirectionality(cp);
            if (d == Character.DIRECTIONALITY_RIGHT_TO_LEFT
                    || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) return true;
            if (d == Character.DIRECTIONALITY_LEFT_TO_RIGHT) return false;
            i += Character.charCount(cp);
        }
        return false;
    }
}
