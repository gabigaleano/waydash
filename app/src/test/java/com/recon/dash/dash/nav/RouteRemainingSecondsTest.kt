package com.recon.dash.dash.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Remaining time must come from the stretch still ahead, not the whole-route average: a route
 * that is 9 km of autopista then 1 km of microcentro should not show "a minute" for the last km.
 */
class RouteRemainingSecondsTest {

    // 9 km fast (6 min) then 1 km slow (6 min), then arrive. Geometry is only a placeholder.
    private fun fastThenSlow(starts: DoubleArray = doubleArrayOf(0.0, 360.0, 720.0)): Route {
        val a = GeoPoint(-34.70, -58.40)
        val b = GeoPoint(-34.62, -58.39)
        val c = GeoPoint(-34.61, -58.38)
        return Route(
            geometry = listOf(a, b, c),
            maneuvers = listOf(
                Maneuver(ManeuverType.DEPART, "Autopista", a, 0.0),
                Maneuver(ManeuverType.TURN_LEFT, "Microcentro", b, 9_000.0),
                Maneuver(ManeuverType.ARRIVE, "Arrive", c, 10_000.0),
            ),
            totalMeters = 10_000.0,
            totalSeconds = 720.0,
            cumulative = doubleArrayOf(0.0, 9_000.0, 10_000.0),
            maneuverStartSeconds = starts,
        )
    }

    @Test fun `start of route is the full time`() {
        assertEquals(720.0, fastThenSlow().remainingSecondsAt(0.0)!!, 1e-9)
    }

    @Test fun `last km keeps its own slow time`() {
        // Proportional scaling would say 720 * 1/10 = 72 s.
        assertEquals(360.0, fastThenSlow().remainingSecondsAt(9_000.0)!!, 1e-9)
        assertEquals(180.0, fastThenSlow().remainingSecondsAt(9_500.0)!!, 1e-9)
    }

    @Test fun `linear within a maneuver`() {
        assertEquals(540.0, fastThenSlow().remainingSecondsAt(4_500.0)!!, 1e-9)
    }

    @Test fun `clamped at both ends`() {
        assertEquals(0.0, fastThenSlow().remainingSecondsAt(10_000.0)!!, 1e-9)
        assertEquals(0.0, fastThenSlow().remainingSecondsAt(12_000.0)!!, 1e-9)
        assertEquals(720.0, fastThenSlow().remainingSecondsAt(-5.0)!!, 1e-9)
    }

    @Test fun `no per-maneuver times falls back`() {
        assertNull(fastThenSlow(DoubleArray(0)).remainingSecondsAt(9_000.0))
        assertNull(fastThenSlow(doubleArrayOf(0.0, 360.0)).remainingSecondsAt(9_000.0)) // size mismatch
    }
}
