package dev.airdesk.vr

import com.google.ar.core.Pose
import kotlin.math.PI
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowAnchorTest {
    @Test fun cameraAndAnchorShareOneWorldOriginEvenAfterWalking() {
        val initial = floatArrayOf(1f, 2f, 3f)
        val scene = AnchorSpace.sceneFromAr((PI / 2).toFloat(), initial)
        assertArrayEquals(FloatArray(3), scene.transformPoint(initial), 1e-5f)
        val target = floatArrayOf(0f, 0f, -2f)
        val point = scene.inverse().transformPoint(target)
        assertArrayEquals(floatArrayOf(3f, 2f, 3f), point, 1e-5f)
        val walked = scene.transformPoint(floatArrayOf(1.5f, 2f, 4f))
        assertArrayEquals(floatArrayOf(1f, 0f, -0.5f), walked, 1e-5f)
        assertArrayEquals(target, scene.transformPoint(point), 1e-5f)
    }

    @Test fun wallAnchorPreservesStandOffAndRejectsDistantPlanes() {
        val q = sqrt(0.5f)
        val wall = Pose(floatArrayOf(0f, 0f, -2f), floatArrayOf(q, 0f, 0f, q))
        val point = floatArrayOf(0.7f, 1f, -1.93f)
        val projected = AnchorSpace.project(wall, point, 0.12f)!!
        assertArrayEquals(floatArrayOf(0.7f, 1f, -2f), projected.translation, 1e-5f)
        val offset = projected.inverse().transformPoint(point)
        assertArrayEquals(point, projected.transformPoint(offset), 1e-5f)
        assertNull(AnchorSpace.project(wall, point, 0.03f))
    }

    @Test fun worldCorrectionsPreserveUserControlsAndRemainingAnimation() {
        val panel = Panel(yaw = 40f, pitch = -10f, dist = 2f, free = true)
        panel.scale = 1.5f
        panel.pos[2] = -1.9f
        panel.targetPos[2] = -2f
        panel.followAnchor(floatArrayOf(0.5f, 0f, -3f))
        assertArrayEquals(floatArrayOf(0.5f, 0f, -2.9f), panel.pos, 1e-5f)
        assertArrayEquals(floatArrayOf(0.5f, 0f, -3f), panel.targetPos, 1e-5f)
        assertEquals(40f, panel.yaw, 0f)
        assertEquals(-10f, panel.pitch, 0f)
        assertEquals(1.5f, panel.scale, 0f)
    }

    @Test fun intersectionUsesRenderedTranslationAndScale() {
        val panel = Panel(dist = 2f, free = true)
        panel.scale = 2f
        panel.pos[2] = -2f
        panel.matrix[0] = 2f
        panel.matrix[5] = 2f
        panel.matrix[10] = 2f
        panel.matrix[14] = -2.25f
        panel.matrix[15] = 1f
        val out = FloatArray(3)
        assertTrue(panel.intersect(floatArrayOf(0.5f, 0f, 0f), floatArrayOf(0f, 0f, -1f), out))
        assertEquals(0.25f, out[0], 1e-5f)
        assertEquals(2.25f, out[2], 1e-5f)
    }
}
