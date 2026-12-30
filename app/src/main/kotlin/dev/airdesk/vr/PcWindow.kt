package dev.airdesk.vr

import android.graphics.SurfaceTexture
import android.util.Log
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean

/** Floating 3D window for Loomis-compatible H.264 TCP PC streaming. */
class PcWindow(private val host: String, private val port: Int, private val post: (() -> Unit) -> Unit) : Window3D(externalTexture = true) {
    private val texture = SurfaceTexture(tex)
    private val surface = Surface(texture)
    private val frameReady = AtomicBoolean()
    private var client: PcStream? = null
    private var generation = 0
    private var resized = false
    private var active = false
    @Volatile private var state = PcStream.State.CONNECTING
    @Volatile private var detail = "Not connected"
    var failures = 0
        private set
    @Volatile private var videoW = 0
    @Volatile private var videoH = 0
    var onChanged: (() -> Unit)? = null

    override val title get() = "PC screen"
    val status get() = detail
    val streaming get() = state == PcStream.State.STREAMING
    val videoWidth get() = videoW
    val videoHeight get() = videoH

    init {
        texture.setOnFrameAvailableListener { frameReady.set(true) }
    }

    override fun updateTexture() {
        if (frameReady.getAndSet(false)) {
            try {
                texture.updateTexImage()
                texture.getTransformMatrix(texMatrix)
                hasFrame = true
            } catch (e: RuntimeException) {
                Log.w("VYRA", "pc screen texture", e)
            }
        }
    }

    override fun resizeTo(widthM: Float, heightM: Float) {
        size = (widthM / (pixelW * METERS_PER_PX)).coerceIn(0.5f, 2.5f)
    }

    override fun consumeResize(): Boolean = resized.also { resized = false }

    fun setActive(on: Boolean) {
        if (closed || on == active) return
        active = on
        if (on) startStream() else stop(join = true, reset = true)
    }

    fun reconnect() {
        if (closed) return
        stop(join = true, reset = false)
        if (active) startStream()
    }

    private fun startStream() {
        if (host.isEmpty()) {
            state = PcStream.State.FAILED; detail = "No PC address set"; onChanged?.invoke(); return
        }
        if (client != null) return
        frameReady.set(false); hasFrame = false
        val id = ++generation
        state = PcStream.State.CONNECTING
        detail = if (PcStreamProtocol.isUsb(host)) "Connecting over USB cable" else "Connecting to $host:$port"
        videoW = 0; videoH = 0
        val stream = PcStream(host, port, surface, object : PcStream.Listener {
            override fun onState(state: PcStream.State, detail: String) = post {
                if (closed || id != generation) return@post
                if (state == PcStream.State.FAILED && this@PcWindow.state != PcStream.State.FAILED) failures++
                this@PcWindow.state = state; this@PcWindow.detail = detail
                onChanged?.invoke()
            }

            override fun onVideoSize(width: Int, height: Int) = post {
                if (closed || id != generation || (width == videoW && height == videoH)) return@post
                videoW = width; videoH = height
                runCatching { texture.setDefaultBufferSize(width, height) }
                val (lw, lh) = PcStreamProtocol.logicalSize(width, height)
                if (lw != pixelW || lh != pixelH) { pixelW = lw; pixelH = lh; resized = true }
                onChanged?.invoke()
            }
        })
        client = stream
        stream.start()
        onChanged?.invoke()
    }

    private fun stop(join: Boolean, reset: Boolean) {
        generation++
        val c = client; client = null
        if (c != null) { if (join) c.stopAndWait() else c.stop() }
        if (reset) {
            frameReady.set(false); hasFrame = false
            state = PcStream.State.CONNECTING; detail = "Paused"
        }
    }

    override fun releaseTexture() {
        stop(join = true, reset = false)
        texture.setOnFrameAvailableListener(null)
        surface.release()
        texture.release()
        super.releaseTexture()
    }
}
