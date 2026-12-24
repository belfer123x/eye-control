package com.eyecontrol.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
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
 * Everything here should also be easy to press with the head cursor: big
 * targets, and nothing that can only be dragged.
 */
public class MainActivity extends Activity {
    private static final int ASK_RESET = 1, ASK_DELETE_CALIBRATION = 2;
    private static final int TOUCH = 56; // dp, smallest height of anything to press

    private TextView cameraState, serviceState, runState, live, restrictedHelp, clickWarning;
    private Button cameraButton, appInfo, startStop, calibrate, center, deleteCalibration;
    private LinearLayout snapStrength, dwellSeconds;
    private ScrollView scroll;

    private String status = "", liveText = "";
    private boolean night, connected, wasRunning;
    /** Android will not show the camera question again: only the settings page can help. */
    private boolean cameraBlocked;
    private long askedAt, pausedAt, rotatedAt;
    private AlertDialog dialog;
    private int asking; // which question is open, 0 = none

    /** Notices the service going on or off while this screen is open. */
    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            if (connected != (EyeControlService.get() != null)) refresh();
            scroll.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        setTheme(night ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(b);

        scroll = new ScrollView(this);
        Object[] kept = (Object[]) getLastNonConfigurationInstance(); // after a rotation
        if (kept != null) {
            status = (String) kept[0];
            liveText = (String) kept[1];
            rotatedAt = (Long) kept[2];
        }
        if (b != null) cameraBlocked = b.getBoolean("cameraBlocked");
        build();
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 35) drawBetweenBars();
        if (b != null) {
            float at = b.getFloat("scroll");
            scroll.post(() -> scroll.scrollTo(0, Math.round(at * scroll.getChildAt(0).getHeight())));
            if (b.getInt("asking") != 0) ask(b.getInt("asking"));
        }
    }

    /** Android 15 puts apps under the status and navigation bars: keep the content out of them. */
    @android.annotation.TargetApi(35)
    private void drawBetweenBars() {
        scroll.setOnApplyWindowInsetsListener((v, in) -> {
            Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        int dark = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS; // dark icons
        WindowInsetsController bars = getWindow().getInsetsController(); // only after setContentView
        if (bars != null) bars.setSystemBarsAppearance(night ? 0 : dark, dark);
    }

    /** Fills the screen from the saved settings. Called again after a reset to defaults. */
    private void build() {
        int pad = dp(16);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, pad, pad, pad);
        col.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        TextView title = text("שליטה עם העיניים", 28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);
        col.addView(text("גרסה 0.3: הראש מזיז את הסמן, העיניים לוחצות.", 18));

        col.addView(header("1. הרשאות"));
        cameraState = text("", 18);
        col.addView(cameraState);
        cameraButton = button("אישור מצלמה", v -> askCamera());
        col.addView(cameraButton);
        serviceState = text("", 18);
        col.addView(serviceState);
        col.addView(button("פתיחת הגדרות נגישות", v ->
                open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        col.addView(text("בהגדרות: אפליקציות שהורדו > שליטה עם העיניים > להפעיל.", 16));
        restrictedHelp = text("ההפעלה חסומה (\"הגדרה מוגבלת\")? קודם לנסות להפעיל פעם אחת, ואז לפתוח את דף האפליקציה,"
                + " ללחוץ על ⋮ למעלה, לאשר הגדרות מוגבלות (Allow restricted settings) ולנסות שוב.", 16);
        col.addView(restrictedHelp);
        appInfo = button("פתיחת דף האפליקציה", v -> openAppInfo());
        col.addView(appInfo);

        col.addView(header("2. הפעלה"));
        runState = text("", 18);
        col.addView(runState);
        startStop = button("התחלה", v -> toggle());
        col.addView(startStop);
        calibrate = button("כיול טווח הראש (10 שניות, פעם אחת)", v -> {
            EyeControlService s = EyeControlService.get();
            if (s != null) s.calibrate();
        });
        col.addView(calibrate);
        col.addView(text("כיול ומרכוז אפשריים אחרי \"התחלה\". בכיול מופיעות 5 נקודות: במרכז, בצדדים, למעלה ולמטה. מכוונים את האף לכל נקודה אדומה עד שהיא נהיית ירוקה.", 16));
        center = button("מרכוז (להסתכל ישר על מרכז המסך)", v -> {
            EyeControlService s = EyeControlService.get();
            if (s != null) s.recenter();
        });
        col.addView(center);
        live = text(liveText, 16);
        col.addView(live);

        col.addView(header("3. הגדרות"));
        col.addView(slider("רגישות: כמה הסמן זז על כל תזוזת ראש", Prefs.SENSITIVITY, 0.2f));
        col.addView(slider("החלקה: יותר = סמן יציב יותר אבל איטי יותר", Prefs.SMOOTHING, 0.1f));
        col.addView(check("משיכה לכפתורים קרובים (מגנט)", "snap", true));
        snapStrength = slider("חוזק המגנט", Prefs.SNAP_STRENGTH, 0.1f);
        col.addView(snapStrength);
        col.addView(check("לחיצה במצמוץ ארוך", "blink_clicks", true));
        col.addView(slider("אורך מצמוץ ללחיצה (שניות)", Prefs.BLINK_SECONDS, 0.05f));
        col.addView(check("לחיצה כשהסמן עומד במקום (Dwell)", "dwell", false));
        dwellSeconds = slider("זמן עמידה במקום עד לחיצה (שניות)", Prefs.DWELL_SECONDS, 0.2f);
        col.addView(dwellSeconds);
        clickWarning = text("⚠ אין עכשיו דרך ללחוץ. כדאי להדליק לחיצה במצמוץ או לחיצה כשהסמן עומד במקום.", 18);
        clickWarning.setTextColor(night ? 0xFFFF8A80 : 0xFFB71C1C);
        clickWarning.setTypeface(Typeface.DEFAULT_BOLD);
        clickWarning.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        col.addView(clickWarning);
        col.addView(check("קריצה = לחיצה ארוכה", "wink_long_press", false));
        col.addView(check("פה פתוח = גלילה למטה, הרמת גבות = גלילה למעלה", "face_scroll", true));
        col.addView(check("אישור בלחיצה שנייה על כפתורים רגישים (תשלום, מחיקה, שליחה, חיוג)", "confirm_risky", true));
        col.addView(check("גם העיניים מזיזות את הסמן (ניסיוני)", "use_eyes", false));
        col.addView(button("איפוס ההגדרות לברירת המחדל", v -> ask(ASK_RESET)));
        deleteCalibration = button("מחיקת הכיול", v -> ask(ASK_DELETE_CALIBRATION));
        col.addView(deleteCalibration);

        col.addView(header("איך משתמשים"));
        col.addView(text(
                "• להזיז את הראש קצת: הסמן הולך לאותו כיוון. ליד קצה המסך הוא נצמד לקצה.\n"
                + "• לעצום את שתי העיניים לאורך המצמוץ שבהגדרות: לחיצה. הטבעת הירוקה על הסמן מתמלאת.\n"
                + "• מצמוץ רגיל לא עושה כלום. הסמן קופא בזמן מצמוץ כדי שהלחיצה תהיה במקום.\n"
                + "• ליד כפתור הסמן נמשך אליו (מגנט).\n"
                + "• לעצום עיניים כשנייה וחצי ויותר: השהיה או המשך.\n"
                + "• זיהוי המצמוץ לומד את העיניים שלך בדקה הראשונה. המספרים למעלה מראים מה הוא רואה.\n"
                + "• הידית בצד ימין של המסך פותחת תפריט: חזרה, בית, לחיצה ארוכה, גרירה, מקלדת ועוד.\n"
                + "• מקלדת גדולה: ללחוץ על המקום שבו רוצים לכתוב, ואז ידית > מקלדת.\n"
                + "• טבעת אדומה = כפתור רגיש: ללחוץ שוב כדי לאשר.\n"
                + "• מרכוז ועצירה גם מההתראה למעלה.\n"
                + "• צבעי הסמן: כתום מתמרכז, כחול פועל, אפור בהשהיה, אדום לא רואה פנים.", 18));

        scroll.removeAllViews();
        scroll.addView(col);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        String kept = status;
        EyeControlService.setStatusListener(new EyeControlService.StatusListener() {
            @Override
            public void onStatus(String t, boolean running) {
                runOnUiThread(() -> {
                    // "no face" comes with every camera frame: nothing new, nothing to redraw
                    if (t.equals(status) && running == wasRunning
                            && connected == (EyeControlService.get() != null)) return;
                    status = t;
                    if (!running) showLive("");
                    refresh();
                });
            }

            @Override
            public void onLive(String t) {
                runOnUiThread(() -> showLive(t));
            }
        });
        // The service answers with a general "running"; after a rotation keep the exact words.
        if (rotatedAt != 0 && SystemClock.uptimeMillis() - rotatedAt < 3000 && !kept.isEmpty()) status = kept;
        rotatedAt = 0;
        refresh();
        scroll.removeCallbacks(watch);
        scroll.postDelayed(watch, 1000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        pausedAt = SystemClock.uptimeMillis();
        EyeControlService.setStatusListener(null);
        scroll.removeCallbacks(watch);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putFloat("scroll", scroll.getScrollY() / (float) Math.max(1, scroll.getChildAt(0).getHeight()));
        out.putInt("asking", asking);
        out.putBoolean("cameraBlocked", cameraBlocked);
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return new Object[] {status, liveText, pausedAt};
    }

    @Override
    protected void onDestroy() {
        if (dialog != null) dialog.dismiss();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (results.length > 0) {
            boolean before = cameraBlocked;
            cameraBlocked = !hasCamera() && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
            // Answered at once = Android showed no question, so go to the settings page right away.
            if (cameraBlocked && (before || SystemClock.uptimeMillis() - askedAt < 500)) openAppInfo();
        }
        refresh();
    }

    /** Shows the current permissions, service and options. Safe to call at any time. */
    private void refresh() {
        boolean cam = hasCamera();
        EyeControlService s = EyeControlService.get();
        connected = s != null;
        boolean running = wasRunning = connected && s.isRunning();
        if (cam) cameraBlocked = false;
        cameraState.setText(cam ? "✓ מצלמה מאושרת" : cameraBlocked
                ? "✗ המצלמה חסומה. לאישור: דף האפליקציה > הרשאות > מצלמה > לאשר"
                : "✗ צריך לאשר מצלמה");
        cameraButton.setText(cameraBlocked ? "פתיחת דף האפליקציה לאישור מצלמה" : "אישור מצלמה");
        cameraButton.setVisibility(cam ? View.GONE : View.VISIBLE);
        serviceState.setText(connected ? "✓ שירות הנגישות פעיל" : "✗ צריך להפעיל את שירות הנגישות");
        // Android 13+ blocks accessibility for apps installed from a file until this is allowed.
        int restricted = !connected && Build.VERSION.SDK_INT >= 33 ? View.VISIBLE : View.GONE;
        restrictedHelp.setVisibility(restricted);
        appInfo.setVisibility(restricted);

        runState.setText("מצב: " + (cam && connected ? status : "ממתין להרשאות"));
        startStop.setEnabled(running || (cam && connected));
        startStop.setText(running ? "עצירה" : "התחלה");
        calibrate.setEnabled(running);
        center.setEnabled(running);

        boolean dwell = Prefs.flag(Prefs.sp(this), "dwell", false);
        enable(snapStrength, Prefs.flag(Prefs.sp(this), "snap", true));
        enable(dwellSeconds, dwell);
        clickWarning.setVisibility(dwell || Prefs.flag(Prefs.sp(this), "blink_clicks", true)
                ? View.GONE : View.VISIBLE);
        deleteCalibration.setEnabled(Prefs.hasGains(this));
    }

    private void showLive(String t) {
        liveText = t;
        live.setText(t);
    }

    private void toggle() {
        EyeControlService s = EyeControlService.get();
        if (s != null) {
            if (s.isRunning()) s.stopControl();
            else s.startControl();
        }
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
        askedAt = SystemClock.uptimeMillis();
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[] {Manifest.permission.CAMERA,
                    Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else {
            requestPermissions(new String[] {Manifest.permission.CAMERA}, 1);
        }
    }

    private void openAppInfo() {
        open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null)));
    }

    /** Opens a settings page. Some phones lack a page: then the main settings, then a message. */
    private void open(Intent page) {
        for (Intent i : new Intent[] {page, new Intent(Settings.ACTION_SETTINGS)}) {
            try {
                startActivity(i);
                return;
            } catch (ActivityNotFoundException | SecurityException e) {
                // try the next one
            }
        }
        toast("אי אפשר לפתוח את ההגדרות מכאן. צריך לפתוח את הגדרות הטלפון ידנית.");
    }

    /** A yes/no question before something that cannot be undone. Stays open over a rotation. */
    private void ask(int what) {
        if (dialog != null) dialog.dismiss();
        boolean reset = what == ASK_RESET;
        asking = what;
        dialog = new AlertDialog.Builder(this)
                .setTitle(reset ? "לאפס את ההגדרות?" : "למחוק את הכיול?")
                .setMessage(reset ? "כל ההגדרות יחזרו לברירת המחדל. הכיול יישאר."
                        : "הסמן יחזור לטווח הרגיל, עד לכיול חדש. ההגדרות יישארו.")
                .setPositiveButton(reset ? "איפוס" : "מחיקה", (d, w) -> {
                    asking = 0;
                    if (reset) resetSettings();
                    else deleteCalibration();
                })
                .setNegativeButton("ביטול", (d, w) -> asking = 0)
                .setOnCancelListener(d -> asking = 0)
                .create();
        dialog.show();
        dialog.getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        for (int which : new int[] {AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE}) {
            Button b = dialog.getButton(which);
            b.setMinHeight(dp(TOUCH));
            b.setMinWidth(dp(96));
            b.setTextSize(18);
        }
    }

    private void resetSettings() {
        Prefs.reset(this);
        reload();
        int y = scroll.getScrollY();
        build();
        scroll.post(() -> scroll.scrollTo(0, y));
        toast("ההגדרות אופסו");
    }

    private void deleteCalibration() {
        Prefs.deleteGains(this);
        EyeControlService s = EyeControlService.get();
        toast(s != null && s.isRunning() ? "הכיול נמחק. השינוי יחול בהפעלה הבאה." : "הכיול נמחק");
        refresh();
    }

    // ------------------------------------------------------------ small UI helpers

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private TextView header(String s) {
        TextView t = text(s, 22);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(18), 0, dp(4));
        if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(18);
        b.setAllCaps(false);
        b.setMinHeight(dp(TOUCH + 8)); // the button's own background leaves a small margin inside
        b.setOnClickListener(l);
        return b;
    }

    /** A labeled slider for a number setting, with − and + buttons that move it by step. */
    private LinearLayout slider(String label, Prefs.Num n, float step) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView t = text("", 18);
        box.addView(t);

        // The bar counts hundredths above the lowest value.
        SeekBar bar = new SeekBar(this);
        bar.setMax(Math.round((n.hi - n.lo) * 100));
        bar.setContentDescription(label);
        bar.setProgress(Math.round((n.get(Prefs.sp(this)) - n.lo) * 100));
        showValue(t, bar, label, n);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {
                showValue(t, bar, label, n);
                Prefs.put(MainActivity.this, n.key, value(bar, n));
                reload();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });

        int st = Math.round(step * 100);
        Button less = button("−", v -> bar.setProgress(((bar.getProgress() + st - 1) / st - 1) * st));
        less.setContentDescription("פחות. " + label);
        Button more = button("+", v -> bar.setProgress((bar.getProgress() / st + 1) * st));
        more.setContentDescription("יותר. " + label);

        LinearLayout row = new LinearLayout(this);
        for (Button b : new Button[] {less, more}) {
            b.setTextSize(26);
            b.setLayoutParams(new LinearLayout.LayoutParams(dp(72), dp(TOUCH + 8)));
        }
        row.addView(less);
        row.addView(bar, new LinearLayout.LayoutParams(0, dp(TOUCH + 8), 1));
        row.addView(more);
        box.addView(row);
        return box;
    }

    private static float value(SeekBar bar, Prefs.Num n) {
        return n.lo + bar.getProgress() / 100f;
    }

    private static void showValue(TextView t, SeekBar bar, String label, Prefs.Num n) {
        String v = String.format(java.util.Locale.US, "%.2f", value(bar, n));
        t.setText(label + ": " + v);
        if (Build.VERSION.SDK_INT >= 30) bar.setStateDescription(v);
    }

    /** Turns everything inside a slider box on or off. */
    private static void enable(ViewGroup g, boolean on) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i);
            v.setEnabled(on);
            if (v instanceof ViewGroup) enable((ViewGroup) v, on);
        }
    }

    private CheckBox check(String s, String key, boolean def) {
        CheckBox c = new CheckBox(this);
        c.setText(s);
        c.setTextSize(18);
        c.setMinHeight(dp(TOUCH));
        c.setChecked(Prefs.flag(Prefs.sp(this), key, def));
        c.setOnCheckedChangeListener((v, on) -> {
            Prefs.put(this, key, on);
            reload();
            refresh();
        });
        return c;
    }
}
