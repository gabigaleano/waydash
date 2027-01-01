package com.recon.dash.dash.nav

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the reroute guards added after the 2026-08-06 HITEC-City false reroute:
 * a stationary rider on the correct road was rerouted because GPS drifted ~128m in an urban canyon
 * and the reported accuracy had just recovered from a 344m spike to ~25m (overconfident).
 *
 * Guards under test (NavEngine):
 *  - low-speed: never vote off-route below OFF_ROUTE_MIN_SPEED_MPS.
 *  - accuracy-settle: a fix votes only after ACCURACY_SETTLE_FIXES consecutive good-accuracy fixes.
 */
class NavEngineRerouteGuardTest {

    // Fake clock: each fix is 1 s after the previous one (off-route confirmation is time-based).
    private var nowMs = 0L
    private val tick: () -> Long = { nowMs += 1_000; nowMs }

    // A straight ~1 km west-east route near the real HITEC-City coordinates.
    private fun straightRoute(): Route {
        val pts = (0..10).map { GeoPoint(17.4400, 78.3770 + it * 0.001) }  // ~0.001 lon ≈ 106 m steps
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + GeoPoint.distMeters(pts[i - 1], pts[i])
        return Route(
            geometry = pts,
            maneuvers = listOf(
                Maneuver(ManeuverType.DEPART, "Start", pts.first(), 0.0),
                Maneuver(ManeuverType.ARRIVE, "Arrive", pts.last(), cum.last()),
            ),
            totalMeters = cum.last(), totalSeconds = 120.0, cumulative = cum,
        )
    }

    /** A point ~130 m NORTH of the route (perpendicular drift), like the urban-canyon jump. */
    private fun driftedPoint() = GeoPoint(17.4412, 78.3775)  // ~130 m off the 17.4400 line

    @Test fun stationaryRiderNeverReroutes_evenWithBigDrift() {
        val eng = NavEngine(straightRoute(), tick)
        // Settle on-route first (moving, good accuracy).
        repeat(4) { eng.update(GeoPoint(17.4400, 78.3773), speedMps = 8f, accuracyM = 5f) }
        // Now: stopped (v=0), drifted 130 m, accuracy "good". Many fixes — must NOT go off-route.
        var offRoute = false
        repeat(10) {
            val p = eng.update(driftedPoint(), speedMps = 0f, accuracyM = 20f)
            offRoute = offRoute || p.offRoute
        }
        assertFalse("Stationary rider must never be declared off-route", offRoute)
    }

    @Test fun justRecoveredAccuracyDoesNotImmediatelyReroute() {
        val eng = NavEngine(straightRoute(), tick)
        repeat(4) { eng.update(GeoPoint(17.4400, 78.3773), speedMps = 8f, accuracyM = 5f) }
        // Accuracy spike (ignored), then MOVING + drifted + accuracy just "recovered" to 25 m.
        eng.update(driftedPoint(), speedMps = 8f, accuracyM = 344f)
        // Only 2 good-accuracy fixes < ACCURACY_SETTLE_FIXES (3): must not have voted enough yet.
        val p1 = eng.update(driftedPoint(), speedMps = 8f, accuracyM = 25f)
        val p2 = eng.update(driftedPoint(), speedMps = 8f, accuracyM = 25f)
        assertFalse(p1.offRoute)
        assertFalse(p2.offRoute)
    }

    @Test fun genuinelyOffRouteStillReroutes_whenMovingAndSettled() {
        val eng = NavEngine(straightRoute(), tick)
        repeat(4) { eng.update(GeoPoint(17.4400, 78.3773), speedMps = 8f, accuracyM = 5f) }
        // Moving, consistently good accuracy, consistently far off with wrong heading (north) —
        // this SHOULD eventually reroute (the guards must not suppress a real off-route).
        var offRoute = false
        repeat(10) {
            val p = eng.update(driftedPoint(), speedMps = 8f, accuracyM = 5f, bearingDeg = 0f)
            offRoute = offRoute || p.offRoute
        }
        assertTrue("A moving, well-located, genuinely-off rider must still reroute", offRoute)
    }

    // ── Parallel street (2026-12-08 Lanús drive) ────────────────────────────────────────────────
    // Driving one block over, SAME direction as the route (heading agrees), ~85 m off. Before, the
    // heading rule required >2x threshold (100-140 m) so this never rerouted.

