package com.eyecontrol.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

/** The main screen and the cursor's drawing, on a simulated Android. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ScreenTest {
    private static Button button(View v, String start) {
        if (v instanceof Button && ((Button) v).getText().toString().startsWith(start)) return (Button) v;
        if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                Button b = button(((ViewGroup) v).getChildAt(i), start);
                if (b != null) return b;
            }
        }
        return null;
    }

    private static Button button(Activity a, String start) {
        return button(a.findViewById(android.R.id.content), start);
    }

    @Test
    public void calibrateAndCenterSayWhatIsMissing() {
        Activity a = Robolectric.setupActivity(MainActivity.class);
        button(a, "כיול").performClick();
        assertEquals("קודם צריך להפעיל את שירות הנגישות", ShadowToast.getTextOfLatestToast());
        ShadowToast.reset();
        button(a, "מרכוז").performClick();
        assertEquals("קודם צריך להפעיל את שירות הנגישות", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void cameraRefusedForGoodOpensTheAppsSettings() {
        MainActivity a = Robolectric.setupActivity(MainActivity.class);
        a.onRequestPermissionsResult(1, new String[] {Manifest.permission.CAMERA},
                new int[] {PackageManager.PERMISSION_DENIED});
        Intent i = shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity();
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, i.getAction());
        assertEquals("package:" + a.getPackageName(), i.getDataString());
    }

    @Test
    public void lastStepOfTheCalibrationDotIsDrawn() {
        CursorView v = new CursorView(RuntimeEnvironment.getApplication());
        v.set(CursorView.State.TARGET, 0.985f);
        shadowOf(v).clearWasInvalidated();
        v.set(CursorView.State.TARGET, 1f); // green from here on
        assertTrue(shadowOf(v).wasInvalidated());
        shadowOf(v).clearWasInvalidated();
        v.set(CursorView.State.TARGET, 1f);
        assertFalse(shadowOf(v).wasInvalidated());
    }
}
