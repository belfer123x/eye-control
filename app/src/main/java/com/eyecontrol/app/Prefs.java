package com.eyecontrol.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.eyecontrol.app.core.Calibrator;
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
        cfg.smoothing = p.getFloat("smoothing", 0.75f);
        cfg.blinkSeconds = p.getFloat("blink_seconds", 0.40f);
        cfg.useEyes = p.getBoolean("use_eyes", false);
        cfg.blinkClicks = p.getBoolean("blink_clicks", true);
        cfg.winkLongPress = p.getBoolean("wink_long_press", false);
        cfg.dwellClicks = p.getBoolean("dwell", false);
        cfg.faceScroll = p.getBoolean("face_scroll", true);
        cfg.snap = p.getBoolean("snap", true);
        cfg.snapStrength = p.getFloat("snap_strength", 0.6f);
        cfg.sounds = p.getBoolean("sounds", true);
        cfg.snapRadiusPx = 48 * d;
        cfg.deadZonePx = 9 * d;
        cfg.dwellRadiusPx = 24 * d;
        if (p.contains("gain_left")) {
            cfg.gains = new Calibrator.Gains(p.getFloat("gain_left", 5.5f), p.getFloat("gain_right", 5.5f),
                    p.getFloat("gain_up", 7f), p.getFloat("gain_down", 7f));
        } else {
            cfg.gains = null;
        }
    }

    public static void saveGains(Context c, Calibrator.Gains g) {
        sp(c).edit().putFloat("gain_left", g.left).putFloat("gain_right", g.right)
                .putFloat("gain_up", g.up).putFloat("gain_down", g.down).apply();
    }

    public static boolean hasGains(Context c) {
        return sp(c).contains("gain_left");
    }

    public static void put(Context c, String key, boolean v) {
        sp(c).edit().putBoolean(key, v).apply();
    }

    public static void put(Context c, String key, float v) {
        sp(c).edit().putFloat(key, v).apply();
    }
}
