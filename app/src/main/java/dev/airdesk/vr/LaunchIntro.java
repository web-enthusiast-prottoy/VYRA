package dev.airdesk.vr;

import android.content.res.AssetFileDescriptor;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import android.view.TextureView;
import android.widget.FrameLayout;

import java.io.IOException;

/** One silent launch clip, with all playback and teardown callbacks on the UI thread. */
final class LaunchIntro implements TextureView.SurfaceTextureListener {
    private static final long TIMEOUT_MS = 2800;
    private final FrameLayout root;
    private final FrameLayout overlay;
    private final TextureView video;
    private final Runnable onFinished;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable timeout = this::dismiss;
    private MediaPlayer player;
    private Surface surface;
    private boolean shown, finished;

    LaunchIntro(FrameLayout root, Runnable onFinished) {
        this.root = root;
        this.onFinished = onFinished;
        overlay = new FrameLayout(root.getContext());
        overlay.setBackgroundColor(0xff080c25);
        overlay.setContentDescription("Skip intro");
        overlay.setOnClickListener(view -> dismiss());
        video = new TextureView(root.getContext());
        video.setOpaque(false);
        video.setSurfaceTextureListener(this);
        overlay.addView(video, -1, -1);
    }

    void show() {
        if (shown || finished) return;
        shown = true;
        ui.postDelayed(timeout, TIMEOUT_MS);
        root.addView(overlay, -1, -1);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        if (finished || player != null) return;
        fit(width, height);
        try (AssetFileDescriptor clip = root.getResources().openRawResourceFd(R.raw.vyra_intro)) {
            if (clip == null) {
                dismiss();
                return;
            }
            surface = new Surface(texture);
            player = new MediaPlayer();
            player.setSurface(surface);
            player.setVolume(0f, 0f);
            player.setOnPreparedListener(ready -> {
                if (finished) return;
                try {
                    ready.start();
                } catch (RuntimeException failure) {
                    dismiss();
                }
            });
            player.setOnErrorListener((failed, what, extra) -> {
                dismiss();
                return true;
            });
            player.setOnCompletionListener(done -> {
                if (!finished) overlay.animate().alpha(0f).setDuration(160)
                        .withEndAction(this::dismiss).start();
            });
            player.setDataSource(clip.getFileDescriptor(), clip.getStartOffset(), clip.getLength());
            player.prepareAsync();
        } catch (IOException | RuntimeException failure) {
            dismiss();
        }
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {
        fit(width, height);
    }

    private void fit(int width, int height) {
        if (width <= 0 || height <= 0) return;
        float ratio = (width / (float) height) / (1280f / 576f);
        Matrix transform = new Matrix();
        boolean crop = StartupBackdropKt.cropIntro(width, height);
        float x = crop ? Math.max(1f, 1f / ratio) : Math.min(1f, 1f / ratio);
        float y = crop ? Math.max(1f, ratio) : Math.min(1f, ratio);
        transform.setScale(x, y, width / 2f, height / 2f);
        video.setTransform(transform);
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {}

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        // Let the current view detachment finish before removing the overlay.
        if (!finished) ui.post(timeout);
        return true;
    }

    void dismiss() {
        if (finished) return;
        finished = true;
        ui.removeCallbacks(timeout);
        overlay.animate().cancel();
        video.setSurfaceTextureListener(null);
        if (player != null) player.release();
        if (surface != null) surface.release();
        root.removeView(overlay);
        onFinished.run();
    }
}
