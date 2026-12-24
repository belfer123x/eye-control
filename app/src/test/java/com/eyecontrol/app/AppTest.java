package com.eyecontrol.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.accessibilityservice.GestureDescription;
import android.app.Application;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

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
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityService;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowSystemClock;

/**
 * The Android side (service + screen) on simulated Android versions, with a fake camera:
 * from landmarks in to taps, messages and buttons out.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 30, 34}, qualifiers = "w360dp-h780dp-port-xxhdpi")
public class AppTest {

    /** The real service; only the camera is replaced. */
    public static class TestService extends EyeControlService {
        int trackerRotation = -1;
        boolean trackerStopped, realTracker;

        @Override
        FaceTracker createTracker(int rotation) {
            if (realTracker) return super.createTracker(rotation);
            trackerRotation = rotation;
            return new FaceTracker(this, this, this, rotation) {
                @Override public void start() {}
                @Override public void stop() { trackerStopped = true; }
                @Override public void setRotation(int r) { trackerRotation = r; }
            };
        }

        void connect() {
            onServiceConnected();
        }
    }

    private final Application app = RuntimeEnvironment.getApplication();
    private final List<String> statuses = new ArrayList<>();
    private ServiceController<TestService> controller;
    private TestService service;

    @Before
    public void setUp() {
        // the second one is the app's own (signature) permission: phones grant it at install
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA,
                app.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        controller = Robolectric.buildService(TestService.class).create();
        service = controller.get();
        service.connect();
        EyeControlService.setStatusListener(listener());
    }

    @After
    public void tearDown() {
        EyeControlService.setStatusListener(null);
        controller.destroy();
    }

    private EyeControlService.StatusListener listener() {
        return new EyeControlService.StatusListener() {
            @Override public void onStatus(String text, boolean running) { statuses.add(text); }
            @Override public void onLive(String text) {}
        };
    }

    private String status() {
        return statuses.get(statuses.size() - 1);
    }

    /** The camera sees this face for a while, 30 frames per second. */
    private void look(double seconds, double yaw, double pitch, float eyesClosed) {
        for (int i = 0; i < Math.round(seconds * 30); i++) {
            FakeFace f = new FakeFace(yaw, pitch, eyesClosed);
            service.onFace(f.x, f.y, f.blend, 480, 640, android.os.SystemClock.uptimeMillis());
            tick();
        }
    }

    private void noFace(double seconds) {
        for (int i = 0; i < Math.round(seconds * 30); i++) {
            service.onNoFace(android.os.SystemClock.uptimeMillis());
            tick();
        }
    }

    private static void tick() {
        ShadowLooper.idleMainLooper();
        ShadowSystemClock.advanceBy(33, TimeUnit.MILLISECONDS);
        ShadowLooper.idleMainLooper();
    }

    private List<float[]> gestures() { // {x, y, duration} of where each gesture starts
        List<float[]> out = new ArrayList<>();
        ShadowAccessibilityService shadow = shadowOf(service);
        for (ShadowAccessibilityService.GestureDispatch g : shadow.getGesturesDispatched()) {
            GestureDescription.StrokeDescription s = g.description().getStroke(0);
            Path p = s.getPath();
            float[] pos = new float[2];
            new PathMeasure(p, false).getPosTan(0, pos, null);
            out.add(new float[] {pos[0], pos[1], s.getDuration()});
        }
        return out;
    }

    // ---------------------------------------------------------------- service

    @Test
    public void needsTheCameraPermission() {
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA);
        service.startControl();
        assertFalse(service.isRunning());
        assertEquals("צריך לאשר מצלמה קודם", status());
    }

    @Test
    public void longBlinkTapsAndQuickBlinkDoesNot() {
        service.startControl();
        assertTrue(service.isRunning());
        look(1.5, 0, 0, 0.05f);
        look(0.12, 0, 0, 0.9f);
        look(1, 0, 0, 0.05f);
        assertEquals(0, gestures().size());
        look(0.6, 0, 0, 0.9f);
        look(0.5, 0, 0, 0.05f);
        List<float[]> g = gestures();
        assertEquals(1, g.size());
        assertEquals("a tap is short", 60, g.get(0)[2], 0);
    }

    @Test
    public void stopRemovesEverythingAndCanStartAgain() {
        service.startControl();
        look(1.5, 0, 0, 0.05f);
        service.stopControl();
        assertTrue(service.trackerStopped);
        assertEquals("נעצר", status());
        look(0.6, 0, 0, 0.9f); // late camera results must do nothing
        look(0.5, 0, 0, 0.05f);
        assertEquals(0, gestures().size());
        service.recenter();
        assertEquals("צריך ללחוץ התחלה קודם", status());
        service.startControl();
        look(1.5, 0, 0, 0.05f);
        assertTrue(status(), status().startsWith("פועל"));
    }

    @Test
    public void statusComesBackWithTheFace() {
        service.startControl();
        look(1.5, 0, 0, 0.05f);
        noFace(2);
        assertEquals("לא רואה פנים", status());
        look(0.5, 0, 0, 0.05f);
        assertTrue(status(), status().startsWith("פועל"));
    }

    @Test
    public void reopeningTheScreenKeepsThePausedStatus() {
        service.startControl();
        look(1.5, 0, 0, 0.05f);
        look(2, 0, 0, 0.9f);
        look(0.5, 0, 0, 0.05f);
        assertTrue(status(), status().startsWith("בהשהיה"));
        EyeControlService.setStatusListener(null);
        EyeControlService.setStatusListener(listener());
        assertTrue(status(), status().startsWith("בהשהיה"));
    }

    @Test
    public void calibrationIsSavedAndItsMessageStays() {
        service.startControl();
        look(1.5, 0, 0, 0.05f);
        service.calibrate();
        double[][] pose = {{0, 0}, {-8, 0}, {8, 0}, {0, -6}, {0, 6}};
        for (double[] p : pose) look(2.25, p[0], p[1], 0.05f);
        look(2, 0, 0, 0.05f);
        assertTrue(Prefs.hasGains(app));
        assertEquals("הכיול נשמר. פועל", status());
    }

    @Test
    public void failedCalibrationSaysSo() {
        service.startControl();
        look(1.5, 0, 0, 0.05f);
        service.calibrate();
        look(15, 0, 0, 0.05f); // the head never moves
        assertFalse(Prefs.hasGains(app));
        assertTrue(status(), status().startsWith("הכיול לא הצליח"));
    }

    @Test
    public void rotatingThePhoneTurnsTheCameraToo() {
        service.startControl();
        look(1.5, 0, 0, 0.05f);
        assertEquals(Surface.ROTATION_0, service.trackerRotation);
        RuntimeEnvironment.setQualifiers("+land");
        shadowOf(service.getSystemService(android.view.WindowManager.class).getDefaultDisplay())
                .setRotation(Surface.ROTATION_90);
        org.robolectric.shadows.ShadowDisplayManager.changeDisplay(0, "+land");
        ShadowLooper.idleMainLooper();
        assertEquals(Surface.ROTATION_90, service.trackerRotation);
        assertTrue(status(), status().startsWith("מתמרכז"));
    }

    @Test
    public void whenTrackingCannotStartNothingIsLeftRunning() {
        // here MediaPipe has no native library, like on an x86_64 emulator
        service.realTracker = true;
        service.startControl();
        ShadowLooper.idleMainLooper();
        assertFalse(service.isRunning());
        assertTrue(status(), status().startsWith("שגיאה"));
    }

    // ---------------------------------------------------------------- screen

    private static TextView find(View v, String text) {
        if (v instanceof TextView && ((TextView) v).getText().toString().equals(text)) return (TextView) v;
        if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                TextView t = find(((ViewGroup) v).getChildAt(i), text);
                if (t != null) return t;
            }
        }
        return null;
    }

    @Test
    public void screenStartsAndStopsTheService() {
        try (ActivityController<MainActivity> a = Robolectric.buildActivity(MainActivity.class).setup()) {
            View root = a.get().findViewById(android.R.id.content);
            TextView start = find(root, "התחלה");
            assertNotNull(start);
            assertTrue(start.isEnabled());
            start.performClick();
            assertTrue(service.isRunning());
            assertEquals("עצירה", start.getText().toString());
            start.performClick();
            assertFalse(service.isRunning());
            assertEquals("התחלה", start.getText().toString());
        }
    }

    @Test
    public void startButtonWakesUpWhenTheServiceConnects() {
        controller.destroy();
        try (ActivityController<MainActivity> a = Robolectric.buildActivity(MainActivity.class).setup()) {
            TextView start = find(a.get().findViewById(android.R.id.content), "התחלה");
            assertFalse("no service yet", start.isEnabled());
            controller = Robolectric.buildService(TestService.class).create();
            controller.get().connect();
            ShadowLooper.idleMainLooper();
            assertTrue(start.isEnabled());
        }
    }
}
