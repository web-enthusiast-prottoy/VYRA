package dev.airdesk.vr

import android.opengl.GLES11Ext

/**
 * A window floating in the room. Subclasses provide either an external OES texture
 * (AppWindow / PcWindow) or a standard 2D RGBA texture (MacWindow).
 */
abstract class Window3D(val externalTexture: Boolean = true) {
    val panel = Panel(dist = 2f, free = true)
    val tex = if (externalTexture) Gl.externalTexture() else Gl.texture(mipmaps = false)
    val texTarget get() = if (externalTexture) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else android.opengl.GLES30.GL_TEXTURE_2D
    val texMatrix = FloatArray(16).also { android.opengl.Matrix.setIdentityM(it, 0) }
    @Volatile var closed = false
    var hasFrame = false
        protected set
    var hadContent = true
    internal val controls = WindowControls()
    internal var firstControl = 0
    internal var firstTool = 0
    internal var controlsUntil = 0L
    internal var controlsAlpha = 1f
    var size = 1f
    var movedByUser = false
    var distance = 2f
    var preview: FloatArray? = null
    /** Optional callback fired when a text input inside this window requests the floating 3D keyboard. */
    var onWantKeyboard: (() -> Unit)? = null

    var pixelW = LONG
        protected set
    var pixelH = SHORT
        protected set
    val wide get() = pixelW > pixelH
    val width get() = preview?.get(0) ?: (pixelW * METERS_PER_PX * size)
    val height get() = preview?.get(1) ?: (pixelH * METERS_PER_PX * size)

    abstract val title: String
    abstract fun updateTexture()
    abstract fun resizeTo(widthM: Float, heightM: Float)

    fun clampMeters(m: Float) = pixelsFor(m) * METERS_PER_PX * size
    protected fun pixelsFor(m: Float) = ((m / (METERS_PER_PX * size)).toInt().coerceIn(MIN_PX, MAX_PX) / 2) * 2

    open fun consumeResize(): Boolean = false
    open fun prepareEye(eye: Int) {}
    open fun flip(force: Boolean): Boolean = false

    open fun touchDown(u: Float, v: Float, hand: Boolean) {}
    open fun touchMove(u: Float, v: Float) {}
    /** A classified stroke must never fall back to a click at a clamped edge. */
    open fun touchUp(allowTap: Boolean = true) {}
    open fun touchCancel() = touchUp(allowTap = false)
    open fun scroll(u: Float, v: Float, h: Float, amount: Float) {}
    open fun typeText(text: String) {}
    open fun pressKey(keyCode: Int) {}

    open fun releaseTexture() = Gl.delete(tex)

    companion object {
        const val LONG = 1200
        const val SHORT = 720
        const val METERS_PER_PX = 0.00132f
        const val MIN_PX = 400
        const val MAX_PX = 2000
    }
}
