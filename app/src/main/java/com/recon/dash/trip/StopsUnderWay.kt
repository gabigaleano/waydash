package com.recon.dash.trip

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.OnRoute
import com.recon.dash.dash.nav.Route
import com.recon.dash.dash.nav.StopsOnRoute

/** What a route was worked out against: the one being followed and the stops still ahead at that moment. */
data class TripBasis(val routeId: Long?, val stops: List<TripStop>)

/** What going through one more stop takes. */
data class StopCost(
    /** Minutes on top of the trip as it is; null with no route to compare with. */
    val extraMinutes: Int?,
    /** Riding distance to the stop. */
    val metersToStop: Double,
    /** The rider has to turn back for it. */
    val behind: Boolean,
)

/** Adding and taking out stops with the trip under way. Pure, JVM-testable. */
object StopsUnderWay {
    /** Nearer than this, a place is where the rider already is. */
    private const val HERE_M = 100.0
    /** Pointing further than this from the way ahead is turning back. */
    private const val BACK_DEG = 100.0
    /** Further than this from the new route's line, the rider went another way meanwhile. */
    private const val OFF_LINE_M = 40.0
    /** No bike gets this far from one fix to the next: there was no signal in between. */
    private const val JUMP_M = 300.0
    /** A stop that got dearer than was shown by more than this has to be accepted again. */
    private const val DEARER_MIN = 2

    /** [newSeconds] for the whole new way, [leftSeconds] for what is left of the one being followed. */
    fun extraMinutes(newSeconds: Double, leftSeconds: Double): Int =
        Math.round((newSeconds - leftSeconds) / 60).toInt().coerceAtLeast(0)

    /** What is left of [route], starting right where the rider is. */
    fun ahead(route: Route, traveledMeters: Double): Route {
        val g = route.geometry
        val c = route.cumulative
        if (g.size < 2 || traveledMeters <= 0) return route
        val from = traveledMeters.coerceAtMost(c.last())
        // First vertex past the rider; the last one at the very end, so that there is always a segment.
        var next = 1
        while (next < g.size - 1 && c[next] <= from) next++
        val length = c[next] - c[next - 1]
        val t = if (length > 0) ((from - c[next - 1]) / length).coerceIn(0.0, 1.0) else 0.0
        val a = g[next - 1]
        val b = g[next]
        val here = GeoPoint(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
        val line = listOf(here) + g.subList(next, g.size)
        val cumulative = DoubleArray(line.size) { if (it == 0) 0.0 else c[next + it - 1] - from }
        return Route(line, emptyList(), cumulative.last(), 0.0, cumulative)
    }

    /** The rider would have to turn back for [stop]: the way ahead does not come any closer to it. */
    fun isBehind(route: Route, traveledMeters: Double, rider: GeoPoint, stop: GeoPoint): Boolean {
        if (GeoPoint.distMeters(rider, stop) < HERE_M) return false
        val rest = ahead(route, traveledMeters)
        val next = StopsOnRoute.locate(rest, stop)
        if (next.alongMeters > HERE_M) {
            // The road does get nearer later on, though the rider may have passed right by it already.
            val passed = StopsOnRoute.locate(route, stop)
            return passed.alongMeters < traveledMeters - HERE_M && passed.gapMeters < next.gapMeters / 2
        }
        val start = rest.geometry.first()
        val onward = rest.geometry.firstOrNull { GeoPoint.distMeters(start, it) >= 20 } ?: return false
        return angle(GeoPoint.bearing(start, onward), GeoPoint.bearing(rider, stop)) > BACK_DEG
    }

    /** [stops] with [new] where the way ahead passes it: first if it is [behind], or with no route yet. */
    fun placed(route: Route?, traveledMeters: Double, stops: List<TripStop>, new: TripStop, behind: Boolean): List<TripStop> =
        if (route == null || behind) listOf(new) + stops
        else StopsOnRoute.insert(ahead(route, traveledMeters), stops, new) { it.location }

    /** [stops] with [stop] back in the place it had in [before]: the rider may have chosen an order of their own. */
    fun restored(before: List<TripStop>, stops: List<TripStop>, stop: TripStop): List<TripStop> {
        val earlier = before.takeWhile { it != stop }
        val index = stops.indexOfLast { it in earlier } + 1
        return stops.subList(0, index) + stop + stops.subList(index, stops.size)
    }

    /**
     * Whether a route worked out against [basis] can still be followed: nothing changed since, and the
     * rider is on its line and short of the first of its [stops].
     */
    fun stillGood(basis: TripBasis, now: TripBasis, candidate: Route, stops: List<GeoPoint>, rider: GeoPoint): Boolean {
        if (basis != now) return false
        val at: OnRoute = StopsOnRoute.locate(candidate, rider)
        if (at.gapMeters > OFF_LINE_M) return false
        val first = stops.firstOrNull() ?: return true
        return at.alongMeters < StopsOnRoute.locate(candidate, first).alongMeters
    }

    /**
     * How many of [stops] were gone by with no signal, from [before] to [now]. None without such a jump:
     * whoever rides past the turning to a stop may still want to go back to it. Nor where the road goes
     * by twice and the rider may be on the first pass.
     */
    fun passedUnseen(route: Route, stops: List<GeoPoint>, before: GeoPoint, now: GeoPoint): Int {
        if (GeoPoint.distMeters(before, now) < JUMP_M) return 0
        val g = route.geometry
        for (i in 0 until g.size - 1) {
            val (at, t) = GeoPoint.projectOnSegment(now, g[i], g[i + 1])
            if (GeoPoint.distMeters(at, now) > OFF_LINE_M) continue
            val along = route.cumulative[i] + t * (route.cumulative[i + 1] - route.cumulative[i])
            return StopsOnRoute.locateInOrder(route, stops).takeWhile { it.alongMeters + HERE_M < along }.size
        }
        return 0
    }

    /** What was [shown] to the rider no longer holds: the stop fell behind, or takes clearly longer. */
    fun dearer(shown: StopCost, now: StopCost): Boolean =
        (now.behind && !shown.behind) || (now.extraMinutes ?: 0) > (shown.extraMinutes ?: 0) + DEARER_MIN

    private fun angle(a: Double, b: Double): Double {
        val d = kotlin.math.abs(a - b) % 360.0
        return if (d > 180) 360 - d else d
    }
}
