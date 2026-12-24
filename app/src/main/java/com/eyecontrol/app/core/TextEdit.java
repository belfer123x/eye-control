package com.eyecontrol.app.core;

/**
 * The text of a field and its cursor, and what each key does to them. Pure
 * logic: positions are Java char indexes, so right-to-left text needs nothing
 * special ("before the cursor" is always the lower index).
 *
 * Holds what the person typed, so instances are made per key and never kept,
 * logged or stored. No toString on purpose.
 */
public final class TextEdit {
    public final String text;
    /** Selection, start <= end. Equal = just a cursor. */
    public final int start, end;

    public TextEdit(String text, int start, int end) {
        this.text = text == null ? "" : text;
        int n = this.text.length();
        // -1 = the app doesn't say where the cursor is: the end is the safest guess
        int a = start < 0 || start > n ? n : start, b = end < 0 || end > n ? n : end;
        this.start = Math.min(a, b);
        this.end = Math.max(a, b);
    }

    /**
     * From what an app reports about its field, or null if the text can't be
     * known: a password field reports dots, and writing them back would destroy
     * the password. An empty field often reports its hint ("Message") as if it
     * were the text: typing must not add to the hint.
     */
    public static TextEdit ofField(CharSequence text, boolean password, boolean showingHint, CharSequence hint,
                                   int start, int end) {
        if (password) return null;
        if (text == null || showingHint) return new TextEdit("", 0, 0);
        String s = text.toString();
        // some apps don't set the flag: same words as the hint and no cursor inside them
        if (hint != null && s.contentEquals(hint) && start <= 0 && end <= 0) return new TextEdit("", 0, 0);
        return new TextEdit(s, start, end);
    }

    /** Typing replaces the selection, and the cursor goes after the new text. */
    public TextEdit insert(String s) {
        int at = start + s.length();
        return new TextEdit(text.substring(0, start) + s + text.substring(end), at, at);
    }

    /** Backspace: the selection if there is one, else one whole character. */
    public TextEdit deleteBack() {
        if (start != end) return insert("");
        int from = start - backLength(text.substring(0, start));
        return new TextEdit(text.substring(0, from) + text.substring(start), from, from);
    }

    /** How many chars one backspace removes from the end of `before`: a letter with its nikud, or a whole emoji. */
    public static int backLength(CharSequence before) {
        int i = before.length();
        if (i == 0) return 0;
        i -= Character.charCount(Character.codePointBefore(before, i));
        while (i > 0) {
            int removed = Character.codePointAt(before, i), prev = Character.codePointBefore(before, i);
            int type = Character.getType(removed);
            boolean mark = type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                    || (removed >= 0x1F3FB && removed <= 0x1F3FF); // nikud, emoji style, skin tone
            if (!mark && prev != 0x200D && removed != 0x200D) break;
            i -= Character.charCount(prev); // part of the same character
        }
        return before.length() - i;
    }
}
