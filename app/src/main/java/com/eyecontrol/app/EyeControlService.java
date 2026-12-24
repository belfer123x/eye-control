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
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;

import com.eyecontrol.app.core.Controller;
import com.eyecontrol.app.core.TargetFilter;
import com.eyecontrol.app.core.MenuLayout;
import com.eyecontrol.app.core.Panel;
import com.eyecontrol.app.core.Recording;
import com.eyecontrol.app.core.Swipe;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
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
public class EyeControlService extends AccessibilityService implements LifecycleOwner, FaceTracker.Listener {

    public interface StatusListener {
        void onStatus(String text, boolean running);

        /** A few times a second while running: numbers for tuning. */
        void onLive(String text);
    }

    private static final String CHANNEL = "eye_control";
    private static final int NOTIFICATION_ID = 1;
    private static final String ACTION_STOP = "com.eyecontrol.app.STOP";
    private static final String ACTION_CENTER = "com.eyecontrol.app.CENTER";
    private static final int MAX_NODES = 600;
    /** No frame at all for this long = another app has the camera (a video call). */
    private static final long NO_FRAMES_MS = 4000;
    /** Keep the screen on until this long after the last face. */
    private static final long SCREEN_ON_MS = 60_000;

    private static volatile EyeControlService instance;
    private static StatusListener statusListener;

