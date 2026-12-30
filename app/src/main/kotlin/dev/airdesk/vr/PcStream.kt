package dev.airdesk.vr

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.Surface
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer

/** Receives raw Annex B H.264 stream (Loomis-compatible Windows PC stream) directly into [surface]. */
class PcStream(
    private val host: String,
    private val port: Int,
    private val surface: Surface,
    private val listener: Listener,
) {
    private val usb = PcStreamProtocol.isUsb(host)

    interface Listener {
        fun onState(state: State, detail: String)
        fun onVideoSize(width: Int, height: Int)
    }

    enum class State { CONNECTING, STREAMING, FAILED }

    @Volatile private var stopped = false
    @Volatile private var socket: Socket? = null
    @Volatile private var codec: MediaCodec? = null
    private val thread = Thread(::run, "vyra-pc-stream").apply { isDaemon = true }
    private val info = MediaCodec.BufferInfo()
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private var badSps = false
    private var frames = 0
    private var dropped = 0
    private var latencySumUs = 0L
    private var latencyMaxUs = 0L
    private var statSince = System.nanoTime()

    fun start() = thread.start()

    fun stop() {
        stopped = true
        runCatching { socket?.close() }
        runCatching { codec?.stop() }
        runCatching { thread.interrupt() }
    }

    fun stopAndWait(millis: Long = 400) {
        stop()
        runCatching { thread.join(millis) }
    }

    private fun run() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
        var reconnecting = false
        try {
            while (!stopped) {
                var failure: String? = null
                try {
                    listener.onState(
                        State.CONNECTING,
                        when {
                            usb && reconnecting -> USB_UNPLUGGED
                            usb -> "Connecting over USB cable"
                            reconnecting -> "Reconnecting to $host:$port"
                            else -> "Connecting to $host:$port"
                        },
                    )
                    val attempts = when {
                        reconnecting -> RECONNECT_ATTEMPTS
                        usb -> USB_CONNECT_ATTEMPTS
                        else -> CONNECT_ATTEMPTS
                    }
                    val s = connect(attempts, retryUnreachable = reconnecting)
                    if (stopped) return
                    s.getOutputStream().apply { write(PcStreamProtocol.HELLO); flush() }
                    s.soTimeout = START_TIMEOUT_MS
                    val input = DataInputStream(BufferedInputStream(s.getInputStream(), READ_SIZE))
                    val splitter = AnnexBSplitter(::onAccessUnit)
                    val buf = ByteArray(READ_SIZE)
                    var started = false
                    while (!stopped) {
                        val n = try {
                            input.read(buf)
                        } catch (e: SocketTimeoutException) {
                            if (stopped) return
                            failure = "No video from $host:$port; reconnecting"
                            break
                        }
                        if (n < 0) break
                        if (!started) {
                            started = true
                            runCatching { s.soTimeout = SILENCE_TIMEOUT_MS }
                        }
                        splitter.feed(buf, 0, n)
                    }
                    if (!stopped && failure == null) {
                        splitter.flush()
                        failure = if (usb && codec == null) "No PC stream over USB" else "PC stopped sharing"
                    }
                } catch (e: Exception) {
                    if (stopped) return
                    Log.w("VYRA", "pc stream", e)
                    failure = friendly(e)
                } finally {
                    runCatching { socket?.close() }
                    socket = null
                }
                if (failure == null) return
                if (codec != null || reconnecting) {
                    releaseDecoder()
                    reconnecting = true
                    continue
                }
                listener.onState(State.FAILED, failure)
                return
            }
        } finally {
            stopped = true
            runCatching { socket?.close() }
            socket = null
            releaseDecoder()
        }
    }

    private fun releaseDecoder() {
        val c = codec
        codec = null
        if (c != null) { runCatching { c.stop() }; runCatching { c.release() } }
        sps = null; pps = null; badSps = false
    }

    private fun connect(attempts: Int, retryUnreachable: Boolean): Socket {
        var last: Exception? = null
        for (attempt in 1..attempts) {
            if (stopped) throw SocketException("stopped")
            val s = Socket()
            socket = s
            try {
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                return s
            } catch (e: NoRouteToHostException) {
                runCatching { s.close() }
                if (!retryUnreachable) throw e
                last = e
            } catch (e: SocketTimeoutException) {
                runCatching { s.close() }; last = e
            } catch (e: ConnectException) {
                runCatching { s.close() }; last = e
            }
            if (attempt < attempts) {
                listener.onState(
                    State.CONNECTING,
                    if (usb) "Waiting for PC stream over USB" else "Waiting for PC on $host:$port",
                )
                try { Thread.sleep(RETRY_DELAY_MS) } catch (_: InterruptedException) { break }
            }
        }
        throw last ?: SocketException("stopped")
    }

    private fun friendly(e: Exception): String = if (usb) when (e) {
        is SocketTimeoutException -> "No answer over USB; re-plug cable"
        is ConnectException -> "No PC stream over USB"
        is NoRouteToHostException -> USB_LOST
        is MediaCodec.CodecException -> "Decoder error; tap reconnect"
        is java.io.IOException -> "Connection lost; tap reconnect"
        else -> "Can't play stream (${e.javaClass.simpleName})"
    } else when (e) {
        is SocketTimeoutException -> "$host:$port is not answering"
        is ConnectException -> "No PC sharing on $host:$port"
        is NoRouteToHostException -> "$host is not reachable"
        is MediaCodec.CodecException -> "Decoder error; tap reconnect"
        is java.io.IOException -> "Connection lost; tap reconnect"
        else -> "Can't play stream (${e.javaClass.simpleName})"
    }

    private fun onAccessUnit(au: ByteArray) {
        if (stopped) return
        var c = codec
        if (c == null) {
            if (sps == null) PcStreamProtocol.findNal(au, 7)?.let { sps = it.bytes.copyOfRange(it.offset, it.offset + it.length) }
            if (pps == null) PcStreamProtocol.findNal(au, 8)?.let { pps = it.bytes.copyOfRange(it.offset, it.offset + it.length) }
            val s = sps ?: return
            val p = pps ?: return
            val size = PcStreamProtocol.spsSize(s) ?: run {
                if (!badSps) { badSps = true; listener.onState(State.FAILED, "Unsupported video; tap reconnect") }
                return
            }
            val width = size / 8192; val height = size % 8192
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setByteBuffer("csd-0", withStartCode(s))
                setByteBuffer("csd-1", withStartCode(p))
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 20)
                if (Build.VERSION.SDK_INT >= 30) runCatching { setInteger(MediaFormat.KEY_LOW_LATENCY, 1) }
            }
            val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try { decoder.configure(format, surface, null, 0); decoder.start() }
            catch (e: Exception) { runCatching { decoder.release() }; throw e }
            codec = decoder; c = decoder
            listener.onVideoSize(width, height)
            listener.onState(State.STREAMING, if (usb) "Live over USB cable" else "Live from $host")
        }
        try {
            if (!queue(c, au)) { dropped++; return }
            drain(c)
        } catch (e: IllegalStateException) {
            if (!stopped) throw e
        }
    }

    private fun queue(c: MediaCodec, au: ByteArray): Boolean {
        var tries = 0
        while (!stopped) {
            val inIndex = c.dequeueInputBuffer(10_000)
            if (inIndex >= 0) {
                val input = c.getInputBuffer(inIndex) ?: run { c.queueInputBuffer(inIndex, 0, 0, 0, 0); return false }
                input.clear()
                if (au.size > input.capacity()) { c.queueInputBuffer(inIndex, 0, 0, 0, 0); return false }
                input.put(au)
                c.queueInputBuffer(inIndex, 0, au.size, System.nanoTime() / 1000, 0)
                return true
            }
            drain(c)
            if (++tries > 40) return false
        }
        return false
    }

    private fun drain(c: MediaCodec) {
        while (!stopped) {
            val index = c.dequeueOutputBuffer(info, 0)
            when {
                index >= 0 -> {
                    val picture = (info.flags and (MediaCodec.BUFFER_FLAG_CODEC_CONFIG or MediaCodec.BUFFER_FLAG_END_OF_STREAM)) == 0
                    c.releaseOutputBuffer(index, picture)
                    if (picture) countFrame(info.presentationTimeUs)
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = c.outputFormat
                    fun intOr(key: String, fallback: Int) = if (f.containsKey(key)) f.getInteger(key) else fallback
                    val w = intOr(MediaFormat.KEY_WIDTH, 0)
                    val h = intOr(MediaFormat.KEY_HEIGHT, 0)
                    val cropL = intOr("crop-left", 0)
                    val cropR = intOr("crop-right", w - 1)
                    val cropT = intOr("crop-top", 0)
                    val cropB = intOr("crop-bottom", h - 1)
                    val vw = cropR - cropL + 1; val vh = cropB - cropT + 1
                    if (vw > 0 && vh > 0) listener.onVideoSize(vw, vh)
                }
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> return
            }
        }
    }

    private fun countFrame(queuedAtUs: Long) {
        val now = System.nanoTime()
        val latency = (now / 1000 - queuedAtUs).coerceIn(0, STAT_MAX_US)
        frames++; latencySumUs += latency; if (latency > latencyMaxUs) latencyMaxUs = latency
        val elapsed = now - statSince
        if (elapsed >= STAT_PERIOD_NS) {
            Log.i("VYRA", "pc stream: ${frames * 1_000_000_000L / elapsed} fps, dropped $dropped, decode ${latencySumUs / frames / 1000} ms avg")
            frames = 0; dropped = 0; latencySumUs = 0; latencyMaxUs = 0; statSince = now
        }
    }

    private fun withStartCode(nal: ByteArray): ByteBuffer {
        val out = ByteArray(nal.size + 4); out[3] = 1
        System.arraycopy(nal, 0, out, 4, nal.size)
        return ByteBuffer.wrap(out)
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 2000
        const val CONNECT_ATTEMPTS = 3
        const val USB_CONNECT_ATTEMPTS = 25
        const val RECONNECT_ATTEMPTS = 25
        const val START_TIMEOUT_MS = 20_000
        const val SILENCE_TIMEOUT_MS = 10_000
        const val RETRY_DELAY_MS = 700L
        const val USB_UNPLUGGED = "USB cable unplugged; plug it back in"
        const val USB_LOST = "USB connection lost; tap reconnect"
        const val READ_SIZE = 64 * 1024
        const val STAT_PERIOD_NS = 2_000_000_000L
        const val STAT_MAX_US = 5_000_000L
    }
}
