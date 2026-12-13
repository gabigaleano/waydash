package com.recon.dash.dash.nav

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Arrival: tight while riding, wider once parked (2026-12-11 ride: parked at 33-38 m, never arrived). */
class NavEngineArrivalTest {
    private var nowMs = 0L
    private val tick: () -> Long = { nowMs += 1_000; nowMs }

    private val mPerDegLat = 111_195.0
    private val lng = -58.3940

    /** Point [m] metres along a straight northbound street. */
    private fun at(m: Double) = GeoPoint(-34.7200 + m / mPerDegLat, lng)

    private fun route(points: List<GeoPoint>): Route {
        val cum = DoubleArray(points.size)
        for (i in 1 until points.size) cum[i] = cum[i - 1] + GeoPoint.distMeters(points[i - 1], points[i])
        return Route(
            geometry = points,
            maneuvers = listOf(
                Maneuver(ManeuverType.DEPART, "Start", points.first(), 0.0),
                Maneuver(ManeuverType.ARRIVE, "Arrive", points.last(), cum.last()),
            ),
            totalMeters = cum.last(), totalSeconds = 120.0, cumulative = cum,
        )
    }

    private val straight = route((0..10).map { at(it * 100.0) })   // 1 km

    private fun NavEngine.rideTo(m: Double) =
        (800..m.toInt() step 8).map { update(at(it.toDouble()), 8f, 5f) }

    @Test fun `parked 35 m short arrives`() {
        assertTrue(NavEngine(straight, tick).rideTo(966.0).last().arrived)
    }

    @Test fun `riding past 55 m short has not arrived yet`() {
        assertFalse(NavEngine(straight, tick).rideTo(945.0).any { it.arrived })
    }

    @Test fun `stopped 55 m short arrives only after ten seconds`() {
        val eng = NavEngine(straight, tick).apply { rideTo(944.0) }
        val stopped = (1..12).map { eng.update(at(945.0), 0f, 8f).arrived }
        assertFalse(stopped[4])
        assertTrue(stopped.last())
    }

    @Test fun `waiting at a light 90 m short does not arrive`() {
        val eng = NavEngine(straight, tick).apply { rideTo(910.0) }
        assertFalse((1..60).any { eng.update(at(910.0), 0f, 5f).arrived })
    }

    @Test fun `round trip does not end while parked at its start`() {
        val loop = route((0..5).map { at(it * 100.0) } + (4 downTo 0).map { at(it * 100.0) })
        val eng = NavEngine(loop, tick)
        assertFalse((1..30).any { eng.update(at(0.0), 0f, 5f).arrived })
    }
}
