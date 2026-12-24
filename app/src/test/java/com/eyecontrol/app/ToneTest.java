package com.eyecontrol.app;

import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.media.ToneGenerator;
import android.os.SystemClock;

import com.eyecontrol.app.core.FakeFace;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.ShadowToneGenerator;

/** What is heard with the eyes shut: from faces in to tones out, in the real service. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w360dp-h780dp-port-xxhdpi")
public class ToneTest {
    private static final int READY = ToneGenerator.TONE_PROP_BEEP, PAUSE = ToneGenerator.TONE_PROP_BEEP2,
            RESUME = ToneGenerator.TONE_PROP_ACK;

    private final Application app = RuntimeEnvironment.getApplication();
    private ServiceController<AppTest.TestService> controller;
    private AppTest.TestService service;

    @Before
    public void setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA,
                app.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        controller = Robolectric.buildService(AppTest.TestService.class).create();
        service = controller.get();
        service.connect();
    }

    @After
    public void tearDown() {
        controller.destroy();
    }

    private void eyes(double seconds, float closed) {
        for (int i = 0; i < Math.round(seconds * 30); i++) {
            FakeFace f = new FakeFace(0, 0, closed);
            service.onFace(f.x, f.y, f.blend, 480, 640, SystemClock.uptimeMillis());
            ShadowLooper.idleMainLooper();
            ShadowSystemClock.advanceBy(33, TimeUnit.MILLISECONDS);
        }
    }

    private static List<Integer> heard() {
        List<Integer> out = new ArrayList<>();
        for (ShadowToneGenerator.Tone t : ShadowToneGenerator.getPlayedTones()) out.add(t.type());
        return out;
    }

    @Test
    public void readyPauseAndResumeEachHaveTheirTone() {
        service.startControl();
        eyes(2, 0.05f);
        eyes(0.15, 0.9f); // a normal blink
        eyes(1, 0.05f);
        assertEquals(List.of(), heard());
        eyes(0.7, 0.9f);
        eyes(0.5, 0.05f);
        assertEquals(List.of(READY), heard());
        eyes(2.5, 0.9f);
        eyes(0.5, 0.05f);
        assertEquals(List.of(READY, READY, PAUSE), heard());
        eyes(2.5, 0.9f);
        eyes(0.5, 0.05f);
        assertEquals(List.of(READY, READY, PAUSE, RESUME), heard());
    }

    @Test
    public void theCheckboxTurnsAllTonesOff() {
        Prefs.put(app, "sounds", false);
        service.startControl();
        eyes(2, 0.05f);
        eyes(2.5, 0.9f);
        eyes(0.5, 0.05f);
        assertEquals(List.of(), heard());
    }
}
