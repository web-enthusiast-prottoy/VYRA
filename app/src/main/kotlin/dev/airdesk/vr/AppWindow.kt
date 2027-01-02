package dev.airdesk.vr

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot

/** A Shizuku virtual display rendered inside a 3D floating window. */
class AppWindow(val app: AppEntry, startWide: Boolean, private val shell: ShellClient) : Window3D(externalTexture = true) {
    private val texture = SurfaceTexture(tex)
    val surface = Surface(texture)
    private val frameReady = AtomicBoolean()

    @Volatile var displayId = -1
    @Volatile var launchedAt = SystemClock.uptimeMillis()
    override val title get() = app.label
    private var lastFlip = 0L

    init {
        hadContent = false
        pixelW = if (startWide) LONG else SHORT
        pixelH = if (startWide) SHORT else LONG
        texture.setDefaultBufferSize(pixelW, pixelH)
        texture.setOnFrameAvailableListener { frameReady.set(true) }
    }

    override fun updateTexture() {
        if (frameReady.getAndSet(false)) {
            texture.updateTexImage()
            texture.getTransformMatrix(texMatrix)
            hasFrame = true
        }
    }

    override fun resizeTo(widthM: Float, heightM: Float) {
        val w = pixelsFor(widthM)
        val h = pixelsFor(heightM)
        if (w == pixelW && h == pixelH) return
        pixelW = w
        pixelH = h
        texture.setDefaultBufferSize(pixelW, pixelH)
        shell.call { it.resizeDisplay(displayId, pixelW, pixelH, DPI) }
    }

    override fun flip(force: Boolean): Boolean {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastFlip < 1200) return false
        lastFlip = now
        pixelW = pixelH.also { pixelH = pixelW }
        texture.setDefaultBufferSize(pixelW, pixelH)
        shell.call { it.resizeDisplay(displayId, pixelW, pixelH, DPI) }
        return true
    }

    private var downTime = 0L
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var deadZone = 26f

    override fun touchDown(u: Float, v: Float, hand: Boolean) {
        deadZone = if (hand) 12f else 26f
        downTime = SystemClock.uptimeMillis()
        startX = u * pixelW
        startY = v * pixelH
        dragging = false
        send(MotionEvent.ACTION_DOWN, startX, startY)
    }

    override fun touchMove(u: Float, v: Float) {
        val x = u * pixelW
        val y = v * pixelH
        if (!dragging) {
            if (hypot(x - startX, y - startY) < deadZone) return
            dragging = true
        }
        send(MotionEvent.ACTION_MOVE, x, y)
        lastX = x
        lastY = y
    }

    override fun touchCancel() {
        send(MotionEvent.ACTION_CANCEL, if (dragging) lastX else startX, if (dragging) lastY else startY)
        dragging = false
    }

    override fun touchUp(allowTap: Boolean) {
        if (dragging) send(MotionEvent.ACTION_UP, lastX, lastY)
        else if (allowTap) send(MotionEvent.ACTION_UP, startX, startY)
        else touchCancel()
    }

    private fun send(action: Int, x: Float, y: Float) {
        shell.call { it.touch(displayId, action, x.coerceIn(0f, pixelW - 1f), y.coerceIn(0f, pixelH - 1f), downTime) }
    }

    override fun scroll(u: Float, v: Float, h: Float, amount: Float) {
        shell.call { it.scroll(displayId, u * pixelW, v * pixelH, h, amount) }
    }

    override fun typeText(text: String) {
        if (displayId < 0 || text.isEmpty()) return
        shell.call { it.text(displayId, text) }
    }

    override fun pressKey(keyCode: Int) {
        if (displayId < 0) return
        shell.call {
            it.key(displayId, KeyEvent.ACTION_DOWN, keyCode, 0)
            it.key(displayId, KeyEvent.ACTION_UP, keyCode, 0)
        }
    }

    override fun releaseTexture() {
        surface.release()
        texture.release()
        super.releaseTexture()
    }

    companion object {
        const val DPI = 270
    }
}
