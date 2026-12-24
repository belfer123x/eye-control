package com.eyecontrol.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The app's one screen: permissions, start/stop, settings and help.
 * Built in code (no XML layouts) to keep the project small.
 */
public class MainActivity extends Activity {
    private TextView cameraState, serviceState, restricted, runState, live;
    private Button startStop;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pad = dp(16);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, pad, pad, pad);
        col.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        TextView title = text("שליטה עם העיניים", 24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);
        col.addView(text("גרסה 0.3: הראש מזיז את הסמן, העיניים לוחצות.", 15));

        col.addView(header("1. הרשאות"));
        cameraState = text("", 15);
        col.addView(cameraState);
        col.addView(button("אישור מצלמה", v -> askCamera()));
        serviceState = text("", 15);
        col.addView(serviceState);
        col.addView(button("פתיחת הגדרות נגישות", v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        col.addView(text("בהגדרות: אפליקציות שהורדת > שליטה עם העיניים > להפעיל.", 13));
        restricted = text("אם מופיע \"הגדרה מוגבלת\": לסגור את ההודעה, ואז הגדרות > אפליקציות > שליטה עם העיניים > ⋮ > \"הרשאה להגדרות מוגבלות\", ולנסות שוב.", 13);
        col.addView(restricted);
        // Xiaomi's own background limits may stop the app and switch its service off.
        if ("Xiaomi".equalsIgnoreCase(Build.MANUFACTURER)) { // Redmi and POCO too
            col.addView(text("בטלפון Xiaomi, Redmi או POCO השליטה עלולה להיעצר מעצמה. כדי למנוע את זה: להפעיל \"הפעלה אוטומטית\" (Autostart), לבחור בחיסכון בסוללה \"ללא הגבלות\" (No restrictions), ולנעול את האפליקציה במסך האפליקציות האחרונות.", 13));
            col.addView(button("פתיחת הגדרות האפליקציה", v -> openAppSettings()));
        }

        col.addView(header("2. הפעלה"));
        runState = text("", 15);
        col.addView(runState);
        startStop = button("התחלה", v -> toggle());
        col.addView(startStop);
        col.addView(button("כיול טווח הראש (10 שניות, פעם אחת)", v -> {
            EyeControlService s = runningService();
            if (s != null) s.calibrate();
        }));
        col.addView(text("בכיול מופיעות 5 נקודות: במרכז, בצדדים, למעלה ולמטה. מכוונים את האף לכל נקודה אדומה עד שהיא נהיית ירוקה.", 13));
        col.addView(button("מרכוז (להסתכל ישר על מרכז המסך)", v -> {
            EyeControlService s = runningService();
            if (s != null) s.recenter();
        }));
        col.addView(button("תרגול", v -> startActivity(new Intent(this, PracticeActivity.class))));
        live = text("", 13);
        col.addView(live);

        col.addView(header("3. הגדרות"));
        col.addView(slider("רגישות: כמה הסמן זז על כל תזוזת ראש", "sensitivity", 1.0f, 0.4f, 2.4f));
        col.addView(slider("החלקה: יותר = סמן יציב יותר אבל איטי יותר", "smoothing", 0.75f, 0f, 1f));
        col.addView(slider("אורך מצמוץ ללחיצה (שניות)", "blink_seconds", 0.40f, 0.25f, 1.0f));
        col.addView(check("משיכה לכפתורים קרובים (מגנט)", "snap", true));
        col.addView(slider("חוזק המגנט", "snap_strength", 0.6f, 0.1f, 1f));
        col.addView(check("לחיצה במצמוץ ארוך", "blink_clicks", true));
        col.addView(check("קריצה = לחיצה ארוכה", "wink_long_press", false));
        col.addView(check("לחיצה כשהסמן עומד במקום שנייה (Dwell)", "dwell", false));
        col.addView(check("פה פתוח = גלילה למטה, הרמת גבות = גלילה למעלה", "face_scroll", true));
        col.addView(check("גם העיניים מזיזות את הסמן (ניסיוני)", "use_eyes", false));
        col.addView(check("צליל קצר כשאפשר לפקוח עיניים, וגם בהשהיה ובהמשך", "sounds", true));

        col.addView(header("יומן בדיקה"));
        col.addView(new DiagnosticsView(this));

        col.addView(header("איך משתמשים"));
        col.addView(text(
                "• להזיז את הראש קצת: הסמן הולך לאותו כיוון. ליד קצה המסך הוא נצמד לקצה.\n"
                + "• לעצום את שתי העיניים עד הצליל הקצר (קצת יותר מחצי שנייה) ולפתוח: לחיצה.\n"
                + "• מצמוץ רגיל לא עושה כלום. הסמן קופא בזמן מצמוץ כדי שהלחיצה תהיה במקום.\n"
                + "• ליד כפתור הסמן נמשך אליו (מגנט).\n"
                + "• לעצום עיניים כשנייה וחצי ויותר: השהיה או המשך.\n"
                + "• זיהוי המצמוץ לומד את העיניים שלך בדקה הראשונה. המספרים למעלה מראים מה הוא רואה.\n"
                + "• מרכוז ועצירה גם מההתראה למעלה.\n"
                + "• צבעי הסמן: כתום מתמרכז, כחול פועל, אפור בהשהיה, אדום לא רואה פנים.", 15));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(col);
        scroll.setFitsSystemWindows(true); // Android 15 draws under the system bars
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        EyeControlService.setStatusListener(new EyeControlService.StatusListener() {
            @Override
            public void onStatus(String t, boolean running) {
                runOnUiThread(() -> {
                    refresh(); // the service may have connected or gone while this screen was open
                    if (EyeControlService.get() == null) return;
                    runState.setText("מצב: " + t);
                    if (!running) live.setText("");
                });
            }

            @Override
            public void onLive(String t) {
                runOnUiThread(() -> live.setText(t));
            }
        });
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        EyeControlService.setStatusListener(null);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        refresh();
        // After two refusals Android answers "no" without asking, and the button seemed dead.
        if (perms.length > 0 && !hasCamera()
                && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            say("לאישור המצלמה: הרשאות > מצלמה > לאשר");
            openAppSettings();
        }
    }

    private void refresh() {
        boolean cam = hasCamera();
        EyeControlService s = EyeControlService.get();
        cameraState.setText(cam ? "✓ מצלמה מאושרת" : "✗ צריך לאשר מצלמה");
        serviceState.setText(s != null ? "✓ שירות הנגישות פעיל" : "✗ צריך להפעיל את שירות הנגישות");
        restricted.setVisibility(s == null && Build.VERSION.SDK_INT >= 33 ? View.VISIBLE : View.GONE);
        startStop.setEnabled(cam && s != null);
        startStop.setText(s != null && s.isRunning() ? "עצירה" : "התחלה");
        if (s == null) runState.setText("מצב: ממתין להרשאות");
    }

    /** The service while control runs, or null after saying what is missing. */
    private EyeControlService runningService() {
        EyeControlService s = EyeControlService.get();
        if (s != null && s.isRunning()) return s;
        say(s == null ? "קודם צריך להפעיל את שירות הנגישות" : "קודם צריך ללחוץ \"התחלה\"");
        return null;
    }

    private void openAppSettings() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null)));
    }

    private void say(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private void toggle() {
        EyeControlService s = EyeControlService.get();
        if (s == null) return;
        if (s.isRunning()) s.stopControl();
        else s.startControl();
        refresh();
    }

    private void reload() {
        EyeControlService s = EyeControlService.get();
        if (s != null) s.reloadSettings();
    }

    private boolean hasCamera() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void askCamera() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[] {Manifest.permission.CAMERA,
                    Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else {
            requestPermissions(new String[] {Manifest.permission.CAMERA}, 1);
        }
    }

    // ------------------------------------------------------------ small UI helpers

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private TextView header(String s) {
        TextView t = text(s, 18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(18), 0, dp(4));
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    /** A labeled slider for a float setting between lo and hi. */
    private LinearLayout slider(String label, String key, float def, float lo, float hi) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView t = text("", 15);
        box.addView(t);
        SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        float now = Prefs.sp(this).getFloat(key, def);
        bar.setProgress(Math.round((now - lo) / (hi - lo) * 100));
        t.setText(label + ": " + String.format(java.util.Locale.US, "%.2f", now));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {
                float val = lo + (hi - lo) * v / 100f;
                t.setText(label + ": " + String.format(java.util.Locale.US, "%.2f", val));
                if (user) { Prefs.put(MainActivity.this, key, val); reload(); }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(bar);
        return box;
    }

    /** With both blink and dwell clicks off, only a hand could switch one of them on again. */
    private boolean isLastWayToClick(String key) {
        if (key.equals("blink_clicks")) return !Prefs.sp(this).getBoolean("dwell", false);
        if (key.equals("dwell")) return !Prefs.sp(this).getBoolean("blink_clicks", true);
        return false;
    }

    private CheckBox check(String s, String key, boolean def) {
        CheckBox c = new CheckBox(this);
        c.setText(s);
        c.setChecked(Prefs.sp(this).getBoolean(key, def));
        c.setOnCheckedChangeListener((v, on) -> {
            if (!on && isLastWayToClick(key)) {
                v.setChecked(true); // calls this listener again, which changes nothing
                say("צריך להשאיר לפחות דרך אחת ללחוץ: מצמוץ ארוך או עמידה במקום");
                return;
            }
            Prefs.put(this, key, on);
            reload();
        });
        return c;
    }
}
