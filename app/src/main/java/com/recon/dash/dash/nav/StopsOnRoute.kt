package com.recon.dash.dash.nav

/** Where a point sits relative to a route: how far along it, and how far off its line. */
data class OnRoute(val alongMeters: Double, val gapMeters: Double, val segment: Int)

/**
 * Places stops on a route's line (point-to-segment, not vertex: highway vertices can be km apart).
 * Pure, JVM-testable.
 */
object StopsOnRoute {
    private const val TIE_M = 5.0

    /**
     * [p] on [route], looking only at segments from [fromSegment] on. Stops visited in order are
     * searched that way so an out-and-back (same road both ways) puts each on the right pass.
     */
    fun locate(route: Route, p: GeoPoint, fromSegment: Int = 0): OnRoute {
        val g = route.geometry
        if (g.size < 2) return OnRoute(0.0, g.firstOrNull()?.let { GeoPoint.distMeters(it, p) } ?: Double.MAX_VALUE, 0)
        var best = OnRoute(0.0, Double.MAX_VALUE, fromSegment)
        for (i in fromSegment.coerceIn(0, g.size - 2) until g.size - 1) {
            val (proj, t) = GeoPoint.projectOnSegment(p, g[i], g[i + 1])
            val gap = GeoPoint.distMeters(proj, p)
            // Only a clearly closer segment wins: on an out-and-back road both passes are ~0 m away,
            // and the first pass is the one the rider reaches first.
            if (gap < best.gapMeters - TIE_M) {
                val along = route.cumulative[i] + t * (route.cumulative[i + 1] - route.cumulative[i])
                best = OnRoute(along, gap, i)
            }
        }
        return best
    }

    /** [points] visited in this order; each one is searched from where the previous one was found. */
    fun locateInOrder(route: Route, points: List<GeoPoint>): List<OnRoute> {
        var from = 0
        return points.map { p -> locate(route, p, from).also { from = it.segment } }
    }

    /** Largest distance from any of [points] to the route's line, in visiting order (0 with none). */
    fun maxGapMeters(route: Route, points: List<GeoPoint>): Double =
        locateInOrder(route, points).maxOfOrNull { it.gapMeters } ?: 0.0

    /**
     * [stops] (already in route order) plus [new], placed by where it is along [route]. The order of
     * [stops] never changes.
     */
    fun <T> insert(route: Route, stops: List<T>, new: T, at: (T) -> GeoPoint): List<T> {
        val alongs = locateInOrder(route, stops.map(at)).map { it.alongMeters }
        val newAlong = locate(route, at(new)).alongMeters
        val index = alongs.indexOfFirst { it > newAlong }.let { if (it < 0) stops.size else it }
        return stops.subList(0, index) + new + stops.subList(index, stops.size)
    }

    /**
     * The rider's own stops in the order they chose, with [extra] (e.g. fuel stations found along
     * the route) slotted in by their position along [route].
     */
    fun <T> merge(route: Route, ordered: List<T>, extra: List<T>, at: (T) -> GeoPoint): List<T> =
        extra.fold(ordered) { acc, e -> insert(route, acc, e, at) }
}
