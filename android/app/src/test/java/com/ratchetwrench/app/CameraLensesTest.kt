package com.ratchetwrench.app

import com.ratchetwrench.app.camera.CameraLenses
import org.junit.Assert.assertEquals
import org.junit.Test

/** The lens names and zoom stops shown on the camera screens. */
class CameraLensesTest {
    @Test fun lensNames() {
        assertEquals(listOf("Back"), CameraLenses.backNames(listOf(1f)))
        assertEquals(listOf("Ultra-wide 0.6x", "Main 1x", "Telephoto 3x"), CameraLenses.backNames(listOf(0.6f, 1f, 3f)))
        assertEquals(listOf("Ultra-wide 0.5x", "Main 1x"), CameraLenses.backNames(listOf(0.5f, 1f)))
        assertEquals(listOf("Main 1x", "Telephoto 2x (1)", "Telephoto 2x (2)"), CameraLenses.backNames(listOf(1f, 2f, 2f)))
    }

    @Test fun zoomStopsReachTheOtherLenses() {
        // A phone with an ultra-wide exposes a minimum zoom below 1x: 0.5x is offered like the phone's own camera app.
        assertEquals(listOf(0.5f, 1f, 2f, 3f, 5f, 10f), CameraLenses.zoomStops(0.5f, 10f))
        assertEquals(listOf(1f, 2f, 3f, 5f), CameraLenses.zoomStops(1f, 8f))
        assertEquals(listOf(0.6f, 1f, 2f), CameraLenses.zoomStops(0.6f, 2f))
        assertEquals(emptyList<Float>(), CameraLenses.zoomStops(1f, 1f))
    }

    @Test fun ratiosAlwaysUseAPoint() {
        val was = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("0.5x", CameraLenses.ratioText(0.5f)); assertEquals("2x", CameraLenses.ratioText(2f)); assertEquals("2.5x", CameraLenses.ratioText(2.5f))
        } finally { java.util.Locale.setDefault(was) }
    }

    @Test fun flashCycles() {
        assertEquals("auto", CameraLenses.nextFlash("off")); assertEquals("on", CameraLenses.nextFlash("auto")); assertEquals("off", CameraLenses.nextFlash("on"))
    }
}
