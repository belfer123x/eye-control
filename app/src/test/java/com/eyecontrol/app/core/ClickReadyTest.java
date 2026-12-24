package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** "Open your eyes now": said once, exactly when opening them would click. */
public class ClickReadyTest {
    private static final float OPEN = 0.05f, SHUT = 0.9f;

    private static CoreTest.Sim started(Controller.Config cfg) {
        CoreTest.Sim s = new CoreTest.Sim(cfg);
        s.run(2, 0, 0, CoreTest.eyes(OPEN)); // centering is over
        s.actions.clear();
        return s;
    }

    /** Runs frame by frame and counts how many times "ready" was said. */
    private static int ready(CoreTest.Sim s, int frames, float eyes) {
        int n = 0;
        for (int i = 0; i < frames; i++) {
            s.run(1 / CoreTest.FPS, 0, 0, CoreTest.eyes(eyes));
            if (s.last.clickReady) n++;
        }
        return n;
    }

    @Test
    public void saidExactlyWhenOpeningTheEyesClicks() {
        for (int frames = 1; frames <= 42; frames++) { // 0.03 .. 1.4 s, below the pause
            CoreTest.Sim s = started(new Controller.Config());
            int said = ready(s, frames, SHUT);
            assertTrue("no tap while still shut", s.actions.isEmpty());
            said += ready(s, 15, OPEN);
            long taps = s.types().stream().filter(a -> a == Controller.ActionType.TAP).count();
            assertTrue(frames + " frames: said " + said + ", taps " + taps, said <= 1 && taps <= 1 && said <= taps);
            if (frames >= 14) assertEquals(frames + " frames", 1, said); // 0.47 s: clearly long enough
            if (frames <= 9) assertEquals(frames + " frames", 0, said);  // 0.3 s: a normal blink
        }
    }

    @Test
    public void silentWhilePausedAndAfterThePause() {
        CoreTest.Sim s = started(new Controller.Config());
        assertEquals("once, then the closure turned into a pause", 1, ready(s, 75, SHUT));
        assertTrue(s.c.isPaused());
        assertEquals(0, ready(s, 30, OPEN));
        assertEquals("paused: nothing would be clicked", 0, ready(s, 20, SHUT) + ready(s, 30, OPEN));
        assertEquals("the closure that resumes", 0, ready(s, 75, SHUT) + ready(s, 30, OPEN));
        assertEquals("works again", 1, ready(s, 20, SHUT) + ready(s, 15, OPEN));
    }

    @Test
    public void silentWhenBlinksDontClick() {
        Controller.Config cfg = new Controller.Config();
        cfg.blinkClicks = false;
        CoreTest.Sim s = started(cfg);
        assertEquals(0, ready(s, 20, SHUT) + ready(s, 15, OPEN));
    }
}