    /** ~85 m north of the route line, advancing east like the route. */
    private fun parallelPoint(i: Int) = GeoPoint(17.44077, 78.3775 + i * 0.00008)

    @Test fun parallelStreetSameHeading_reroutesWithinAboutABlock() {
        val eng = NavEngine(straightRoute(), tick)
        repeat(4) { eng.update(GeoPoint(17.4400, 78.3773), speedMps = 8f, accuracyM = 5f, bearingDeg = 90f) }
        var firstOffAt = -1
        for (i in 0 until 15) {
            val p = eng.update(parallelPoint(i), speedMps = 8f, accuracyM = 5f, bearingDeg = 90f)
            if (p.offRoute && firstOffAt < 0) firstOffAt = i
        }
        assertTrue("Parallel street must reroute (got none)", firstOffAt >= 0)
        assertTrue("Parallel street must reroute within ~10 s (at fix $firstOffAt)", firstOffAt <= 10)
    }

    @Test fun briefParallelExcursion_doesNotReroute() {
        // A few seconds wide (GPS lag on a curve, wide roundabout) with the right heading: no reroute.
        val eng = NavEngine(straightRoute(), tick)
        repeat(4) { eng.update(GeoPoint(17.4400, 78.3773), speedMps = 8f, accuracyM = 5f, bearingDeg = 90f) }
        var offRoute = false
        for (i in 0 until 5) {
            offRoute = offRoute || eng.update(parallelPoint(i), speedMps = 8f, accuracyM = 5f, bearingDeg = 90f).offRoute
        }
        for (i in 0 until 5) {
            offRoute = offRoute || eng.update(GeoPoint(17.4400, 78.3790 + i * 0.0001), speedMps = 8f, accuracyM = 5f, bearingDeg = 90f).offRoute
        }
        assertFalse("A 5 s parallel excursion must not reroute", offRoute)
    }

    // ── Short blocks (rides of 29 Dec - 1 Jan) ──────────────────────────────────────────────────

    private val east = 1 / (111_195.0 * Math.cos(Math.toRadians(17.44)))
    private val north = 1 / 111_195.0

    /** [e] metres along the straight route from its start, [n] metres to its left. */
    private fun at(e: Double, n: Double) = GeoPoint(17.4400 + n * north, 78.3770 + e * east)

    private fun routeOf(vararg pts: GeoPoint): Route {
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + GeoPoint.distMeters(pts[i - 1], pts[i])
        return Route(
            geometry = pts.toList(),
            maneuvers = listOf(
                Maneuver(ManeuverType.DEPART, "Start", pts.first(), 0.0),
                Maneuver(ManeuverType.ARRIVE, "Arrive", pts.last(), cum.last()),
            ),
            totalMeters = cum.last(), totalSeconds = 60.0, cumulative = cum,
        )
    }

    /** Fixes it took, at 1 Hz and [kmh], to call it off-route; null if it never did. */
    private fun fixesToReroute(eng: NavEngine, kmh: Double, heading: Float, path: List<GeoPoint>): Int? =
        path.indexOfFirst { eng.update(it, (kmh / 3.6).toFloat(), 5f, heading).offRoute }.takeIf { it >= 0 }?.plus(1)

    private fun settled(route: Route = straightRoute()) = NavEngine(route, tick).also { eng ->
        for (i in 0..4) eng.update(at(60.0 + i * 10, 0.0), 10f, 5f, 90f)
    }

    @Test fun parallelStreet60mAway_reroutesAtCitySpeed() {
        // 2026-12-31 19:04: 37 s beside the route at 35 km/h, under the 70 m of that speed.
        val fixes = fixesToReroute(settled(), 35.0, 90f, (1..20).map { at(100.0 + it * 9.7, 60.0) })
        assertTrue("took $fixes", fixes != null && fixes <= 8)
    }

    @Test fun turningOff_reroutesWithinAShortBlock() {
        val fixes = fixesToReroute(settled(), 30.0, 0f, (1..20).map { at(100.0, it * 8.3) })
        assertTrue("took $fixes", fixes != null && fixes * 8.3 <= 60)
    }

