package dev.airdesk.vr

import kotlin.math.roundToInt

/**
 * Pure Kotlin state machine for VYRA's first-launch iOS-style hand & pinch calibration wizard:
 *   1. SHOW_HAND   - Rest hand in view to measure baseline hand span and natural steadiness (0.6 s)
 *   2. AIM_TARGET  - Aim smoothly onto left & right glowing rings (0.35 s each)
 *   3. PINCH_CLICK - Complete 3 quick pinch clicks (Left · Center · Right) to personalize pinch trigger & tap-vs-hold ms
 *   4. PINCH_SLIDE - Hold pinch & slide across the track (>= 65%) to confirm hold/drag lock
 *   5. COMPLETE    - Displays calibrated personal metrics before entering VYRA
 */
class TutorialController {
    enum class Step { SHOW_HAND, AIM_TARGET, PINCH_CLICK, PINCH_SLIDE, COMPLETE }

    var active = false
        private set
    var step = Step.SHOW_HAND
        private set
    var progress = 0f
        private set
    var aimTargetIndex = 0
        private set
    var clickTargetIndex = 0
        private set
    var sliderValue = 0f
        private set
    var dirty = true

    private val tapDurations = ArrayList<Long>(3)
    var recommendedHoldMs = 220
        private set

    private var lastStep = Step.SHOW_HAND
    private var lastAimIndex = 0
    private var lastProgressBucket = -1

    fun start() {
        active = true
        step = Step.SHOW_HAND
        progress = 0f
        aimTargetIndex = 0
        clickTargetIndex = 0
        sliderValue = 0f
        tapDurations.clear()
        recommendedHoldMs = 220
        lastProgressBucket = -1
        dirty = true
    }

    fun skip(): Boolean {
        if (!active) return false
        active = false
        dirty = true
        return true
    }

    fun finish(): Boolean {
        if (!active) return false
        active = false
        dirty = true
        return true
    }

    fun aimTargetX(): Float = if (aimTargetIndex == 0) -0.34f else 0.34f

    fun clickTargetX(): Float = when (clickTargetIndex) {
        0 -> -0.32f
        1 -> 0f
        else -> 0.32f
    }

    fun update(dt: Float, handSeen: Boolean, hoveringTarget: Boolean) {
        if (!active) return
        val clampedDt = dt.coerceIn(0f, 0.1f)
        when (step) {
            Step.SHOW_HAND -> {
                progress = if (handSeen) (progress + clampedDt / SHOW_HOLD_S).coerceIn(0f, 1f)
                else (progress - clampedDt * 1.4f).coerceIn(0f, 1f)
                if (progress >= 1f) advanceTo(Step.AIM_TARGET)
            }
            Step.AIM_TARGET -> {
                progress = if (hoveringTarget) (progress + clampedDt / AIM_HOLD_S).coerceIn(0f, 1f)
                else (progress - clampedDt * 1.1f).coerceIn(0f, 1f)
                if (progress >= 1f) {
                    if (aimTargetIndex == 0) {
                        aimTargetIndex = 1
                        progress = 0f
                        dirty = true
                    } else {
                        advanceTo(Step.PINCH_CLICK)
                    }
                }
            }
            Step.PINCH_CLICK, Step.PINCH_SLIDE, Step.COMPLETE -> Unit
        }
        val bucket = (progress * 20f).toInt()
        if (step != lastStep || aimTargetIndex != lastAimIndex || bucket != lastProgressBucket) {
            lastStep = step
            lastAimIndex = aimTargetIndex
            lastProgressBucket = bucket
            dirty = true
        }
    }

    /** Records each calibration pinch click (+ optional natural tap duration in ms to tune holdMs). */
    fun onPinchClickButton(tapDurationMs: Long = 0L) {
        if (!active || step != Step.PINCH_CLICK) return
        if (tapDurationMs in 20L..500L) {
            tapDurations += tapDurationMs
            val maxTap = tapDurations.maxOrNull() ?: 120L
            // Set hold split comfortably above the user's natural slowest quick-tap (190..300 ms).
            recommendedHoldMs = (((maxTap + 85L).coerceIn(190L, 300L) / 10L) * 10L).toInt()
        }
        if (clickTargetIndex < CLICK_TARGETS - 1) {
            clickTargetIndex++
            progress = clickTargetIndex / CLICK_TARGETS.toFloat()
            dirty = true
        } else {
            advanceTo(Step.PINCH_SLIDE)
        }
    }

    fun onSlide(normalizedValue: Float) {
        if (!active || step != Step.PINCH_SLIDE) return
        sliderValue = normalizedValue.coerceIn(0f, 1f)
        progress = (sliderValue / SLIDE_THRESHOLD).coerceIn(0f, 1f)
        dirty = true
        if (sliderValue >= SLIDE_THRESHOLD) {
            advanceTo(Step.COMPLETE)
        }
    }

    private fun advanceTo(next: Step) {
        step = next
        progress = if (next == Step.COMPLETE) 1f else 0f
        if (next != Step.AIM_TARGET) aimTargetIndex = 0
        if (next != Step.PINCH_CLICK) clickTargetIndex = 0
        if (next != Step.PINCH_SLIDE) sliderValue = 0f
        lastProgressBucket = -1
        dirty = true
    }

    companion object {
        const val SHOW_HOLD_S = 0.6f
        const val AIM_HOLD_S = 0.35f
        const val CLICK_TARGETS = 3
        const val SLIDE_THRESHOLD = 0.65f
    }
}
