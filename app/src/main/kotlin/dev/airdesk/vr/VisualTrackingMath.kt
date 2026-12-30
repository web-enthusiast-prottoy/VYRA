package dev.airdesk.vr

import kotlin.math.*

/** Column-major GL head rotations and view rays (x, y, -1). */
internal object VisualTrackingMath {
    fun identity() = FloatArray(16) { if (it % 5 == 0) 1f else 0f }

    fun compose(a: FloatArray, b: FloatArray) = identity().also { out ->
        for (i in 0..2) for (j in 0..2) {
            val c = 4 * j
            out[i + c] = a[i] * b[c] + a[i + 4] * b[c + 1] + a[i + 8] * b[c + 2]
        }
    }

    /** Relative view rotation currentᵀ · previous. */
    fun relative(previous: FloatArray, current: FloatArray) = FloatArray(16).also { out ->
        out[15] = 1f
        for (i in 0..2) for (j in 0..2) {
            for (k in 0..2) out[i + 4 * j] += current[4 * i + k] * previous[4 * j + k]
        }
    }

    fun angle(r: FloatArray) = acos(((r[0] + r[5] + r[10] - 1f) * .5f).coerceIn(-1f, 1f))

    fun project(r: FloatArray, x: Double, y: Double): Pair<Double, Double>? {
        val depth = r[10] - x * r[2] - y * r[6]
        if (depth < .35) return null
        return (x * r[0] + y * r[4] - r[8]) / depth to (x * r[1] + y * r[5] - r[9]) / depth
    }

    // Monocular scale is unobservable. Treat dominant features as a plane 2 m away.
    fun displacement(head: FloatArray, tx: Float, ty: Float, scale: Float): FloatArray {
        val distance = 2f / scale
        return FloatArray(3) { i ->
            -distance * (head[i] * tx + head[4 + i] * ty) + head[8 + i] * (distance - 2f)
        }
    }

    // Without a rotation sensor, interpret the image shift as a turn, not a translation.
    fun turn(tx: Float, ty: Float, roll: Float): FloatArray {
        val dx = cos(roll) * tx + sin(roll) * ty
        val dy = -sin(roll) * tx + cos(roll) * ty
        val yaw = atan2(dx, hypot(1f, dy))
        val pitch = -atan(dy)
        val y = identity().apply { this[0] = cos(yaw); this[10] = cos(yaw); this[8] = sin(yaw); this[2] = -sin(yaw) }
        val x = identity().apply { this[5] = cos(pitch); this[10] = cos(pitch); this[6] = sin(pitch); this[9] = -sin(pitch) }
        val z = identity().apply { this[0] = cos(roll); this[5] = cos(roll); this[1] = -sin(roll); this[4] = sin(roll) }
        return compose(compose(y, x), z)
    }

    /** Re-orthogonalize the interpolated basis so long sessions do not skew the view. */
    fun blend(a: FloatArray, b: FloatArray, fraction: Float): FloatArray {
        // Nearly opposite basis vectors can cancel on reacquisition after a long gap.
        if (a[8] * b[8] + a[9] * b[9] + a[10] * b[10] < -.95f) return b.copyOf()
        val r = identity()
        for (i in 0..6) r[i] = a[i] + fraction * (b[i] - a[i])
        fun normalize(offset: Int): Boolean {
            val n = hypot(r[offset], hypot(r[offset + 1], r[offset + 2]))
            if (n < .0001f) return false
            for (i in offset..offset + 2) r[i] /= n
            return true
        }
        if (!normalize(0)) return b.copyOf()
        val dot = r[0] * r[4] + r[1] * r[5] + r[2] * r[6]
        for (i in 0..2) r[i + 4] -= r[i] * dot
        if (!normalize(4)) return b.copyOf()
        for (i in 0..2) {
            val j = (i + 1) % 3
            val k = (i + 2) % 3
            r[8 + i] = r[j] * r[4 + k] - r[k] * r[4 + j]
        }
        return r
    }
}
