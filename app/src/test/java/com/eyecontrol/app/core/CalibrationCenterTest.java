package com.eyecontrol.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** After the last calibration dot the head still points down: that must not become the middle. */
public class CalibrationCenterTest {
    private static final double[][] POSE = {{0, 0}, {-8, 0}, {8, 0}, {0, -6}, {0, 6}};

    private static CoreTest.Sim calibrated(double[][] pose) {
        CoreTest.Sim s = new CoreTest.Sim(new Controller.Config());
        s.run(1, 0, 0, CoreTest.eyes(0.05f));
        s.c.startCalibration(s.t);
        int guard = 0;
        while (s.c.isCalibrating() && guard++ < 1000) {
            int i = s.last.calibIndex < 0 ? 0 : s.last.calibIndex;
            s.run(1 / CoreTest.FPS, pose[i][0], pose[i][1], CoreTest.eyes(0.05f));
        }
        return s;
    }

    @Test
    public void slowReturnFromTheLastDotKeepsTheMiddle() {
        CoreTest.Sim s = calibrated(POSE);
        assertTrue(s.types().contains(Controller.ActionType.CALIBRATED));
        s.run(1.0, 0, 6, CoreTest.eyes(0.05f)); // stays on the bottom dot for a second
        assertTrue("still at the bottom: " + s.last.y, s.last.y > CoreTest.H * 0.85);
        s.run(1.5, 0, 0, CoreTest.eyes(0.05f)); // then looks at the middle
        assertEquals(CoreTest.W / 2f, s.last.x, 20);
        assertEquals(CoreTest.H / 2f, s.last.y, 20);
    }

    @Test
    public void failedCalibrationKeepsTheOldMiddle() {
        CoreTest.Sim s = calibrated(new double[][] {{0, 0}, {0, 0}, {0, 0}, {0, 0}, {0, 6}});
        assertTrue(s.types().contains(Controller.ActionType.CALIBRATION_FAILED));
        s.run(1.0, 0, 6, CoreTest.eyes(0.05f));
        s.run(1.5, 0, 0, CoreTest.eyes(0.05f));
        assertEquals(CoreTest.H / 2f, s.last.y, 20);
    }
}
