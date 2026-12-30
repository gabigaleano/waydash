package com.recon.dash.dash.nav

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartCheckTest {
    private val check = StartCheck()

    @Test fun `a phone 800 m from where the route starts gets a new one, once`() {
        assertTrue(check.startsElsewhere(ageMs = 500, accuracyM = 12f, metersToRoute = 800.0))
        assertFalse(check.startsElsewhere(500, 12f, 800.0))
    }

    @Test fun `the remembered place and coarse fixes settle nothing`() {
        assertFalse(check.startsElsewhere(3 * 3_600_000L, 10f, 800.0))
        assertFalse(check.startsElsewhere(500, 300f, 800.0))
        assertTrue(check.startsElsewhere(500, 12f, 800.0))
    }

    @Test fun `starting at the route leaves the rest of the ride to the engine`() {
        assertFalse(check.startsElsewhere(500, 12f, 40.0))
        assertFalse(check.startsElsewhere(500, 12f, 900.0))
    }
}
