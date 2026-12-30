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

    @Test fun lockedResizePreservesAspectRatioWithinBounds() {
        val aspect = 1.6f / 0.9f
        val (nw, nh) = WindowControls.lockedResizeMeters(
            curW = 1.6f, curH = 0.9f, dragW = 2.4f, dragH = 0.6f,
            minPx = 400, maxPx = 2000, metersPerPx = Window3D.METERS_PER_PX,
        )
        assertEquals(aspect, nw / nh, 1e-4f)
        val (minW, minH) = WindowControls.lockedResizeMeters(
            curW = 1.6f, curH = 0.9f, dragW = 0.05f, dragH = 0.05f,
            minPx = 400, maxPx = 2000, metersPerPx = Window3D.METERS_PER_PX,
        )
        assertEquals(aspect, minW / minH, 1e-4f)
        assertTrue(minH >= 400 * Window3D.METERS_PER_PX - 1e-4f)
    }
}
