package com.recon.dash.dash.nav

/**
 * A place a route has to go through. With a [bearing] it is no stop, only a point of the road the
 * rider picked, ridden that way: nothing is said there, and it is never shown.
 */
data class Via(val at: GeoPoint, val bearing: Int? = null)

/**
 * Keeps a trip with stops on the route the rider picked. With stops the routers give one route only,
 * their own first choice. Where that one leaves the picked road, it is asked for again through the
 * middle of the stretch it missed. Pure, JVM-testable.
 */
object KeepRoute {
    /** Requests on top of the first one. */
    const val ROUNDS = 3
    private const val MAX_ANCHORS = 10
    /** A shorter stretch missed is another way through the same corner. */
    private const val MIN_MISSED_M = 400.0
    /** A stop this close is on the road itself. */
    private const val ON_ROAD_M = 40.0
    /** Around a stop off the road, the road is free this far each way, or [FREE_PER_GAP] times how far off it is. */
    private const val MIN_FREE_M = 500.0
    private const val FREE_PER_GAP = 2.0
    /** What is asked for again has to follow the road by this much more, as a share of it. */
    private const val MIN_GAIN = 0.05
    /** How much longer than the road it may be: a bit, and for each stop the way to the next exit and back. */
    private const val LONGER = 1.05
    private const val SPARE_M = 2_000.0
    private const val PER_STOP_M = 15_000.0
    private const val PER_STOP = 0.25

    private class Stretch(val from: Double, val to: Double) { val length get() = to - from }

    /**
     * [first], the route through [stops], or the one closer to [line] that [route] finds. [line] is
     * the picked road without any stop, and only what is left of it after [from] counts.
     */
    suspend fun along(
        line: List<GeoPoint>, from: GeoPoint, stops: List<GeoPoint>, first: Route,
        avoidTolls: Boolean = false, rounds: Int = ROUNDS, route: suspend (List<Via>) -> RouterResult,
    ): Route {
        if (line.size < 2) return first
        val road = bare(line)
        val start = StopsOnRoute.locate(road, from)
        val onRoad = stopsOnRoad(road, start, stops)
        val free = listOf(start) + onRoad
        val open = open(road, start.alongMeters, free)
        val length = open.sumOf { it.length }
        if (length < MIN_MISSED_M) return first
        // Longer than this it is going round in circles.
        val left = road.totalMeters - start.alongMeters
        val longest = left * LONGER + SPARE_M + stops.size * minOf(PER_STOP_M, left * PER_STOP) + 3 * free.sumOf { it.gapMeters }

        var best = first
        var missed = missed(road, open, first)
        val firstMissed = missed.sumOf { it.length }
        var bestMissed = firstMissed
        val anchors = ArrayList<Double>()
        repeat(rounds) {
            val room = MAX_ANCHORS - anchors.size
            val new = missed.filter { it.length >= MIN_MISSED_M }.sortedByDescending { it.length }.take(room)
            if (new.isEmpty()) return@repeat
            anchors += new.map { (it.from + it.to) / 2 }
            val found = (route(vias(road, anchors.sorted(), stops, onRoad)) as? RouterResult.Success)?.route ?: return pick(best, first, firstMissed, bestMissed, length)
            missed = missed(road, open, found)
            val sum = missed.sumOf { it.length }
            val fits = found.totalMeters <= longest && !(avoidTolls && found.hasToll == true && first.hasToll != true)
            if (fits && sum < bestMissed) { best = found; bestMissed = sum }
        }
        return pick(best, first, firstMissed, bestMissed, length)
    }

    private fun pick(best: Route, first: Route, firstMissed: Double, bestMissed: Double, length: Double) =
        if (firstMissed - bestMissed >= length * MIN_GAIN) best else first

    private fun bare(line: List<GeoPoint>): Route {
        val cumulative = DoubleArray(line.size)
        for (i in 1 until line.size) cumulative[i] = cumulative[i - 1] + GeoPoint.distMeters(line[i - 1], line[i])
        return Route(line, emptyList(), cumulative.last(), 0.0, cumulative)
    }

    private fun stopsOnRoad(road: Route, start: OnRoute, stops: List<GeoPoint>): List<OnRoute> {
        var segment = start.segment
        return stops.map { p -> StopsOnRoute.locate(road, p, segment).also { segment = it.segment } }
    }

    /** The stretches of [road] to follow: from [start] on, less what is around each place of [free]. */
    private fun open(road: Route, start: Double, free: List<OnRoute>): List<Stretch> {
        var open = listOf(Stretch(start, road.totalMeters))
        for (place in free) {
            if (place.gapMeters <= ON_ROAD_M) continue
            val around = maxOf(MIN_FREE_M, FREE_PER_GAP * place.gapMeters)
            val a = place.alongMeters - around
            val b = place.alongMeters + around
            open = open.flatMap { listOf(Stretch(it.from, minOf(it.to, a)), Stretch(maxOf(it.from, b), it.to)) }.filter { it.length > 0 }
        }
        return open
    }

    /** What of [open] is not on [route]. The same road gives the same points in every route of a router. */
    private fun missed(road: Route, open: List<Stretch>, route: Route): List<Stretch> {
        val points = route.geometry.toHashSet()
        val g = road.geometry
        val out = ArrayList<Stretch>()
        for (o in open) {
            var from = -1.0
            for (i in 1 until g.size) {
                val a = maxOf(road.cumulative[i - 1], o.from)
                val b = minOf(road.cumulative[i], o.to)
                if (b <= a) continue
                val on = g[i - 1] in points && g[i] in points
                if (!on && from < 0) from = a
                if (on && from >= 0) { out += Stretch(from, a); from = -1.0 }
            }
            if (from >= 0) out += Stretch(from, o.to)
        }
        return out
    }

    /** The [stops] in the rider's order, with [anchors] (metres along [road], in order) between them. */
    private fun vias(road: Route, anchors: List<Double>, stops: List<GeoPoint>, onRoad: List<OnRoute>): List<Via> {
        val out = ArrayList<Via>()
        var next = 0
        for ((i, stop) in stops.withIndex()) {
            while (next < anchors.size && anchors[next] < onRoad[i].alongMeters) out += at(road, anchors[next++])
            out += Via(stop)
        }
        while (next < anchors.size) out += at(road, anchors[next++])
        return out
    }

    private fun at(road: Route, along: Double): Via {
        val c = road.cumulative
        val found = c.binarySearch(along)
        val i = (if (found >= 0) found else -found - 2).coerceIn(0, c.size - 2)
        val a = road.geometry[i]
        val b = road.geometry[i + 1]
        val t = if (c[i + 1] > c[i]) (along - c[i]) / (c[i + 1] - c[i]) else 0.0
        return Via(GeoPoint(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t), GeoPoint.bearing(a, b).toInt() % 360)
    }
}
