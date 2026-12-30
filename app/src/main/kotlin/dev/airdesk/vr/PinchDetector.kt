package dev.airdesk.vr

import kotlin.math.roundToInt

/**
 * Gate contact on an open hand and corroborate short taps with motion and depth.
 * Dragging has a separate release margin so a relaxed grip can still move a window.
 */
class PinchDetector(private val sink: Sink) {
    interface Sink {
        /** Five (x,y) view-angle tangents, progress [0,1], depth in meters and signed palm facing. */
        fun onHand(tips: FloatArray, closeness: Float, depth: Float, palm: Float)
        fun onObservation(tips: FloatArray, closeness: Float, depth: Float, palm: Float, press: Boolean) {
            onHand(tips, closeness, depth, palm)
            if (press) onPinchDown()
        }
        fun onPinchDown()
        fun onPinchUp()
        fun onPinchCancel() = onPinchUp()
        fun onHandLost()
    }

    @Volatile var closeThreshold = DEFAULT_CLOSE
        private set
    @Volatile var openThreshold = DEFAULT_OPEN
        private set
    @Volatile var lastGap = -1f
        private set
    @Volatile var closing = false
        private set
    @Volatile var holding = false

    private var lastSeen = -1L
    private var seenFrames = 0
    private var ready = false
    private var down = false
    private var closedFrames = 0
    private var openFrames = 0
    private var approaching = false
    private var releasedAt = -1L

    private val histGaps = FloatArray(16)
    private val histTimes = LongArray(16)
    private val scratch = FloatArray(16)
    private var histCount = 0

    // Setup wizard calibration metrics
    private var calibrating = false
    private var saveCalibration: ((Int) -> Unit)? = null
    private var observedOpen = 0f
    private val calibContacts = ArrayList<Float>(4)
    private var currentContact = Float.POSITIVE_INFINITY
    private var currentContacts = 0

    @Synchronized fun setThreshold(close: Float) {
        if (!close.isFinite()) return
        closeThreshold = close.coerceIn(0.05f, 0.45f)
        openThreshold = closeThreshold + tapMarginFor(closeThreshold)
    }

    /** Learn user's real open-to-pinch threshold across setup clicks or tutorial practice. */
    @Synchronized fun calibrate(active: Boolean, save: (Int) -> Unit) {
        if (active == calibrating) return
        calibrating = active
        saveCalibration = if (active) save else null
        observedOpen = 0f
        calibContacts.clear()
        currentContacts = 0
        currentContact = Float.POSITIVE_INFINITY
    }

    private fun recordCalibrationClick() {
        val save = saveCalibration ?: return
        if (currentContacts < 2 || observedOpen < CALIBRATION_OPEN) return
        calibContacts += currentContact
        // Use median of collected contacts once >= 1 sample; finalize immediately or after 3 samples.
        val sorted = calibContacts.sorted()
        val refContact = sorted[sorted.size / 2]
        val margin = ((observedOpen - refContact) * 0.16f).coerceIn(0.04f, 0.10f)
        val pct = ((refContact + margin).coerceIn(0.06f, 0.36f) * 100).roundToInt()
        setThreshold(pct / 100f)
        if (calibContacts.size >= 3) saveCalibration = null
        save(pct)
    }

    private fun recentMedian(nowMs: Long, windowMs: Long = 240L): Float {
        var n = 0
        val start = (histCount - histGaps.size).coerceAtLeast(0)
        for (i in start until histCount) {
            val idx = i % histGaps.size
            if (nowMs - histTimes[idx] <= windowMs) scratch[n++] = histGaps[idx]
        }
        if (n == 0) return -1f
        scratch.sort(0, n)
        return scratch[n / 2]
    }

