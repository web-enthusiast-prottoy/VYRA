package dev.airdesk.vr

import dev.airdesk.vr.ThermalGuard.Level
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class CoreTest {
    private val lens = LensGeometry(0.1543f, 0.0694f, 0.063f, 0.042f, 1f)

    @Test fun lensCenterShowsStraightAhead() {
        val uv = FloatArray(2)
        lens.leftEyeUv((0.1543f - 0.063f) / 0.1543f, 0.5f, uv)
        assertEquals(lens.outer / (lens.outer + lens.inner), uv[0], 1e-3f)
        assertEquals(0.5f, uv[1], 1e-3f)
    }

    @Test fun distortionGrowsTowardsEdge() {
        assertTrue(lens.distort(0.5f) / 0.5f > lens.distort(0.1f) / 0.1f)
        assertTrue(lens.vertical in 1.0f..1.2f)
    }

    @Test fun uprightLandscapePhoneLooksForward() {
        val r = floatArrayOf(0f, 0f, 1f, 0f, -1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 0f, 1f)
        val out = FloatArray(16)
        HeadTracker.headFromDevice(r, 1, out)
        val identity = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
        assertArrayEquals(identity, out, 1e-5f)
    }

    @Test fun uprightPortraitPhoneLooksForward() {
        // Portrait phone upright facing north: +X=east, +Y=up(world +Z), +Z=south(world -Y)
        val r = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 0f, 1f)
        val out = FloatArray(16)
        HeadTracker.headFromDevice(r, 0, out)
        val identity = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
        assertArrayEquals(identity, out, 1e-5f)
    }

    @Test fun gyroPredictionMatchesRotation() {
        val out = FloatArray(4)
        HeadTracker.integrate(floatArrayOf(0f, 0f, 0f, 1f), floatArrayOf(0f, 0f, 2f), 0.05f, out)
        assertArrayEquals(floatArrayOf(0f, 0f, sin(0.05f), cos(0.05f)), out, 1e-5f)
    }

    @Test fun pinchClicksOnceAndSurvivesShortLoss() {
        val log = StringBuilder()
        val p = PinchDetector(object : PinchDetector.Sink {
            override fun onHand(tips: FloatArray, closeness: Float, depth: Float, palm: Float) = assertTrue(closeness in 0f..1f)
            override fun onPinchDown() { log.append("D") }
            override fun onPinchUp() { log.append("U") }
            override fun onHandLost() { log.append("L") }
        }).also { it.setThreshold(0.33f) }
        var now = 0L
        fun gap(vararg g: Float) = g.forEach {
            now += 33L
            p.update(FloatArray(10), it, 0.4f, nowMs = now)
        }
        gap(0.9f, 0.9f, 0.9f, 0.2f, 0.9f)
        assertEquals("", log.toString())
        gap(0.12f, 0.12f, 0.18f, 0.18f, 0.22f, 0.12f)
        p.lost(now + 10); p.lost(now + 20); gap(0.12f)
        assertEquals("D", log.toString())
        gap(0.6f, 0.6f)
        assertEquals("DU", log.toString())
        gap(0.12f, 0.12f); p.expire(now + 260)
        assertEquals("DUDUL", log.toString())
    }

    @Test fun cameraReprojMatrixIsIdentityWhenPosesMatchAndShiftsOnRotation() {
        val id = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val a = Math.toRadians(2.0).toFloat()
        val c = kotlin.math.cos(a)
        val s = kotlin.math.sin(a)
        val rotated = floatArrayOf(
            c, 0f, -s, 0f,
            0f, 1f, 0f, 0f,
            s, 0f, c, 0f,
            0f, 0f, 0f, 1f,
        )
        val m = FloatArray(9)
        HeadTracker.cameraReprojMatrix(id, id, m)
        assertArrayEquals(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f), m, 1e-5f)
        HeadTracker.cameraReprojMatrix(rotated, id, m)
        assertTrue(kotlin.math.abs(m[6]) > 0.01f)
    }

    @Test fun skinContactPinchGapDoesNotFireEarlyAndReleasesCleanly() {
        val log = StringBuilder()
        val p = PinchDetector(object : PinchDetector.Sink {
            override fun onHand(tips: FloatArray, closeness: Float, depth: Float, palm: Float) = assertTrue(closeness in 0f..1f)
            override fun onPinchDown() { log.append("D") }
            override fun onPinchUp() { log.append("U") }
            override fun onHandLost() { log.append("L") }
        }).also { it.setThreshold(0.33f) }
        fun gap(vararg g: Float) = g.forEach { p.update(FloatArray(10), it, 0.4f) }
        // Fingers near each other (0.38-0.40) must NOT fire early before real touch.
        gap(0.85f, 0.40f, 0.39f, 0.38f)
        assertEquals("", log.toString())
        // A legacy 33% calibration can no longer trigger at this visible gap.
        gap(0.31f, 0.30f)
        assertEquals("", log.toString())
        gap(0.12f, 0.11f)
        assertEquals("D", log.toString())
        gap(0.50f, 0.52f)
        assertEquals("DU", log.toString())
        // Wide-open hand releases immediately without waiting 2 frames.
        gap(0.12f, 0.12f, 0.80f)
        assertEquals("DUDU", log.toString())
        // A tighter user calibration still takes precedence.
        p.setThreshold(0.08f)
        gap(0.11f, 0.11f)
        assertEquals("DUDU", log.toString())
        gap(0.07f, 0.06f)
        assertEquals("DUDUD", log.toString())
    }

    @Test fun wallPolygonAreaAndInside() {
        val square = floatArrayOf(-1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f)
        assertEquals(4f, Geometry.area(square), 1e-5f)
        assertTrue(Geometry.inside(square, 0.9f, -0.9f))
        assertTrue(!Geometry.inside(square, 1.1f, 0f))
    }

    @Test fun panelDirectionLeftAndUpArePositive() {
        val d = FloatArray(3)
        Panel.direction(0f, 0f, d)
        assertArrayEquals(floatArrayOf(0f, 0f, -1f), d, 1e-5f)
        Panel.direction(90f, 0f, d)
        assertArrayEquals(floatArrayOf(-1f, 0f, 0f), d, 1e-5f)
        Panel.direction(0f, 90f, d)
        assertArrayEquals(floatArrayOf(0f, 1f, 0f), d, 1e-5f)
    }

    @Test fun lensFillsWholeScreenWithoutBlack() {
        val out = FloatArray(2)
        for (mm in listOf(32, 42, 60)) for (strength in listOf(0f, 1f, 1.6f)) {
            val l = LensGeometry(0.1543f, 0.0694f, 0.063f, mm / 1000f, strength)
            for (j in 0..32) {
                var last = -1f
                for (i in 0..32) {
                    l.leftEyeUv(i / 32f, j / 32f, out)
                    assertTrue(out[0] in 0f..1f && out[1] in 0f..1f)
                    assertTrue(out[0] >= last)
                    last = out[0]
                }
            }
        }
    }

    @Test fun thermalLevelsHaveHysteresis() {
        assertEquals(Level.COOL, ThermalGuard.classify(0, 38f, Level.COOL))
        assertEquals(Level.WARM, ThermalGuard.classify(0, 39f, Level.COOL))
        assertEquals(Level.WARM, ThermalGuard.classify(0, 38f, Level.WARM))
        assertEquals(Level.COOL, ThermalGuard.classify(0, 37f, Level.WARM))
        assertEquals(Level.HOT, ThermalGuard.classify(3, 30f, Level.COOL))
        assertEquals(Level.CRITICAL, ThermalGuard.classify(0, 47f, Level.HOT))
    }

    @Test fun launcherFitsNarrowAndWideViews() {
        for ((x, y) in listOf(.22f to .6f, .9f to .29f, .55f to .5f, 1.2f to 1f)) {
            val scale = Scene.launcherScale(x, y)
            assertTrue(.8f * scale < 2 * x)
            assertTrue((.86f + .15f + .05f) * scale < 2 * y)
        }
    }

    @Test fun newWindowStartsAtLauncherPitchAndAvoidsExistingWindows() {
        val first = Scene.findFreeSlot(-73f, emptyList(), -32f)
        assertEquals(Triple(-73f, -32f, 2f), first)
        val second = Scene.findFreeSlot(-73f, listOf(first), -32f)
        assertTrue(kotlin.math.abs(second.first - first.first) >= 32f)
    }

    @Test fun homeGridIsHoneycomb() {
        val slots = (0 until Scene.PER_PAGE).map(Scene::slot)
        assertEquals(13, slots.toSet().size)
        assertEquals(0f to 0f, slots[6])
        assertEquals(0f, slots.map { it.first }.sum(), 1e-4f)
    }

    @Test fun quaternionSmoothingDampsTremorAndFollowsTurns() {
        val identity = floatArrayOf(0f, 0f, 0f, 1f)
        val turned = floatArrayOf(0f, sin(0.25f), 0f, cos(0.25f))
        val out = FloatArray(4)
        HeadTracker.slerp(identity, turned, 0.2f, out)
        assertTrue(HeadTracker.angularDistance(identity, out) < HeadTracker.angularDistance(identity, turned))
        assertTrue(HeadTracker.oneEuroAlpha(0.55f, 1f / 60f) < HeadTracker.oneEuroAlpha(8.0f, 1f / 60f))
    }

    @Test fun freeSlotLayoutPlacesManyWindowsWithoutOverlap() {
        val placed = mutableListOf<Triple<Float, Float, Float>>()
        repeat(60) {
            val slot = Scene.findFreeSlot(0f, placed)
            for ((ty, tp, td) in placed) {
                val sameLayer = kotlin.math.abs(td - slot.third) < 0.45f
                val yawDiff = kotlin.math.abs(((ty - slot.first + 540f) % 360f + 360f) % 360f - 180f)
                val pitchDiff = kotlin.math.abs(tp - slot.second)
                assertTrue("Overlap at #$it: $slot vs ($ty,$tp,$td)", !sameLayer || yawDiff >= 30f || pitchDiff >= 20f)
            }
            placed += slot
        }
        assertEquals(0f, placed[0].first, 1e-4f)
        assertEquals(0f, placed[0].second, 1e-4f)
        assertEquals(60, placed.toSet().size)
    }

    @Test fun windowControlsAutoHideWhenIdleAndDockSeparatesToggle() {
        assertEquals(0f, WindowControls.IDLE_ALPHA, 1e-6f)
        assertTrue(WindowControls.GRIP_X + WindowControls.GRIP_WIDTH / 2f < WindowControls.TOGGLE_X - 0.08f)
    }
}
