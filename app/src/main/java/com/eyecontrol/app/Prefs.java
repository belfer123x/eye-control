package com.eyecontrol.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.eyecontrol.app.core.Controller;

/** Saved settings, shared by the screen and the service. */
public final class Prefs {
    private Prefs() {}

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("eye_control", Context.MODE_PRIVATE);
    }

    public static void load(Context c, Controller.Config cfg) {
        SharedPreferences p = sp(c);
        float d = c.getResources().getDisplayMetrics().density;
        cfg.sensitivity = p.getFloat("sensitivity", 1.0f);
        cfg.useEyes = p.getBoolean("use_eyes", false);
        cfg.blinkClicks = p.getBoolean("blink_clicks", true);
        cfg.dwellClicks = p.getBoolean("dwell", false);
        cfg.faceScroll = p.getBoolean("face_scroll", true);
        cfg.deadZonePx = 4 * d;
        cfg.dwellRadiusPx = 24 * d;
    }

    public static void put(Context c, String key, boolean v) {
        sp(c).edit().putBoolean(key, v).apply();
    }

    public static void put(Context c, String key, float v) {
        sp(c).edit().putFloat(key, v).apply();
    }
}
