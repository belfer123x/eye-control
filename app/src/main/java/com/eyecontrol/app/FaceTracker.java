package com.eyecontrol.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.view.Display;

import androidx.annotation.NonNull;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.CameraState;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.Category;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker;
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Front camera (CameraX) -> MediaPipe Face Landmarker (478 points + blendshapes).
 * Frames are mirrored so the image looks like a selfie: the user's right is
 * on the image's right.
 */
public class FaceTracker {
    private static final String TAG = "FaceTracker";
    private static final String MODEL = "face_landmarker.task"; // in app/src/main/assets

    private static final long WATCH_MS = 1000;       // how often to check that frames arrive
    private static final long OPEN_WAIT_MS = 5000;   // a slow phone may need this long to open the camera
    private static final long STALL_MS = 2500;       // no frame for this long = something is wrong
    private static final long RETRY_MS = 10000;      // between attempts to open the camera again
    private static final int MAX_FAILURES = 10;      // failed frames in a row before the model is reloaded

    public interface Listener {
        /** Called on a background thread. x, y in pixels of the mirrored frame. Must not wait for the main thread. */
        void onFace(float[] x, float[] y, Map<String, Float> blend, int frameW, int frameH, long timeMs);

        void onNoFace(long timeMs);

        /** Short Hebrew text. Once per problem, not once per frame. */
        void onError(String message);

        /** The problem from the last onError is gone: frames arrive again. Any thread. */
        default void onRecovered() {
        }
    }

    private final Context context;
    private final LifecycleOwner owner;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile long frameGapMs; // 0 = every frame
    private Session session;          // main thread only

    public FaceTracker(Context context, LifecycleOwner owner, Listener listener) {
        this.context = context;
        this.owner = owner;
        this.listener = listener;
    }

    /** Call on the main thread. */
    public void start() {
        if (session != null) return;
        session = new Session();
        session.start();
    }

    /** Call on the main thread. The listener is not called again after this returns. */
    public void stop() {
        Session s = session;
        session = null;
        if (s != null) s.stop();
    }

    /** Fewer frames = less battery and heat, for example while paused. 0 = no cap. Any thread, any time. */
    public void setMaxFps(int fps) {
        frameGapMs = fps <= 0 ? 0 : Math.max(1, 1000 / fps);
    }

    /**
     * One start()..stop() run. Every run has its own object, so a late callback of an
     * old run can never touch a newer one.
     */
    private final class Session {
        // any thread
        private final Object lock = new Object();
        private volatile boolean stopped; // changes only under the lock
        private volatile boolean modelReady;
        private volatile long lastFrameMs;

        // main thread only
        private final ExecutorService worker = Executors.newSingleThreadExecutor();
        private final DisplayManager displays = context.getSystemService(DisplayManager.class);
        private ProcessCameraProvider provider;
        private ImageAnalysis analysis;
        private LiveData<CameraState> cameraState;
        private long waitFrom, nextRetry;
        private boolean cameraReported;
        private int busyTries;

        // worker thread only: the model is created, used and closed on one thread
        private FaceLandmarker landmarker;
        private Bitmap raw, upright; // reused: detectForVideo is done with the pixels when it returns
        private Canvas canvas;
        private MPImage image;
        private final Matrix matrix = new Matrix();
        private final Paint paint = new Paint();
        private final Rect area = new Rect();
        private int rotation = -1;
        private long lastTs = -1, nextDue;
        private int failures;
        private boolean reloaded, modelReported;

        private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int id) {
            }

            @Override
            public void onDisplayRemoved(int id) {
            }