    /** Both tip gaps are normalized. Optional [curled] rejects closed fists without blocking pinch. */
    @Synchronized fun update(
        tips: FloatArray,
        gap: Float,
        depth: Float,
        palm: Float = 0f,
        imageGap: Float = gap,
        nowMs: Long = System.nanoTime() / 1_000_000,
        curled: Boolean = false,
    ) {
        if (nowMs < lastSeen) return
        if (!gap.isFinite() || !imageGap.isFinite() || gap < 0f || imageGap < 0f ||
            !depth.isFinite() || depth <= 0f || !palm.isFinite() || tips.any { !it.isFinite() }
        ) return lost(nowMs)
        expire(nowMs)

        // Blend 2D image and 3D world gaps; allow normal monocular Z variance while still catching flat overlaps.
        val fused = maxOf(0.75f * imageGap + 0.25f * gap, gap - 0.18f)
        // A valid, slow inference must not reset the warmup on every frame.
        val continuous = lastSeen >= 0 && nowMs - lastSeen < TRACKING_TIMEOUT
        if (!continuous) {
            seenFrames = 0
            closedFrames = 0
            openFrames = 0
            approaching = false
        }
        seenFrames++
        val med = recentMedian(nowMs)
        val medDrop = if (med >= 0f) med - fused else 0f
        val narrowing = continuous && (lastGap - fused > 0.050f || medDrop > 0.075f)
        closing = !down && !curled && (medDrop > 0.065f || (continuous && lastGap - fused > 0.042f))

        histGaps[histCount % histGaps.size] = fused
        histTimes[histCount % histGaps.size] = nowMs
        histCount++

        val learning = saveCalibration != null && observedOpen >= CALIBRATION_OPEN && imageGap < 0.26f
        val close = if (learning) maxOf(0.32f, closeThreshold) else closeThreshold
        val open = when {
            holding -> maxOf(closeThreshold + 0.18f, 0.34f)
            saveCalibration != null -> maxOf(openThreshold, 0.35f)
            else -> openThreshold
        }

        if (!down && !curled && fused >= open) ready = true
        val canEngage = !curled && seenFrames >= MIN_SEEN && ready
        val repeatTap = releasedAt >= 0 && nowMs - releasedAt in 20L..500L &&
            fused <= close && lastGap - fused >= 0.045f
        val fast = canEngage && (approaching || repeatTap) && narrowing &&
            imageGap <= close && gap <= close + .12f && fused <= close
        // The image can show contact while the depth estimate is slightly high.
        // Require two observations in this band, unless a crisp downward approach/repeat-tap hits contact.
        val contact = fused <= close ||
            (imageGap <= close && gap <= close + .14f && fused <= close + .025f)
        approaching = !down && !curled && narrowing && !contact && fused < WIDE_OPEN

        lastSeen = nowMs
        lastGap = fused

        if (!down) {
            if (!curled && fused >= CALIBRATION_OPEN) observedOpen = maxOf(observedOpen, fused.coerceAtMost(FAR))
            closedFrames = if (canEngage && contact) closedFrames + 1 else 0
        }
        val press = !down && canEngage && (closedFrames >= REQUIRED_CLOSE_FRAMES || fast)
        val progress = if (curled && !down) 0f else ((FAR - fused) / (FAR - close)).coerceIn(0f, if (down || press) 1f else 0.99f)
        if (press) {
            down = true
            holding = false
            ready = false
        }
        sink.onObservation(tips, progress, depth, palm, press)
        if (!curled && contact) {
            currentContact = if (currentContacts == 0) fused else 0.70f * currentContact + 0.30f * fused
            currentContacts++
        } else if (!down) {
            currentContact = Float.POSITIVE_INFINITY
            currentContacts = 0
        }
        if (down) {
            // Proportional tap-release margin lets tight 10% pinches cycle on small ~6% lifts without wide hand spread.
            val separated = fused >= open && imageGap >= closeThreshold + .028f
            openFrames = if (separated) openFrames + 1 else 0
            val decisive = maxOf(open + 0.05f, closeThreshold * 1.65f).coerceAtMost(WIDE_OPEN)
            val quickRelease = !holding && separated && imageGap >= decisive && gap >= open
            if (openFrames >= REQUIRED_OPEN_FRAMES || quickRelease) {
                down = false
                holding = false
                ready = true
                releasedAt = nowMs
                histCount = 0
                closedFrames = 0
                openFrames = 0
                closing = false
                sink.onPinchUp()
                recordCalibrationClick()
                currentContacts = 0
                currentContact = Float.POSITIVE_INFINITY
            }
        }
    }

    @Synchronized fun lost(nowMs: Long = System.nanoTime() / 1_000_000) {
        approaching = false
        releasedAt = -1L
        closing = false
        closedFrames = 0
        openFrames = 0
        expire(nowMs)
    }

    @Synchronized fun expire(nowMs: Long) {
        if (lastSeen >= 0 && nowMs - lastSeen >= if (down) 260L else TRACKING_TIMEOUT) reset()
    }

    @Synchronized fun reset() {
        if (down) sink.onPinchCancel()
        if (lastSeen >= 0) sink.onHandLost()
        lastSeen = -1L
        lastGap = -1f
        seenFrames = 0
        ready = false
        down = false
        holding = false
        closing = false
        closedFrames = 0
        openFrames = 0
        approaching = false
        histCount = 0
        releasedAt = -1L
        observedOpen = 0f
        currentContacts = 0
        currentContact = Float.POSITIVE_INFINITY
    }

    companion object {
        const val DEFAULT_CLOSE = 0.10f
        private fun tapMarginFor(close: Float) = 0.055f + 0.075f * close
        val DEFAULT_OPEN = DEFAULT_CLOSE + tapMarginFor(DEFAULT_CLOSE)
        private const val TRACKING_TIMEOUT = 240L
        private const val CALIBRATION_OPEN = .40f
        const val WIDE_OPEN = 0.56f
        const val FAR = 0.95f
        private const val MIN_SEEN = 3
        private const val REQUIRED_CLOSE_FRAMES = 2
        private const val REQUIRED_OPEN_FRAMES = 2
    }
}
