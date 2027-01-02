package dev.airdesk.vr

import android.content.Context
import android.graphics.Bitmap
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.os.SystemClock
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.hypot

/**
 * Floating 3D window for VYRA's native macOS companion (mac/VYRA.app via MacLink HTTP/MJPEG).
 * Connects wirelessly over Wi-Fi (direct IP or Bonjour `_vyra._tcp.`) or over USB (`127.0.0.1`),
 * and supports interactive click, drag, and scroll when "Allow remote control" is enabled on the Mac.
 */
class MacWindow(
    private val context: Context,
    private val code: String,
    private val host: String?,
    private val port: Int,
    private val post: (() -> Unit) -> Unit,
) : Window3D(externalTexture = false) {
    private var link: MacLink? = null
    private var nsdManager: NsdManager? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val pendingBitmap = AtomicReference<Bitmap?>(null)
    private var texW = 0
    private var texH = 0
    private var resized = false
    private var active = false
    private var dragging = false
    private var startU = 0f
    private var startV = 0f
    private var lastU = 0f
    private var lastV = 0f
    private var lastMove = 0L

    @Volatile var detail = if (host != null) "Connecting to $host" else "Searching Wi-Fi & USB"
        private set
    @Volatile var controlEnabled = false
        private set
    @Volatile var videoW = 0
        private set
    @Volatile var videoH = 0
        private set
    var onChanged: (() -> Unit)? = null
    var onBadCode: (() -> Unit)? = null

    override val title get() = "Mac screen"

    override fun updateTexture() {
        val bmp = pendingBitmap.getAndSet(null) ?: return
        val w = bmp.width
        val h = bmp.height
        Gl.bind(0, tex, GL_TEXTURE_2D)
        if (w != texW || h != texH) {
            GLUtils.texImage2D(GL_TEXTURE_2D, 0, bmp, 0)
            texW = w; texH = h
        } else {
            GLUtils.texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, bmp)
        }
        hasFrame = true
        bmp.recycle()
    }

    override fun resizeTo(widthM: Float, heightM: Float) {
        size = (widthM / (pixelW * METERS_PER_PX)).coerceIn(0.5f, 2.5f)
    }

    override fun consumeResize(): Boolean = resized.also { resized = false }

    fun setActive(on: Boolean) {
        if (closed || on == active) return
        active = on
        if (on) startLink() else stopLink()
    }

    fun reconnect() {
        if (closed) return
        stopLink()
        if (active) startLink()
    }

    private fun startLink() {
        if (link != null) return
        detail = if (host != null) "Connecting to $host" else "Searching Wi-Fi & USB"
        link = MacLink(code, host, port) { bitmap, state, enabled ->
            val oldDetail = detail
            val oldCtrl = controlEnabled
            detail = state
            controlEnabled = enabled
            if (bitmap != null) {
                val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                if (copy != null) {
                    pendingBitmap.getAndSet(copy)?.recycle()
                    val bw = bitmap.width
                    val bh = bitmap.height
                    if (bw != videoW || bh != videoH) {
                        videoW = bw; videoH = bh
                        val (lw, lh) = PcStreamProtocol.logicalSize(bw, bh)
                        if (lw != pixelW || lh != pixelH) { pixelW = lw; pixelH = lh; resized = true }
                    }
                }
            }
            if (state == "Check the pairing code") {
                post { if (!closed) onBadCode?.invoke() }
            }
            if (oldDetail != state || oldCtrl != enabled || resized) {
                post { if (!closed) onChanged?.invoke() }
            }
        }
        if (host == null) startDiscovery()
        onChanged?.invoke()
    }

    private fun startDiscovery() {
        val mgr = runCatching { context.getSystemService(NsdManager::class.java) }.getOrNull() ?: return
        nsdManager = mgr
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { mgr.stopServiceDiscovery(this) }
            }
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (closed || link == null) return
                @Suppress("DEPRECATION")
                runCatching {
                    mgr.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val addr = info.host ?: return
                            if (addr is Inet4Address && !addr.isLoopbackAddress) {
                                addr.hostAddress?.let { link?.setDiscoveredHost(it) }
                            }
                        }
                    })
                }
            }
        }
        discoveryListener = listener
        runCatching { mgr.discoverServices("_vyra._tcp.", NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun stopDiscovery() {
        val mgr = nsdManager
        val listener = discoveryListener
        nsdManager = null
        discoveryListener = null
        if (mgr != null && listener != null) {
            runCatching { mgr.stopServiceDiscovery(listener) }
        }
    }

    private fun stopLink() {
        stopDiscovery()
        link?.close()
        link = null
        pendingBitmap.getAndSet(null)?.recycle()
        hasFrame = false
        controlEnabled = false
        detail = "Paused"
    }

    override fun touchDown(u: Float, v: Float, hand: Boolean) {
        if (!controlEnabled) return
        startU = u; startV = v; lastU = u; lastV = v
        dragging = false
        lastMove = SystemClock.uptimeMillis()
    }

    override fun touchMove(u: Float, v: Float) {
        if (!controlEnabled) return
        val now = SystemClock.uptimeMillis()
        if (!dragging && hypot((u - startU) * pixelW, (v - startV) * pixelH) > 10f) {
            dragging = true
            link?.event("down", startU, startV, 0)
        }
        if (dragging && now - lastMove > 32) {
            link?.event("move", u, v, 0)
            lastMove = now
        }
        lastU = u; lastV = v
    }

    override fun touchCancel() {
        if (dragging && controlEnabled) link?.event("up", lastU, lastV, 0)
        dragging = false
    }

    override fun touchUp(allowTap: Boolean) {
        if (!controlEnabled) return
        if (dragging) link?.event("up", lastU, lastV, 0)
        else if (allowTap) link?.event("click", startU, startV, 0)
        dragging = false
    }

    override fun scroll(u: Float, v: Float, h: Float, amount: Float) {
        if (!controlEnabled) return
        link?.event("scroll", u, v, (-amount * 120f).toInt().coerceIn(-900, 900))
    }

    override fun releaseTexture() {
        stopLink()
        super.releaseTexture()
    }
}
