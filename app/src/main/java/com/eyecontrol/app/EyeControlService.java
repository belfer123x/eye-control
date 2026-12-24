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
import android.content.res.Configuration;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityWindowInfo;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;

import com.eyecontrol.app.core.ActionMenu;
import com.eyecontrol.app.core.Controller;
import com.eyecontrol.app.core.RiskyTap;
import com.eyecontrol.app.core.ScrollPlan;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The part that controls the phone. Android lets only an accessibility
 * service draw over other apps' screens AND tap/swipe in them
 * (dispatchGesture), so everything runs here.
 *
 * Start/stop comes from MainActivity (so the app is on screen when the camera
 * starts, which Android requires).
 */
public class EyeControlService extends AccessibilityService implements LifecycleOwner {

    public interface StatusListener {
        void onStatus(String text, boolean running);

        /** A few times a second while running: numbers for tuning. */
        void onLive(String text);
    }

    private static final String CHANNEL = "eye_control";
    private static final int NOTIFICATION_ID = 1;
    private static final String ACTION_STOP = "com.eyecontrol.app.STOP";
    private static final String ACTION_CENTER = "com.eyecontrol.app.CENTER";
    private static final String TAG = "EyeControlService";
    private static final long NO_FACE_MS = 1500;       // then say "no face"
    private static final long KEEP_ON_MS = 60_000;     // no face for this long: the screen may turn off
    private static final long FIRST_ERROR_MS = 3000;   // an error and still no picture after this: give up
    private static final long STALL_MS = 8000;         // no picture for this long: open the camera again
    private static final long STALL_RETRY_MS = 30_000; // and then once in a while
    private static final long TAP_FLASH_MS = 250;
    private static final int PAUSED_FPS = 10;          // enough to see the long blink that resumes
    private static final String CALIBRATING = "כיול: לכוון את האף לכל נקודה אדומה עד שהיא נהיית ירוקה";
    private static final String PAUSED = "בהשהיה: לעצום עיניים שוב לכמה שניות כדי להמשיך";
    private static final String CALIBRATION_FAILED = "הכיול לא הצליח: צריך להזיז את הראש לכל נקודה. אפשר לנסות שוב";
    private static final String NO_FACE = "לא רואה פנים";
    private static final String NO_CAMERA = "המצלמה לא עונה. מנסה שוב";

    private static volatile EyeControlService instance;
    private static StatusListener statusListener;

    private final LifecycleRegistry lifecycle = new LifecycleRegistry(this);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Controller.Config config = new Controller.Config();
    private Controller controller;
    private FaceTracker tracker;
    private WindowManager wm;
    private CursorView cursor, target;
    private WindowManager.LayoutParams cursorParams, targetParams;
    private int cursorSize, targetSize;
    private boolean running;
    private long lastFaceMs, lastLiveMs;
    private int orientation;
    private int session;            // changes with every tracker start/stop: old callbacks are ignored
    private boolean everSawFrame;   // since the user pressed start
    private boolean noFaceShown;    // the "no face" status is on the screen now
    private int cameraTries;        // reopening the camera without getting a picture
    private long lastFrameMs, flashUntilMs;
    private long errorMs;           // when an error was shown, 0 = none on the screen
    private boolean calibrationFailed; // say it again after the centering that follows

    // finding buttons for the magnet, on a background thread
    private HandlerThread scanThread;
    private Handler scanHandler;

