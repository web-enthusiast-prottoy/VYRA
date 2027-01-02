package dev.airdesk.vr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinchDetectorTest : PinchDetector.Sink {
    private val detector = PinchDetector(this)
    private var now = 0L
    private var events = ""
    private var progress = 0f

    override fun onHand(tips: FloatArray, closeness: Float, depth: Float, palm: Float) {
        progress = closeness
    }
    override fun onPinchDown() { events += "D" }
    override fun onPinchUp() { events += "U" }
    override fun onPinchCancel() { events += "C" }
    override fun onHandLost() { events += "L" }

    private fun sample(image: Float, world: Float = image, dt: Long = 33) {
        now += dt
        detector.update(FloatArray(10), world, 0.4f, imageGap = image, nowMs = now)
    }

    @Test fun quickConvergingMotionFiresOnContactButIsolatedGlitchDoesNot() {
        detector.setThreshold(0.33f)
        sample(0.9f)
        sample(0.12f)
        assertTrue(progress < 1f)
        sample(0.9f)
        assertEquals("", events)
        sample(0.48f)
        sample(0.15f)
        assertEquals("", events)
        sample(0.065f)
        assertEquals("D", events)
        sample(0.86f)
        assertEquals("DU", events)
    }

    @Test fun defaultPinchWaitsForTightContact() {
        sample(0.85f)
        repeat(3) { sample(0.18f) }
        assertEquals("", events)
        sample(0.08f)
        sample(0.07f)
        assertEquals("D", events)
        sample(0.28f)
        sample(0.30f)
        assertEquals("DU", events)
    }

    @Test fun worldDepthRejectsCrossingsButAllowsModestWorldLandmarkBias() {
        detector.setThreshold(0.33f)
        repeat(4) { sample(0.05f, 0.8f) }
        repeat(3) { sample(0.61f, 0.12f) }
        assertEquals("", events)
        repeat(3) { sample(0.16f, 0.42f) }
        assertEquals("", events)
        repeat(3) { sample(0.11f, 0.25f) }
        assertEquals("D", events)
        sample(0.22f)
        sample(0.16f)
        sample(0.22f)
        assertEquals("D", events)
        sample(0.53f)
        assertEquals("DU", events)
    }

    @Test fun lossIsTimedAndDoesNotClickOrRepeatCancellation() {
        detector.setThreshold(0.33f)
        repeat(4) { sample(0.85f) }
        repeat(2) { sample(0.10f) }
        repeat(30) { detector.lost(now + it) }
        sample(0.14f, dt = 150)
        detector.expire(now + 259)
        assertEquals("D", events)
        detector.expire(now + 260)
        detector.expire(now + 500)
        detector.reset()
        assertEquals("DCL", events)
    }

    @Test fun invalidOrMissingSamplesBreakContactEvidence() {
        detector.setThreshold(0.33f)
        repeat(4) { sample(0.85f) }
        sample(0.12f)
        sample(Float.NaN)
        sample(0.11f)
        detector.lost(now + 10)
        sample(0.11f)
        assertEquals("", events)
        sample(0.11f)
        detector.reset()
        assertEquals("DCL", events)
    }

    @Test fun warmupCurledAndHoldingHysteresisWorkAsExpected() {
        detector.setThreshold(0.10f)
        // First 3 frames or curled-fist pose must never click even with tiny gap
        repeat(3) { sample(0.05f) }
        assertEquals("", events)
        repeat(5) { detector.update(FloatArray(10), 0.05f, 0.4f, nowMs = (now + 33L).also { now = it }, curled = true) }
        assertEquals("", events)

        // Open -> pinch click
        repeat(4) { sample(0.80f) }
        repeat(2) { sample(0.07f) }
        assertEquals("D", events)

        // When holding is engaged, moderate relaxation (0.30 < 0.34) stays held instead of dropping drag
        detector.holding = true
        sample(0.30f)
        sample(0.30f)
        assertEquals("D", events)
        sample(0.45f)
        sample(0.45f)
        assertEquals("DU", events)
    }

    @Test fun tutorialCanRecoverFromAnOverlyTightStartingThreshold() {
        detector.setThreshold(0.10f)
        detector.calibrate(true) {}
        repeat(4) { sample(0.85f) }
        repeat(2) { sample(0.12f, 0.20f) }
        sample(0.85f)
        assertEquals("DU", events)
        assertEquals(.14f, detector.closeThreshold, .0001f)
        detector.calibrate(false) {}
        repeat(2) { sample(0.12f, 0.20f) }
        assertEquals("DUD", events)
    }

    @Test fun tutorialLearnsAcrossThreeOpenContactReleaseCycles() {
        val saved = mutableListOf<Int>()
        detector.setThreshold(0.10f)
        detector.calibrate(true) { saved += it }
        repeat(2) { sample(0.2f) }
        sample(0.8f)
        assertTrue(saved.isEmpty())
        repeat(4) {
            repeat(4) { sample(0.9f) }
            sample(0.08f)
            sample(0.08f)
            sample(0.91f)
        }
        assertEquals(listOf(11, 11, 11), saved)
        assertEquals(0.11f, detector.closeThreshold, 0.0001f)
    }

    @Test fun oldWideCalibrationAndOneLooseFrameCannotClick() {
        detector.setThreshold(.45f)
        repeat(4) { sample(.75f) }
        repeat(6) { sample(.16f) }
        sample(.12f)
        sample(.50f)
        assertEquals("", events)
        repeat(2) { sample(.07f) }
        detector.holding = true
        sample(.49f)
        assertEquals("DU", events)
    }

    @Test fun smallReleaseSupportsRapidSuccessiveTaps() {
        repeat(4) { sample(.34f) }
        sample(.08f); sample(.07f)
        repeat(5) { sample(.245f); sample(.065f) }
        sample(.19f); sample(.20f)
        assertEquals("DU".repeat(6), events)
    }

    @Test fun nearThresholdTremorAndDepthSpikesDoNotSplitOnePinch() {
        repeat(3) { sample(.45f) }
        repeat(2) { sample(.075f, .19f) }
        repeat(5) {
            sample(.14f); sample(.195f); sample(.13f)
            sample(.06f, .36f); sample(.065f, .40f)
        }
        assertEquals("D", events)
        sample(.20f); sample(.21f)
        assertEquals("DU", events)
    }

    @Test fun slowCameraCanStillDetectACompleteTap() {
        for (g in listOf(.64f, .57f, .07f, .07f, .2f, .22f)) sample(g, dt = 180L)
        assertEquals("DU", events)
    }

    @Test fun trackingLossDoesNotRearmFromOldRelease() {
        repeat(4) { sample(.6f) }
        sample(.08f); sample(.08f); sample(.4f)
        detector.reset()
        repeat(6) { sample(.04f) }
        assertEquals("DUL", events)
    }

    @Test fun sustainedNearContactDoesNotChatterOrTriggerOnAFist() {
        repeat(4) { sample(.36f) }
        repeat(12) { sample(.125f) }
        repeat(6) {
            now += 33
            detector.update(FloatArray(10), .025f, .4f, nowMs = now, curled = true)
        }
        assertEquals("", events)
    }

    @Test fun minimalFingerLiftSupportsRapidConsecutivePinches() {
        // Warm up with open hand, then perform rapid taps with small ~0.16f lift between pinches.
        repeat(4) { sample(.45f) }
        sample(.06f); sample(.05f)
        repeat(4) {
            sample(.165f); sample(.170f)
            sample(.085f); sample(.065f)
        }
        sample(.17f); sample(.18f)
        assertEquals("DU".repeat(5), events)
    }

    @Test fun angledHandMonocularWorldDepthNoiseDoesNotBlockSkinContactPinch() {
        // Image shows real skin touch (.06) while monocular 3D Z estimate drifts slightly high (.24).
        repeat(4) { sample(.60f, .60f) }
        sample(.06f, .24f)
        sample(.05f, .23f)
        assertEquals("D", events)
        sample(.19f, .28f)
        sample(.20f, .29f)
        assertEquals("DU", events)
    }
}
