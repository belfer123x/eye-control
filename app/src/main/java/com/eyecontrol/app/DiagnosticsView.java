package com.eyecontrol.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import com.eyecontrol.app.core.Controller;
import com.eyecontrol.app.core.Recording;

import java.io.File;
import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.util.Map;

/**
 * The test log (core/Recording) on the main screen: start, stop, share, delete.
 * The log stays in memory. A file is written only when the person shares it.
 * Everything here runs on the main thread.
 */
@SuppressWarnings("ViewConstructor") // built in code only
public class DiagnosticsView extends LinearLayout {
    static Recording log = new Recording();
    private static View sign; // shown over every app while the log is on
    private static WindowManager wm;
    /** The one of our own screens that has the focus, or null. Only then may the log keep positions (see Recording). */
    static Object ownScreen;

    private final TextView state;
    private final Button toggle;
    private String message = "";

    // ------------------------------------------------------------ called by the service

    static boolean isOn() {
        return sign != null;
    }

    static void start(Context c, WindowManager windows, WindowManager.LayoutParams p) {
        stop();
        log = new Recording();
        TextView v = new TextView(c);
        v.setText("● יומן הבדיקה פועל");
        v.setTextColor(Color.WHITE);
        v.setBackgroundColor(0xCCB00020);
        v.setPadding(16, 4, 16, 4);
        p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        p.y = Math.round(32 * c.getResources().getDisplayMetrics().density);
        windows.addView(v, p);
        wm = windows;
        sign = v;
    }

    static void stop() {
        if (sign == null) return;
        try {
            wm.removeView(sign);
        } catch (Exception ignored) {
            // the window is already gone
        }
        sign = null;
    }

    /** @param keyboard a keyboard of ours may be open: where the cursor is would tell what is typed */
    static void frame(long timeMs, float[] x, float[] y, Map<String, Float> blend, int[] screen,
                      Controller.Config config, Controller c, Controller.Output o, boolean keyboard) {
        if (isOn()) log.frame(timeMs / 1000.0, x, y, blend, screen[0], screen[1], ownScreen != null && !keyboard, config,
                c.blink.levels(), o, SystemClock.uptimeMillis() - timeMs);
    }

    static void noFace(long timeMs, int[] screen) {
        if (isOn()) log.noFace(timeMs / 1000.0, screen[0], screen[1]);
    }

    static void command(double t, String what) {
        if (isOn()) log.command(t, what);
    }

    /** From each of our screens. Older Androids tell the new screen first, and only then the one that lost the focus. */
    static void focus(Object screen, boolean has) {
        if (has) ownScreen = screen;
        else if (ownScreen == screen) ownScreen = null;
    }

    // ------------------------------------------------------------ on the main screen

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            showState();
            removeCallbacks(this);
            postDelayed(this, 1000);
        }
    };

    public DiagnosticsView(Activity a) {
        super(a);
        setOrientation(VERTICAL);
        state = new TextView(a);
        state.setTextColor(0xFFB00020);
        toggle = button("", v -> {
            EyeControlService s = EyeControlService.get();
            message = "";
            if (isOn()) stop();
            else if (s == null || !s.startLog()) message = "קודם ללחוץ התחלה למעלה";
            showState();
        });
        addView(toggle);
        addView(state);
        addView(button("שיתוף היומן", v -> share(a)));
        addView(button("מחיקת היומן", v -> {
            stop();
            log = new Recording();
            file().delete();
            message = "היומן נמחק";
            showState();
        }));
        TextView help = new TextView(a);
        help.setText("עוזר לכוונן את האפליקציה אחרי ניסיון ראשון. נשמר רק בטלפון, ויוצא ממנו רק אם בוחרים לשתף."
                + " נשמרות 20 הדקות האחרונות. מקום הסמן נשמר רק במסך הזה ובתרגול, ולא באפליקציות אחרות.");
        addView(help);
        showState();
    }

    private void showState() {
        int s = (int) log.seconds();
        toggle.setText(isOn() ? "עצירת יומן הבדיקה" : "התחלת יומן בדיקה (מספרים בלבד, בלי תמונות)");
        state.setText((isOn() ? "● יומן הבדיקה פועל" : log.isEmpty() ? "" : "היומן נעצר")
                + (log.isEmpty() ? "" : ": " + s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60)
                + (message.isEmpty() ? "" : "\n" + message));
    }

    private Button button(String s, OnClickListener l) {
        Button b = new Button(getContext());
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private File file() {
        return new File(new File(getContext().getCacheDir(), "diagnostics"), "eye-control-log.txt");
    }

    private void share(Activity a) {
        message = "";
        if (log.isEmpty()) {
            message = "היומן ריק. קודם להדליק אותו ולהשתמש בסמן כמה דקות";
        } else {
            try {
                File f = file();
                f.getParentFile().mkdirs();
                try (Writer w = Files.newBufferedWriter(f.toPath())) { // UTF-8
                    log.writeTo(w);
                }
                Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".files", f);
                Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                a.startActivity(Intent.createChooser(send, "שיתוף היומן"));
            } catch (IOException | RuntimeException e) {
                message = "לא הצלחתי לשמור את היומן";
            }
        }
        showState();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        tick.run();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        focus(this, false);
        super.onDetachedFromWindow();
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        focus(this, has);
    }
}
