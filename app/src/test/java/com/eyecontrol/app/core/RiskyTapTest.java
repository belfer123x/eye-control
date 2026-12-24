package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RiskyTapTest {
    private static void risky(String... texts) {
        for (String s : texts) assertTrue(s, RiskyTap.isRisky(s));
    }

    private static void safe(String... texts) {
        for (String s : texts) assertFalse(s, RiskyTap.isRisky(s));
    }

    @Test
    public void hebrewWords() {
        risky("תשלום", "לתשלום", "שלם", "שלם עכשיו", "רכישה", "קנה", "קנה עכשיו", "הזמן", "מחק", "מחיקה", "הסר", "שלח",
                "שליחה", "התקשר", "חייג", "אישור העברה", "העבר", "הסרת התקנה", "איפוס", "שיחה קולית", "שיחת וידאו");
    }

    @Test
    public void hebrewPrefixes() {
        risky("ולתשלום", "התשלום", "והתשלום", "לשלם", "ולשלם", "לרכישה", "הרכישה", "ומחק", "למחוק", "ולמחיקה", "להסיר",
                "לשלוח", "ושלח", "להתקשר", "ולהתקשר", "לחייג", "להעביר", "להזמין", "לקנות", "לאפס");
    }

    @Test
    public void englishWords() {
        risky("Pay", "PAY NOW", "Buy", "Purchase", "Place order", "Delete", "delete?", "Remove", "Send", "Call",
                "Call 050-1234567", "Transfer", "Uninstall", "Reset", "Factory reset");
    }

    @Test
    public void ourOwnStopButton() {
        risky("עצירה");
        safe("התחלה", "מרכוז", "כיול");
    }

    @Test
    public void unrelatedWordsAreSafe() {
        safe("display", "Display settings", "recall", "Recall", "border", "sender", "callback", "preorders", "payload", "buyer",
                "שלחן", "שולחן", "השלם", "השלם הרשמה", "שלום", "זמן", "מחר", "משלוח", "העברית", "אישור", "ביטול", "שיחה חדשה",
                "OK", "Cancel", "Next");
    }

    @Test
    public void emptyTextIsSafe() {
        safe(null, "", "  ", "\n\n", "123", "...", "\u200f");
    }

    @Test
    public void signsAndVowelPointsDoNotHideAWord() {
        risky("מְחַק", "\u200fמחק\u200f", "(מחק)", "מחק!", "כן, מחק", "✓ Send", "\u202bלתשלום\u202c", "מחק/י", "₪50 לתשלום");
    }

    @Test
    public void everyLineIsChecked() {
        risky("ביטול הזמנה קודמת\nמחק", "אייקון\nSend");
        safe("אישור\nביטול");
    }

    @Test
    public void longTextIsNotAButton() {
        safe("please call me tomorrow when you get back home from work");
        risky("a long story about nothing at all really truly\nDelete");
    }

    @Test
    public void secondTapOnTheSamePlaceGoesThrough() {
        RiskyTap r = new RiskyTap();
        assertTrue(r.hold(10, 200, 300, "מחק"));
        assertTrue(r.isWaiting(11));
        assertFalse(r.hold(12, 210, 310, "מחק"));
        assertFalse("done", r.isWaiting(12));
        assertTrue("a third tap starts over", r.hold(13, 210, 310, "מחק"));
    }

    @Test
    public void normalTapIsNeverHeld() {
        RiskyTap r = new RiskyTap();
        assertFalse(r.hold(10, 200, 300, "הבא"));
        assertFalse(r.hold(11, 200, 300, null));
        assertFalse(r.isWaiting(11));
    }

    @Test
    public void tooLateStartsOver() {
        RiskyTap r = new RiskyTap();
        assertTrue(r.hold(10, 200, 300, "Pay"));
        assertFalse(r.isWaiting(14.1));
        assertTrue(r.hold(14.1, 200, 300, "Pay"));
        assertFalse(r.hold(16, 200, 300, "Pay"));
    }

    @Test
    public void anotherPlaceStartsOverThere() {
        RiskyTap r = new RiskyTap();
        r.radiusPx = 100;
        assertTrue(r.hold(10, 200, 300, "Send"));
        assertTrue(r.hold(11, 200, 500, "Send"));
        assertTrue("the first place does not count any more", r.hold(12, 200, 300, "Send"));
        assertFalse(r.hold(13, 200, 300, "Send"));
    }

    @Test
    public void anotherButtonAtTheSamePlaceStartsOver() {
        RiskyTap r = new RiskyTap();
        assertTrue(r.hold(10, 200, 300, "Send"));
        assertTrue(r.hold(11, 200, 300, "Delete"));
        assertFalse(r.hold(12, 200, 300, "Delete"));
    }

    @Test
    public void aNormalTapInBetweenCancels() {
        RiskyTap r = new RiskyTap();
        assertTrue(r.hold(10, 200, 300, "Send"));
        assertFalse(r.hold(11, 600, 900, "Next"));
        assertTrue(r.hold(12, 200, 300, "Send"));
    }

    @Test
    public void cancelForgetsTheFirstTap() {
        RiskyTap r = new RiskyTap();
        assertTrue(r.hold(10, 200, 300, "Send"));
        r.cancel();
        assertFalse(r.isWaiting(10.5));
        assertTrue(r.hold(11, 200, 300, "Send"));
    }

    @Test
    public void oneBlinkIsNotTwoTaps() {
        RiskyTap r = new RiskyTap();
        assertTrue(r.hold(10, 200, 300, "Pay"));
        assertTrue("blink and dwell together", r.hold(10.2, 200, 300, "Pay"));
        assertFalse(r.hold(11, 200, 300, "Pay"));
    }

    @Test
    public void aCountdownOnTheButtonDoesNotBlockIt() {
        RiskyTap r = new RiskyTap();
        assertTrue(r.hold(10, 200, 300, "Pay (0:12)"));
        assertFalse(r.hold(12, 200, 300, "Pay (0:10)"));
    }

    @Test
    public void slowDwellGetsEnoughTime() {
        RiskyTap r = new RiskyTap();
        r.setDwell(true, 3);
        assertTrue(r.hold(10, 200, 300, "Pay"));
        assertFalse(r.hold(15.5, 200, 300, "Pay"));
        r.setDwell(false, 3);
        assertTrue(r.hold(20, 200, 300, "Pay"));
        assertTrue("4 seconds again", r.hold(25.5, 200, 300, "Pay"));
    }

    @Test
    public void timeLeftRunsDown() {
        RiskyTap r = new RiskyTap();
        assertEquals(0f, r.left(10), 0);
        r.hold(10, 200, 300, "Pay");
        assertEquals(1f, r.left(10), 0.001f);
        assertEquals(0.5f, r.left(12), 0.001f);
        assertEquals(0f, r.left(15), 0);
        assertFalse("the clock jumped back", r.isWaiting(9));
    }
}
