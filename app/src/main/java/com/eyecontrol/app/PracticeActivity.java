package com.eyecontrol.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Insets;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.eyecontrol.app.core.Practice;

import java.util.Locale;

/**
 * A safe place to learn pointing and clicking, with numbers at the end. The rules are in
 * core/Practice; this class shows them. The service's taps arrive here as touches, like in any app.
 */
public class PracticeActivity extends Activity {
    private static final int PLAIN = 0xFFFAFAFA, GREEN = 0xFFC8E6C9;

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout frame; // its padding keeps everything off the system bars
    private Practice practice; // not null only while a round is on
    private Field field;
    private View target;
    private Button exit;
    private TextView hint;
    private boolean waiting;   // showing "press start first"

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (practice == null) return;
            EyeControlService s = EyeControlService.get();
            float[] c = s == null ? null : s.cursorAt();
            long now = SystemClock.uptimeMillis();
            if (c == null) {
                practice.hold(now);
            } else {
                int[] at = new int[2];
                field.getLocationOnScreen(at);
                if (practice.cursor(c[0] - at[0], c[1] - at[1], now)) placeTarget();
            }
            main.postDelayed(this, 100);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("תרגול");
        frame = new FrameLayout(this);
        frame.setBackgroundColor(PLAIN);
        frame.setOnApplyWindowInsetsListener((v, in) -> {
            pad(v, in);
            return in;
        });
        setContentView(frame);
    }

    @SuppressWarnings("deprecation")
    private static void pad(View v, WindowInsets in) {
        if (Build.VERSION.SDK_INT >= 30) {
            Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
        } else {
            v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        EyeControlService.setStatusListener(new EyeControlService.StatusListener() {
            @Override
            public void onStatus(String t, boolean running) {
                runOnUiThread(() -> {
                    if (!running && practice != null) showSummary("השליטה נעצרה באמצע.");
                    else if (running && waiting) start();
                    else if (practice != null) hint.setText("מצב: " + t);
                });
            }

            @Override
            public void onLive(String t) {
            }
        });
        // after the listener, which reports at once and would replace the instructions
        if (frame.getChildCount() == 0 || waiting) start();
    }

    @Override
    protected void onPause() {
        super.onPause();
        DiagnosticsView.focus(this, false);
        EyeControlService.setStatusListener(null);
        if (practice != null) showSummary(null); // a call came in: keep what we have
    }

    /** Nothing is typed here, so the test log may keep where the cursor is. */
    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        DiagnosticsView.focus(this, has);
    }

    // ------------------------------------------------------------ the three pages

    private void start() {
        EyeControlService s = EyeControlService.get();
        waiting = s == null || !s.isRunning();
        if (waiting) {
            page("תרגול", "קודם ללחוץ התחלה במסך הראשי", false);
            return;
        }
        frame.removeAllViews();
        field = new Field(this);
        field.setLayoutDirection(View.LAYOUT_DIRECTION_LTR); // places are measured from the left
        hint = text("לכוון את הסמן לעיגול, לעצום את שתי העיניים עד הצליל הקצר ולפתוח. "
                + "כאן אפשר לטעות: שום דבר לא נשלח ולא נמחק.", 15);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        hp.topMargin = dp(72);
        field.addView(hint, hp);
        target = new View(this);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xFF1565C0); // darker than the cursor, so it shows on top
        target.setBackground(circle);
        target.setContentDescription("עיגול לתרגול");
        target.setClickable(true); // so the magnet finds it, like a button in any app
        field.addView(target, new FrameLayout.LayoutParams(0, 0));
        exit = button("סיום", v -> showSummary(null));
        field.addView(exit, new FrameLayout.LayoutParams(dp(140), dp(64), Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        field.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) field.post(this::placeTarget);
        });
        practice = new Practice(SystemClock.uptimeMillis());
        frame.addView(field, new FrameLayout.LayoutParams(-1, -1));
        main.post(tick);
    }

    private void placeTarget() {
        if (practice == null || field.getWidth() == 0) return;
        practice.setArea(field.getWidth(), field.getHeight(), getResources().getDisplayMetrics().density,
                new float[] {exit.getLeft(), exit.getTop(), exit.getRight(), exit.getBottom()});
        float[] r = practice.target();
        if (r == null) {
            showSummary(null);
            return;
        }
        int size = Math.round(r[2] - r[0]);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.START);
        p.leftMargin = Math.round(r[0]);
        p.topMargin = Math.round(r[1]);
        target.setLayoutParams(p);
        exit.setText(String.format(Locale.US, "סיום\nעיגול %d מתוך %d", practice.index() + 1, Practice.TOTAL));
    }

    private void tapped(float x, float y) {
        if (practice == null) return;
        Practice.Tap t = practice.tap(x, y, SystemClock.uptimeMillis());
        if (t == Practice.Tap.IGNORED) return;
        boolean hit = t == Practice.Tap.HIT;
        hint.setText(hit ? "פגיעה!" : "כמעט. לנסות שוב");
        if (!hit) return; // the target just stays; red would mean "no face"
        Field f = field;
        f.setBackgroundColor(GREEN);
        main.postDelayed(() -> f.setBackgroundColor(PLAIN), 250);
        placeTarget();
    }

    private void showSummary(String note) {
        if (practice == null) return; // a click that was on its way when the round ended
        Practice.Summary s = practice.summary();
        practice = null;
        main.removeCallbacks(tick);
        String t = String.format(Locale.US,
                "פגיעות: %d מתוך %d\nזמן ממוצע לעיגול: %.1f שניות\n\n"
                + "הסמן הגיע לעיגול: %d מתוך %d (אחרי %.1f שניות)\n"
                + "הגיע, אבל הלחיצה לא נקלטה: %d\nלחיצות מחוץ לעיגול: %d\n"
                + "מההגעה עד הלחיצה: %.1f שניות\n\n"
                + "גדולים %d/%d, בינוניים %d/%d, קטנים %d/%d",
                s.hits, s.done, s.averageSeconds, s.reached, s.done, s.reachSeconds, s.notClicked, s.misses,
                s.clickSeconds, s.hitsBySize[0], s.doneBySize[0], s.hitsBySize[1], s.doneBySize[1],
                s.hitsBySize[2], s.doneBySize[2]);
        page(advice(s.advice), note == null ? t : note + "\n\n" + t, true);
    }

    private static String advice(Practice.Advice a) {
        switch (a) {
            case CALIBRATE: return "הסמן לא תמיד הגיע. כדאי לעשות כיול טווח הראש";
            case BLINK_SHORTER: return "הסמן הגיע, אבל הלחיצה לא נקלטה. אפשר לקצר את המצמוץ ללחיצה";
            case BLINK_LONGER: return "היו לחיצות בלי כוונה. אפשר להאריך את המצמוץ ללחיצה";
            case MAGNET: return "הלחיצות היו ממש ליד. אפשר להגדיל את חוזק המגנט";
            case FASTER: return "מדויק, אבל לאט. אפשר להגדיל קצת את הרגישות";
            case GOOD: return "הלך טוב! אין צורך לשנות הגדרות";
            default: return "הסיבוב היה קצר מדי בשביל עצה";
        }
    }

    /** A page of text with big buttons under it, all within reach of the cursor. */
    private void page(String title, String body, boolean again) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(16), dp(16), dp(16), dp(16));
        col.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        col.addView(text(title, 22));
        col.addView(text(body, 17));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(80));
        p.topMargin = dp(16);
        if (again) col.addView(button("עוד סיבוב", v -> start()), p);
        col.addView(button("חזרה", v -> finish()), p);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(col);
        frame.removeAllViews();
        frame.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    }

    // ------------------------------------------------------------ touches

    /** Gets every touch that doesn't start on the exit button, also those on the target. */
    private class Field extends FrameLayout {
        private final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        private float downX, downY;
        private boolean tap;

        Field(Context c) {
            super(c);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            return e.getActionMasked() == MotionEvent.ACTION_DOWN && !(e.getX() >= exit.getLeft()
                    && e.getX() < exit.getRight() && e.getY() >= exit.getTop() && e.getY() < exit.getBottom());
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    tap = true;
                    break;
                case MotionEvent.ACTION_MOVE: // a scroll (open mouth, eyebrows) isn't a click
                    if (Math.hypot(e.getX() - downX, e.getY() - downY) > slop) tap = false;
                    break;
                case MotionEvent.ACTION_UP:
                    if (tap && Math.hypot(e.getX() - downX, e.getY() - downY) <= slop) tapped(downX, downY);
                    tap = false;
                    break;
                default: // cancelled or a second finger
                    tap = false;
            }
            return true;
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
        t.setTextColor(0xFF212121);
        t.setGravity(Gravity.CENTER);
        t.setTextDirection(View.TEXT_DIRECTION_RTL);
        t.setPadding(dp(8), dp(4), dp(8), dp(4));
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }
}
