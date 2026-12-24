package com.eyecontrol.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;

import com.eyecontrol.app.core.FakeFace;
import com.eyecontrol.app.core.Recording;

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
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowSystemClock;

/** The test log in the real service and on the main screen, with a fake camera. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 34}, qualifiers = "w360dp-h780dp-port-xxhdpi")
public class DiagnosticsTest {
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
        DiagnosticsView.log = new Recording();
        DiagnosticsView.ownScreen = null;
    }

    @After
    public void tearDown() {
        controller.destroy();
    }

    private void look(double seconds, double yaw, double pitch, float eyesClosed) {
        for (int i = 0; i < Math.round(seconds * 30); i++) {
            FakeFace f = new FakeFace(yaw, pitch, eyesClosed);
            service.onFace(f.x, f.y, f.blend, 480, 640, android.os.SystemClock.uptimeMillis());
            tick();
        }
    }

    private static void tick() {
        ShadowLooper.idleMainLooper();
        ShadowSystemClock.advanceBy(33, TimeUnit.MILLISECONDS);
        ShadowLooper.idleMainLooper();
    }

    private static Button button(View v, String start) {
        if (v instanceof Button && ((Button) v).getText().toString().startsWith(start)) return (Button) v;
        if (!(v instanceof ViewGroup)) return null;
        for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            Button b = button(((ViewGroup) v).getChildAt(i), start);
            if (b != null) return b;
        }
        return null;
    }

    @Test
    public void nothingIsKeptUntilTheLogIsStarted() {
        assertFalse("not without control", service.startLog());
        service.startControl();
        look(1.5, 0, 0, 0.05f);
        assertFalse(DiagnosticsView.isOn());
        assertTrue(DiagnosticsView.log.isEmpty());
    }

    @Test
    public void whatTheServiceDidCanBeReplayed() {
        service.startControl();
        look(1.5, 0, 0, 0.05f);
        assertTrue(service.startLog());
        DiagnosticsView.focus(this, true);
        look(1.5, 0, 0, 0.05f);
        look(1, 3, 1, 0.05f);
        look(0.6, 3, 1, 0.9f);
        look(1, 3, 1, 0.05f);
        for (int i = 0; i < 30; i++) { // face lost for a second
            service.onNoFace(android.os.SystemClock.uptimeMillis());
            tick();
        }
        look(1, 0, 0, 0.05f);
        service.recenter();
        look(1, 0, 0, 0.05f);
        look(0.6, 0, 0, 0.9f);
        look(1, 0, 0, 0.05f);
        service.stopControl();
        assertFalse("stops together with the control", DiagnosticsView.isOn());
        look(1, 0, 0, 0.05f);
        Recording.Replay r = Recording.replay(DiagnosticsView.log.text(), null);
        assertEquals(r.recorded, r.replayed);
        assertEquals(2, r.recorded.stream().filter(a -> a.contains(" TAP ")).count());
        assertEquals(0, r.maxCursorDiff, 0);
        assertEquals(30, r.noFaceFrames);
    }

    @Test
    public void noPositionsWhenAnotherAppIsInFront() {
        service.startControl();
        service.startLog();
        look(1.5, 0, 0, 0.05f);
        look(0.6, 3, 1, 0.9f);
        look(1, 3, 1, 0.05f);
        String text = DiagnosticsView.log.text();
        assertTrue(text, text.contains(" TAP null null\n"));
        for (String line : text.split("\n")) {
            if (line.startsWith("f ")) assertTrue(line, line.split(" ")[4].equals("null"));
        }
    }

    private static boolean lastFrameHasPositions() {
        String[] lines = DiagnosticsView.log.text().split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            if (lines[i].startsWith("f ")) return !lines[i].split(" ")[4].equals("null");
        }
        throw new AssertionError("no frame in the log");
    }

    /** The practice screen tells the most about the cursor, and nothing is typed there. */
    @Test
    public void positionsAreKeptInPracticeToo() {
        service.startControl();
        ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup();
        home.windowFocusChanged(true);
        assertTrue(service.startLog());
        look(1.5, 0, 0, 0.05f);
        assertTrue("main screen", lastFrameHasPositions());

        ActivityController<PracticeActivity> practice = Robolectric.buildActivity(PracticeActivity.class).setup();
        practice.windowFocusChanged(true); // older Androids tell the new screen first
        home.windowFocusChanged(false);
        look(0.1, 0, 0, 0.05f);
        assertTrue("practice", lastFrameHasPositions());

        practice.windowFocusChanged(false);
        look(0.1, 0, 0, 0.05f);
        assertFalse("another app", lastFrameHasPositions());
    }

    @Test
    public void theMainScreenStartsStopsSharesAndDeletes() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        View root = a.getWindow().getDecorView();
        assertNotNull("off by default", button(root, "התחלת יומן בדיקה"));
        button(root, "שיתוף היומן").performClick();
        assertNull("nothing to share yet", shadowOf(app).getNextStartedActivity());

        service.startControl();
        button(root, "התחלת יומן בדיקה").performClick();
        assertTrue(DiagnosticsView.isOn());
        look(1.5, 0, 0, 0.05f);
        button(root, "עצירת יומן הבדיקה").performClick();
        assertFalse(DiagnosticsView.isOn());
        assertTrue("the control goes on", service.isRunning());

        button(root, "שיתוף היומן").performClick();
        Intent chooser = shadowOf(app).getNextStartedActivity();
        assertNotNull(chooser);
        Intent send = chooser.getParcelableExtra(Intent.EXTRA_INTENT);
        Uri uri = send.getParcelableExtra(Intent.EXTRA_STREAM);
        assertEquals("content://com.eyecontrol.app.files/diagnostics/eye-control-log.txt", uri.toString());
        byte[] shared = app.getContentResolver().openInputStream(uri).readAllBytes();
        assertEquals(DiagnosticsView.log.text(), new String(shared, "UTF-8"));

        button(root, "מחיקת היומן").performClick();
        assertTrue(DiagnosticsView.log.isEmpty());
        assertEquals(0, new java.io.File(app.getCacheDir(), "diagnostics").list().length);
    }
}
