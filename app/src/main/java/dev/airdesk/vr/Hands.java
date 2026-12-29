package dev.airdesk.vr;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.media.Image;

import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Hands {
    interface Listener {
        // Empty points means tracking was lost. Cancel any active gesture in that case.
        void onHand(float x, float y, float gap, boolean down, float[] points, long captureNs);
        void onHandError(String message);
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Listener listener;
    private final HandPointer pointer = new HandPointer();
    private final float[] depth = new float[21];
    private volatile boolean closed;
    private volatile boolean busy = true;
    private HandLandmarker detector;
    private long lastMs = -1;
    private int lastRotation = -1;
    private int[] pixels;

    Hands(Context context, Listener listener) {
        this.listener = listener;
        Context app = context.getApplicationContext();
        worker.execute(() -> {
            try {
                BaseOptions model = BaseOptions.builder()
                        .setModelAssetPath("hand_landmarker.task")
                        .build();
                HandLandmarker.HandLandmarkerOptions options =
                        HandLandmarker.HandLandmarkerOptions.builder()
                                .setBaseOptions(model)
                                .setRunningMode(RunningMode.VIDEO)
                                .setNumHands(1)
                                .setMinHandDetectionConfidence(0.6f)
                                .setMinHandPresenceConfidence(0.6f)
                                .setMinTrackingConfidence(0.5f)
                                .build();
                detector = HandLandmarker.createFromOptions(app, options);
            } catch (RuntimeException | LinkageError error) {
                if (!closed) listener.onHandError("Hand tracking unavailable: " + error.getMessage());
            } finally {
                busy = detector == null;
            }
        });
    }

    // Transfer image ownership even if the worker is still processing the previous frame.
    synchronized void offer(Image image, int clockwiseDegrees) {
        if (closed || busy) {
            image.close();
            return;
        }
        busy = true;
        worker.execute(() -> process(image, clockwiseDegrees));
    }

    synchronized void close() {
        if (closed) return;
        closed = true;
        worker.execute(() -> {
            if (detector != null) detector.close();
            pixels = null;
        });
        worker.shutdown();
    }

    private void process(Image image, int degrees) {
        long time = -1;
        try {
            Bitmap bitmap;
            int rotation = Math.floorMod(degrees, 360);
            try (Image frame = image) {
                if (closed) return;
                time = frame.getTimestamp();
                if (time < 0 || time / 1_000_000L <= lastMs) return;
                lastMs = time / 1_000_000L;
                bitmap = upright(frame, rotation);
            }
            if (closed) {
                bitmap.recycle();
                return;
            }
            try (MPImage input = new BitmapImageBuilder(bitmap).build()) {
                List<List<NormalizedLandmark>> hands = detector.detectForVideo(input, lastMs).landmarks();
                if (closed) return;
                if (lastRotation != -1 && lastRotation != rotation) {
                    lost(time);
                    lastRotation = rotation;
                    return;
                }
                lastRotation = rotation;
                if (hands.isEmpty() || hands.get(0).size() != 21) {
                    lost(time);
                    return;
                }
                float[] points = new float[42];
                for (int i = 0; i < 21; i++) {
                    NormalizedLandmark joint = hands.get(0).get(i);
                    points[2 * i] = joint.x();
                    points[2 * i + 1] = joint.y();
                    depth[i] = joint.z();
                }
                float aspect = (float) input.getHeight() / input.getWidth();
                if (pointer.update(points, depth, aspect, time)) {
                    listener.onHand(pointer.x, pointer.y, pointer.gap, pointer.down, points, time);
                } else {
                    lost(time);
                }
            }
        } catch (RuntimeException | LinkageError error) {
            if (!closed) {
                if (time >= 0) lost(time);
                listener.onHandError("Hand tracking failed: " + error.getMessage());
            }
        } finally {
            busy = false;
        }
    }

    private void lost(long time) {
        pointer.reset();
        listener.onHand(0, 0, 0, false, new float[0], time);
    }

    private Bitmap upright(Image frame, int rotation) {
        if (frame.getFormat() != ImageFormat.YUV_420_888 || rotation % 90 != 0) {
            throw new IllegalArgumentException("Expected YUV camera frames and quarter-turn rotation");
        }
        int width = frame.getWidth(), height = frame.getHeight();
        int outputWidth = rotation % 180 == 0 ? width : height;
        int outputHeight = rotation % 180 == 0 ? height : width;
        if (pixels == null || pixels.length != width * height) {
            pixels = new int[width * height];
        }
        Image.Plane[] planes = frame.getPlanes();
        ByteBuffer y = planes[0].getBuffer(), u = planes[1].getBuffer(), v = planes[2].getBuffer();
        int yStride = planes[0].getRowStride();
        int uStride = planes[1].getRowStride(), vStride = planes[2].getRowStride();
        int uvStep = planes[1].getPixelStride();
        // Walk each source row once. The chroma planes may share interleaved storage.
        int step = rotation == 0 ? 1 : rotation == 180 ? -1 : rotation == 90 ? height : -height;
        for (int row = 0; row < height; row++) {
            int dest;
            switch (rotation) {
                case 90: dest = height - 1 - row; break;
                case 180: dest = (height - row) * width - 1; break;
                case 270: dest = (width - 1) * height + row; break;
                default: dest = row * width;
            }
            int yStart = y.position() + row * yStride;
            int uStart = u.position() + row / 2 * uStride;
            int vStart = v.position() + row / 2 * vStride;
            for (int col = 0; col < width; col++) {
                int uv = col / 2 * uvStep;
                int luma = Math.max(0, (y.get(yStart + col) & 255) - 16) * 298;
                int blue = (u.get(uStart + uv) & 255) - 128;
                int red = (v.get(vStart + uv) & 255) - 128;
                int r = channel(luma + 409 * red);
                int g = channel(luma - 100 * blue - 208 * red);
                int b = channel(luma + 516 * blue);
                pixels[dest] = 0xff000000 | (r << 16) | (g << 8) | b;
                dest += step;
            }
        }
        return Bitmap.createBitmap(pixels, outputWidth, outputHeight, Bitmap.Config.ARGB_8888);
    }

    private static int channel(int value) {
        return Math.max(0, Math.min(255, (value + 128) >> 8));
    }
}
