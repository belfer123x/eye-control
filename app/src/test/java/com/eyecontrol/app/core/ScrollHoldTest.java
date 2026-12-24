package com.eyecontrol.app.core;

import static com.eyecontrol.app.core.CoreTest.eyes;
import static com.eyecontrol.app.core.RealUseTest.count;
import static com.eyecontrol.app.core.RealUseTest.started;
import static org.junit.Assert.assertEquals;

import com.eyecontrol.app.core.CoreTest.Sim;

import java.util.Map;

import org.junit.Test;

/** Scrolling must not move the page under a click, or start by itself. */
public class ScrollHoldTest {
    static Map<String, Float> face(float eyesShut, float mouthOpen) {
        Map<String, Float> m = eyes(eyesShut);
        m.put("jawOpen", mouthOpen);
        return m;
    }

    @Test
    public void noScrollWhileTheEyesAreShut() {
        // the click lands where the cursor froze, so the page must stay where it was
        Sim s = started(new Controller.Config());
        s.run(0.6, 0, 0, face(0.9f, 0.55f)); // mouth open enough to scroll, but not a yawn (a yawn is no click)
        s.run(0.5, 0, 0, face(0.05f, 0.05f));
        assertEquals(s.types().toString(), 0, count(s, Controller.ActionType.SCROLL_DOWN));
        assertEquals(1, count(s, Controller.ActionType.TAP));
    }

    @Test
    public void aHoldFromBeforeCenteringDoesNotScrollAfterIt() {
        Sim s = started(new Controller.Config());
        s.run(0.2, 0, 0, face(0.05f, 0.8f)); // mouth opens, too short to scroll
        s.c.requestCenter();
        s.run(1.5, 0, 0, face(0.05f, 0.3f)); // half closed: not a new hold
        assertEquals(s.types().toString(), 0, count(s, Controller.ActionType.SCROLL_DOWN));
    }
}
