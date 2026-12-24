package com.eyecontrol.app.core;

import static org.junit.Assert.assertTrue;

import java.util.Random;

import org.junit.Test;

/** The smoothing slider has to change how much a resting cursor shakes. */
public class SteadyCursorTest {
    /** Shake in px (standard deviation) with a still head and camera noise, without the dead zone. */
    static double shake(float smoothing) {
        Controller.Config cfg = new Controller.Config();
        cfg.smoothing = smoothing;
        cfg.deadZonePx = 0;
        Controller c = new Controller(cfg);
        Random r = new Random(5);
        double sum = 0, sq = 0;
        int n = 0;
        for (int i = 0; i < 900; i++) {
            SyntheticFace f = SyntheticFace.head(0, 0);
            f.x[Face.NOSE_TIP] += (float) (r.nextGaussian() * 0.4); // about 15 px on the screen
            double x = c.update(i / CoreTest.FPS, f.x, f.y, CoreTest.eyes(0.05f), CoreTest.W, CoreTest.H).x;
            if (i < 150) continue;
            sum += x;
            sq += x * x;
            n++;
        }
        return Math.sqrt(sq / n - (sum / n) * (sum / n));
    }

    @Test
    public void sliderReallySteadiesTheCursor() {
        double low = shake(0f), high = shake(1f);
        assertTrue("slider 0: " + low + " px, slider 1: " + high + " px", high < low * 0.5);
    }
}
