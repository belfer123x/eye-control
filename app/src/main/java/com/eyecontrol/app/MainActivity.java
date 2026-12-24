package com.eyecontrol.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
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

/**
 * The app's one screen: permissions, start/stop, settings and help.
 * Built in code (no XML layouts) to keep the project small.
 */
public class MainActivity extends Activity {
    private TextView cameraState, serviceState, runState;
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
        col.addView(text("אב טיפוס ראשון: הראש מזיז את הסמן, העיניים לוחצות.", 15));

        col.addView(header("1. הרשאות"));
        cameraState = text("", 15);
        col.addView(cameraState);
        col.addView(button("אישור מצלמה", v -> askCamera()));
        serviceState = text("", 15);
        col.addView(serviceState);
        col.addView(button("פתיחת הגדרות נגישות", v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        col.addView(text("בהגדרות: אפליקציות שהורדו > שליטה עם העיניים > להפעיל.", 13));

        col.addView(header("2. הפעלה"));
        runState = text("", 15);
        col.addView(runState);
        startStop = button("התחלה", v -> toggle());
        col.addView(startStop);
        col.addView(button("מרכוז (להסתכל ישר על מרכז המסך)", v -> {
            EyeControlService s = EyeControlService.get();
            if (s != null) s.recenter();
        }));

        col.addView(header("3. הגדרות"));
        SharedPreferences p = Prefs.sp(this);
        col.addView(text("רגישות (כמה הסמן זז על כל תזוזת ראש)", 15));
        SeekBar sens = new SeekBar(this);
        sens.setMax(100); // 0.4 .. 2.4
        sens.setProgress(Math.round((p.getFloat("sensitivity", 1f) - 0.4f) * 50));
        sens.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (user) { Prefs.put(MainActivity.this, "sensitivity", 0.4f + v / 50f); reload(); }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        col.addView(sens);
        col.addView(check("לחיצה במצמוץ ארוך", "blink_clicks", true));
        col.addView(check("לחיצה כשהסמן עומד במקום שנייה (Dwell)", "dwell", false));
        col.addView(check("פה פתוח = גלילה למטה, הרמת גבות = גלילה למעלה", "face_scroll", true));
        col.addView(check("גם העיניים מזיזות את הסמן (ניסיוני)", "use_eyes", false));

        col.addView(header("איך משתמשים"));
        col.addView(text(
                "• להזיז את הראש קצת: הסמן הולך לאותו כיוון.\n"
                + "• לעצום את שתי העיניים כחצי שנייה: לחיצה.\n"
                + "• קריצה בעין אחת: לחיצה ארוכה.\n"
                + "• לעצום עיניים 1.5 שניות: השהיה או המשך.\n"
                + "• מצמוץ רגיל לא עושה כלום.\n"
                + "• צבעי הסמן: כתום מתמרכז, כחול פועל, אפור בהשהיה, אדום לא רואה פנים.\n"
                + "• עצירה: כפתור עצירה כאן או בהתראה.", 15));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(col);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        EyeControlService.setStatusListener((t, running) -> runOnUiThread(() -> {
            runState.setText("מצב: " + t);
            startStop.setText(running ? "עצירה" : "התחלה");
        }));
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
    }

    private void refresh() {
        boolean cam = hasCamera();
        EyeControlService s = EyeControlService.get();
        cameraState.setText(cam ? "✓ מצלמה מאושרת" : "✗ צריך לאשר מצלמה");
        serviceState.setText(s != null ? "✓ שירות הנגישות פעיל" : "✗ צריך להפעיל את שירות הנגישות");
        startStop.setEnabled(cam && s != null);
        startStop.setText(s != null && s.isRunning() ? "עצירה" : "התחלה");
        if (s == null) runState.setText("מצב: ממתין להרשאות");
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

    private CheckBox check(String s, String key, boolean def) {
        CheckBox c = new CheckBox(this);
        c.setText(s);
        c.setChecked(Prefs.sp(this).getBoolean(key, def));
        c.setOnCheckedChangeListener((v, on) -> {
            Prefs.put(this, key, on);
            reload();
        });
        return c;
    }
}
