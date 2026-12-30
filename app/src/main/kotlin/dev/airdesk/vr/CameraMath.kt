package dev.airdesk.vr

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/** Pure math helpers for camera FOV, orientation mapping, and aspect-safe hand buffers. */
object CameraMath {
    const val DEFAULT_TAN_X = 0.694f
    const val DEFAULT_TAN_Y = 0.521f
    const val MONO_LANDSCAPE_VFOV_DEG = 64f
    const val MONO_LANDSCAPE_MIN_VFOV_TAN = 0.52f
    const val MONO_PORTRAIT_HFOV_DEG = 60f
    private const val STEREO_MAX_FILL_SCALE = 1.45f

    /**
     * Computes horizontal/vertical half-FOV tangents for a crop of the rear camera sensor
     * matching [targetAspect] (frame width / frame height) in either landscape or portrait.
     */
    fun computeCamTan(
        sensorW: Float,
        sensorH: Float,
        focalMm: Float,
        targetAspect: Float = 4f / 3f,
        zoomRatio: Float = 1f,
    ): Pair<Float, Float> {
        if (sensorW <= 0f || sensorH <= 0f || focalMm <= 0f || targetAspect <= 0f ||
            !sensorW.isFinite() || !sensorH.isFinite() || !focalMm.isFinite() || !targetAspect.isFinite()
        ) {
            return DEFAULT_TAN_X to DEFAULT_TAN_Y
        }
        val safeZoom = if (zoomRatio.isFinite() && zoomRatio > 0f) zoomRatio.coerceIn(0.4f, 4f) else 1f
        val longSide = max(sensorW, sensorH)
        val shortSide = min(sensorW, sensorH)
        // Rotate the sensor frame when the delivered bitmap is portrait so we never crop off the wide side.
        val orientedW = if (targetAspect >= 1f) longSide else shortSide
        val orientedH = if (targetAspect >= 1f) shortSide else longSide
        val sensorAspect = orientedW / orientedH
        val cropW: Float
        val cropH: Float
        if (sensorAspect >= targetAspect) {
            cropH = orientedH
            cropW = orientedH * targetAspect
        } else {
            cropW = orientedW
            cropH = orientedW / targetAspect
        }
        val effectiveFocal = focalMm * safeZoom
        val tanX = (cropW * 0.5f / effectiveFocal).coerceIn(0.35f, 2.2f)
        val tanY = (cropH * 0.5f / effectiveFocal).coerceIn(0.25f, 2.2f)
        return tanX to tanY
    }

    /**
     * Uniformly scales (rawTanX, rawTanY) so passthrough fills the screen cleanly with zero stretching.
     * Both Shaders.SKY_F and MediaPipe projection use this exact returned pair so fingertip dots stay aligned.
     */
    fun effectiveCamTan(
        rawTanX: Float,
        rawTanY: Float,
        viewTanX: Float,
        viewTanY: Float,
        cover: Boolean,
    ): Pair<Float, Float> {
        if (rawTanX <= 0f || rawTanY <= 0f || viewTanX <= 0f || viewTanY <= 0f) {
            return DEFAULT_TAN_X to DEFAULT_TAN_Y
        }
        val coverScale = max(viewTanX / rawTanX, viewTanY / rawTanY)
        val scale = if (cover) max(1f, coverScale) else max(1f, min(coverScale, STEREO_MAX_FILL_SCALE))
        return (rawTanX * scale) to (rawTanY * scale)
    }

    /** Half-FOV tangents (x, y) for mono mode in both landscape and portrait orientations without cropping in. */
    fun monoViewHalfTan(width: Int, height: Int): Pair<Float, Float> {
        val w = max(1, width).toFloat()
        val h = max(1, height).toFloat()
        val aspect = w / h
        return if (aspect >= 1f) {
            val vy = tan(MONO_LANDSCAPE_VFOV_DEG / 2.0 * PI / 180.0).toFloat()
            (vy * aspect) to vy
        } else {
            val vx = tan(MONO_PORTRAIT_HFOV_DEG / 2.0 * PI / 180.0).toFloat()
            vx to (vx / aspect)
        }
    }

    /** Computes ideal optical zoom ratio (< 1.0) so landscape fits comfortably without cropping/zooming in. */
    fun preferredCameraZoom(widePref: Boolean, landscapeMono: Boolean, minZoom: Float, maxZoom: Float): Float {
        val target = when {
            widePref && minZoom < 0.98f -> minZoom.coerceAtLeast(0.55f)
            landscapeMono && minZoom < 0.85f -> minZoom.coerceAtLeast(0.62f)
            else -> 1f
        }
        return target.coerceIn(minZoom, maxZoom)
    }

    /** Aspect-preserving even dimensions for MediaPipe input bitmaps (avoids squishing portrait or 4:3 frames). */
    fun handBufferSize(srcW: Int, srcH: Int, maxSide: Int = 640): Pair<Int, Int> {
        if (srcW <= 0 || srcH <= 0) return maxSide to (maxSide * 3 / 4)
        val scale = min(1f, maxSide.toFloat() / max(srcW, srcH).toFloat())
        fun even(v: Int) = (v and 1.inv()).coerceAtLeast(64)
        return even((srcW * scale).toInt()) to even((srcH * scale).toInt())
    }

    /**
     * Converts a normalized landmark (hx, hy) from a bitmap that already matches the displayed orientation
     * (after flip180 / mirror) directly into (tanX, tanY) view tangents.
     */
    fun displayToViewTangent(
        hx: Float,
        hy: Float,
        tanX: Float,
        tanY: Float,
        out: FloatArray,
        offset: Int,
    ) {
        out[offset] = (hx * 2f - 1f) * tanX
        out[offset + 1] = (1f - hy * 2f) * tanY
    }

    /**
     * Inverse of Shaders.SKY_F UV mapping for an unflipped/unmirrored CameraX bitmap.
     */
    fun bitmapToViewTangent(
        hx: Float,
        hy: Float,
        tanX: Float,
        tanY: Float,
        flip180: Boolean,
        mirror: Boolean,
        out: FloatArray,
        offset: Int,
    ) {
        var sx = hx
        var sy = hy
        if (flip180) {
            sx = 1f - sx
            sy = 1f - sy
        }
        if (mirror) {
            sx = 1f - sx
        }
        displayToViewTangent(sx, sy, tanX, tanY, out, offset)
    }
}
