package dev.airdesk.vr

import org.junit.Assert.*
import org.junit.Test

class FrameGeometryTest {
    @Test fun cropPreservesCameraAnglesAndTouchAlignmentAfterRotation() {
        val g = FrameGeometry()
        for ((w,h) in listOf(2400 to 1080, 1080 to 2400, 1080 to 1080)) {
            val tx = if (w > h) .694f else .521f
            val ty = if (w > h) .521f else .694f
            g.camera(w,h,tx,ty)
            if (w > h) {
                assertTrue(g.top >= CameraMath.MONO_LANDSCAPE_MIN_VFOV_TAN - 1e-5f)
                assertTrue(g.top <= maxOf(ty, 0.54f) + 1e-5f)
            } else {
                assertTrue(g.right <= tx + 1e-5f && g.top <= ty + 1e-5f)
            }
            assertEquals(w.toFloat()/h, g.right/g.top, 1e-5f)
            val pt = FloatArray(2)
            CameraMath.displayToViewTangent(.6f,.4f,tx,ty,pt,0)
            assertEquals(pt[0],g.x(.5f + .1f*tx/g.right),1e-5f)
            assertEquals(pt[1],g.y(.5f - .1f*ty/g.top),1e-5f)
        }
    }

    @Test fun landscapeProjectionPreservesVerticalFovWithoutZoom() {
        val p = FloatArray(16)
        p[0] = 1.4f; p[5] = 3.2f // raw halfY = 0.3125 (severely zoomed landscape sensor crop)
        val g = FrameGeometry()
        g.projection(p, aspect = 20f / 9f)
        val halfY = (g.top - g.bottom) * 0.5f
        assertEquals(CameraMath.MONO_LANDSCAPE_MIN_VFOV_TAN, halfY, 1e-4f)
    }

    @Test fun asymmetricPrincipalPointSurvivesProjectionRoundTrip() {
        val p = FloatArray(16)
        p[0]=1.8f; p[5]=2.1f; p[8]=.04f; p[9]=-.03f
        val g = FrameGeometry()
        g.projection(p)
        for (u in listOf(0f,.1f,.5f,1f)) {
            assertEquals(2*u-1, g.x(u)*p[0]-p[8],1e-5f)
            assertEquals(1-2*u, g.y(u)*p[5]-p[9],1e-5f)
        }
    }
}
