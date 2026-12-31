package com.recon.dash.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NearestPinTest {
    private val pins = listOf(Triple(1, 100f, 100f), Triple(2, 140f, 100f), Triple(7, 400f, 400f))

    @Test fun `of two pins side by side, the nearest wins`() {
        assertEquals(1, nearestPin(pins, 115f, 100f, 60f))
        assertEquals(2, nearestPin(pins, 125f, 100f, 60f))
    }

    @Test fun `a tap away from every pin chooses none`() {
        assertNull(nearestPin(pins, 250f, 250f, 60f))
        assertNull(nearestPin(emptyList(), 100f, 100f, 60f))
    }
}