            @Override
            public void onDisplayChanged(int id) {
                if (id == Display.DEFAULT_DISPLAY) updateRotation();
            }
        };
        private final Observer<CameraState> stateLog = s -> {
            if (s != null && s.getError() != null) Log.w(TAG, "camera " + s);
        };
        private final Runnable watchdog = this::watch;

        // -------------------------------------------------------- main thread

        void start() {
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC));
            worker.execute(this::loadModel);
            try {
                displays.registerDisplayListener(displayListener, main);
                ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(context);
                future.addListener(() -> {
                    if (stopped) return; // stop() came first
                    try {
                        provider = future.get();
                        if (!provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                            fail("לא נמצאה מצלמה קדמית", null);
                            return;
                        }
                        bind();
                        main.postDelayed(watchdog, WATCH_MS);
                    } catch (Exception e) {
                        fail(cameraText(e), e);
                    }
                }, ContextCompat.getMainExecutor(context));
            } catch (Exception e) {
                fail(cameraText(e), e);
            }
        }

        void stop() {
            synchronized (lock) { // waits for a callback that is running right now
                if (stopped) return;
                stopped = true;
            }
            main.removeCallbacks(watchdog);
            displays.unregisterDisplayListener(displayListener);
            unbind();
            provider = null;
            worker.execute(this::closeModel);
            worker.shutdown(); // runs what is already queued, then ends
        }

        /** Start did not work: tell the user and clean up, so that start() can be called again. */
        private void fail(String text, Exception e) {
            Log.w(TAG, "start failed", e);
            error(text);
            stop();
            if (session == this) session = null;
        }

        private void bind() {
            waitFrom = SystemClock.uptimeMillis();
            nextRetry = waitFrom + OPEN_WAIT_MS;
            analysis = new ImageAnalysis.Builder()
                    .setResolutionSelector(new ResolutionSelector.Builder()
                            .setResolutionStrategy(new ResolutionStrategy(new Size(640, 480),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                            .build())
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build();
            updateRotation();
            analysis.setAnalyzer(worker, this::analyze);
            cameraState = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
                    .getCameraInfo().getCameraState();
            cameraState.observeForever(stateLog);
        }

        private void unbind() {
            if (cameraState != null) cameraState.removeObserver(stateLog);
            cameraState = null;
            if (analysis != null) {
                analysis.clearAnalyzer();
                if (provider != null) provider.unbind(analysis);
            }
            analysis = null;
        }

        /** The phone was turned: without this the face arrives sideways. */
        private void updateRotation() {
            Display d = displays.getDisplay(Display.DEFAULT_DISPLAY);
            if (d != null && analysis != null) analysis.setTargetRotation(d.getRotation());
        }

        /** Another app can take the camera, or the camera can just go silent. */
        private void watch() {
            if (stopped) return;
            main.postDelayed(watchdog, WATCH_MS);
            updateRotation();
            long now = SystemClock.uptimeMillis();
            if (!modelReady || !owner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)) {
                waitFrom = now; // no frames expected yet
                nextRetry = now + OPEN_WAIT_MS;
                return;
            }
            long last = lastFrameMs;
            if (last >= waitFrom && now - last < STALL_MS) {
                nextRetry = 0;
                busyTries = 0;
                if (cameraReported) {
                    cameraReported = false;
                    synchronized (lock) {
                        if (!stopped) listener.onRecovered();
                    }
                }
                return;
            }
            if (now < nextRetry) return;
            CameraState s = cameraState == null ? null : cameraState.getValue();
            if (!cameraReported) {
                cameraReported = true;
                error(stateText(s));
            }
            nextRetry = now + RETRY_MS;
            // Waiting for another app to let go: CameraX opens the camera again by itself.
            // Still, every third time try anyway: without the camera there is no way to control the phone.
            if (isBusy(s) && ++busyTries % 3 != 0) return;
            try {
                unbind();
                bind();
            } catch (Exception e) {
                Log.w(TAG, "camera did not open again", e);
            }
            nextRetry = now + RETRY_MS;
        }

        private boolean isBusy(CameraState s) {
            if (s == null) return false;
            int code = s.getError() == null ? 0 : s.getError().getCode();
            return s.getType() == CameraState.Type.PENDING_OPEN || code == CameraState.ERROR_CAMERA_IN_USE
                    || code == CameraState.ERROR_MAX_CAMERAS_IN_USE;
        }

        private String cameraText(Exception e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof SecurityException) return "אין הרשאה למצלמה";
            }
            return "המצלמה לא נפתחה. אפשר לנסות שוב";
        }

        private String stateText(CameraState s) {
            if (isBusy(s)) return "המצלמה בשימוש באפליקציה אחרת";
            int code = s == null || s.getError() == null ? 0 : s.getError().getCode();
            switch (code) {
                case CameraState.ERROR_CAMERA_DISABLED:
                    return "המצלמה חסומה בהגדרות הטלפון";
                case CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED:
                    return "מצב נא לא להפריע חוסם את המצלמה";
                default:
                    return "אין תמונה מהמצלמה. מתבצע ניסיון נוסף";
            }
        }

        // -------------------------------------------------------- any thread

        private void error(String text) {
            synchronized (lock) {
                if (!stopped) listener.onError(text);
            }
        }

        // -------------------------------------------------------- worker thread

        private void loadModel() {
            if (stopped) return;
            try {
                // VIDEO and not LIVE_STREAM: the result comes back on this thread, so nothing can
                // arrive after close(), and the bitmaps can be used again for the next frame.
                landmarker = FaceLandmarker.createFromOptions(context,
                        FaceLandmarker.FaceLandmarkerOptions.builder()
                                .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
                                .setRunningMode(RunningMode.VIDEO)
                                .setNumFaces(1)
                                .setMinFaceDetectionConfidence(0.5f)
                                .setMinFacePresenceConfidence(0.5f)
                                .setMinTrackingConfidence(0.5f)
                                .setOutputFaceBlendshapes(true)
                                .build());
                modelReady = true;
            } catch (Exception | LinkageError e) {
                Log.w(TAG, "model failed", e);
                main.post(() -> {
                    if (!stopped) fail("טעינת זיהוי הפנים נכשלה", null);
                });
            }
        }

        private void closeModel() {
            try {
                if (landmarker != null) landmarker.close();
            } catch (RuntimeException e) {
                Log.w(TAG, "close failed", e);
            }
            landmarker = null;
            if (image != null) image.close(); // also frees the upright bitmap
            image = null;
            upright = null;
            raw = null;
        }

        private void analyze(@NonNull ImageProxy proxy) {
            try {
                long now = SystemClock.uptimeMillis();
                lastFrameMs = now;
                if (stopped || landmarker == null) return;
                long gap = frameGapMs;
                if (gap > 0) {
                    if (now < nextDue - 8) return; // 8 ms: camera frames are never exactly on time
                    nextDue = Math.max(nextDue + gap, now);
                }
                drawUpright(proxy);
                long ts = Math.max(now, lastTs + 1); // must increase
                lastTs = ts;
                FaceLandmarkerResult result = landmarker.detectForVideo(image, ts);
                if (result == null) return;
                failures = 0;
                reloaded = false;
                deliver(result, upright.getWidth(), upright.getHeight(), ts);
            } catch (Exception e) {
                Log.w(TAG, "frame failed", e);
                if (++failures >= MAX_FAILURES) modelStuck();
            } finally {
                proxy.close();
            }
        }

        /** Many failed frames in a row: a fresh model once, and if that does not help tell the user once. */
        private void modelStuck() {
            failures = 0;
            if (!reloaded) {
                reloaded = true;
                closeModel();
                loadModel();
            } else if (!modelReported) {
                modelReported = true;
                error("זיהוי הפנים הפסיק לעבוד. כדאי לעצור ולהתחיל שוב");
            }
        }

        /** Copies the frame into the reused upright bitmap: turned to the phone's rotation and mirrored. */
        private void drawUpright(ImageProxy proxy) {
            int w = proxy.getWidth(), h = proxy.getHeight();
            ImageProxy.PlaneProxy plane = proxy.getPlanes()[0];
            ByteBuffer pixels = plane.getBuffer();
            int stride = plane.getRowStride(); // can be wider than the picture
            pixels.rewind();
            Bitmap frame;
            if (stride % 4 == 0 && pixels.remaining() >= stride * h) {
                if (raw == null || raw.getWidth() != stride / 4 || raw.getHeight() != h) {
                    raw = Bitmap.createBitmap(stride / 4, h, Bitmap.Config.ARGB_8888);
                }
                raw.copyPixelsFromBuffer(pixels);
                frame = raw;
            } else {
                frame = proxy.toBitmap();
            }
            int degrees = proxy.getImageInfo().getRotationDegrees();
            if (upright == null || degrees != rotation || area.width() != w || area.height() != h) {
                rotation = degrees;
                area.set(0, 0, w, h);
                matrix.reset();
                matrix.postRotate(degrees);
                matrix.postScale(-1f, 1f); // mirror: selfie view
                RectF r = new RectF(area);
                matrix.mapRect(r);
                matrix.postTranslate(-r.left, -r.top);
                if (image != null) image.close();
                upright = Bitmap.createBitmap(Math.round(r.width()), Math.round(r.height()), Bitmap.Config.ARGB_8888);
                image = new BitmapImageBuilder(upright).build();
                canvas = new Canvas(upright);
                canvas.setMatrix(matrix);
            }
            canvas.drawBitmap(frame, area, area, paint);
        }

        private void deliver(FaceLandmarkerResult result, int w, int h, long ts) {
            List<List<NormalizedLandmark>> faces = result.faceLandmarks();
            float[] x = null, y = null;
            Map<String, Float> blend = null;
            if (!faces.isEmpty()) {
                List<NormalizedLandmark> pts = faces.get(0);
                x = new float[pts.size()];
                y = new float[pts.size()];
                for (int i = 0; i < x.length; i++) {
                    NormalizedLandmark p = pts.get(i);
                    x[i] = p.x() * w; // pixels, so x and y use the same unit
                    y[i] = p.y() * h;
                }
                if (result.faceBlendshapes().isPresent() && !result.faceBlendshapes().get().isEmpty()) {
                    blend = new HashMap<>(128);
                    for (Category c : result.faceBlendshapes().get().get(0)) blend.put(c.categoryName(), c.score());
                }
            }
            synchronized (lock) {
                if (stopped) return;
                if (modelReported) {
                    modelReported = false;
                    listener.onRecovered();
                }
                if (x == null) listener.onNoFace(ts);
                else listener.onFace(x, y, blend, w, h, ts);
            }
        }
    }
}
