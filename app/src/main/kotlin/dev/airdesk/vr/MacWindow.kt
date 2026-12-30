package dev.airdesk.vr

import android.graphics.Bitmap
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.hypot

/**
 * Floating 3D window for VYRA's native macOS companion (mac/VYRA.app via MacLink HTTP/MJPEG).
 * Supports interactive click, drag, and scroll when "Allow remote control" is enabled on the Mac.
 */
class MacWindow(private val code: String, private val post: (() -> Unit) -> Unit) : Window3D(externalTexture = false) {
    private var link: MacLink? = null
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

    @Volatile var detail = "Connecting over USB"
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
        detail = "Connecting over USB"
        link = MacLink(code) { bitmap, state, enabled ->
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
        onChanged?.invoke()
    }

    private fun stopLink() {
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

    override fun touchUp() {
        if (!controlEnabled) return
        if (dragging) link?.event("up", lastU, lastV, 0)
        else link?.event("click", startU, startV, 0)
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
