package dev.airdesk.vr

import org.junit.Assert.assertEquals
import org.junit.Test

class LaunchSplashMathTest {
    @Test
    fun wideAndPortraitScreensKeepTheEntireLogoVisible() {
        assertEquals(false, cropIntro(720, 1600))
        assertEquals(false, cropIntro(2400, 900))
        assertEquals(true, cropIntro(1600, 720))
        assertEquals(true, cropIntro(1280, 720))
    }
}
