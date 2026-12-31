package dev.airdesk.vr

import android.opengl.Matrix

class Element(var x: Float, var y: Float, var w: Float, var h: Float, val mode: Int) {
    val restX = x
    val restY = y
    var z = 0f
    var radius = 0f
    var tex = 0
    /** Front layer of the icon. */
    var front = 0
    var color = floatArrayOf(1f, 1f, 1f, 1f)
    var alpha = 1f
    /** How far it moves toward the viewer when gazed at (meters). */
    var lift = 0f
    var hitPad = 0f
    var blocks = mode == Shaders.GLASS
    var window: Window3D? = null
    var grab = false
    /** Window corner resize handle. */
    var corner = false
    /** Tutorial slider handle. */
    var slider = false
    var page = -1
    var onClick: (() -> Unit)? = null
    var onLong: (() -> Unit)? = null
    var tooltip: String? = null
    var hover = 0f
    var press = 0f
    var drawScale = 1f
    var disabled = false
    var allowDwell = true

    val interactive get() = onClick != null || window != null || grab || corner || slider
}

/**
 * A flat surface in space. Positive yaw is left, positive pitch is up (degrees).
 * UI panels follow the head; windows ([free]) stay at a fixed point in the room.
 */
class Panel(var yaw: Float = 0f, var pitch: Float = 0f, var dist: Float, val free: Boolean = false) {
    val elements = ArrayList<Element>()
    val matrix = FloatArray(16)
    var alpha = 0f
    var dim = 1f
    var visible = false
    var targetYaw = yaw
    var targetPitch = pitch
    // Local rotations affect rendering and hit tests without moving the room anchor.
    var pitchTrim = 0
    var rollTrim = 0
    private var tilt = 0f
    private var roll = 0f
    val pos = FloatArray(3)
    val targetPos = FloatArray(3)
    var scale = 1f
    var targetScale = 1f

    fun add(e: Element): Element = e.also(elements::add)

    fun rebuild(build: () -> Unit) {
        val old = ArrayList(elements)
        elements.clear()
        build()
        if (old.size == elements.size) for (i in old.indices) elements[i].hover = old[i].hover
    }

    fun settle() {
        yaw = targetYaw
        pitch = targetPitch
        tilt = pitchTrim.toFloat()
        roll = rollTrim.toFloat()
        scale = targetScale
        targetPos.copyInto(pos)
    }

    /** Apply world corrections in the camera frame, preserving any in-flight placement animation. */
    internal fun followAnchor(point: FloatArray) {
        for (i in 0..2) {
            pos[i] = point[i] + (pos[i] - targetPos[i])
            targetPos[i] = point[i]
        }
    }

    fun update(ease: Float, anchor: FloatArray, orientation: FloatArray? = null, offsetY: Float = 0f) {
        yaw += (((targetYaw - yaw + 540f) % 360f + 360f) % 360f - 180f) * ease
        pitch += (targetPitch - pitch) * ease
        scale += (targetScale - scale) * ease
        alpha += ((if (visible) 1f else 0f) - alpha) * ease
        if (visible && alpha > 0.995f) alpha = 1f
        if (orientation != null) {
            // A launcher uses one captured camera basis, including roll. Keep the same transform for picking.
            orientation.copyInto(matrix)
            for (i in 0..2) {
                pos[i] = anchor[i] - orientation[8 + i] * dist + orientation[4 + i] * offsetY * scale
                matrix[12 + i] = pos[i]
            }
        } else if (free) for (i in 0..2) pos[i] += (targetPos[i] - pos[i]) * ease
        else {
            direction(yaw, pitch, pos)
            for (i in 0..2) pos[i] = anchor[i] + pos[i] * dist
        }
        if (orientation == null) {
            Matrix.setIdentityM(matrix, 0)
            Matrix.translateM(matrix, 0, pos[0], pos[1], pos[2])
            Matrix.rotateM(matrix, 0, yaw, 0f, 1f, 0f)
            tilt += (pitchTrim - tilt) * ease
            roll += (rollTrim - roll) * ease
            Matrix.rotateM(matrix, 0, pitch + tilt, 1f, 0f, 0f)
            if (roll != 0f) Matrix.rotateM(matrix, 0, roll, 0f, 0f, 1f)
        }
        Matrix.translateM(matrix, 0, 0f, 0f, -(1f - alpha) * 0.25f)
        Matrix.scaleM(matrix, 0, scale, scale, scale)
    }

    fun intersect(origin: FloatArray, dir: FloatArray, out: FloatArray): Boolean {
        val s = scale * scale
        // Include the depth offset applied during fades, exactly as rendered.
        val x = origin[0] - matrix[12]
        val y = origin[1] - matrix[13]
        val z = origin[2] - matrix[14]
        fun local(c: Int, a: Float, b: Float, d: Float) = (matrix[c] * a + matrix[c + 1] * b + matrix[c + 2] * d) / s
        val dz = local(8, dir[0], dir[1], dir[2])
        if (dz * scale > -0.05f) return false
        val t = -local(8, x, y, z) / dz
        if (t <= 0f) return false
        out[0] = local(0, x, y, z) + local(0, dir[0], dir[1], dir[2]) * t
        out[1] = local(4, x, y, z) + local(4, dir[0], dir[1], dir[2]) * t
        out[2] = t
        return true
    }

    companion object {
        fun direction(yaw: Float, pitch: Float, out: FloatArray) {
            val a = Math.toRadians(yaw.toDouble())
            val b = Math.toRadians(pitch.toDouble())
            out[0] = (-Math.sin(a) * Math.cos(b)).toFloat()
            out[1] = Math.sin(b).toFloat()
            out[2] = (-Math.cos(a) * Math.cos(b)).toFloat()
        }
    }
}
