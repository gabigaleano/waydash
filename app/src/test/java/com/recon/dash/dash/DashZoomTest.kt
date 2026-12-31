package com.recon.dash.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashZoomTest {
    private val zoom = DashZoom()

    @Test fun `one level per press and stops at both ends`() {
        zoom.onButton(0x13); assertEquals(18, zoom.level)
        assertTrue(zoom.canZoomIn)
        repeat(3) { zoom.onButton(0x13) }
        assertEquals(DashZoom.CLOSEST, zoom.level)
        assertFalse(zoom.canZoomIn)
        zoom.onButton(0x14); assertEquals(18, zoom.level)
        repeat(20) { zoom.onButton(0x14) }
        assertEquals(DashZoom.FURTHEST, zoom.level)
        assertFalse(zoom.canZoomOut)
    }

    @Test fun `recentering goes back to the start`() {
        zoom.onButton(0x14)
        assertTrue(zoom.onButton(0x15))
        assertEquals(DashZoom.START, zoom.level)
    }

    @Test fun `the buttons of the music and the volume are not its own`() {
        for (code in listOf(3, 4, 5, 6, 7, 8, 9, 0x0A)) assertFalse(zoom.onButton(code))
        assertEquals(DashZoom.START, zoom.level)
    }
}
