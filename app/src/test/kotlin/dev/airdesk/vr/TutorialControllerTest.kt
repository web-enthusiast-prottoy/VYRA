package dev.airdesk.vr

import dev.airdesk.vr.TutorialController.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TutorialControllerTest {
    @Test fun completesFullFourStepFlow() {
        val t = TutorialController()
        assertFalse(t.active)
        t.start()
        assertTrue(t.active)
        assertEquals(Step.SHOW_HAND, t.step)

        // Step 1: losing hand decays progress, steady hand completes it
        t.update(0.1f, handSeen = true, hoveringTarget = false)
        assertTrue(t.progress > 0f)
        t.update(0.1f, handSeen = false, hoveringTarget = false)
        assertEquals(Step.SHOW_HAND, t.step)
        repeat(8) { t.update(0.1f, handSeen = true, hoveringTarget = false) }
        assertEquals(Step.AIM_TARGET, t.step)
        assertEquals(0, t.aimTargetIndex)

        // Step 2: two aiming targets (left then right)
        repeat(5) { t.update(0.1f, handSeen = true, hoveringTarget = true) }
        assertEquals(Step.AIM_TARGET, t.step)
        assertEquals(1, t.aimTargetIndex)
        repeat(5) { t.update(0.1f, handSeen = true, hoveringTarget = true) }
        assertEquals(Step.PINCH_CLICK, t.step)

        // Step 3: 3-target pinch calibration
        t.onSlide(0.9f) // ignored on wrong step
        assertEquals(Step.PINCH_CLICK, t.step)
        assertEquals(0, t.clickTargetIndex)
        t.onPinchClickButton(120L)
        assertEquals(Step.PINCH_CLICK, t.step)
        assertEquals(1, t.clickTargetIndex)
        t.onPinchClickButton(140L)
        assertEquals(Step.PINCH_CLICK, t.step)
        assertEquals(2, t.clickTargetIndex)
        t.onPinchClickButton(110L)
        assertEquals(Step.PINCH_SLIDE, t.step)
        assertTrue(t.recommendedHoldMs in 190..300)

        // Step 4: slide below threshold stays, >= 65% completes
        t.onSlide(0.50f)
        assertEquals(Step.PINCH_SLIDE, t.step)
        assertEquals(0.50f, t.sliderValue, 1e-4f)
        t.onSlide(0.70f)
        assertEquals(Step.COMPLETE, t.step)

        assertTrue(t.finish())
        assertFalse(t.active)
    }

    @Test fun skipEndsTutorialFromAnyStep() {
        val t = TutorialController()
        t.start()
        assertTrue(t.skip())
        assertFalse(t.active)
        assertFalse(t.skip())
    }
}
