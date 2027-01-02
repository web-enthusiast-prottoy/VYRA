package dev.airdesk.vr

import android.app.Activity
import android.graphics.SurfaceTexture
import android.net.Uri
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Local 2D / 3D-Stereo spatial cinema video player (inspired by Batash VR ChatGPT Movie.java),
 * decoding directly to an external GL SurfaceTexture via Media3 ExoPlayer.
 */
class MovieWindow(
    private val activity: Activity,
    private val uri: Uri,
    override val title: String = "Local Cinema",
) : Window3D(externalTexture = true) {
    private val texture = SurfaceTexture(tex)
    private val surface = Surface(texture)
    private val frameReady = AtomicBoolean()
    private val baseMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val eyeCrop = FloatArray(16)

    @Volatile private var player: ExoPlayer? = null
    @Volatile private var resizePending = false
    @Volatile private var videoW = LONG
    @Volatile private var videoH = SHORT
    @Volatile var format = 0 // 0: Flat, 1: 3D SBS, 2: 3D Top/Bottom
        private set
    @Volatile var speedIdx = 0
        private set
    @Volatile var playing = false
        private set
    @Volatile var durationMs = 0L
        private set
    @Volatile var positionMs = 0L
        private set
    @Volatile var statusText = "Loading video…"
        private set
    var onChanged: (() -> Unit)? = null

    private var caption: String? = null
    private var errorText: String? = null

    init {
        hadContent = true
        pixelW = LONG
        pixelH = SHORT
        texture.setDefaultBufferSize(pixelW, pixelH)
        texture.setOnFrameAvailableListener { frameReady.set(true) }
        activity.runOnUiThread(::startPlayer)
    }

    private fun startPlayer() {
        if (closed) return
        try {
            val exo = ExoPlayer.Builder(activity).build()
            exo.addListener(object : Player.Listener {
                override fun onVideoSizeChanged(size: VideoSize) {
                    if (size.width > 0 && size.height > 0) {
                        videoW = (size.width * size.pixelWidthHeightRatio).toInt().coerceIn(320, 3840)
                        videoH = size.height.coerceIn(240, 2160)
                        recomputeBounds()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    errorText = "Playback error · ${error.errorCodeName}"
                    refreshLabel()
                }

                override fun onCues(cues: CueGroup) {
                    caption = cues.cues.firstOrNull()?.text?.toString()?.takeIf { it.isNotBlank() }
                    refreshLabel()
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing = isPlaying
                    refreshLabel()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    durationMs = exo.duration.coerceAtLeast(0L)
                    positionMs = exo.currentPosition.coerceAtLeast(0L)
                    refreshLabel()
                }
            })
            exo.setVideoSurface(surface)
            exo.setMediaItem(MediaItem.fromUri(uri))
            exo.prepare()
            exo.play()
            player = exo
            refreshLabel()
        } catch (e: Exception) {
            Log.e("VYRA", "MovieWindow start failed", e)
            errorText = "Couldn't play video"
            refreshLabel()
        }
    }

    private fun recomputeBounds() {
        val effW = if (format == 1) (videoW / 2).coerceAtLeast(320) else videoW
        val effH = if (format == 2) (videoH / 2).coerceAtLeast(240) else videoH
        val targetW = if (effW >= effH) LONG else (LONG * effW / effH).coerceIn(MIN_PX, MAX_PX)
        val targetH = if (effW >= effH) (LONG * effH / effW).coerceIn(MIN_PX, MAX_PX) else LONG
        if (targetW != pixelW || targetH != pixelH) {
            pixelW = (targetW / 2) * 2
            pixelH = (targetH / 2) * 2
            texture.setDefaultBufferSize(videoW.coerceAtLeast(pixelW), videoH.coerceAtLeast(pixelH))
            resizePending = true
        }
    }

    private fun refreshLabel() {
        statusText = errorText ?: caption ?: "${if (playing) "Playing" else "Paused"} · ${speeds[speedIdx]}× · ${formats[format]}"
        onChanged?.invoke()
    }

    fun formatLabel() = formats[format]
    fun speedLabel() = "${speeds[speedIdx]}×"

    fun togglePlay() = activity.runOnUiThread {
        val exo = player ?: return@runOnUiThread
        if (exo.isPlaying) exo.pause() else play()
        positionMs = exo.currentPosition.coerceAtLeast(0L)
        durationMs = exo.duration.coerceAtLeast(0L)
    }

    fun pause() = activity.runOnUiThread {
        player?.pause()
    }

    fun play() = activity.runOnUiThread {
        val exo = player ?: return@runOnUiThread
        if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(0L)
        exo.play()
    }

    fun seekBy(deltaMs: Long) = activity.runOnUiThread {
        val exo = player ?: return@runOnUiThread
        val dur = exo.duration.coerceAtLeast(0L)
        val next = (exo.currentPosition + deltaMs).coerceIn(0L, if (dur > 0L) dur else Long.MAX_VALUE)
        exo.seekTo(next)
        positionMs = next
    }

    fun seekTo(targetMs: Long) = activity.runOnUiThread {
        val exo = player ?: return@runOnUiThread
        val dur = exo.duration.coerceAtLeast(0L)
        val next = targetMs.coerceIn(0L, if (dur > 0L) dur else targetMs.coerceAtLeast(0L))
        exo.seekTo(next)
        positionMs = next
    }

    fun nextFormat() {
        setFormat((format + 1) % formats.size)
    }

    fun setFormat(index: Int) {
        if (index !in formats.indices || index == format) return
        format = index
        recomputeBounds()
        refreshLabel()
    }

    fun nextSpeed() {
        setSpeed(speeds[(speedIdx + 1) % speeds.size])
    }

    fun setSpeed(rate: Float) {
        val index = speeds.indexOfFirst { it == rate }
        if (index < 0) return
        speedIdx = index
        val speed = speeds[speedIdx]
        activity.runOnUiThread { player?.setPlaybackSpeed(speed) }
        refreshLabel()
    }

    override fun consumeResize(): Boolean {
        if (!resizePending) return false
        resizePending = false
        return true
    }

    override fun updateTexture() {
        if (frameReady.getAndSet(false)) {
            texture.updateTexImage()
            texture.getTransformMatrix(baseMatrix)
            baseMatrix.copyInto(texMatrix)
            hasFrame = true
        }
    }

    override fun prepareEye(eye: Int) {
        computeEyeCropMatrix(baseMatrix, format, eye, eyeCrop, texMatrix)
    }

    override fun resizeTo(widthM: Float, heightM: Float) {
        val w = pixelsFor(widthM)
        val h = pixelsFor(heightM)
        if (abs(w - pixelW) < 4 && abs(h - pixelH) < 4) return
        pixelW = w
        pixelH = h
    }

    private var tapU = 0f
    private var tapV = 0f

    override fun touchDown(u: Float, v: Float, hand: Boolean) {
        tapU = u
        tapV = v
    }

    override fun touchUp(allowTap: Boolean) {
        if (closed || !allowTap) return
        val u = tapU
        val v = tapV
        if (v > 0.88f && durationMs > 0L) {
            val seekMs = (u.coerceIn(0f, 1f) * durationMs).toLong()
            activity.runOnUiThread {
                player?.seekTo(seekMs)
                positionMs = seekMs
            }
        } else {
            togglePlay()
        }
    }

    override fun releaseTexture() {
        val exo = player
        player = null
        activity.runOnUiThread { exo?.release() }
        surface.release()
        texture.release()
        super.releaseTexture()
    }

    companion object {
        private val speeds = floatArrayOf(1f, 1.25f, 1.5f, 2f, 0.75f)
        private val formats = arrayOf("Flat", "3D SBS", "3D TB")

        /**
         * Applies optional per-eye half-frame UV crop before [base] transform (`out = base * crop`).
         * Tested cleanly on the JVM without requiring an OpenGL context.
         */
        fun computeEyeCropMatrix(
            base: FloatArray,
            format: Int,
            eye: Int,
            scratchCrop: FloatArray,
            out: FloatArray,
        ) {
            if (format != 1 && format != 2) {
                base.copyInto(out)
                return
            }
            for (i in 0..15) scratchCrop[i] = 0f
            scratchCrop[0] = 1f; scratchCrop[5] = 1f; scratchCrop[10] = 1f; scratchCrop[15] = 1f
            val e = eye.coerceIn(0, 1)
            if (format == 1) {
                scratchCrop[0] = 0.5f
                scratchCrop[12] = e * 0.5f
            } else {
                scratchCrop[5] = 0.5f
                scratchCrop[13] = if (e == 0) 0.5f else 0f
            }
            // Multiply out = base * scratchCrop manually so JVM unit tests don't hit unmocked android.opengl.Matrix.
            for (col in 0..3) {
                val c = col * 4
                val b0 = scratchCrop[c]; val b1 = scratchCrop[c + 1]; val b2 = scratchCrop[c + 2]; val b3 = scratchCrop[c + 3]
                for (row in 0..3) {
                    out[c + row] = base[row] * b0 + base[4 + row] * b1 + base[8 + row] * b2 + base[12 + row] * b3
                }
            }
        }
    }
}
