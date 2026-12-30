package dev.airdesk.vr

import dev.airdesk.vr.VisualTrackingMath as Motion
import org.junit.Assert.*
import org.junit.Test

class VisualTrackingMathTest {
    @Test fun rotationOnlyProjectsWithoutTranslation() {
        val initial = Motion.turn(-.45f, .25f, 0f)
        val current = Motion.compose(initial, Motion.turn(.2f, -.1f, .15f))
        val projected = Motion.project(Motion.relative(initial, current), 0.0, 0.0)!!
        assertEquals(.2, projected.first, .00001)
        assertEquals(-.1, projected.second, .00001)
        assertArrayEquals(FloatArray(3), Motion.displacement(current, 0f, 0f, 1f), .00001f)
    }

    @Test fun planeTranslationHasCorrectSignAndDepth() {
        val move = Motion.displacement(Motion.identity(), -.05f, .025f, 1.25f)
        assertArrayEquals(floatArrayOf(.08f, -.04f, -.4f), move, .00001f)
    }

    @Test fun localMovementFollowsHeadRotation() {
        val head = Motion.turn(1f, 0f, 0f)
        val move = Motion.displacement(head, -.1f, 0f, 1f)
        assertEquals(.141421f, move[0], .00001f)
        assertEquals(-move[0], move[2], .00001f)
    }

    @Test fun oppositeViewsDoNotCollapseTheBasisOnRecovery() {
        val upsideDown = Motion.turn(0f, 0f, Math.PI.toFloat())
        val head = Motion.blend(Motion.identity(), upsideDown, .5f)
        assertArrayEquals(Motion.identity(), Motion.relative(head, head), .00001f)
    }

    @Test fun smoothingMaintainsOrthonormalBasis() {
        var head = Motion.identity()
        val increment = Motion.turn(.03f, -.01f, .02f)
        repeat(1000) { head = Motion.blend(head, Motion.compose(head, increment), .4f) }
        assertArrayEquals(Motion.identity(), Motion.relative(head, head), .00001f)
    }
}
