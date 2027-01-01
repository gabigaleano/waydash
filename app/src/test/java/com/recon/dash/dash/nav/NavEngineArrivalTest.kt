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

    // ── With a turn still to take ───────────────────────────────────────────────────────────────

    private fun east(m: Double) = m / (mPerDegLat * Math.cos(Math.toRadians(34.72)))

    /** 1 km north, then the turn, then [last] metres to the west. */
    private fun withTurn(last: Double): Route {
        val corner = at(1000.0)
        val end = GeoPoint(corner.lat, corner.lng - east(last))
        val r = route((0..10).map { at(it * 100.0) } + end)
        return Route(
            geometry = r.geometry,
            maneuvers = listOf(
                r.maneuvers.first(),
                Maneuver(ManeuverType.TURN_LEFT, "Left", corner, r.cumulative[10]),
                r.maneuvers.last(),
            ),
            totalMeters = r.totalMeters, totalSeconds = 120.0, cumulative = r.cumulative,
        )
    }

    @Test fun `waiting at the light before the last turn does not arrive`() {
        // 2026-12-31 19:10: 14 m to the turn, 80 m to go, 11 s at the light.
        for (last in listOf(50.0, 20.0)) {
            val eng = NavEngine(withTurn(last), tick)
            assertFalse(eng.rideTo(985.0).any { it.arrived })
            assertFalse((1..100).any { eng.update(at(986.0), 0f, 5f).arrived })
            // The light changes: it arrives after the turn.
            val corner = at(1000.0)
            val p = (0..last.toInt() step 5).map { eng.update(GeoPoint(corner.lat, corner.lng - east(it.toDouble())), 5f, 5f) }
            assertTrue(p.last().arrived)
        }
    }

    @Test fun `parked for good before the last turn arrives`() {
        val eng = NavEngine(withTurn(40.0), tick).apply { rideTo(985.0) }
        assertTrue((1..130).any { eng.update(at(986.0), 0f, 5f).arrived })
    }

    @Test fun `passing the turn with the destination round the block reroutes instead of arriving`() {
        // 2026-12-30 20:21, 50 km/h: the end of the route, 309 m further on, came closer than the
        // corner left behind.
        val pts = listOf(at(0.0), at(500.0)) +
            listOf(500.0 to 115.0, 610.0 to 115.0, 610.0 to 35.0).map { (n, w) -> GeoPoint(at(n).lat, lng - east(w)) }
        val r = route(pts)
        val turns = Route(
            geometry = r.geometry,
            maneuvers = listOf(
                r.maneuvers.first(),
                Maneuver(ManeuverType.TURN_LEFT, "Left", pts[1], r.cumulative[1]),
                Maneuver(ManeuverType.TURN_RIGHT, "Right", pts[2], r.cumulative[2]),
                Maneuver(ManeuverType.TURN_RIGHT, "Right", pts[3], r.cumulative[3]),
                r.maneuvers.last(),
            ),
            totalMeters = r.totalMeters, totalSeconds = 120.0, cumulative = r.cumulative,
        )
        val eng = NavEngine(turns, tick)
        val seen = (0..50).map { eng.update(at(300.0 + it * 13.5), 13.5f, 5f, 0f) }
        val off = seen.indexOfFirst { it.offRoute }
        assertTrue("never rerouted", off >= 0)
        assertTrue("${300 + off * 13.5 - 500} m past the turn", 300 + off * 13.5 <= 580)
        assertFalse(seen.take(off + 1).any { it.arrived })
    }
}
