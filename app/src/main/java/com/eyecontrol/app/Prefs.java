package com.eyecontrol.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.eyecontrol.app.core.Calibrator;
import com.eyecontrol.app.core.Controller;

/** Saved settings, shared by the screen and the service. */
public final class Prefs {
    private Prefs() {}

    /** A number setting: key, default and limits. Used by its slider and when loading. */
    static final class Num {
        final String key;
        final float def, lo, hi;

        Num(String key, float def, float lo, float hi) {
            this.key = key;
            this.def = def;
            this.lo = lo;
            this.hi = hi;
        }

        /** The saved value, always inside the limits; the default if it is missing or damaged. */
        float get(SharedPreferences p) {
            float v = raw(p, key, def);
            return Float.isNaN(v) ? def : Math.max(lo, Math.min(hi, v));
        }
    }

    static final Num SENSITIVITY = new Num("sensitivity", 1.0f, 0.4f, 2.4f);
    static final Num SMOOTHING = new Num("smoothing", 0.5f, 0f, 1f);
    static final Num BLINK_SECONDS = new Num("blink_seconds", 0.40f, 0.25f, 1.0f);
    static final Num SNAP_STRENGTH = new Num("snap_strength", 0.6f, 0.1f, 1f);
    static final Num DWELL_SECONDS = new Num("dwell_seconds", 1.2f, 0.6f, 3.0f);

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("eye_control", Context.MODE_PRIVATE);
    }

    public static void load(Context c, Controller.Config cfg) {
        load(sp(c), c.getResources().getDisplayMetrics().density, cfg);
    }

    static void load(SharedPreferences p, float d, Controller.Config cfg) {
        cfg.sensitivity = SENSITIVITY.get(p);
        cfg.smoothing = SMOOTHING.get(p);
        cfg.blinkSeconds = BLINK_SECONDS.get(p);
        cfg.useEyes = flag(p, "use_eyes", false);
        cfg.blinkClicks = flag(p, "blink_clicks", true);
        cfg.winkLongPress = flag(p, "wink_long_press", false);
        cfg.dwellClicks = flag(p, "dwell", false);
        cfg.dwellSeconds = DWELL_SECONDS.get(p);
        cfg.faceScroll = flag(p, "face_scroll", true);
        cfg.snap = flag(p, "snap", true);
        cfg.snapStrength = SNAP_STRENGTH.get(p);
        cfg.snapRadiusPx = 48 * d;
        cfg.deadZonePx = 6 * d;
        cfg.dwellRadiusPx = 24 * d;
        cfg.gains = gains(p);
    }

    /** The saved calibration, or null if there is none or any of its numbers makes no sense. */
    private static Calibrator.Gains gains(SharedPreferences p) {
        float l = raw(p, "gain_left", 0), r = raw(p, "gain_right", 0);
        float u = raw(p, "gain_up", 0), d = raw(p, "gain_down", 0);
        return usable(l) && usable(r) && usable(u) && usable(d) ? new Calibrator.Gains(l, r, u, d) : null;
    }

    /** Far wider than real gains (about 1..35). Zero, negative and NaN would freeze or flip the cursor. */
    private static boolean usable(float gain) {
        return gain >= 0.1f && gain <= 100f;
    }

    private static float raw(SharedPreferences p, String key, float def) {
        try {
            return p.getFloat(key, def);
        } catch (ClassCastException e) { // saved as another type
            return def;
        }
    }

    static boolean flag(SharedPreferences p, String key, boolean def) {
        try {
            return p.getBoolean(key, def);
        } catch (ClassCastException e) {
            return def;
        }
    }

    public static void saveGains(Context c, Calibrator.Gains g) {
        sp(c).edit().putFloat("gain_left", g.left).putFloat("gain_right", g.right)
                .putFloat("gain_up", g.up).putFloat("gain_down", g.down).apply();
    }

    public static boolean hasGains(Context c) {
        return gains(sp(c)) != null;
    }

    public static void deleteGains(Context c) {
        sp(c).edit().remove("gain_left").remove("gain_right").remove("gain_up").remove("gain_down").apply();
    }

    /** All settings back to their defaults. The calibration stays. */
    public static void reset(Context c) {
        reset(sp(c));
    }

    static void reset(SharedPreferences p) {
        SharedPreferences.Editor e = p.edit();
        for (String key : p.getAll().keySet()) {
            if (!key.startsWith("gain_")) e.remove(key);
        }
        e.apply();
    }

    public static void put(Context c, String key, boolean v) {
        sp(c).edit().putBoolean(key, v).apply();
    }

    public static void put(Context c, String key, float v) {
        sp(c).edit().putFloat(key, v).apply();
    }
}
