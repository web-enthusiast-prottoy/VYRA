package dev.airdesk.vr

import kotlin.math.hypot

/** Ratios are relative to the projected palm, independent of camera resolution and mirroring. */
internal object HandGestures {
    // Never let a loose saved calibration turn visibly separated tips into a pinch.
    fun nearContact(image: Float, world: Float, depthGap: Float, bend: Float): Boolean {
        if (image !in 0f..0.155f || world !in 0f..0.265f || depthGap !in 0f..0.225f) return false
        if (image > .115f && world > .205f) return false
        return bend.isFinite() && (bend >= .045f || depthGap <= .12f)
    }

    /** Require an extended, split index/middle pair, two folded fingers, and a free thumb. */
    fun victory(j: FloatArray): Boolean {
        if (j.size < 42) return false
        fun distance(a: Int, b: Int) = hypot(j[2*a] - j[2*b], j[2*a+1] - j[2*b+1])
        val palm = maxOf(distance(0, 9), distance(5, 17))
        if (!palm.isFinite() || palm < .035f) return false
        fun extended(base: Int) = distance(base, base+3) > palm * .65f &&
            distance(0, base+3) > distance(0, base+1) + palm * .27f
        fun folded(base: Int) = distance(0, base+3) < distance(0, base+1) - palm * .10f
        return extended(5) && extended(9) && folded(13) && folded(17) &&
            distance(8, 12) > palm * .48f && distance(8, 12) > distance(6, 10) * 1.28f &&
            distance(4, 8) > palm * .55f
    }

    // Measure the raw pinch midpoint, before cursor damping. Tangents of .034 and .060
    // correspond to about two and three-and-a-half degrees near the middle of the view.
    fun dragIntent(dx: Float, dy: Float, previousX: Float, previousY: Float): Boolean {
        val travel = hypot(dx, dy)
        return travel >= .060f || (travel >= .034f && dx * previousX + dy * previousY > travel * .016f)
    }
}

/** One action per deliberate pose. A single bad detection must not repeat it. */
internal class VoiceGesture {
    private var since = -1L
    private var last = -1L
    private var latched = false

    fun update(matches: Boolean, now: Long): Boolean {
        if (last >= 0 && now - last > 220L) reset()
        if (!matches) {
            since = -1L
            return false
        }
        last = now
        if (since < 0) since = now
        if (latched || now - since < 550L) return false
        latched = true
        return true
    }

    fun reset() {
        since = -1L
        last = -1L
        latched = false
    }
}
