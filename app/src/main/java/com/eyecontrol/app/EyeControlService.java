package com.eyecontrol.app;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;

import com.eyecontrol.app.core.Controller;

import java.util.Map;

/**
 * The part that controls the phone. Android lets only an accessibility
 * service draw over other apps' screens AND tap/swipe in them
 * (dispatchGesture), so everything runs here.
 *
 * Start/stop comes from MainActivity (so the app is on screen when the camera
 * starts, which Android requires).
 */
public class EyeControlService extends AccessibilityService implements LifecycleOwner, FaceTracker.Listener {

    public interface StatusListener {
        void onStatus(String text, boolean running);
    }

    private static final String CHANNEL = "eye_control";
    private static final int NOTIFICATION_ID = 1;
    private static final String ACTION_STOP = "com.eyecontrol.app.STOP";

    private static volatile EyeControlService instance;
    private static StatusListener statusListener;

    private final LifecycleRegistry lifecycle = new LifecycleRegistry(this);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Controller.Config config = new Controller.Config();
    private Controller controller;
    private FaceTracker tracker;
    private WindowManager wm;
    private CursorView cursor;
    private WindowManager.LayoutParams cursorParams;
    private int cursorSize;
    private boolean running;
    private long lastFaceMs;

    private final BroadcastReceiver stopReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            stopControl();
        }
    };

    // ------------------------------------------------------------ access from MainActivity

    public static EyeControlService get() {
        return instance;
    }

    public static void setStatusListener(StatusListener l) {
        statusListener = l;
        EyeControlService s = instance;
        if (s != null) s.status(s.running ? "פועל" : "מוכן");
    }

    public boolean isRunning() {
        return running;
    }

    // ------------------------------------------------------------ service lifecycle

    @Override
    public void onCreate() {
        super.onCreate();
        lifecycle.setCurrentState(Lifecycle.State.CREATED);
    }

    @Override
    protected void onServiceConnected() {
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        ContextCompat.registerReceiver(this, stopReceiver, new IntentFilter(ACTION_STOP),
                ContextCompat.RECEIVER_NOT_EXPORTED);
        status("מוכן");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Not needed: we only draw a cursor and perform gestures.
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        stopControl();
        try {
            unregisterReceiver(stopReceiver);
        } catch (Exception ignored) {
        }
        instance = null;
        lifecycle.setCurrentState(Lifecycle.State.DESTROYED);
        super.onDestroy();
    }

    @NonNull
    @Override
    public Lifecycle getLifecycle() {
        return lifecycle;
    }

    // ------------------------------------------------------------ start / stop

    /** Call from the main thread while MainActivity is on screen. */
    public void startControl() {
        if (running) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            status("צריך לאשר מצלמה קודם");
            return;
        }
        Prefs.load(this, config);
        controller = new Controller(config);
        startAsForeground();
        showCursor();
        lifecycle.setCurrentState(Lifecycle.State.RESUMED);
        tracker = new FaceTracker(this, this, this);
        tracker.start();
        running = true;
        lastFaceMs = SystemClock.uptimeMillis();
        status("פועל: הסתכלו ישר על מרכז המסך");
    }

    public void stopControl() {
        if (!running) return;
        running = false;
        if (tracker != null) tracker.stop();
        tracker = null;
        lifecycle.setCurrentState(Lifecycle.State.CREATED);
        hideCursor();
        stopForeground(STOP_FOREGROUND_REMOVE);
        status("נעצר");
    }

    /** Settings changed on the screen: apply them now. */
    public void reloadSettings() {
        Prefs.load(this, config);
    }

    public void recenter() {
        if (controller != null) controller.requestCenter();
    }

    private void startAsForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "שליטה עם העיניים",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getBroadcast(this, 1,
                new Intent(ACTION_STOP).setPackage(getPackageName()), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("שליטה עם העיניים פועלת")
                .setContentText("המצלמה הקדמית עוקבת אחרי הפנים")
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(0, "עצירה", stop)
                .build();
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    // ------------------------------------------------------------ cursor overlay

    private void showCursor() {
        if (cursor != null) return;
        cursorSize = Math.round(36 * getResources().getDisplayMetrics().density);
        cursor = new CursorView(this);
        cursorParams = new WindowManager.LayoutParams(cursorSize, cursorSize,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        cursorParams.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= 28) {
            cursorParams.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        if (Build.VERSION.SDK_INT >= 30) cursorParams.setFitInsetsTypes(0);
        int[] s = screenSize();
        moveCursor(s[0] / 2f, s[1] / 2f);
        wm.addView(cursor, cursorParams);
    }

    private void hideCursor() {
        if (cursor != null) {
            try {
                wm.removeView(cursor);
            } catch (Exception ignored) {
            }
        }
        cursor = null;
    }

    private void moveCursor(float x, float y) {
        cursorParams.x = Math.round(x - cursorSize / 2f);
        cursorParams.y = Math.round(y - cursorSize / 2f);
        if (cursor != null && cursor.isAttachedToWindow()) wm.updateViewLayout(cursor, cursorParams);
    }

    /** Full screen size in pixels for the current rotation (same coordinates as gestures). */
    @SuppressWarnings("deprecation")
    private int[] screenSize() {
        Display d = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Point p = new Point();
        d.getRealSize(p);
        return new int[] {p.x, p.y};
    }

    // ------------------------------------------------------------ camera results

    @Override
    public void onFace(float[] x, float[] y, Map<String, Float> blend, int frameW, int frameH, long timeMs) {
        main.post(() -> handleFace(x, y, blend, timeMs));
    }

    @Override
    public void onNoFace(long timeMs) {
        main.post(() -> {
            if (!running || controller == null) return;
            if (cursor != null) cursor.set(CursorView.State.NO_FACE, 0f);
            if (SystemClock.uptimeMillis() - lastFaceMs > 1500) status("לא רואה פנים");
        });
    }

    @Override
    public void onError(String message) {
        main.post(() -> status("שגיאה: " + message));
    }

    private void handleFace(float[] x, float[] y, Map<String, Float> blend, long timeMs) {
        if (!running || controller == null || cursor == null) return;
        lastFaceMs = SystemClock.uptimeMillis();
        int[] s = screenSize();
        Controller.Output o = controller.update(timeMs / 1000.0, x, y, blend, s[0], s[1]);
        moveCursor(o.x, o.y);
        CursorView.State st = o.centering ? CursorView.State.CENTERING
                : o.paused ? CursorView.State.PAUSED : CursorView.State.ACTIVE;
        cursor.set(st, o.progress);
        for (Controller.Action a : o.actions) perform(a, s);
    }

    private void perform(Controller.Action a, int[] screen) {
        switch (a.type) {
            case TAP:
                gesture(a.x, a.y, a.x, a.y, 60);
                break;
            case LONG_PRESS:
                gesture(a.x, a.y, a.x, a.y, 800);
                break;
            case SCROLL_DOWN: // finger moves up = content scrolls down
                gesture(screen[0] / 2f, screen[1] * 0.70f, screen[0] / 2f, screen[1] * 0.35f, 350);
                break;
            case SCROLL_UP:
                gesture(screen[0] / 2f, screen[1] * 0.35f, screen[0] / 2f, screen[1] * 0.70f, 350);
                break;
            case PAUSED:
                status("בהשהיה: עצמו עיניים שוב 1.5 שניות כדי להמשיך");
                break;
            case RESUMED:
            case CENTERED:
                status("פועל");
                break;
        }
    }

    private void gesture(float x1, float y1, float x2, float y2, long durationMs) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, durationMs))
                .build();
        dispatchGesture(g, null, null);
    }

    private void status(String text) {
        StatusListener l = statusListener;
        if (l != null) l.onStatus(text, running);
    }
}
