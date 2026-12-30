package dev.airdesk.vr

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Records a flat 1080p30 MP4 to Movies/VYRA on Android 10+ using the hardware encoder. */
class DemoRecorder private constructor(
    private val context: Context,
    private val uri: Uri,
    private val fd: ParcelFileDescriptor,
    val name: String,
    private val codec: MediaCodec,
    private val input: Surface,
    private val muxer: MediaMuxer,
    private val surface: EGLSurface,
) {
    private var track = -1
    @Volatile private var muxing = false
    @Volatile private var stopping = false
    private var frames = 0
    @Volatile private var encoded = 0
    private var behindSince = 0L
    private val drainer = Thread(::drain, "vyra-demo-encoder").apply { start() }

    fun frame(timeNs: Long, draw: () -> Unit): Boolean {
        if (!drainer.isAlive) return false
        if (frames - encoded > MAX_IN_FLIGHT) {
            val now = SystemClock.uptimeMillis()
            if (behindSince == 0L) behindSince = now
            return now - behindSince < 2000
        }
        behindSince = 0L
        val display = EGL14.eglGetCurrentDisplay()
        val ctx = EGL14.eglGetCurrentContext()
        val drawSurface = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        val readSurface = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        if (!EGL14.eglMakeCurrent(display, surface, surface, ctx)) return false
        try {
            draw()
            EGLExt.eglPresentationTimeANDROID(display, surface, timeNs)
            EGL14.eglSwapBuffers(display, surface)
            frames++
        } finally {
            EGL14.eglMakeCurrent(display, drawSurface, readSurface, ctx)
        }
        return true
    }

    fun stop() {
        stopping = true
        runCatching { codec.signalEndOfInputStream() }
        drainer.join(3000)
        runCatching { codec.stop() }
        codec.release()
        if (muxing) runCatching { muxer.stop() }.onFailure { Log.w("VYRA", "could not finalize demo", it) }
        runCatching { muxer.release() }
        runCatching { fd.close() }
        EGL14.eglDestroySurface(EGL14.eglGetCurrentDisplay(), surface)
        input.release()
        val resolver = context.contentResolver
        if (muxing) {
            if (Build.VERSION.SDK_INT >= 29) {
                runCatching { resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) }
            }
        } else runCatching { resolver.delete(uri, null, null) }
        Log.i("VYRA", "demo: finished $frames frames -> $name")
    }

    private fun drain() {
        val info = MediaCodec.BufferInfo()
        var errors = 0
        try {
            while (true) {
                val index = try {
                    codec.dequeueOutputBuffer(info, 20_000)
                } catch (e: IllegalStateException) {
                    if (stopping || ++errors > 200) throw e
                    Thread.sleep(5)
                    continue
                }
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxing = true
                    }
                    index >= 0 -> {
                        val data = codec.getOutputBuffer(index)
                        if (data != null && muxing && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            data.position(info.offset)
                            data.limit(info.offset + info.size)
                            muxer.writeSampleData(track, data, info)
                            encoded++
                        }
                        codec.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("VYRA", "demo encoder", e)
        }
    }

    companion object {
        const val WIDTH = 1920
        const val HEIGHT = 1080
        const val FPS = 30
        private const val MAX_IN_FLIGHT = 3

        fun start(context: Context): DemoRecorder? {
            if (Build.VERSION.SDK_INT < 29) return null
            var codec: MediaCodec? = null
            var input: Surface? = null
            var uri: Uri? = null
            var fd: ParcelFileDescriptor? = null
            val resolver = context.contentResolver
            return try {
                val name = "vyra-demo-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".mp4"
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/VYRA")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("could not create file")
                fd = resolver.openFileDescriptor(uri, "rw") ?: error("could not open file")
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, 24_000_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                    if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LATENCY, 1)
                }
                codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                input = codec.createInputSurface()
                codec.start()
                val display = EGL14.eglGetCurrentDisplay()
                val config = currentConfig(display) ?: error("EGL config not found")
                val surface = EGL14.eglCreateWindowSurface(display, config, input, intArrayOf(EGL14.EGL_NONE), 0)
                if (surface == null || surface == EGL14.EGL_NO_SURFACE) error("could not create encoder surface: ${EGL14.eglGetError()}")
                val muxer = MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                Log.i("VYRA", "demo: started Movies/VYRA/$name")
                DemoRecorder(context.applicationContext, uri, fd, name, codec, input, muxer, surface)
            } catch (e: Exception) {
                Log.e("VYRA", "could not start demo recording", e)
                runCatching { fd?.close() }
                uri?.let { u -> runCatching { resolver.delete(u, null, null) } }
                input?.release()
                runCatching { codec?.stop() }
                codec?.release()
                null
            }
        }

        private fun currentConfig(display: android.opengl.EGLDisplay): EGLConfig? {
            val id = IntArray(1)
            EGL14.eglQueryContext(display, EGL14.eglGetCurrentContext(), EGL14.EGL_CONFIG_ID, id, 0)
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_CONFIG_ID, id[0], EGL14.EGL_NONE), 0, configs, 0, 1, count, 0)
            return if (count[0] > 0) configs[0] else null
        }
    }
}
