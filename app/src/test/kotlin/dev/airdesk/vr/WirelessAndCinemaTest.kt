package dev.airdesk.vr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure JVM tests for ported v0.15 local cinema stereo UV projection math.
 */
class WirelessAndCinemaTest {

    private fun transformUv(m: FloatArray, u: Float, v: Float): Pair<Float, Float> {
        val x = m[0] * u + m[4] * v + m[12]
        val y = m[1] * u + m[5] * v + m[13]
        return x to y
    }

    private fun identity(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun yFlippedSurfaceMatrix(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, -1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 1f, 0f, 1f,
    )

    @Test
    fun flatFormatCopiesBaseMatrixForBothEyes() {
        val base = yFlippedSurfaceMatrix()
        val scratch = FloatArray(16)
        val outLeft = FloatArray(16)
        val outRight = FloatArray(16)

        MovieWindow.computeEyeCropMatrix(base, format = 0, eye = 0, scratchCrop = scratch, out = outLeft)
        MovieWindow.computeEyeCropMatrix(base, format = 0, eye = 1, scratchCrop = scratch, out = outRight)

        assertArrayEquals(base, outLeft, 1e-6f)
        assertArrayEquals(base, outRight, 1e-6f)
    }

    @Test
    fun sbsFormatSplitsHorizontalUvAcrossLeftAndRightEyes() {
        val base = yFlippedSurfaceMatrix()
        val scratch = FloatArray(16)
        val outLeft = FloatArray(16)
        val outRight = FloatArray(16)

        MovieWindow.computeEyeCropMatrix(base, format = 1, eye = 0, scratchCrop = scratch, out = outLeft)
        MovieWindow.computeEyeCropMatrix(base, format = 1, eye = 1, scratchCrop = scratch, out = outRight)

        val (lu0, lv0) = transformUv(outLeft, 0f, 0f)
        val (lu1, lv1) = transformUv(outLeft, 1f, 1f)
        assertEquals(0.0f, lu0, 1e-6f)
        assertEquals(0.5f, lu1, 1e-6f)
        assertEquals(1.0f, lv0, 1e-6f)
        assertEquals(0.0f, lv1, 1e-6f)

        val (ru0, _) = transformUv(outRight, 0f, 0f)
        val (ru1, _) = transformUv(outRight, 1f, 1f)
        assertEquals(0.5f, ru0, 1e-6f)
        assertEquals(1.0f, ru1, 1e-6f)
    }

    @Test
    fun topBottomFormatSplitsVerticalUvForEachEye() {
        val base = identity()
        val scratch = FloatArray(16)
        val outLeft = FloatArray(16)
        val outRight = FloatArray(16)

        MovieWindow.computeEyeCropMatrix(base, format = 2, eye = 0, scratchCrop = scratch, out = outLeft)
        MovieWindow.computeEyeCropMatrix(base, format = 2, eye = 1, scratchCrop = scratch, out = outRight)

        val (lu0, lv0) = transformUv(outLeft, 0f, 0f)
        val (lu1, lv1) = transformUv(outLeft, 1f, 1f)
        assertEquals(0.0f, lu0, 1e-6f)
        assertEquals(1.0f, lu1, 1e-6f)
        assertEquals(0.5f, lv0, 1e-6f)
        assertEquals(1.0f, lv1, 1e-6f)

        val (_, rv0) = transformUv(outRight, 0f, 0f)
        val (_, rv1) = transformUv(outRight, 1f, 1f)
        assertEquals(0.0f, rv0, 1e-6f)
        assertEquals(0.5f, rv1, 1e-6f)
    }
}
