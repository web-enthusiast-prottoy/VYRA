package dev.airdesk.vr

import kotlin.math.abs
import kotlin.math.pow

/** Per-window toolbar motion. Time-based so a slow frame cannot leave buttons half open. */
internal class WindowControls {
    var expanded = false
        private set
    var editingTilt = false
    private var changedAt = 0L
    private var start = 0f
    var reveal = 0f
        private set

    fun setExpanded(value: Boolean, now: Long) {
        if (value == expanded) return
        start = reveal
        changedAt = now
        expanded = value
        if (!value) editingTilt = false
    }

    fun update(now: Long) {
        val t = ((now - changedAt) / if (expanded) 320f else 190f).coerceIn(0f, 1f)
        // A small overshoot when opening, a quick smooth contraction when closing.
        val u = t - 1f
        reveal = if (expanded) 1f + (1f - start) * u * u * (2.25f * u + 1.25f)
            else start * (1f - t * t * (3f - 2f * t))
    }

    companion object {
        const val IDLE_ALPHA = 0f
        const val DOCK_WIDTH = 0.84f
        const val DOCK_HEIGHT = 0.185f
        const val GRIP_X = -.095f
        const val GRIP_Y = .125f
        const val GRIP_WIDTH = .56f
        const val GRIP_HEIGHT = .185f
        const val GRIP_BAR_W = .46f
        const val GRIP_BAR_H = .068f
        const val TOGGLE_X = .31f
        const val ROW_Y = .325f

        fun onGrip(x: Float, below: Float) =
            abs(x - GRIP_X) <= GRIP_WIDTH / 2 && abs(below - GRIP_Y) <= GRIP_HEIGHT / 2

        fun depthFactor(reach: Float): Float {
            // Ignore small changes in apparent palm size so Z-depth tremor doesn't pump the window.
            val delta = (abs(reach - 1f) - .095f).coerceAtLeast(0f)
            val corrected = if (reach < 1f) 1f - delta else 1f + delta
            return corrected.coerceIn(.40f, 2.5f).pow(1.55f)
        }

        /** Projects a corner resize drag onto the window's locked aspect ratio without distortion. */
        fun lockedResizeMeters(
            curW: Float,
            curH: Float,
            dragW: Float,
            dragH: Float,
            minPx: Int,
            maxPx: Int,
            metersPerPx: Float,
        ): Pair<Float, Float> {
            val safeW = curW.coerceAtLeast(0.05f)
            val safeH = curH.coerceAtLeast(0.05f)
            val minM = minPx * metersPerPx
            val maxM = maxPx * metersPerPx
            val minScale = maxOf(minM / safeW, minM / safeH)
            val maxScale = minOf(maxM / safeW, maxM / safeH).coerceAtLeast(minScale)
            val denom = (safeW * safeW + safeH * safeH).coerceAtLeast(1e-4f)
            val projScale = ((dragW * safeW + dragH * safeH) / denom).coerceIn(minScale, maxScale)
            return (safeW * projScale) to (safeH * projScale)
        }
    }
}
