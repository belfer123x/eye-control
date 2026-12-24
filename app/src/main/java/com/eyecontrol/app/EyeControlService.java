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

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;

import com.eyecontrol.app.core.ActionMenu;
import com.eyecontrol.app.core.Controller;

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

    // finding buttons for the magnet, on a background thread
    private HandlerThread scanThread;
    private Handler scanHandler;
    private volatile boolean scanQueued;

    private final BroadcastReceiver notificationReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (ACTION_STOP.equals(i.getAction())) stopControl();
            else if (ACTION_CENTER.equals(i.getAction())) recenter();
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
        IntentFilter f = new IntentFilter(ACTION_STOP);
        f.addAction(ACTION_CENTER);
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
        main.post(periodicScan);
        status(Prefs.hasGains(this) ? "פועל: הסתכלו ישר על מרכז המסך"
                : "פועל. מומלץ ללחוץ \"כיול\" פעם אחת");
    }

    public void stopControl() {
        if (!running) return;
        running = false;
        main.removeCallbacks(periodicScan);
        if (tracker != null) tracker.stop();
        tracker = null;
        lifecycle.setCurrentState(Lifecycle.State.CREATED);
        hideCursor();
        stopForeground(STOP_FOREGROUND_REMOVE);
        status("נעצר");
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
        if (controller != null) {
            controller.requestCenter();
            status("מתמרכז: הסתכלו ישר על מרכז המסך");
        }
    }

    /** 5-dot calibration of the head range. */
    public void calibrate() {
        if (!running || controller == null) {
            status("צריך ללחוץ התחלה קודם");
            return;
        }
        controller.startCalibration(SystemClock.uptimeMillis() / 1000.0);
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
        p.gravity = Gravity.TOP | Gravity.START;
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
        hideMenu();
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

    /** Full screen size in pixels for the current rotation (same coordinates as gestures). */
    @SuppressWarnings("deprecation")
    private int[] screenSize() {
        Display d = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Point p = new Point();
        d.getRealSize(p);
        return new int[] {p.x, p.y};
    }

    // ------------------------------------------------------------ buttons for the magnet

    private void requestScan() {
        if (scanHandler == null || scanQueued || !config.snap) return;
        scanQueued = true;
        scanHandler.postDelayed(() -> {
            scanQueued = false;
            List<float[]> rects = findButtons();
            main.post(() -> {
                if (controller != null) controller.snapper.setTargets(menuTargets(rects));
            });
        }, 250);
    }

    /** Clickable things on screen, as {left, top, right, bottom} in screen pixels. */
    @SuppressWarnings("deprecation")
    private List<float[]> findButtons() {
        List<float[]> out = new ArrayList<>();
        int[] s = screenSize();
        float maxArea = 0.35f * s[0] * s[1];
        Rect r = new Rect();
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
                queue.add(root);
                int seen = 0;
                while (!queue.isEmpty() && seen++ < MAX_NODES) {
                    AccessibilityNodeInfo n = queue.poll();
                    if (n == null) continue;
                    if (n.isVisibleToUser()
                            && (n.isClickable() || n.isLongClickable() || n.isCheckable() || n.isEditable())) {
                        n.getBoundsInScreen(r);
                        float area = (float) r.width() * r.height();
                        if (r.width() > 4 && r.height() > 4 && area < maxArea) {
                            out.add(new float[] {r.left, r.top, r.right, r.bottom});
                        }
                    }
                    for (int i = 0; i < n.getChildCount(); i++) {
                        AccessibilityNodeInfo c = n.getChild(i);
                        if (c != null) queue.add(c);
                    }
                }
            }
        } catch (Exception ignored) {
            // windows can vanish while we look: just use what we found
        }
        return out;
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
        if (menuTook(a, screen)) return;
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
                status("בהשהיה: לעצום עיניים שוב לכמה שניות כדי להמשיך");
                break;
            case CALIBRATED:
                Prefs.saveGains(this, config.gains);
                status("הכיול נשמר. עכשיו הסתכלו ישר על מרכז המסך");
                break;
            case CALIBRATION_FAILED:
                status("הכיול לא הצליח: צריך להזיז את הראש לכל נקודה. אפשר לנסות שוב");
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
            if (ranOut) status("פועל");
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
        boolean wasOpen = menu.isOpen();
        ActionMenu.Result r = menu.tap(now, a.x, a.y);
        if (r.kind == ActionMenu.Kind.TAP) return false; // a normal tap: perform() sends it
        placeMenu(s);
        if (menu.isOpen() != wasOpen) {
            controller.snapper.setTargets(menuTargets(new ArrayList<>()));
            if (wasOpen) requestScan();
        }
        performMenu(r, s);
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
            case SCROLL_DOWN: // same strokes as the face gestures
                gesture(w / 2, h * 0.70f, w / 2, h * 0.35f, 350);
                break;
            case SCROLL_UP:
                gesture(w / 2, h * 0.35f, w / 2, h * 0.70f, 350);
                break;
            case SWIPE_RIGHT: // away from the edges: a swipe from the edge means "back"
                gesture(w * 0.20f, h / 2, w * 0.80f, h / 2, 250);
                break;
            case SWIPE_LEFT:
                gesture(w * 0.80f, h / 2, w * 0.20f, h / 2, 250);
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

    private void status(String text) {
        StatusListener l = statusListener;
        if (l != null) l.onStatus(text, running);
    }
}
