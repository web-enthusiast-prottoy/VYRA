package dev.airdesk.vr

import org.junit.Assert.*
import org.junit.Test

class WindowControlsTest {
    @Test fun openAndReverseWithoutAJump() {
        val controls = WindowControls()
        controls.setExpanded(true, 100L)
        controls.update(180L)
        val midway = controls.reveal
        assertTrue(midway in .4f..0.99f)
        controls.setExpanded(false, 180L)
        controls.update(180L)
        assertEquals(midway, controls.reveal, 1e-5f)
        controls.update(370L)
        assertEquals(0f, controls.reveal, 1e-5f)
        controls.setExpanded(true, 400L)
        controls.update(800L)
        assertEquals(1f, controls.reveal, 1e-5f)
        controls.editingTilt = true
        controls.setExpanded(false, 820L)
        assertFalse(controls.editingTilt)
    }

    @Test fun gripIsWideButLeavesTheMenuAndAppTouchable() {
        for (x in listOf(-.35f, -.22f, -.095f, 0f, .16f)) {
            assertTrue(WindowControls.onGrip(x, .05f))
            assertTrue(WindowControls.onGrip(x, .19f))
        }
        assertFalse(WindowControls.onGrip(WindowControls.TOGGLE_X, WindowControls.GRIP_Y))
        assertFalse(WindowControls.onGrip(.22f, WindowControls.GRIP_Y))
        assertFalse(WindowControls.onGrip(0f, -.01f))
    }

    @Test fun smallDepthChangesDoNotPumpTheWindow() {
        for (reach in listOf(.91f, 1f, 1.09f)) assertEquals(1f, WindowControls.depthFactor(reach), 1e-6f)
        assertTrue(WindowControls.depthFactor(.78f) in .75f..0.9f)
        assertTrue(WindowControls.depthFactor(1.22f) in 1.1f..1.3f)
    }

    @Test fun cornerDragScalesUniformlyWithoutChangingAppAspectOrPixels() {
        val baseW = Window3D.LONG * Window3D.METERS_PER_PX
        val baseH = Window3D.SHORT * Window3D.METERS_PER_PX
        val smallScale = WindowControls.scaledSizeForDrag(baseW, baseH, dragW = baseW * 0.55f, dragH = baseH * 0.35f)
        assertTrue(smallScale in 0.42f..0.60f)
        val clampedMin = WindowControls.scaledSizeForDrag(baseW, baseH, dragW = 0.02f, dragH = 0.02f)
        assertEquals(0.42f, clampedMin, 1e-5f)
        val clampedMax = WindowControls.scaledSizeForDrag(baseW, baseH, dragW = 10f, dragH = 10f)
        assertEquals(2.5f, clampedMax, 1e-5f)
    }
}
