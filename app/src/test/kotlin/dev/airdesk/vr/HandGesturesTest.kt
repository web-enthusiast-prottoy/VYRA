package dev.airdesk.vr

import org.junit.Assert.*
import org.junit.Test

class HandGesturesTest {
    @Test fun rawGeometryRejectsAirGapsAndFlatCrossingsEvenWithLooseCalibration() {
        assertFalse(HandGestures.nearContact(.18f, .15f, .03f, .4f))
        assertFalse(HandGestures.nearContact(.035f, .33f, .31f, .5f))
        assertFalse(HandGestures.nearContact(.02f, .18f, .17f, .02f))
        assertFalse(HandGestures.nearContact(.13f, .23f, .18f, .3f))
        assertTrue(HandGestures.nearContact(.09f, .11f, .05f, .14f))
        assertTrue(HandGestures.nearContact(.065f, .21f, .19f, .18f))
    }

    @Test fun falseContactCannotPrimeADragAndFirstRealMotionSurvivesConfirmation() {
        val samples = mutableListOf<Float>()
        var held = false
        val detector = PinchDetector(object : PinchDetector.Sink {
            override fun onObservation(tips: FloatArray, closeness: Float, depth: Float, palm: Float, press: Boolean) {
                if (press) held = true
                if (held) samples += tips[0]
            }
            override fun onHand(tips: FloatArray, closeness: Float, depth: Float, palm: Float) {}
            override fun onPinchDown() {}
            override fun onPinchUp() { held = false }
            override fun onHandLost() {}
        })
        detector.setThreshold(.32f)
        var t = 0L
        fun sample(x: Float, gap: Float, valid: Boolean) {
            t += 33L
            detector.update(FloatArray(10) { x }, gap, .4f, nowMs = t, contactPossible = valid)
        }
        repeat(3) { sample(0f, .7f, false) }
        repeat(6) { sample(0f, .09f, false) }
        assertFalse(held)
        sample(0f, .07f, true)
        assertFalse(held)
        sample(.13f, .07f, true)
        assertEquals(listOf(0f,.13f), samples)
    }

    @Test fun swipeHasNoTimerButRejectsSmallJitterAndDirectionReversal() {
        assertTrue(HandGestures.dragIntent(.08f, 0f, 0f, 0f))
        assertTrue(HandGestures.dragIntent(.012f, -.038f, 0f, -.026f))
        assertFalse(HandGestures.dragIntent(.012f, .018f, .01f, .01f))
        assertFalse(HandGestures.dragIntent(.038f, 0f, -.02f, 0f))
    }

    @Test fun voiceGestureNeedsAStablePoseAndReleaseBeforeRepeat() {
        val state = VoiceGesture()
        for (t in 0L..500L step 100) assertFalse(state.update(true, t))
        assertTrue(state.update(true, 550L))
        assertFalse(state.update(false, 600L))
        for (t in 650L..1350L step 100) assertFalse(state.update(true, t))
        assertFalse(state.update(false, 1600L))
        for (t in 1700L..2200L step 100) assertFalse(state.update(true, t))
        assertTrue(state.update(true, 2300L))
    }

    @Test fun victorySignRequiresSplitExtendedFingersAndTwoFoldedFingers() {
        val pts = FloatArray(42)
        fun point(i: Int, x: Float, y: Float) { pts[2*i] = x; pts[2*i+1] = y }
        point(5, -.03f, .1f); point(6, -.04f, .14f); point(8, -.08f, .20f)
        point(9, 0f, .1f); point(10, .01f, .14f); point(12, .035f, .215f)
        point(14, .03f, .12f); point(16, .03f, .065f)
        point(17, .05f, .08f); point(18, .05f, .10f); point(20, .05f, .065f)
        assertTrue(HandGestures.victory(pts))
        for (i in 0..40 step 2) pts[i] *= -1f
        assertTrue(HandGestures.victory(pts))
        point(16, -.045f, .19f)
        assertFalse(HandGestures.victory(pts))
        point(16, -.03f, .065f); point(8, -.02f, .20f)
        assertFalse(HandGestures.victory(pts))
        assertFalse(HandGestures.victory(FloatArray(42)))
    }
}
