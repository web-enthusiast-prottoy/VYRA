package dev.airdesk.vr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchSplashMathTest {
    @Test
    fun choreographyPopsUpLooksLeftRightThenCenters() {
        val start = LaunchSplashView.poseAt(0f)
        val popped = LaunchSplashView.poseAt(0.16f)
        val left = LaunchSplashView.poseAt(0.39f)
        val right = LaunchSplashView.poseAt(0.64f)
        val centered = LaunchSplashView.poseAt(0.78f)

        assertTrue(start.pop < popped.pop)
        assertTrue(left.ry < -0.5f)
        assertTrue(right.ry > 0.5f)
        assertEquals(0f, centered.ry, 0.02f)
        assertEquals(0f, centered.rz, 0.02f)
    }
}
