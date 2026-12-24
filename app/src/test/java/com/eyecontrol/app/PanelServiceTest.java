package com.eyecontrol.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.graphics.PixelFormat;
import android.view.WindowManager;

import com.eyecontrol.app.core.FakeFace;
import com.eyecontrol.app.core.Panel;

import java.lang.reflect.Field;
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
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.ShadowWindowManagerImpl;

/** One blink does one thing: on an open panel it never reaches the app, and no panel outlives a stop. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 34}, qualifiers = "w360dp-h780dp-port-xxhdpi")
public class PanelServiceTest {
    private final Application app = RuntimeEnvironment.getApplication();
    private ServiceController<AppTest.TestService> controller;
    private AppTest.TestService service;
    private PanelHost panels;

    @Before
    public void setUp() throws Exception {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA,
                app.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        controller = Robolectric.buildService(AppTest.TestService.class).create();
        service = controller.get();
        service.connect();
        Field f = EyeControlService.class.getDeclaredField("panels");
        f.setAccessible(true);
        panels = (PanelHost) f.get(service);
        service.startControl();
        look(1.5, 0.05f); // centers: the cursor is in the middle, 540,1170
    }

    @After
    public void tearDown() {
        controller.destroy();
    }

    private void look(double seconds, float eyesClosed) {
        for (int i = 0; i < Math.round(seconds * 30); i++) {
            FakeFace f = new FakeFace(0, 0, eyesClosed);
            service.onFace(f.x, f.y, f.blend, 480, 640, android.os.SystemClock.uptimeMillis());
            ShadowLooper.idleMainLooper();
            ShadowSystemClock.advanceBy(33, TimeUnit.MILLISECONDS);
            ShadowLooper.idleMainLooper();
        }
    }

    private void blink() {
        look(0.6, 0.9f);
        look(0.6, 0.05f);
    }

    private int gestures() {
        return shadowOf(service).getGesturesDispatched().size();
    }

    private int windows() {
        ShadowWindowManagerImpl wm = Shadow.extract(service.getSystemService(WindowManager.class));
        return wm.getViews().size();
    }

    private static WindowManager.LayoutParams params() {
        return new WindowManager.LayoutParams(10, 10, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
    }

    /** One big key; records what happened. */
    private class Fake implements PanelHost.Content {
        final float[] at;
        final boolean modal;
        final List<String> pressed = new ArrayList<>();
        boolean badLayout, badKey, badClose;
        int closed;

        Fake(boolean modal, float... at) {
            this.modal = modal;
            this.at = at;
        }

        @Override
        public Panel layout(int w, int h, float density) {
            if (badLayout) throw new IllegalStateException("layout");
            Panel p = new Panel(at[0], at[1], at[2], at[3], modal);
            p.keys.add(new Panel.Key("k", "k", at[0], at[1], at[2], at[3]));
            return p;
        }

        @Override
        public void onKey(Panel.Key key) {
            pressed.add(key.id);
            if (badKey) throw new IllegalStateException("key");
        }

        @Override
        public void onClosed() {
            closed++;
            if (badClose) throw new IllegalStateException("closed");
        }

        Fake open() {
            panels.open(this, params(), 1080, 2340);
            return this;
        }
    }

    @Test
    public void aClickOnAKeyNeverReachesTheApp() {
        for (boolean modal : new boolean[] {true, false}) {
            Fake c = new Fake(modal, 200, 900, 900, 1500).open();
            blink();
            assertEquals(List.of("k"), c.pressed);
            assertEquals("no touch may be sent to the app", 0, gestures());
        }
    }

    @Test
    public void aClickOutsideTheMenuOnlyClosesItAndTheNextOneTaps() {
        Fake c = new Fake(true, 0, 0, 200, 200).open();
        blink();
        assertEquals(1, c.closed);
        assertNull(panels.content());
        assertEquals("closing is all this blink does", 0, gestures());
        blink();
        assertEquals(1, gestures());
    }

    @Test
    public void aClickOutsideTheKeyboardGoesToTheAppAndItStaysOpen() {
        Fake c = new Fake(false, 0, 1700, 1080, 2340).open();
        blink();
        assertEquals(1, gestures());
        assertEquals(0, c.closed);
    }

    @Test
    public void stopTakesThePanelAway() {
        Fake c = new Fake(true, 200, 900, 900, 1500).open();
        service.stopControl();
        assertEquals(1, c.closed);
        assertEquals("nothing is left on the screen", 0, windows());
    }

    @Test
    public void aKeyThatFailsClosesThePanel() {
        Fake c = new Fake(true, 200, 900, 900, 1500);
        c.badKey = true;
        c.open();
        blink();
        assertNull(panels.content());
        blink();
        assertEquals("the person can go on", 1, gestures());
    }

    @Test
    public void aPanelThatCannotOpenLeavesNothingBehind() {
        Fake c = new Fake(true, 200, 900, 900, 1500);
        c.badLayout = true;
        try {
            c.open();
        } catch (RuntimeException e) {
            // even if it is reported, nothing may stay half open
        }
        assertNull(panels.content());
        blink();
        assertEquals("clicks still reach the app", 1, gestures());
    }

    @Test
    public void stopFinishesEvenIfThePanelFailsToClose() {
        Fake c = new Fake(true, 200, 900, 900, 1500);
        c.badClose = true;
        c.open();
        try {
            service.stopControl();
        } catch (RuntimeException e) {
            // what matters is what is left on the screen
        }
        assertFalse(service.isRunning());
        assertEquals("no cursor or panel is left on the screen", 0, windows());
    }
}
