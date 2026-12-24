package com.eyecontrol.app.core;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Stops an accidental blink on "pay", "delete" or "call": the first tap on such a
 * button is held back, and only a second tap on the same button, at the same place
 * and within a few seconds, goes through. Anything else cancels.
 *
 * The text is only compared here. It is never saved, written to a log or sent anywhere.
 */
public class RiskyTap {
    private static final double WAIT_S = 4.0;
    /** One blink can never be both taps, also when blink and dwell click fire together. */
    public static final double MIN_GAP_S = 0.5;
    /** Longer than this is an article or a chat message, not the name of a button. */
    static final int MAX_WORDS = 6;

    /** Set by the service: this many pixels still count as the same place. */
    public float radiusPx = 100f;
    /** Time for the second tap. */
    public double waitS = WAIT_S;

    // verbs: can come with ו or ל in front
    private static final Set<String> VERBS = set(
            "שלם", "שלמי", "שלמו", "קנה", "קני", "קנו", "קנות", "רכוש", "רכשו", "הזמן", "הזמיני", "הזמינו", "הזמין",
            "מחק", "מחקי", "מחקו", "מחוק", "הסר", "הסירי", "הסירו", "הסיר", "שלח", "שלחי", "שלחו", "שלוח",
            "התקשר", "התקשרי", "התקשרו", "חייג", "חייגי", "חייגו", "העבר", "העבירי", "העבירו", "העביר", "לאפס");
    // nouns: can come with ו, ל or ה in front
    private static final Set<String> NOUNS = set(
            "תשלום", "רכישה", "רכישת", "קנייה", "קניה", "הזמנה", "מחיקה", "מחיקת", "הסרה", "הסרת", "שליחה", "שליחת",
            "התקשרות", "חיוג", "העברה", "העברת", "איפוס",
            "עצירה"); // our own stop button: without hands nobody can start again
    private static final Set<String> ENGLISH = set(
            "pay", "payment", "buy", "purchase", "order", "checkout", "delete", "remove", "erase", "wipe", "send",
            "call", "dial", "transfer", "uninstall", "reset", "donate");
    // two words that are only risky together
    private static final Set<String> PAIRS = set("שיחה קולית", "שיחת וידאו", "שיחת וידיאו", "שיחת טלפון");

    private boolean waiting;
    private double since;
    private float x, y;
    private String word; // only the risky word: the rest of the text can change ("Pay (0:12)")

    /**
     * A tap at (x, y) on a thing with this text (null = the text is not known).
     * Returns true if the tap must not be sent now: it needs a second one.
     */
    public boolean hold(double t, float x, float y, String label) {
        String word = riskyWordIn(label);
        if (word == null) {
            cancel();
            return false;
        }
        if (isWaiting(t) && word.equals(this.word)
                && Math.hypot(x - this.x, y - this.y) <= radiusPx) {
            if (t - since < MIN_GAP_S) return true;
            cancel();
            return false;
        }
        waiting = true;
        since = t;
        this.x = x;
        this.y = y;
        this.word = word;
        return true;
    }

    /** True while a held tap waits for its second tap. */
    public boolean isWaiting(double t) {
        return waiting && t >= since && t - since <= waitS;
    }

    /** How much of the waiting time is left, 1..0. */
    public float left(double t) {
        return isWaiting(t) ? (float) (1 - (t - since) / waitS) : 0f;
    }

    /** A dwell click must first leave the button and then stay on it again, so it gets more time. */
    public void setDwell(boolean on, double dwellSeconds) {
        waitS = on ? Math.max(WAIT_S, dwellSeconds + 3) : WAIT_S;
    }

    public void cancel() {
        waiting = false;
        word = null;
    }

    // ------------------------------------------------------------ words

    /** Lines are separate texts (a button can hold a few). One risky line is enough. */
    public static boolean isRisky(String text) {
        return riskyWordIn(text) != null;
    }

    private static String riskyWordIn(String text) {
        if (text == null) return null;
        for (String line : text.split("[\\r\\n]+")) {
            String word = riskyLine(line);
            if (word != null) return word;
        }
        return null;
    }

    private static String riskyLine(String line) {
        // vowel points, direction marks and other invisible signs are not part of a word
        String clean = line.replaceAll("[\\p{Mn}\\p{Cf}]", "").toLowerCase(Locale.ROOT);
        String[] words = clean.trim().split("[^\\p{L}]+");
        int count = 0;
        for (String w : words) if (!w.isEmpty()) count++;
        if (count > MAX_WORDS) return null;
        String before = "";
        for (String w : words) {
            if (w.isEmpty()) continue;
            if (riskyWord(w) || PAIRS.contains(before + " " + w)) return w;
            before = w;
        }
        return null;
    }

    private static boolean riskyWord(String w) {
        if (ENGLISH.contains(w) || VERBS.contains(w) || NOUNS.contains(w)) return true;
        if (w.startsWith("ו")) { // "and": can stand before the other two
            w = w.substring(1);
            if (VERBS.contains(w) || NOUNS.contains(w)) return true;
        }
        if (w.startsWith("ל")) return VERBS.contains(w.substring(1)) || NOUNS.contains(w.substring(1));
        // "השלם" is "finish", not "the pay": only nouns take ה
        return w.startsWith("ה") && NOUNS.contains(w.substring(1));
    }

    private static Set<String> set(String... words) {
        return new HashSet<>(Arrays.asList(words));
    }
}
