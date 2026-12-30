package dev.airdesk.vr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CameraMathTest {
    @Test fun computesExact4x3FovFromSensorAndFocal() {
        val (tx, ty) = CameraMath.computeCamTan(6.49f, 4.87f, 4.68f, 4f / 3f)
        assertEquals(0.6933f, tx, 0.005f)
        assertEquals(0.5200f, ty, 0.005f)
    }

    @Test fun computesExactPortrait3x4FovWithoutCroppingWideSide() {
        val (tx, ty) = CameraMath.computeCamTan(6.49f, 4.87f, 4.68f, 3f / 4f)
        assertEquals(0.5200f, tx, 0.005f)
        assertEquals(0.6933f, ty, 0.005f)
    }

    @Test fun zoomRatioScalesFieldOfView() {
        val (baseX, baseY) = CameraMath.computeCamTan(6.49f, 4.87f, 4.68f, 4f / 3f, zoomRatio = 1f)
        val (wideX, wideY) = CameraMath.computeCamTan(6.49f, 4.87f, 4.68f, 4f / 3f, zoomRatio = 0.6f)
        assertTrue(wideX > baseX * 1.5f)
        assertTrue(wideY > baseY * 1.5f)
    }

    @Test fun effectiveCamTanPreservesAspectInLandscapeAndPortraitCoverMode() {
        val (lvx, lvy) = CameraMath.monoViewHalfTan(2400, 1080)
        val (lex, ley) = CameraMath.effectiveCamTan(0.694f, 0.521f, lvx, lvy, cover = true)
        assertTrue(lex >= lvx - 1e-4f && ley >= lvy - 1e-4f)
        assertEquals(0.694f / 0.521f, lex / ley, 0.01f)

        val (pvx, pvy) = CameraMath.monoViewHalfTan(1080, 2400)
        val (pex, pey) = CameraMath.effectiveCamTan(0.521f, 0.694f, pvx, pvy, cover = true)
        assertTrue(pex >= pvx - 1e-4f && pey >= pvy - 1e-4f)
        assertEquals(0.521f / 0.694f, pex / pey, 0.01f)
        assertTrue("portrait horizontal FOV should be generous", pvx > 0.55f)
    }

    @Test fun effectiveCamTanCapsStereoFillScale() {
        val (sex, sey) = CameraMath.effectiveCamTan(0.694f, 0.521f, 1.35f, 1.2f, cover = false)
        assertEquals(0.694f * 1.45f, sex, 0.01f)
        assertEquals(0.521f * 1.45f, sey, 0.01f)
    }

    @Test fun handBufferSizePreservesAspectAndStaysEven() {
        assertEquals(640 to 480, CameraMath.handBufferSize(1280, 960, 640))
        assertEquals(480 to 640, CameraMath.handBufferSize(960, 1280, 640))
        assertEquals(640 to 360, CameraMath.handBufferSize(1920, 1080, 640))
        val (w, h) = CameraMath.handBufferSize(1080, 1440, 640)
        assertTrue(w % 2 == 0 && h % 2 == 0)
        assertTrue(abs((w.toFloat() / h) - 0.75f) < 0.01f)
    }

    @Test fun fallsBackSafelyOnInvalidSensorValues() {
        val (tx, ty) = CameraMath.computeCamTan(0f, -1f, 0f)
        assertEquals(CameraMath.DEFAULT_TAN_X, tx, 1e-5f)
        assertEquals(CameraMath.DEFAULT_TAN_Y, ty, 1e-5f)
    }

    @Test fun normalMappingPreservesRightHandOnRightAndTopOnTop() {
        val out = FloatArray(2)
        CameraMath.bitmapToViewTangent(0.8f, 0.2f, 0.7f, 0.5f, flip180 = false, mirror = false, out, 0)
        assertEquals(0.42f, out[0], 1e-4f)
        assertEquals(0.30f, out[1], 1e-4f)
    }

    @Test fun flipAndMirrorMatchShaderInverseForAllCombinations() {
        val hx = 0.8f
        val hy = 0.2f
        val tx = 0.7f
        val ty = 0.5f
        val out = FloatArray(2)
        for (flip in listOf(false, true)) {
            for (mirror in listOf(false, true)) {
                CameraMath.bitmapToViewTangent(hx, hy, tx, ty, flip, mirror, out, 0)
                val uvx = out[0] / tx * 0.5f + 0.5f
                val uvy = out[1] / ty * 0.5f + 0.5f
                var sux = uvx
                var suy = 1f - uvy
                if (mirror) sux = 1f - sux
                if (flip) {
                    sux = 1f - sux
                    suy = 1f - suy
                }
                assertEquals("hx mismatch flip=$flip mirror=$mirror", hx, sux, 1e-4f)
                assertEquals("hy mismatch flip=$flip mirror=$mirror", hy, suy, 1e-4f)
            }
        }
    }

    @Test fun rgbLumaDistinguishesDarkAndBrightFrames() {
        assertEquals(0f, CameraFeed.lumaFromRgb(0xFF000000.toInt()), 1e-4f)
        assertEquals(1f, CameraFeed.lumaFromRgb(0xFFFFFFFF.toInt()), 1e-4f)
        assertTrue(CameraFeed.lumaFromRgb(0xFF101215.toInt()) <= 0.11f)
        assertTrue(CameraFeed.lumaFromRgb(0xFF8899AA.toInt()) >= 0.40f)
    }

    @Test fun gpuFallbackTriggersOnlyWhenZeroHandsDetectedAcrossStreak() {
        assertFalse(CameraFeed.shouldFallbackFromGpu("GPU", totalDetected = 0L, zeroStreak = 12))
        assertTrue(CameraFeed.shouldFallbackFromGpu("GPU", totalDetected = 0L, zeroStreak = 30))
        assertFalse(CameraFeed.shouldFallbackFromGpu("GPU", totalDetected = 5L, zeroStreak = 40))
        assertFalse(CameraFeed.shouldFallbackFromGpu("CPU", totalDetected = 0L, zeroStreak = 50))
    }
}