    @Test fun turnNotTaken_reroutesThoughTheHeadingStillAgrees() {
        // The route turns left after 200 m; the rider goes straight on.
        val eng = settled(routeOf(at(0.0, 0.0), at(200.0, 0.0), at(200.0, 400.0)))
        val path = (1..30).map { at(100.0 + it * 8.3, 0.0) }
        val fixes = fixesToReroute(eng, 30.0, 90f, path)
        assertTrue("took $fixes", fixes != null && fixes * 8.3 - 100 <= 60)
    }

    @Test fun gpsScatterWhileRidingTheRoute_doesNotReroute() {
        val path = (1..60).map { at(100.0 + it * 9.7, if (it % 7 < 2) 28.0 else -12.0) }
        assertTrue(fixesToReroute(settled(), 35.0, 90f, path) == null)
    }

    @Test fun drivingIntoAPetrolStation_doesNotReroute() {
        val path = (1..8).map { at(100.0, it * 3.0) } + (1..15).map { at(100.0 + it * 2.0, 38.0) }
        assertTrue(fixesToReroute(settled(), 11.0, 0f, path) == null)
    }

    // ── Motorway ────────────────────────────────────────────────────────────────────────────────

    @Test fun motorwayAfterALongStraight_staysOnTheRoute() {
        // 2026-12-29 20:36, 77 km/h: past a stretch of over 500 m without points, the next one was
        // out of the search window, and the rider seemed to go away up to 130 m.
        val route = routeOf(at(0.0, 0.0), at(900.0, 0.0), at(1030.0, 0.0), at(1080.0, 2.0), at(1130.0, 4.0), at(3000.0, 4.0))
        for (kmh in listOf(77.0, 130.0)) {
            val eng = settled(route)
            var worst = 0.0
            var off = false
            var e = 100.0
            while (e < 2500) {
                val p = eng.update(at(e, if (e > 1130) 4.0 else 0.0), (kmh / 3.6).toFloat(), 5f, 90f)
                worst = maxOf(worst, p.snapDistanceM); off = off || p.offRoute
                e += kmh / 3.6
            }
            assertTrue("$worst m from the route at $kmh km/h", worst < 10)
            assertFalse(off)
        }
    }

    /** A loop ramp: 700 m of motorway, then 270° to the right with a [radius], then away from it. */
    private fun ramp(radius: Double, stepDeg: Int): List<GeoPoint> {
        val loop = (0..270 step stepDeg).map { a ->
            val rad = Math.toRadians(a.toDouble())
            at(700 + radius * Math.sin(rad), -radius + radius * Math.cos(rad))
        }
        return listOf(at(0.0, 0.0)) + loop + at(700 - radius, 600.0)
    }

    @Test fun takingALoopRamp_doesNotReroute() {
        val line = ramp(55.0, 15)
        val eng = settled(routeOf(*line.toTypedArray()))
        // Rides it 8 m to the outside and 1 s late, as the GPS does on a curve.
        val path = (4..40).map { at(it * 22.0, 0.0) }.filter { it.lng < at(700.0, 0.0).lng } +
            (0..270 step 12).map { a ->
                val rad = Math.toRadians(a - 12.0)
                at(700 + 63 * Math.sin(rad), -55 + 63 * Math.cos(rad))
            }
        val off = path.zipWithNext().any { (a, b) ->
            eng.update(b, 12f, 8f, GeoPoint.bearing(a, b).toFloat()).offRoute
        }
        assertFalse(off)
    }

    @Test fun missingTheExit_reroutes() {
        val eng = settled(routeOf(*ramp(55.0, 15).toTypedArray()))
        val path = (1..40).map { at(100.0 + it * 30.0, 0.0) }
        val fixes = fixesToReroute(eng, 108.0, 90f, path)
        assertTrue("took $fixes", fixes != null && 100 + fixes * 30 - 700 <= 300)
    }

    @Test fun motorwayWithThePositionAcrossTheLanes_doesNotReroute() {
        // Wide motorway: the other edge, or the lanes beside, 35 m from the line the map draws.
        val route = routeOf(at(0.0, 0.0), at(5000.0, 0.0))
        val path = (1..120).map { at(100.0 + it * 33.0, 35.0 * Math.sin(it / 9.0)) }
        assertTrue(fixesToReroute(settled(route), 119.0, 90f, path) == null)
    }
}