    private final BroadcastReceiver notificationReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (ACTION_STOP.equals(i.getAction())) stopControl();
            else if (ACTION_CENTER.equals(i.getAction())) recenter();
        }
    };

    /** Screen off: free the camera. Screen on (also on the lock screen): open it again. */
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            syncCameraWithScreen();
        }
    };

    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            main.postDelayed(this, 1000);
            checkHealth();
        }
    };

    private final Runnable periodicScan = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            requestScan();
            main.postDelayed(this, 1000); // some apps change without telling us
        }
    };

    // ------------------------------------------------------------ access from MainActivity

    public static EyeControlService get() {
        return instance;
    }

    public static void setStatusListener(StatusListener l) {
        statusListener = l;
        EyeControlService s = instance;
        if (s != null) s.status(s.stateText());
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
        if (instance == this) return; // connected again: everything is ready
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        IntentFilter f = new IntentFilter(ACTION_STOP);
        f.addAction(ACTION_CENTER);
        ContextCompat.registerReceiver(this, notificationReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED);
        // Only the system may send these three. USER_PRESENT comes from the system UI app, which
        // is not the system user, so a "not exported" receiver would miss it.
        IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        screen.addAction(Intent.ACTION_SCREEN_ON);
        screen.addAction(Intent.ACTION_USER_PRESENT);
        ContextCompat.registerReceiver(this, screenReceiver, screen, ContextCompat.RECEIVER_EXPORTED);
        scanThread = new HandlerThread("button-scan");
        scanThread.start();
        scanHandler = new Handler(scanThread.getLooper());
        status("מוכן");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // The screen changed: look for buttons again (for the magnet).
        if (running && tracker != null) requestScan(); // not while the screen is off
    }

    @Override
    public void onInterrupt() {
    }

    /** Rotation: keep the cursor and the calibration dot inside the new screen. */
    @Override
    public void onConfigurationChanged(@NonNull Configuration c) {
        super.onConfigurationChanged(c);
        if (!running || cursor == null) return;
        moveCursor(cursorParams.x + cursorSize / 2f, cursorParams.y + cursorSize / 2f);
        hideTarget(); // the next frame puts it in the right place
        if (c.orientation != orientation) recenter(); // the camera is on another side of the screen now
        orientation = c.orientation;
    }

    /** The service was turned off in the phone settings: let go of everything now. */
    @Override
    public boolean onUnbind(Intent intent) {
        stopControl();
        if (instance == this) instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        stopControl();
        main.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(notificationReceiver);
        } catch (Exception ignored) {
        }
        try {
            unregisterReceiver(screenReceiver);
        } catch (Exception ignored) {
        }
        if (scanThread != null) scanThread.quitSafely();
        if (instance == this) instance = null;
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
        if (running || wm == null) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            status("צריך לאשר מצלמה קודם");
            return;
        }
        Prefs.load(this, config);
        controller = new Controller(config);
        try {
            startAsForeground();
        } catch (RuntimeException e) { // Android can refuse, for example when the app is not on screen
            Log.w(TAG, "startForeground refused", e);
            status("אנדרואיד לא אישר להפעיל עכשיו. כדאי לפתוח את האפליקציה ולנסות שוב");
            return;
        }
        try {
            showCursor();
        } catch (RuntimeException e) {
            Log.w(TAG, "cannot draw the cursor", e);
            hideCursor();
            stopForeground(STOP_FOREGROUND_REMOVE);
            status("לא ניתן להציג את הסמן. כדאי לכבות ולהדליק את שירות הנגישות");
            return;
        }
        running = true;
        orientation = getResources().getConfiguration().orientation;
        everSawFrame = false;
        noFaceShown = false;
        errorMs = 0;
        calibrationFailed = false;
        cameraTries = 0;
        lastFaceMs = SystemClock.uptimeMillis();
        startTracker();
        if (!running) return; // the camera failed at once, stopControl already said why
        main.postDelayed(watchdog, 1000);
        main.post(periodicScan);
        status(Prefs.hasGains(this) ? "פועל: הסתכלו ישר על מרכז המסך"
                : "פועל. מומלץ ללחוץ \"כיול\" פעם אחת");
    }

    public void stopControl() {
        stopControl("נעצר");
    }

    private void stopControl(String why) {
        if (!running) return;
        running = false;
        main.removeCallbacks(periodicScan);
        main.removeCallbacks(watchdog);
        stopTracker();
        hideCursor();
        stopForeground(STOP_FOREGROUND_REMOVE);
        status(why);
    }

    /** Opens the camera. The foreground service must already be up. */
    private void startTracker() {
        if (!running || tracker != null) return;
        int id = ++session;
        lifecycle.setCurrentState(Lifecycle.State.RESUMED);
        tracker = new FaceTracker(this, this, new TrackerListener(id));
        try {
            tracker.start();
        } catch (RuntimeException | LinkageError e) { // LinkageError: no native library for this phone
            Log.w(TAG, "tracker start failed", e);
            if (!everSawFrame) {
                stopControl("המצלמה לא נפתחה: " + e.getMessage());
                return;
            }
            trackerFailed(id, String.valueOf(e.getMessage()));
        }
        lastFrameMs = SystemClock.uptimeMillis(); // loading the face model takes a while
    }

    /** Frees the camera. Safe to call at any time, also twice. */
    private void stopTracker() {
        session++;
        FaceTracker t = tracker;
        tracker = null;
        try {
            if (t != null) t.stop();
        } catch (RuntimeException e) {
            Log.w(TAG, "tracker stop failed", e);
        }
        lifecycle.setCurrentState(Lifecycle.State.CREATED); // also keeps a camera that arrives late closed
        if (cursor != null) cursor.set(CursorView.State.NO_FACE, 0f); // red until there is a picture again
    }

    /**
     * The foreground service stays up while the screen is off: Android would not let us start it
     * again from the background, and without it there is no camera.
     */
    private void syncCameraWithScreen() {
        if (!running) return;
        if (!getSystemService(PowerManager.class).isInteractive()) {
            if (tracker == null) return;
            stopTracker();
            main.removeCallbacks(periodicScan);
            hideTarget();
            keepScreenOn(false);
        } else if (tracker == null) {
            cameraTries = 0;
            lastFaceMs = SystemClock.uptimeMillis();
            if (controller.isCalibrating()) controller.startCalibration(lastFaceMs / 1000.0); // from the first dot
            startTracker();
            main.post(periodicScan);
        }
    }

    /** Once a second while running. */
    private void checkHealth() {
        long now = SystemClock.uptimeMillis();
        if (now - lastFaceMs > KEEP_ON_MS) keepScreenOn(false);
        if (tracker == null) { // screen off, or we missed that it is on again
            syncCameraWithScreen();
            return;
        }
        if (now - lastFrameMs < (cameraTries == 0 ? STALL_MS : STALL_RETRY_MS)) return;
        // Another app may be using the camera. Never give up here: without hands nobody can press start again.
        cameraTries++;
        noFaceShown = true;
        status(stateText());
        stopTracker();
        startTracker();
    }

    /** An error from the tracker. Only a camera that never gave a picture ends the control. */
    private void trackerFailed(int id, String message) {
        if (!running || id != session) return;
        errorMs = SystemClock.uptimeMillis();
        status("שגיאה: " + message);
        if (everSawFrame) return; // the watchdog opens it again if the pictures really stopped
        main.postDelayed(() -> {
            if (running && id == session && !everSawFrame) stopControl("המצלמה לא נפתחה: " + message);
        }, FIRST_ERROR_MS);
    }

    /** What the status line says when nothing special happens. */
    private String stateText() {
        if (!running) return "מוכן";
        if (noFaceShown) return cameraTries > 0 ? NO_CAMERA : NO_FACE;
        if (controller.isCalibrating()) return CALIBRATING;
        return controller.isPaused() ? PAUSED : "פועל";
    }

    /** Settings changed on the screen: apply them now. */
    public void reloadSettings() {
        Controller.Config before = new Controller.Config();
        before.gains = config.gains;
        Prefs.load(this, config);
        if (config.gains == null) config.gains = before.gains;
        if (running) requestScan();
    }

    /** The head may still point at the button that asked for this: give it a moment to turn to the middle. */
    private static final long CENTER_DELAY_MS = 1000;
    private final Runnable centerNow = () -> {
        if (running && controller != null) controller.requestCenter();
    };

    public void recenter() {
        if (!running || controller == null) return;
        calibrationFailed = false;
        if (controller.isCalibrating()) { // it learns the middle anyway
            status(CALIBRATING);
            return;
        }
        main.removeCallbacks(centerNow);
        main.postDelayed(centerNow, CENTER_DELAY_MS);
        status("מתמרכז: הסתכלו ישר על מרכז המסך");
    }

    /** 5-dot calibration of the head range. */
    public void calibrate() {
        if (!running || controller == null) {
            status("צריך ללחוץ התחלה קודם");
            return;
        }
        calibrationFailed = false;
        controller.startCalibration(SystemClock.uptimeMillis() / 1000.0);
        status(CALIBRATING);
    }

    private void startAsForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "שליטה עם העיניים",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getBroadcast(this, 1,
                new Intent(ACTION_STOP).setPackage(getPackageName()), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent center = PendingIntent.getBroadcast(this, 2,
                new Intent(ACTION_CENTER).setPackage(getPackageName()), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("שליטה עם העיניים פועלת")
                .setContentText("המצלמה הקדמית עוקבת אחרי הפנים")
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(0, "מרכוז", center)
                .addAction(0, "עצירה", stop)
                .build();
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    // ------------------------------------------------------------ overlays

    private WindowManager.LayoutParams overlayParams(int size) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT; // x is screen pixels from the left, also in Hebrew
        if (Build.VERSION.SDK_INT >= 28) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        if (Build.VERSION.SDK_INT >= 30) p.setFitInsetsTypes(0);
        return p;
    }

    private void showCursor() {
        if (cursor != null) return;
        showMenu(); // before the cursor, so the cursor is drawn on top of it
        float d = getResources().getDisplayMetrics().density;
        cursorSize = Math.round(36 * d);
        targetSize = Math.round(56 * d);
        cursor = new CursorView(this);
        cursorParams = overlayParams(cursorSize);
        int[] s = screenSize();
        place(cursorParams, cursorSize, s[0] / 2f, s[1] / 2f);
        wm.addView(cursor, cursorParams);
    }

    private void hideCursor() {
        hideTarget();
        hideKeyboard();
        hideMenu();
        cancelRisky();
        if (cursor != null) {
            try {
                wm.removeView(cursor);
            } catch (Exception ignored) {
            }
        }
        cursor = null;
    }

    private void showTarget(float x, float y, float progress) {
        if (target == null) {
            target = new CursorView(this);
            targetParams = overlayParams(targetSize);
            place(targetParams, targetSize, x, y);
            try {
                wm.addView(target, targetParams);
            } catch (RuntimeException e) { // the calibration goes on, only without its dot
                Log.w(TAG, "cannot draw the calibration dot", e);
            }
        }
        place(targetParams, targetSize, x, y);
        if (target.isAttachedToWindow()) wm.updateViewLayout(target, targetParams);
        target.set(CursorView.State.TARGET, progress);
    }

    private void hideTarget() {
        if (target != null) {
            try {
                wm.removeView(target);
            } catch (Exception ignored) {
            }
        }
        target = null;
    }

    private static void place(WindowManager.LayoutParams p, int size, float x, float y) {
        p.x = Math.round(x - size / 2f);
        p.y = Math.round(y - size / 2f);
    }

    /**
     * A hands-free user never touches the glass, so the phone would turn the screen off.
     * The flag is on the cursor window, so it can never outlive it.
     */
    private void keepScreenOn(boolean on) {
        if (cursor == null) return;
        int f = on ? cursorParams.flags | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                : cursorParams.flags & ~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (f == cursorParams.flags) return;
        cursorParams.flags = f;
        if (cursor.isAttachedToWindow()) wm.updateViewLayout(cursor, cursorParams);
    }

    /** Always inside the screen: after a rotation the old place can be outside it. */
    private void moveCursor(float x, float y) {
        int[] s = screenSize();
        x = Math.max(0, Math.min(s[0] - 1, x));
        y = Math.max(0, Math.min(s[1] - 1, y));
        place(cursorParams, cursorSize, x, y);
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

    // ------------------------------------------------------------ buttons for the magnet

    private ButtonScanner scanner;

    private void requestScan() {
        if (scanHandler == null || !config.snap) return;
        if (scanner == null) scanner = new ButtonScanner(this, main, scanHandler, new ButtonScanner.Host() {
            @Override
            public boolean wantsButtons() {
                return running && config.snap;
            }

            @Override
            public void onButtons(List<float[]> rects) {
                appButtons = rects;
                if (keyboard != null) keyboard.refresh(); // the focused field may have changed
                updateMagnet();
            }

            @Override
            public int[] screenSize() {
                return EyeControlService.this.screenSize();
            }
        });
        scanner.request();
    }

    // ------------------------------------------------------------ camera results

    /** One per tracker start, so results that arrive after a stop (or from before a restart) are dropped. */
    private class TrackerListener implements FaceTracker.Listener {
        private final int id;

        TrackerListener(int id) {
            this.id = id;
        }

        @Override
        public void onFace(float[] x, float[] y, Map<String, Float> blend, int frameW, int frameH, long timeMs) {
            main.post(() -> {
                if (!gotFrame(id)) return;
                try {
                    handleFace(x, y, blend, timeMs);
                } catch (RuntimeException e) {
                    // One bad frame must not crash the service: Android then keeps it off until
                    // somebody turns it on again by hand in the settings.
                    Log.w(TAG, "frame failed", e);
                }
            });
        }

        @Override
        public void onNoFace(long timeMs) {
            main.post(() -> {
                if (gotFrame(id)) handleNoFace();
            });
        }

        @Override
        public void onError(String message) {
            main.post(() -> trackerFailed(id, message));
        }

        @Override
        public void onRecovered() {
            main.post(() -> {
                if (!running || id != session) return;
                errorMs = 0;
                status(stateText());
            });
        }
    }

    /** False = a late result of a tracker that was already stopped. */
    private boolean gotFrame(int id) {
        if (!running || id != session) return false;
        lastFrameMs = SystemClock.uptimeMillis();
        everSawFrame = true;
        if (cameraTries > 0) { // the camera is back
            cameraTries = 0;
            noFaceShown = false;
            status(stateText());
        }
        if (errorMs != 0 && lastFrameMs - errorMs > FIRST_ERROR_MS) { // pictures keep coming: it passed
            errorMs = 0;
            status(stateText());
        }
        return true;
    }

    private void handleNoFace() {
        if (cursor != null) cursor.set(CursorView.State.NO_FACE, 0f);
        if (noFaceShown || SystemClock.uptimeMillis() - lastFaceMs <= NO_FACE_MS) return;
        noFaceShown = true;
        status(stateText());
    }

    private void handleFace(float[] x, float[] y, Map<String, Float> blend, long timeMs) {
        if (!running || controller == null || cursor == null) return;
        lastFaceMs = SystemClock.uptimeMillis();
        if (noFaceShown) { // the face is back
            noFaceShown = false;
            status(stateText());
        }
        keepScreenOn(true);
        int[] s = screenSize();
        Controller.Output o = controller.update(timeMs / 1000.0, x, y, blend, s[0], s[1]);
        if (tracker != null) tracker.setMaxFps(o.paused ? PAUSED_FPS : 0); // paused: save battery
        moveCursor(o.x, o.y);
        CursorView.State st = o.centering ? CursorView.State.CENTERING
                : o.paused ? CursorView.State.PAUSED : CursorView.State.ACTIVE;
        cursor.set(st, lastFaceMs < flashUntilMs ? 1f : o.progress); // full ring = the tap was sent
        if (o.calibIndex >= 0) showTarget(o.calibX, o.calibY, o.calibProgress);
        else hideTarget();
        for (Controller.Action a : o.actions) perform(a, s);
        live();
    }

    private void live() {
        StatusListener l = statusListener;
        long now = SystemClock.uptimeMillis();
        if (l == null || now - lastLiveMs < 250) return;
        lastLiveMs = now;
        float[] b = controller.lastBlinkScores();
        float[] lv = controller.blink.levels();
        l.onLive(String.format(Locale.US,
                "עין ימין %.2f (פתוחה %.2f, עצומה %.2f)\nעין שמאל %.2f (פתוחה %.2f, עצומה %.2f)\nכפתורים על המסך: %d",
                b[0], lv[0], lv[1], b[1], lv[2], lv[3], controller.snapper.targetCount()));
    }

    private void perform(Controller.Action a, int[] screen) {
        boolean press = a.type == Controller.ActionType.TAP || a.type == Controller.ActionType.LONG_PRESS;
        if (!press || menu.isOpen() || menu.covers(a.x, a.y)) cancelRisky();
        if (menuTook(a, screen)) return;
        if (keyboardTook(a)) return;
        switch (a.type) {
            case TAP:
                if (riskyTook(a.x, a.y, 60)) break; // sent from there, after a look at the button
                gesture(a.x, a.y, a.x, a.y, 60);
                flashUntilMs = SystemClock.uptimeMillis() + TAP_FLASH_MS;
                break;
            case LONG_PRESS:
                if (riskyTook(a.x, a.y, 800)) break; // most buttons also react when a long press ends
                gesture(a.x, a.y, a.x, a.y, 800);
                flashUntilMs = SystemClock.uptimeMillis() + TAP_FLASH_MS;
                break;
            case SCROLL_DOWN: // the list under the cursor
                swipe(ScrollPlan.scroll(true, screen[0], screen[1], a.x, a.y, keyboardTop()));
                break;
            case SCROLL_UP:
                swipe(ScrollPlan.scroll(false, screen[0], screen[1], a.x, a.y, keyboardTop()));
                break;
            case PAUSED:
                if (menuView != null && (menu.isOpen() || menu.isArmed())) { // no dimmed screen for the whole pause
                    menu.reset();
                    placeMenu(screen);
                    updateMagnet();
                }
                status(PAUSED);
                break;
            case CALIBRATED:
                Prefs.saveGains(this, config.gains);
                status("הכיול נשמר. פועל");
                break;
            case CALIBRATION_FAILED:
                calibrationFailed = true;
                status(CALIBRATION_FAILED);
                break;
            case RESUMED:
            case CENTERED: // can also happen while paused
                status(calibrationFailed && !controller.isPaused() ? CALIBRATION_FAILED : stateText());
                calibrationFailed = false;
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
        try {
            dispatchGesture(g, null, null);
        } catch (RuntimeException e) {
            Log.w(TAG, "gesture failed", e);
        }
    }

    /** Sends a stroke of ScrollPlan. Null = no room above the keyboard, and a swipe on the keyboard would type. */
    private void swipe(float[] p) {
        if (p == null) status("אין מקום לגלילה מעל המקלדת. אפשר לסגור אותה ולנסות שוב");
        else gesture(p[0], p[1], p[2], p[3], (long) p[4]);
    }

    /** The y where the on-screen keyboard starts. */
    private int keyboardTop() {
        if (keyboard != null && keyboard.isShown()) return keyboard.top();
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
                Rect r = new Rect();
                w.getBoundsInScreen(r);
                if (!r.isEmpty()) return r.top;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "cannot look for the keyboard", e);
        }
        return ScrollPlan.NO_KEYBOARD;
    }

    // ---- risky taps

    private static final long RISKY_READ_MS = 300; // the button's text did not come by then: a normal tap

    private final RiskyTap risky = new RiskyTap();
    private RiskyMark riskyMark;

    /** Runs the time out on the red ring, and takes it away at the end. */
    private final Runnable riskyTick = new Runnable() {
        @Override
        public void run() {
            if (riskyMark == null) return;
            double t = SystemClock.uptimeMillis() / 1000.0;
            if (!risky.isWaiting(t)) {
                cancelRisky();
                status(stateText());
                return;
            }
            riskyMark.setLeft(risky.left(t));
            main.postDelayed(this, 100);
        }
    };

    /**
     * Looks what is under the tap, on the background thread so a slow app can't freeze the cursor.
     * Returns false if the check is off: perform() then sends the tap as always.
     */
    private boolean riskyTook(float x, float y, long pressMs) {
        if (scanHandler == null || !Prefs.flag(Prefs.sp(this), "confirm_risky", true)) {
            cancelRisky();
            return false;
        }
        boolean[] done = {false}; // main thread only
        int id = session;
        Runnable tooSlow = () -> riskyAnswer(done, id, x, y, pressMs, null);
        boolean posted = scanHandler.post(() -> {
            String label = ButtonScanner.labelAt(this, x, y);
            main.post(() -> riskyAnswer(done, id, x, y, pressMs, label));
        });
        if (!posted) return false;
        main.postDelayed(tooSlow, RISKY_READ_MS);
        return true;
    }

    /** Sends the tap, or holds it and asks for a second one. The label stays on the phone: never log it. */
    private void riskyAnswer(boolean[] done, int id, float x, float y, long pressMs, String label) {
        if (done[0] || !running || id != session) return;
        done[0] = true;
        risky.radiusPx = 40 * getResources().getDisplayMetrics().density;
        risky.setDwell(config.dwellClicks, config.dwellSeconds);
        if (risky.hold(SystemClock.uptimeMillis() / 1000.0, x, y, label)) {
            showRisky(x, y);
            status("כפתור רגיש: כדי לאשר, ללחוץ עליו שוב לפני שהטבעת האדומה מתרוקנת");
            return;
        }
        boolean asked = riskyMark != null;
        cancelRisky();
        gesture(x, y, x, y, pressMs);
        flashUntilMs = SystemClock.uptimeMillis() + TAP_FLASH_MS;
        if (asked) status(stateText());
    }

    private void showRisky(float x, float y) {
        hideRisky();
        int[] s = screenSize();
        riskyMark = new RiskyMark(this, x, y);
        WindowManager.LayoutParams p = overlayParams(0);
        p.width = s[0];
        p.height = s[1];
        try {
            wm.addView(riskyMark, p);
        } catch (RuntimeException e) { // the tap is still held, only without the ring
            Log.w(TAG, "cannot draw the confirm ring", e);
        }
        main.post(riskyTick);
    }

    private void hideRisky() {
        main.removeCallbacks(riskyTick);
        if (riskyMark != null) {
            try {
                wm.removeView(riskyMark);
            } catch (Exception ignored) {
            }
        }
        riskyMark = null;
    }

    private void cancelRisky() {
        risky.cancel();
        hideRisky();
    }

    // ---- action menu

    private static final long DRAG_HOLD_MS = 700, DRAG_MOVE_MS = 1000, DRAG_DROP_MS = 300;

    private final ActionMenu menu = new ActionMenu();
    private MenuOverlay menuView;
    private WindowManager.LayoutParams menuParams;
    private long dragEndsMs; // 0 = no drag is moving now

    /** Follows screen rotation and drops an armed mode that waited too long. */
    private final Runnable menuTick = new Runnable() {
        @Override
        public void run() {
            if (menuView == null) return;
            boolean ranOut = menu.tick(SystemClock.uptimeMillis() / 1000.0);
            if (ranOut) status(stateText());
            int[] s = screenSize();
            if (menu.setScreen(s[0], s[1], getResources().getDisplayMetrics().density) || ranOut) placeMenu(s);
            main.postDelayed(this, 500);
        }
    };

    private void showMenu() {
        if (menuView != null) return;
        int[] s = screenSize();
        menu.reset();
        menu.setScreen(s[0], s[1], getResources().getDisplayMetrics().density);
        menuView = new MenuOverlay(this, menu);
        menuParams = overlayParams(0);
        fitMenu(s);
        wm.addView(menuView, menuParams);
        main.postDelayed(menuTick, 500);
    }

    private void hideMenu() {
        main.removeCallbacks(menuTick);
        menu.reset();
        if (menuView != null) {
            try {
                wm.removeView(menuView);
            } catch (Exception ignored) {
            }
        }
        menuView = null;
    }

    /** Sets the window to what the menu needs now. Returns true if that changed. */
    private boolean fitMenu(int[] s) {
        int[] r = menuView.window(s[0], s[1]);
        int w = r[2] - r[0], h = r[3] - r[1];
        if (menuParams.x == r[0] && menuParams.y == r[1] && menuParams.width == w && menuParams.height == h) return false;
        menuParams.x = r[0];
        menuParams.y = r[1];
        menuParams.width = w;
        menuParams.height = h;
        return true;
    }

    private void placeMenu(int[] s) {
        if (menuView == null) return;
        if (fitMenu(s) && menuView.isAttachedToWindow()) wm.updateViewLayout(menuView, menuParams);
        menuView.invalidate();
    }

    /** What the magnet should pull to: only the menu's buttons while it is open, else the app's buttons and the handle. */
    private List<float[]> menuTargets(List<float[]> appButtons) {
        List<float[]> out = menuView == null ? new ArrayList<>() : menu.targets();
        if (!menu.isOpen()) out.addAll(appButtons);
        return out;
    }

    /** Taps go through the menu first. Returns true if there is nothing left to do for this action. */
    private boolean menuTook(Controller.Action a, int[] s) {
        if (menuView == null) return false;
        boolean tap = a.type == Controller.ActionType.TAP;
        boolean gesture = tap || a.type == Controller.ActionType.LONG_PRESS
                || a.type == Controller.ActionType.SCROLL_DOWN || a.type == Controller.ActionType.SCROLL_UP;
        // Any new gesture would cut off a drag that is still moving, and drop the thing halfway.
        if (gesture && SystemClock.uptimeMillis() < dragEndsMs) return true;
        // A wink (long press) on the menu counts as a tap on it, so it never reaches the app below.
        boolean wink = a.type == Controller.ActionType.LONG_PRESS && menu.covers(a.x, a.y);
        if (!tap && !wink) return false;
        double now = SystemClock.uptimeMillis() / 1000.0;
        // The screen may have turned, or an armed mode run out, since the last menuTick: redraw here too.
        boolean moved = menu.setScreen(s[0], s[1], getResources().getDisplayMetrics().density);
        if (menu.tick(now) || moved) placeMenu(s);
        boolean wasOpen = menu.isOpen(), wasArmed = menu.isArmed();
        ActionMenu.Result r = menu.tap(now, a.x, a.y);
        if (r.kind == ActionMenu.Kind.TAP) return false; // a normal tap: perform() sends it
        placeMenu(s);
        if (menu.isOpen() != wasOpen) {
            appButtons = new ArrayList<>(); // the app below may be different now
            updateMagnet();
            if (wasOpen) requestScan();
        }
        performMenu(r, s);
        if (wasArmed && !menu.isArmed()) status(stateText()); // done or cancelled: "where?" is over
        return true;
    }

    private void performMenu(ActionMenu.Result r, int[] s) {
        float w = s[0], h = s[1];
        switch (r.kind) {
            case BACK:
                performGlobalAction(GLOBAL_ACTION_BACK);
                break;
            case HOME:
                performGlobalAction(GLOBAL_ACTION_HOME);
                break;
            case RECENTS:
                performGlobalAction(GLOBAL_ACTION_RECENTS);
                break;
            case NOTIFICATIONS:
                performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
                break;
            case LONG_PRESS:
                gesture(r.x, r.y, r.x, r.y, 800);
                break;
            case DOUBLE_TAP:
                doubleTap(r.x, r.y);
                break;
            case DRAG:
                drag(r.x, r.y, r.x2, r.y2);
                break;
            case SCROLL_DOWN: // the cursor is on the menu, so scroll in the middle of the screen
                swipe(ScrollPlan.scroll(true, s[0], s[1], w / 2, h / 2, keyboardTop()));
                break;
            case SCROLL_UP:
                swipe(ScrollPlan.scroll(false, s[0], s[1], w / 2, h / 2, keyboardTop()));
                break;
            case SWIPE_RIGHT:
                swipe(ScrollPlan.swipe(true, s[0], s[1], h / 2, keyboardTop()));
                break;
            case SWIPE_LEFT:
                swipe(ScrollPlan.swipe(false, s[0], s[1], h / 2, keyboardTop()));
                break;
            case KEYBOARD:
                toggleKeyboard();
                break;
            case CENTER:
                recenter();
                break;
            case PAUSE:
                controller.setPaused(true);
                status("בהשהיה: לעצום עיניים לכמה שניות כדי להמשיך");
                break;
            default:
                if (menu.hint() != null) status(menu.hint());
                break;
        }
    }

    private static Path line(float x1, float y1, float x2, float y2) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        return p;
    }

    private void doubleTap(float x, float y) {
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(line(x, y, x, y), 0, 50))
                .addStroke(new GestureDescription.StrokeDescription(line(x, y, x, y), 170, 50))
                .build(), null, null);
    }

    /** Hold (so the app picks the thing up), move slowly, wait a moment, let go. One finger all the way. */
    private void drag(float fromX, float fromY, float toX, float toY) {
        // Whole pixels: Android drops the finger if a stroke starts even a hair away from where the last one ended.
        int x1 = Math.round(fromX), y1 = Math.round(fromY), x2 = Math.round(toX), y2 = Math.round(toY);
        GestureDescription.StrokeDescription hold =
                new GestureDescription.StrokeDescription(line(x1, y1, x1, y1), 0, DRAG_HOLD_MS, true);
        GestureDescription.StrokeDescription move = hold.continueStroke(line(x1, y1, x2, y2), 0, DRAG_MOVE_MS, true);
        GestureDescription.StrokeDescription drop = move.continueStroke(line(x2, y2, x2, y2), 0, DRAG_DROP_MS, false);
        dragEndsMs = SystemClock.uptimeMillis() + DRAG_HOLD_MS + DRAG_MOVE_MS + DRAG_DROP_MS + 500;
        strokes(new GestureDescription.StrokeDescription[] {hold, move, drop}, 0);
    }

    /** Sends strokes one after the other; each continues the one before, so it can only go out when that one ended. */
    private void strokes(GestureDescription.StrokeDescription[] list, int i) {
        if (i >= list.length) {
            dragEndsMs = 0;
            return;
        }
        boolean sent = dispatchGesture(new GestureDescription.Builder().addStroke(list[i]).build(),
                new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription g) {
                        strokes(list, i + 1);
                    }

                    @Override
                    public void onCancelled(GestureDescription g) {
                        dragEndsMs = 0;
                        status("הגרירה נעצרה באמצע. אפשר לנסות שוב");
                    }
                }, main);
        if (!sent) {
            dragEndsMs = 0;
            status("הגרירה לא הצליחה. אפשר לנסות שוב");
        }
    }

    // ---- keyboard

    private KeyboardOverlay keyboard;
    private List<float[]> appButtons = new ArrayList<>(); // from the last scan

    /** The magnet pulls to the app's buttons, the open keyboard's keys, and the menu. */
    private void updateMagnet() {
        if (controller == null) return;
        controller.snapper.setTargets(menuTargets(keyboard == null ? appButtons : keyboard.targetsWith(appButtons)));
    }

    private void toggleKeyboard() {
        if (keyboard == null) keyboard = new KeyboardOverlay(this);
        if (keyboard.isShown()) {
            keyboard.hide();
        } else {
            keyboard.show();
            raiseMenuAndCursor();
        }
        updateMagnet();
        requestScan();
    }

    private void hideKeyboard() {
        if (keyboard != null) keyboard.hide();
        appButtons = new ArrayList<>();
    }

    /** Windows are stacked in the order they were added: put the menu and the cursor above the new keyboard. */
    private void raiseMenuAndCursor() {
        try {
            if (menuView != null) {
                wm.removeViewImmediate(menuView);
                wm.addView(menuView, menuParams);
            }
            if (cursor != null) {
                wm.removeViewImmediate(cursor);
                wm.addView(cursor, cursorParams);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "cannot raise the cursor", e);
        }
    }

    /** Taps on the keyboard type and never reach the app below. */
    private boolean keyboardTook(Controller.Action a) {
        if (keyboard == null || !keyboard.isShown()) return false;
        if (a.type != Controller.ActionType.TAP && a.type != Controller.ActionType.LONG_PRESS) return false;
        if (!keyboard.handleTap(a.x, a.y)) return false;
        updateMagnet(); // other keys, or closed
        requestScan();
        return true;
    }

    private void status(String text) {
        StatusListener l = statusListener;
        if (l != null) l.onStatus(text, running);
    }
}
