package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.eyecontrol.app.core.Controller.ActionType;

import java.util.List;
import java.util.Map;

import org.junit.Test;

/** The parts together: controller, dwell, magnet and action menu, wired like the service does it. */
public class IntegrationTest {
    static final int W = CoreTest.W, H = CoreTest.H;

    private static Map<String, Float> open() {
        return CoreTest.eyes(0.05f);
    }

    private static Map<String, Float> shut() {
        return CoreTest.eyes(0.9f);
    }

    private static long taps(CoreTest.Sim s) {
        return s.types().stream().filter(a -> a == ActionType.TAP).count();
    }

    /** The settings screen changes the same Config object while control runs. */
    @Test
    public void newDwellSettingsApplyWhileRunning() {
        Controller.Config cfg = new Controller.Config();
        cfg.dwellClicks = true;
        cfg.dwellSeconds = 3.0;
        CoreTest.Sim s = new CoreTest.Sim(cfg);
        s.run(1, 0, 0, open());
        s.run(2, 6, 0, open());
        assertEquals("3 seconds are not over", 0, taps(s));
        cfg.dwellSeconds = 0.6;
        s.run(0.5, 6, 0, open());
        assertEquals("the shorter time counts at once", 1, taps(s));

        cfg.dwellRadiusPx = 10 * W; // the whole screen is one spot now
        s.run(3, -6, 0, open());
        assertEquals("still the same spot", 1, taps(s));
        cfg.dwellRadiusPx = 60;
        s.run(2, 6, 0, open());
        assertEquals("left it", 2, taps(s));
    }

    /** Pause from the menu, then a long close of the eyes goes on; the pausing tap must not repeat. */
    @Test
    public void menuPauseEndsWithALongBlink() {
        CoreTest.Sim s = new CoreTest.Sim(new Controller.Config());
        s.run(1, 0, 0, open());
        s.c.setPaused(true);
        s.run(0.6, 0, 0, shut()); // a click blink does nothing now
        s.run(0.5, 0, 0, open());
        assertEquals(0, taps(s));
        assertTrue(s.c.isPaused());
        s.run(2, 0, 0, shut());
        s.run(0.5, 0, 0, open());
        assertFalse(s.c.isPaused());
        assertEquals(List.of(ActionType.CENTERED, ActionType.RESUMED), s.types());
    }

    /** With the magnet on the menu's targets, looking to the right edge and blinking opens the menu. */
    @Test
    public void blinkOnTheHandleOpensTheMenu() {
        ActionMenu menu = new ActionMenu();
        menu.setScreen(W, H, 2.6f);
        CoreTest.Sim s = new CoreTest.Sim(new Controller.Config());
        s.c.snapper.setTargets(menu.targets());
        s.run(1, 0, 0, open());
        s.run(1.5, 8, 0, open());
        s.run(0.6, 8, 0, shut());
        s.run(0.4, 8, 0, open());
        Controller.Action a = s.actions.get(s.actions.size() - 1);
        assertEquals(ActionType.TAP, a.type);
        assertEquals(ActionMenu.Kind.NOTHING, menu.tap(s.t, a.x, a.y).kind);
        assertTrue(menu.isOpen());
    }

    /** The service shows the failure again after CENTERED, so that must always follow it. */
    @Test
    public void failedCalibrationIsFollowedByCentering() {
        CoreTest.Sim s = new CoreTest.Sim(new Controller.Config());
        s.run(1, 0, 0, open());
        s.c.startCalibration(s.t);
        s.c.requestCenter(); // ignored: the dots go on
        assertTrue(s.c.isCalibrating());
        s.run(14, 0, 0, open()); // the head never turns
        assertEquals(List.of(ActionType.CENTERED, ActionType.CALIBRATION_FAILED, ActionType.CENTERED), s.types());
    }
}
