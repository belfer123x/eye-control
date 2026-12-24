package com.eyecontrol.app;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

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

/** The practice screen with real touch events, as the service's taps arrive. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 34}, qualifiers = "w360dp-h780dp-port-xxhdpi")
public class PracticeScreenTest {
    private ServiceController<AppTest.TestService> controller;
    private PracticeActivity screen;

    @Before
    public void setUp() {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA,
                app.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        controller = Robolectric.buildService(AppTest.TestService.class).create();
        controller.get().connect();
    }

    @After
    public void tearDown() {
        EyeControlService.setStatusListener(null);
        controller.destroy();
    }

    @Test
    public void withoutControlItSaysWhatToDo() {
        open();
        assertNotNull(find("קודם ללחוץ התחלה"));
        tap(find("חזרה"));
        assertTrue(screen.isFinishing());
    }

    @Test
    public void aWholeRoundEndsWithTheNumbers() {
        controller.get().startControl();
        open();
        assertNotNull("instructions", find("כאן אפשר לטעות"));
        for (int i = 1; i <= 15; i++) {
            assertNotNull("target " + i, find("עיגול " + i + " מתוך 15"));
            tap(target());
        }
        assertNotNull(find("פגיעות: 15 מתוך 15"));
        tap(find("עוד סיבוב"));
        assertNotNull(find("עיגול 1 מתוך 15"));
    }

    @Test
    public void stoppingHalfwayKeepsTheNumbers() {
        controller.get().startControl();
        open();
        tap(target());
        View root = screen.findViewById(android.R.id.content);
        touch(5, root.getHeight() / 2f, 5, root.getHeight() / 2f);                          // a miss
        touch(root.getWidth() / 2f, root.getHeight() * .7f, root.getWidth() / 2f, 400); // a scroll
        tap(find("סיום"));
        assertNotNull(find("פגיעות: 1 מתוך 1"));
        assertNotNull(find("לחיצות מחוץ לעיגול: 1"));
        assertFalse(screen.isFinishing());
        tap(find("חזרה"));
        assertTrue(screen.isFinishing());
    }

    @Test
    public void controlStoppedInTheMiddleShowsTheNumbers() {
        controller.get().startControl();
        open();
        tap(target());
        controller.get().stopControl();
        ShadowLooper.idleMainLooper();
        assertNotNull(find("השליטה נעצרה באמצע"));
    }

    @Test
    public void exitPressedJustAsTheRoundEndsIsHarmless() {
        controller.get().startControl();
        open();
        View exit = find("סיום");
        controller.get().stopControl();
        exit.performClick();
        assertNotNull(find("השליטה נעצרה באמצע"));
    }

    private void open() {
        screen = Robolectric.buildActivity(PracticeActivity.class).setup().get();
        ShadowLooper.idleMainLooper();
    }

    private void tap(View v) {
        int[] at = new int[2];
        v.getLocationInWindow(at);
        float x = at[0] + v.getWidth() / 2f, y = at[1] + v.getHeight() / 2f;
        touch(x, y, x, y);
    }

    private void touch(float x1, float y1, float x2, float y2) {
        long t = SystemClock.uptimeMillis();
        View root = screen.getWindow().getDecorView();
        root.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x1, y1, 0));
        root.dispatchTouchEvent(MotionEvent.obtain(t, t + 30, MotionEvent.ACTION_MOVE, x2, y2, 0));
        root.dispatchTouchEvent(MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, x2, y2, 0));
        ShadowLooper.idleMainLooper();
    }

    private View target() {
        return find(screen.getWindow().getDecorView(), null);
    }

    private View find(String text) {
        return find(screen.getWindow().getDecorView(), text);
    }

    /** The first view with this text in it, or the practice target when text is null. */
    private static View find(View v, String text) {
        if (text == null ? "עיגול לתרגול".contentEquals(String.valueOf(v.getContentDescription()))
                : v instanceof TextView && ((TextView) v).getText().toString().contains(text)) return v;
        if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                View f = find(((ViewGroup) v).getChildAt(i), text);
                if (f != null) return f;
            }
        }
        return null;
    }
}
