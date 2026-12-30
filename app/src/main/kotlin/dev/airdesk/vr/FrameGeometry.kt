package dev.airdesk.vr

import kotlin.math.max
import kotlin.math.min

/** Camera-space tangents. Keep true angular scale and avoid landscape crop zoom-in. */
class FrameGeometry {
    val bounds = FloatArray(4)
    val left get() = bounds[0]
    val bottom get() = bounds[1]
    val right get() = bounds[2]
    val top get() = bounds[3]
    fun x(u: Float) = left + (right - left) * u
    fun y(v: Float) = top + (bottom - top) * v

    fun camera(width: Int, height: Int, tanX: Float, tanY: Float) {
        val aspect = width.coerceAtLeast(1).toFloat() / height.coerceAtLeast(1)
        val ty = if (aspect > 1.05f) {
            // Preserve portrait-like vertical FOV in landscape instead of zooming 2x into a 4:3 crop.
            max(min(tanY, tanX / aspect), min(CameraMath.MONO_LANDSCAPE_MIN_VFOV_TAN, tanY.coerceAtLeast(0.54f)))
        } else {
            min(tanY, tanX / aspect)
        }
        symmetric(ty * aspect, ty)
    }

    fun symmetric(tx: Float, ty: Float) {
        bounds[0] = -tx; bounds[1] = -ty; bounds[2] = tx; bounds[3] = ty
    }

    // Solve the asymmetric OpenGL frustum for a point at z = -1, widening landscape if overly cropped.
    fun projection(p: FloatArray, aspect: Float = 0f) {
        var l = (p[8] - 1f) / p[0]
        var r = (p[8] + 1f) / p[0]
        var b = (p[9] - 1f) / p[5]
        var t = (p[9] + 1f) / p[5]
        val halfY = (t - b) * 0.5f
        if (aspect > 1.05f && halfY >= 0.05f && halfY < CameraMath.MONO_LANDSCAPE_MIN_VFOV_TAN) {
            val scale = CameraMath.MONO_LANDSCAPE_MIN_VFOV_TAN / halfY
            l *= scale; r *= scale; b *= scale; t *= scale
        }
        bounds[0] = l; bounds[2] = r
        bounds[1] = b; bounds[3] = t
    }
}
