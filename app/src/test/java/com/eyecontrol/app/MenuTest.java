package com.eyecontrol.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.app.Application;

import com.eyecontrol.app.core.FakeFace;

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

/** The menu with head and eyes only: from landmarks in to system actions out, on simulated Android. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 34}, qualifiers = "w360dp-h780dp-port-xxhdpi")
public class MenuTest {
    private ServiceController<AppTest.TestService> controller;
    private AppTest.TestService service;

    @Before
    public void setUp() {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA,
                app.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        controller = Robolectric.buildService(AppTest.TestService.class).create();
        service = controller.get();
        service.connect();
        service.startControl();
        look(2, 0, 0, 0.05f);
    }

    @After
    public void tearDown() {
        controller.destroy();
    }

    private void look(double seconds, double yaw, double pitch, float closed) {
        for (int i = 0; i < Math.round(seconds * 30); i++) {
            FakeFace f = new FakeFace(yaw, pitch, closed);
            service.onFace(f.x, f.y, f.blend, 480, 640, android.os.SystemClock.uptimeMillis());
            ShadowLooper.idleMainLooper();
            ShadowSystemClock.advanceBy(33, TimeUnit.MILLISECONDS);
            ShadowLooper.idleMainLooper();
        }
    }

    private void clickAt(double yaw, double pitch) {
        look(1.5, yaw, pitch, 0.05f);
        look(0.6, yaw, pitch, 0.9f);
        look(0.4, yaw, pitch, 0.05f);
    }

    private void openMenu() {
        clickAt(-8, -3); // lands on the tab at the left edge
    }

    private int gestures() {
        return shadowOf(service).getGesturesDispatched().size();
    }

    private List<Integer> system() {
        return shadowOf(service).getGlobalActionsPerformed();
    }

    @Test
    public void menuDoesASystemActionAndTheAppGetsNoTap() {
        openMenu();
        assertEquals("the tab took the click", 0, gestures());
        clickAt(0, -1.5); // the middle key of the first row
        assertEquals(List.of(AccessibilityService.GLOBAL_ACTION_HOME), system());
        assertEquals("nothing reached the app", 0, gestures());
        clickAt(0, -1.5);
        assertEquals("the menu is closed, so taps work again", 1, gestures());
    }

    @Test
    public void clickOutsideOnlyCloses() {
        openMenu();
        clickAt(0, -12);
        assertTrue(system().isEmpty());
        assertEquals(0, gestures());
        clickAt(0, -12);
        assertEquals(1, gestures());
    }
}
