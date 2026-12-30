package dev.airdesk.vr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class RoomMapTest {
    private fun rect(o: FloatArray, u: FloatArray, v: FloatArray, vertical: Boolean) = RoomPlane(
        floatArrayOf(
            o[0], o[1], o[2],
            o[0] + u[0], o[1] + u[1], o[2] + u[2],
            o[0] + u[0] + v[0], o[1] + u[1] + v[1], o[2] + u[2] + v[2],
            o[0] + v[0], o[1] + v[1], o[2] + v[2],
        ),
        vertical,
    )

    private fun wall(x0: Float, z0: Float, x1: Float, z1: Float, h: Float = 2.6f) =
        rect(floatArrayOf(x0, 0f, z0), floatArrayOf(x1 - x0, 0f, z1 - z0), floatArrayOf(0f, h, 0f), true)

    private fun slab(x0: Float, x1: Float, z0: Float, z1: Float) =
        rect(floatArrayOf(x0, 0f, z0), floatArrayOf(x1 - x0, 0f, 0f), floatArrayOf(0f, 0f, z1 - z0), false)

    private fun lRoom(): List<RoomPlane> = listOf(
        wall(0f, 0f, 4f, 0f),
        wall(4f, 0f, 4f, 3f),
        wall(1.5f, 3f, 4f, 3f),
        wall(1.5f, 2.4f, 1.5f, 3f),
        wall(0f, 2.4f, 1.5f, 2.4f),
        wall(0f, 0f, 0f, 2.4f),
        slab(0f, 4f, 0f, 2.4f),
        slab(1.5f, 4f, 2.4f, 3f),
    )

    private fun toLive(saved: List<RoomPlane>, yaw: Float, tx: Float, ty: Float, tz: Float): List<RoomPlane> {
        val c = cos(yaw); val s = sin(yaw)
        return saved.map { p ->
            val c3 = FloatArray(p.corners.size)
            for (k in 0 until p.count) {
                val dx = p.corners[k * 3] - tx; val dy = p.corners[k * 3 + 1] - ty; val dz = p.corners[k * 3 + 2] - tz
                c3[k * 3] = c * dx - s * dz; c3[k * 3 + 1] = dy; c3[k * 3 + 2] = s * dx + c * dz
            }
            RoomPlane(c3, p.vertical)
        }
    }

    private fun wrap(a: Float): Float {
        var v = a % (2f * Math.PI.toFloat())
        if (v > Math.PI) v -= (2f * Math.PI).toFloat()
        if (v <= -Math.PI) v += (2f * Math.PI).toFloat()
        return v
    }

    @Test fun mapSurvivesSaveAndLoad() {
        val saved = lRoom()
        val back = RoomMap.parse(RoomMap(saved).format())
        assertNotNull(back)
        assertEquals(saved.size, back!!.walls.size)
        assertNull(RoomMap.parse(""))
        assertNull(RoomMap.parse("vyra-room 2\nW 0 4 0 0 0 1 0 0 1 0 1 0 0 1\n"))
    }

    @Test fun exactRoomIsFound() {
        val saved = lRoom()
        val yaw = 0.7f; val tx = 1.6f; val ty = 1.35f; val tz = 1.1f
        val live = toLive(listOf(saved[0], saved[1], saved[6]), yaw, tx, ty, tz)
        val r = RoomAlign.solve(live, saved)
        assertNotNull(r)
        assertEquals(0f, abs(wrap(r!!.yaw - yaw)), 0.01f)
        val out = FloatArray(3)
        r.toSaved(0f, 0f, 0f, out)
        assertEquals(tx, out[0], 0.02f)
        assertEquals(ty, out[1], 0.02f)
        assertEquals(tz, out[2], 0.02f)
    }

    @Test fun differentRoomIsRejected() {
        val saved = listOf(wall(0f, 0f, 4f, 0f), wall(4f, 0f, 4f, 3f), slab(0f, 4f, 0f, 3f))
        val other = listOf(wall(0f, 0f, 6f, 0f), wall(6f, 0f, 6f, 5f), slab(0f, 6f, 0f, 5f))
        val live = toLive(other, 0.2f, 3f, 1.3f, 2.5f)
        assertNull(RoomAlign.solve(live, saved))
    }
}
