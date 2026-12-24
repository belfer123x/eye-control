package com.eyecontrol.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.view.Display;

import androidx.annotation.NonNull;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LifecycleOwner;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.Category;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker;
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult;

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

    public interface Listener {
        /** Called on a background thread. x, y in pixels of the mirrored frame. */
        void onFace(float[] x, float[] y, Map<String, Float> blend, int frameW, int frameH, long timeMs);

        void onNoFace(long timeMs);

        void onError(String message);
    }

    private final Context context;
    private final LifecycleOwner owner;
    private final Listener listener;
    private ExecutorService executor;
    private FaceLandmarker landmarker;
    private ProcessCameraProvider provider;
    private ImageAnalysis analysis;
    private long lastTs = -1;

    /** Turning the phone while running: also a half turn, which no configuration change reports. */
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) {}
        @Override public void onDisplayRemoved(int id) {}
        @Override public void onDisplayChanged(int id) {
            if (id == Display.DEFAULT_DISPLAY) followRotation();
        }
    };

    public FaceTracker(Context context, LifecycleOwner owner, Listener listener) {
        this.context = context;
        this.owner = owner;
        this.listener = listener;
    }

    /** Call on the main thread. */
    public void start() {
        executor = Executors.newSingleThreadExecutor();
        try {
            FaceLandmarker.FaceLandmarkerOptions options = FaceLandmarker.FaceLandmarkerOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
                    .setRunningMode(RunningMode.LIVE_STREAM)
                    .setNumFaces(1)
                    .setMinFaceDetectionConfidence(0.5f)
                    .setMinFacePresenceConfidence(0.5f)
                    .setMinTrackingConfidence(0.5f)
                    .setOutputFaceBlendshapes(true)
                    .setResultListener(this::onResult)
                    .setErrorListener(e -> listener.onError("MediaPipe: " + e.getMessage()))
                    .build();
            landmarker = FaceLandmarker.createFromOptions(context, options);
        } catch (Exception e) {
            listener.onError("Could not load the face model: " + e.getMessage());
            return;
        }

        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(context);
        future.addListener(() -> {
            if (executor == null) return; // stopped before the camera was ready
            try {
                provider = future.get();
                analysis = new ImageAnalysis.Builder()
                        .setResolutionSelector(new ResolutionSelector.Builder()
                                .setResolutionStrategy(new ResolutionStrategy(new Size(640, 480),
                                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                                .build())
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build();
                analysis.setAnalyzer(executor, this::analyze);
                provider.unbindAll();
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, analysis);
                displays().registerDisplayListener(displayListener, new Handler(Looper.getMainLooper()));
                followRotation();
            } catch (Exception e) {
                listener.onError("Camera: " + e.getMessage());
            }
        }, ContextCompat.getMainExecutor(context));
    }

    /** Call on the main thread. */
    public void stop() {
        displays().unregisterDisplayListener(displayListener);
        if (provider != null) provider.unbindAll();
        provider = null;
        analysis = null;
        if (executor != null) {
            ExecutorService ex = executor;
            executor = null;
            ex.execute(() -> {
                if (landmarker != null) landmarker.close();
                landmarker = null;
            });
            ex.shutdown();
        }
    }

    private DisplayManager displays() {
        return context.getSystemService(DisplayManager.class);
    }

    /** CameraX reads the rotation once, when it binds. Without this the face lies sideways after a turn. */
    private void followRotation() {
        if (analysis != null) analysis.setTargetRotation(displays().getDisplay(Display.DEFAULT_DISPLAY).getRotation());
    }

    private void analyze(@NonNull ImageProxy proxy) {
        try {
            FaceLandmarker lm = landmarker;
            if (lm == null) return;
            Bitmap frame = proxy.toBitmap();
            Matrix m = new Matrix();
            m.postRotate(proxy.getImageInfo().getRotationDegrees());
            m.postScale(-1f, 1f); // mirror: selfie view
            Bitmap upright = Bitmap.createBitmap(frame, 0, 0, frame.getWidth(), frame.getHeight(), m, true);
            MPImage image = new BitmapImageBuilder(upright).build();
            long ts = Math.max(SystemClock.uptimeMillis(), lastTs + 1); // must increase
            lastTs = ts;
            lm.detectAsync(image, ts);
        } catch (Exception e) {
            Log.w(TAG, "frame failed", e);
        } finally {
            proxy.close();
        }
    }

    private void onResult(FaceLandmarkerResult result, MPImage input) {
        long ts = result.timestampMs();
        List<List<NormalizedLandmark>> faces = result.faceLandmarks();
        if (faces.isEmpty()) {
            listener.onNoFace(ts);
            return;
        }
        int w = input.getWidth(), h = input.getHeight();
        List<NormalizedLandmark> pts = faces.get(0);
        float[] x = new float[pts.size()], y = new float[pts.size()];
        for (int i = 0; i < pts.size(); i++) {
            x[i] = pts.get(i).x() * w; // pixels, so x and y use the same unit
            y[i] = pts.get(i).y() * h;
        }
        Map<String, Float> blend = null;
        if (result.faceBlendshapes().isPresent() && !result.faceBlendshapes().get().isEmpty()) {
            blend = new HashMap<>();
            for (Category c : result.faceBlendshapes().get().get(0)) blend.put(c.categoryName(), c.score());
        }
        listener.onFace(x, y, blend, w, h, ts);
    }
}