    private final LifecycleRegistry lifecycle = new LifecycleRegistry(this);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Controller.Config config = new Controller.Config();
    private Controller controller;
    private FaceTracker tracker;
    private ToneGenerator tones;
    private WindowManager wm;
    private CursorView cursor, target;
    private WindowManager.LayoutParams cursorParams, targetParams;
    private int cursorSize, targetSize;
    private boolean running;
    private boolean asleep; // the screen is off: no camera and no gestures until it is on again
    private long lastFaceMs, lastFrameMs, lastLiveMs;
    private boolean faceLost; // the status says there is no face
    private String lastStatus = "מוכן";
    private int rotation;

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int id) {
        }

        @Override
        public void onDisplayRemoved(int id) {
        }

        @Override
        public void onDisplayChanged(int id) {
            if (id == Display.DEFAULT_DISPLAY) checkRotation();
        }
    };

    // finding buttons for the magnet, on a background thread
    private HandlerThread scanThread;
    private Handler scanHandler;
    private volatile boolean scanQueued;
    private List<float[]> appButtons = new ArrayList<>();
    private PanelHost panels; // menu or keyboard
    private PanelHost tab;    // the small button that opens the menu
    private ActionMenu menu;
    private boolean longPressNext; // chosen in the menu: the next click is a long press

    private final BroadcastReceiver notificationReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (ACTION_STOP.equals(i.getAction())) stopControl();
            else if (ACTION_CENTER.equals(i.getAction())) recenter();
            else if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) screenOff();
            else if (Intent.ACTION_SCREEN_ON.equals(i.getAction())) screenOn();
        }
    };

    private final Runnable everySecond = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            requestScan(); // some apps change without telling us
            long now = SystemClock.uptimeMillis();
            if (!faceLost && now - lastFrameMs > NO_FRAMES_MS) {
                faceLost = true;
                cursor.set(CursorView.State.NO_FACE, 0f);
                status("אין תמונה מהמצלמה. אולי אפליקציה אחרת משתמשת בה");
            }
            if (now - lastFaceMs > SCREEN_ON_MS) keepScreenOn(false);
            if (panels.content() == menu && MenuLayout.expired(now, panels.lastUseMs(), lastFaceMs)) panels.close();
            main.postDelayed(this, 1000);
        }
    };

    // ------------------------------------------------------------ access from MainActivity

    public static EyeControlService get() {
        return instance;
    }

    public static void setStatusListener(StatusListener l) {
        statusListener = l;
        EyeControlService s = instance;
        if (s != null) s.status(s.lastStatus);
    }

    public boolean isRunning() {
        return running;
    }

    /** For practice: the cursor {x, y} in screen pixels, or null while nobody moves it (paused, no face). */
    public float[] cursorAt() {
        if (!running || cursor == null || controller.isPaused()
                || SystemClock.uptimeMillis() - lastFaceMs > 500) return null;
        return new float[] {cursorParams.x + cursorSize / 2f, cursorParams.y + cursorSize / 2f};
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
        panels = new PanelHost(this, wm, this::raiseCursor, this::updateTargets);
        tab = new PanelHost(this, wm, this::raiseCursor, this::updateTargets);
        menu = new ActionMenu(menuActions);
        IntentFilter f = new IntentFilter(ACTION_STOP);
        f.addAction(ACTION_CENTER);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        ContextCompat.registerReceiver(this, notificationReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED);
        scanThread = new HandlerThread("button-scan");
        scanThread.start();
        scanHandler = new Handler(scanThread.getLooper());
        status("מוכן");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // The screen changed: look for buttons again (for the magnet).
        if (running) requestScan();
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        stopControl();
        try {
            unregisterReceiver(notificationReceiver);
        } catch (Exception ignored) {
        }
        if (scanThread != null) scanThread.quitSafely();
        instance = null;
        status("השירות כבוי");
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
        try {
            startAsForeground();
        } catch (RuntimeException e) {
            // e.g. Android 14+ refuses a camera foreground service when the app isn't on screen.
            // Without this the whole service crashes and Android may turn it off.
            status("שגיאה: אנדרואיד לא אישר להפעיל. לפתוח את האפליקציה ולנסות שוב (" + e.getMessage() + ")");
            return;
        }
        Prefs.load(this, config);
        controller = new Controller(config);
        longPressNext = false;
        int[] s = screenSize();
        tab.open(tabContent, overlayParams(0), s[0], s[1]); // before the cursor, so it is under it
        showCursor();
        lifecycle.setCurrentState(Lifecycle.State.RESUMED);
        running = true;
        asleep = false;
        faceLost = false;
        lastFaceMs = lastFrameMs = SystemClock.uptimeMillis();
        rotation = display().getRotation();
        DisplayManager dm = getSystemService(DisplayManager.class);
        dm.registerDisplayListener(displayListener, main);
        tracker = createTracker(rotation);
        tracker.start();
        main.post(everySecond);
        status("פועל: הסתכלו ישר על מרכז המסך");
    }

    /** Tests replace the camera here. */
    FaceTracker createTracker(int rotation) {
        return new FaceTracker(this, this, this, rotation);
    }

    private String runningText() {
        if (controller.isPaused()) return "בהשהיה: לעצום עיניים שוב לכמה שניות כדי להמשיך";
        return Prefs.hasGains(this) ? "פועל" : "פועל. מומלץ ללחוץ \"כיול\" פעם אחת";
    }

    public void stopControl() {
        if (!running) return;
        running = false;
        DiagnosticsView.stop();
        main.removeCallbacks(everySecond);
        getSystemService(DisplayManager.class).unregisterDisplayListener(displayListener);
        if (tracker != null) tracker.stop();
        tracker = null;
        lifecycle.setCurrentState(Lifecycle.State.CREATED);
        panels.close();
        tab.close();
        hideCursor();
        releaseTones();
        stopForeground(STOP_FOREGROUND_REMOVE);
        status("נעצר");
    }

    /** Screen off (power button, lock): nobody means a tap now, and the camera must not keep watching. */
    private void screenOff() {
        if (!running || asleep) return;
        asleep = true;
        main.removeCallbacks(everySecond);
        longPressNext = false;
        if (panels.content() == menu) panels.close();
        dropFace();
        cursor.set(CursorView.State.NO_FACE, 0f);
        hideTarget();
        keepScreenOn(false);
        lifecycle.setCurrentState(Lifecycle.State.CREATED); // closes the camera
    }

    /** Also on the lock screen, or someone who can't touch the phone couldn't unlock it. */
    private void screenOn() {
        if (!running || !asleep) return;
        asleep = false;
        lastFaceMs = lastFrameMs = SystemClock.uptimeMillis();
        lifecycle.setCurrentState(Lifecycle.State.RESUMED);
        main.post(everySecond);
        recenter(); // the phone was probably moved meanwhile
    }

    /** One lost frame changes nothing; after half a second the logic drops half a blink or a held mouth itself. */
    private void dropFace() {
        int[] s = screenSize();
        controller.noFace(s[0], s[1]);
        DiagnosticsView.noFace(SystemClock.uptimeMillis(), s);
    }

    /** Settings changed on the screen: apply them now. */
    public void reloadSettings() {
        Controller.Config before = new Controller.Config();
        before.gains = config.gains;
        Prefs.load(this, config);
        if (config.gains == null) config.gains = before.gains;
        if (running) requestScan();
    }

    public void recenter() {
        if (!running || controller == null) {
            status("צריך ללחוץ התחלה קודם");
            return;
        }
        controller.requestCenter();
        DiagnosticsView.command(SystemClock.uptimeMillis() / 1000.0, Recording.CENTER);
        status("מתמרכז: הסתכלו ישר על מרכז המסך");
    }

    /**
     * The camera doesn't turn with the screen, so after a rotation "up" and "straight
     * ahead" change: turn the camera frames and center again.
     */
    private void checkRotation() {
        if (!running) return;
        int r = display().getRotation();
        if (r == rotation) return;
        rotation = r;
        if (tracker != null) tracker.setRotation(r);
        recenter();
    }

    /** 5-dot calibration of the head range. */
    public void calibrate() {
        if (!running || controller == null) {
            status("צריך ללחוץ התחלה קודם");
            return;
        }
        double now = SystemClock.uptimeMillis() / 1000.0;
        controller.startCalibration(now);
        DiagnosticsView.command(now, Recording.CALIBRATE);
        status("כיול: לכוון את האף לכל נקודה אדומה עד שהיא נהיית ירוקה");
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
        // LEFT, not START: x is always measured from the left, also in Hebrew (RTL).
        p.gravity = Gravity.TOP | Gravity.LEFT;
        if (Build.VERSION.SDK_INT >= 28) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        if (Build.VERSION.SDK_INT >= 30) p.setFitInsetsTypes(0);
        noMoveAnimation(p);
        return p;
    }

    /**
     * Android animates every move of a window by default, so the cursor would trail behind the head.
     * There is a method for it since Android 14. Before that it is a flag that apps may set but that
     * isn't in the SDK (@UnsupportedAppUsage).
     */
    private static void noMoveAnimation(WindowManager.LayoutParams p) {
        if (Build.VERSION.SDK_INT >= 34) {
            p.setCanPlayMoveAnimation(false);
            return;
        }
        try {
            Field flags = WindowManager.LayoutParams.class.getField("privateFlags");
            flags.setInt(p, flags.getInt(p) | 1 << 6); // PRIVATE_FLAG_NO_MOVE_ANIMATION
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // this phone doesn't have it: the cursor works, just less crisply
        }
    }

    private void showCursor() {
        if (cursor != null) return;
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
            wm.addView(target, targetParams);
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

    private void moveCursor(float x, float y) {
        place(cursorParams, cursorSize, x, y);
        if (cursor != null && cursor.isAttachedToWindow()) wm.updateViewLayout(cursor, cursorParams);
    }

    /**
     * Android turns the screen off when nobody touches it, and someone who
     * can't touch it can't turn it on again. So it stays on while a face is there.
     */
    private void keepScreenOn(boolean on) {
        int flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (cursor == null || on == ((cursorParams.flags & flag) != 0)) return;
        cursorParams.flags ^= flag;
        if (cursor.isAttachedToWindow()) wm.updateViewLayout(cursor, cursorParams);
    }

    /** Full screen size in pixels for the current rotation (same coordinates as gestures). */
    @SuppressWarnings("deprecation")
    private int[] screenSize() {
        Point p = new Point();
        display().getRealSize(p);
        return new int[] {p.x, p.y};
    }

    private Display display() {
        return getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
    }

    // ------------------------------------------------------------ buttons for the magnet

    private void requestScan() {
        if (scanHandler == null || scanQueued || !config.snap) return;
        scanQueued = true;
        scanHandler.postDelayed(() -> {
            scanQueued = false;
            List<float[]> rects = findButtons();
            main.post(() -> {
                appButtons = rects;
                updateTargets(); // app buttons + our own menu buttons
            });
        }, 250);
    }

    /**
     * Clickable things on screen, as {left, top, right, bottom} in screen pixels.
     * Runs on the scan thread (tests call it directly). Which nodes count, and which
     * are hidden under a dialog, the keyboard or the shade, is decided by core/TargetFilter.
     */
    List<float[]> findButtons() {
        int[] s = screenSize();
        TargetFilter filter = new TargetFilter(s[0], s[1]);
        Rect r = new Rect();
        try {
            List<AccessibilityWindowInfo> windows = new ArrayList<>(getWindows());
            // top-most first (getWindows already does this; sort to be sure)
            windows.sort((a, b) -> Integer.compare(b.getLayer(), a.getLayer()));
            for (AccessibilityWindowInfo w : windows) {
                w.getBoundsInScreen(r);
                boolean overlay = w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY;
                filter.beginWindow(r.left, r.top, r.right, r.bottom, overlay);
                if (overlay) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
                queue.add(root);
                int seen = 0;
                while (!queue.isEmpty() && seen++ < MAX_NODES) {
                    AccessibilityNodeInfo n = queue.poll();
                    if (n == null) continue;
                    n.getBoundsInScreen(r);
                    filter.addNode(r.left, r.top, r.right, r.bottom, n.isVisibleToUser(),
                            n.isClickable() || n.isLongClickable() || n.isCheckable() || n.isEditable());
                    for (int i = 0; i < n.getChildCount(); i++) {
                        AccessibilityNodeInfo c = n.getChild(i);
                        if (c != null) queue.add(c);
                    }
                }
            }
        } catch (Exception ignored) {
            // windows can vanish while we look: just use what we found
        }
        return filter.finish();
    }

    // ------------------------------------------------------------ camera results

    @Override
    public void onFace(float[] x, float[] y, Map<String, Float> blend, int frameW, int frameH, long timeMs) {
        main.post(() -> handleFace(x, y, blend, timeMs));
    }

    @Override
    public void onNoFace(long timeMs) {
        main.post(() -> {
            if (!running || asleep || controller == null) return;
            lastFrameMs = SystemClock.uptimeMillis();
            checkRotation(); // a sideways face is hard to find
            dropFace();
            if (cursor != null) cursor.set(CursorView.State.NO_FACE, 0f);
            if (!faceLost && SystemClock.uptimeMillis() - lastFaceMs > 1500) {
                faceLost = true;
                status("לא רואה פנים");
            }
        });
    }

    @Override
    public void onError(String message, boolean fatal) {
        main.post(() -> {
            if (fatal) stopControl(); // don't leave a dead cursor on the screen
            status("שגיאה: " + message);
        });
    }

    private void handleFace(float[] x, float[] y, Map<String, Float> blend, long timeMs) {
        if (!running || asleep || controller == null || cursor == null) return;
        lastFaceMs = lastFrameMs = SystemClock.uptimeMillis();
        keepScreenOn(true);
        if (faceLost) {
            faceLost = false;
            status(runningText());
        }
        checkRotation(); // in case the display listener missed it
        int[] s = screenSize();
        Controller.Output o = controller.update(timeMs / 1000.0, x, y, blend, s[0], s[1]);
        DiagnosticsView.frame(timeMs, x, y, blend, s, config, controller, o,
                panels.content() != null && panels.content() != menu);
        moveCursor(o.x, o.y);
        CursorView.State st = o.centering ? CursorView.State.CENTERING
                : o.paused ? CursorView.State.PAUSED : CursorView.State.ACTIVE;
        cursor.set(st, o.progress);
        if (o.calibIndex >= 0) showTarget(o.calibX, o.calibY, o.calibProgress);
        else hideTarget();
        boolean busy = o.centering || o.calibIndex >= 0;
        panels.frame(o.x, o.y, s[0], s[1], busy);
        tab.frame(o.x, o.y, s[0], s[1], busy);
        if (o.clickReady) beep(ToneGenerator.TONE_PROP_BEEP);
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

    /** Heard with the eyes shut. Media volume; a phone that has no free audio track just stays quiet. */
    private void beep(int tone) {
        if (!config.sounds) return;
        try {
            if (tones == null) tones = new ToneGenerator(AudioManager.STREAM_MUSIC, 40);
            tones.startTone(tone, 500);
        } catch (RuntimeException e) {
            releaseTones();
        }
    }

    private void releaseTones() {
        if (tones != null) tones.release();
        tones = null;
    }

    private void perform(Controller.Action a, int[] screen) {
        switch (a.type) {
            case TAP: {
                // inside the screen as it is now (the cursor may be from before a rotation)
                float x = Math.max(0, Math.min(screen[0] - 1, a.x));
                float y = Math.max(0, Math.min(screen[1] - 1, a.y));
                click(x, y);
                break;
            }
            case LONG_PRESS: {
                float x = Math.max(0, Math.min(screen[0] - 1, a.x));
                float y = Math.max(0, Math.min(screen[1] - 1, a.y));
                if (!panels.covers(x, y) && !tab.covers(x, y)) gesture(x, y, x, y, 800);
                break;
            }
            case SCROLL_DOWN: // finger moves up = content scrolls down
                scroll(Swipe.vertical(a.x, a.y, screen[0], screen[1], true));
                break;
            case SCROLL_UP:
                scroll(Swipe.vertical(a.x, a.y, screen[0], screen[1], false));
                break;
            case CALIBRATED:
                Prefs.saveGains(this, config.gains);
                status("הכיול נשמר. פועל");
                break;
            case CALIBRATION_FAILED:
                status("הכיול לא הצליח: צריך להזיז את הראש לכל נקודה. אפשר לנסות שוב");
                break;
            case PAUSED:
                longPressNext = false;
                if (panels.content() == menu) panels.close();
                beep(ToneGenerator.TONE_PROP_BEEP2);
                status(runningText());
                break;
            case RESUMED:
                beep(ToneGenerator.TONE_PROP_ACK);
                status(runningText());
                break;
            case CENTERED:
                status(runningText());
                break;
        }
    }

    /** Every click goes through here, so one blink does one thing: panel, then click mode, then tap. */
    private void click(float x, float y) {
        if (panels.click(x, y) || tab.click(x, y)) return;
        boolean longPress = longPressNext;
        longPressNext = false;
        gesture(x, y, x, y, longPress ? 800 : 60);
    }

    private final PanelHost.Content tabContent = new PanelHost.Content() {
        @Override
        public Panel layout(int w, int h, float density) {
            return MenuLayout.tab(w, h, density);
        }

        @Override
        public void onKey(Panel.Key key) {
            int[] s = screenSize();
            longPressNext = false; // opening the menu again also drops a long press that wasn't used
            panels.open(menu, overlayParams(0), s[0], s[1]);
        }
    };

    private final ActionMenu.Actions menuActions = new ActionMenu.Actions() {
        @Override
        public void closeMenu() {
            panels.close();
        }

        @Override
        public void system(int globalAction) {
            if (!performGlobalAction(globalAction)) say("הפעולה לא זמינה כרגע");
        }

        @Override
        public void armLongPress() {
            longPressNext = true; // no time limit: it would turn a blink the person is still aiming into a tap
            say("הלחיצה הבאה תהיה ארוכה: לכוון את הסמן ולעצום את שתי העיניים");
        }

        @Override
        public void recenter() {
            say("להסתכל ישר על מרכז המסך");
            EyeControlService.this.recenter();
        }

        @Override
        public void pause() {
            controller.setPaused(true);
            DiagnosticsView.command(SystemClock.uptimeMillis() / 1000.0, Recording.PAUSE);
            say(runningText());
        }
    };

    /** For someone who is in another app, where our own screen isn't visible. */
    private void say(String text) {
        status(text);
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    /** Scrolls what is under the cursor. Never starts on an open panel. */
    private void scroll(float[] s) {
        if (!panels.covers(s[0], s[1])) gesture(s[0], s[1], s[2], s[3], 350);
    }

    /** Newer windows cover older ones. */
    private void raiseCursor() {
        if (cursor == null) return;
        try {
            wm.removeViewImmediate(cursor);
        } catch (Exception ignored) {
        }
        wm.addView(cursor, cursorParams);
    }

    private void updateTargets() {
        if (controller != null) controller.snapper.setTargets(panels.targets(tab.targets(appButtons)));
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

    /** Starts the test log, with a new Controller so that the log holds everything a replay needs. */
    public boolean startLog() {
        if (!running || controller == null) return false;
        boolean paused = controller.isPaused();
        controller = new Controller(config);
        DiagnosticsView.start(this, wm, overlayParams(WindowManager.LayoutParams.WRAP_CONTENT));
        raiseCursor(); // the sign must not hide it
        if (paused) {
            controller.setPaused(true);
            DiagnosticsView.command(SystemClock.uptimeMillis() / 1000.0, Recording.PAUSE);
        }
        requestScan();
        status("מתמרכז: הסתכלו ישר על מרכז המסך");
        return true;
    }

    private void status(String text) {
        lastStatus = text;
        StatusListener l = statusListener;
        if (l != null) l.onStatus(text, running);
    }
}
