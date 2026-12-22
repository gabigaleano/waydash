package com.recon.dash.fuel

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import kotlin.math.ceil
import kotlin.math.floor

data class FuelStation(val name: String, val location: GeoPoint)

/** A station within reach of the route, and how far along the route it is. */
data class RouteStation(val station: FuelStation, val alongMeters: Double)

/** What to tell the rider before leaving. Distances in km from the start. */
data class TripFuel(
    val rangeKm: Int?,
    val status: Status,
    /** First place to refuel: the last station the bike reaches with the reserve untouched. */
    val refuelAt: RouteStation?,
    /** Range left on arrival, only for [Status.ENOUGH]. */
    val spareKm: Int?,
    /** Longest stretch without a station, when it is long enough to matter. */
    val gap: Gap?,
    /** Every stop to the destination, each the last reached on the tank before; [refuelAt] first. */
    val stops: List<RouteStation> = emptyList(),
    /** False when some stretch after the last stop is too long even on a full tank. */
    val reachesDestination: Boolean = true,
    /** Range after filling up. */
    val fullTankKm: Int? = rangeKm,
) {
    /** Range left on reaching each of [stops], in the same order. */
    val rangeAtStops: List<Int> get() {
        var at = 0.0
        var fuel = rangeKm ?: return emptyList()
        return stops.map { stop ->
            val left = (fuel - (stop.alongMeters - at) / 1000).toInt()
            at = stop.alongMeters
            fuel = fullTankKm ?: fuel
            left
        }
    }

    enum class Status { ENOUGH, REFUEL, OUT_OF_REACH, NO_STATIONS, RANGE_UNKNOWN }
    data class Gap(val fromKm: Int, val lengthKm: Int)
}

/** What to tell the rider on the road. */
data class RideFuel(
    val kind: Kind,
    val rangeKm: Int,
    val station: RouteStation? = null,
    val distanceMeters: Double = 0.0,
    /** Distance to the station after [station]; null when there is none on the route. */
    val followingMeters: Double? = null,
) {
    enum class Kind {
        /** Last chance to refuel with the reserve untouched. */
        REFUEL_HERE,
        /** Even the next station is farther than the range allows with the reserve. */
        LOW,
        /** Nothing ahead on the route, and the destination is out of reach. */
        NONE_AHEAD,
    }
}

/** Pure fuel planning along a route: no Android, no state. */
object FuelPlan {
    /** The dash only estimates the range; wind or speed can eat this much of it. */
    const val RESERVE_KM = 30
    private const val MAX_OFF_ROUTE_M = 500.0
    private const val LONG_GAP_KM = 100
    private const val ANNOUNCE_WITHIN_M = 15_000.0
    private const val PASSED_M = 100.0            // already beside it: too late to announce
    private const val CELL_DEG = 0.01             // ≥ 600 m wide down to Tierra del Fuego
    private const val SAMPLE_M = 400.0            // straight roads have vertices many km apart
    private const val MIN_LEG_M = 1_000.0
    private const val MAX_STOPS = 20

    /** Stations nearer than this are one station listed twice (offline index and OpenStreetMap). */
    private const val SAME_STATION_M = 150.0

    fun merge(a: List<FuelStation>, b: List<FuelStation>): List<FuelStation> =
        a + b.filter { s -> a.none { GeoPoint.distMeters(it.location, s.location) < SAME_STATION_M } }

    fun stationsAlong(route: Route, stations: List<FuelStation>): List<RouteStation> {
        if (stations.isEmpty() || route.geometry.size < 2) return emptyList()
        fun cell(v: Double) = floor(v / CELL_DEG).toInt()
        fun key(y: Int, x: Int) = y.toLong() * 100_000 + x
        val byCell = stations.groupBy { key(cell(it.location.lat), cell(it.location.lng)) }

        class Best(var off: Double, var along: Double)
        val best = LinkedHashMap<FuelStation, Best>()
        val g = route.geometry
        for (i in 0 until g.size - 1) {
            val a = g[i]
            val b = g[i + 1]
            val len = route.cumulative[i + 1] - route.cumulative[i]
            val steps = ceil(len / SAMPLE_M).toInt().coerceAtLeast(1)
            var lastKey = Long.MIN_VALUE
            for (s in 0..steps) {
                val t = s.toDouble() / steps
                val cy = cell(a.lat + (b.lat - a.lat) * t)
                val cx = cell(a.lng + (b.lng - a.lng) * t)
                if (key(cy, cx) == lastKey) continue
                lastKey = key(cy, cx)
                for (dy in -1..1) for (dx in -1..1) {
                    for (st in byCell[key(cy + dy, cx + dx)].orEmpty()) {
                        val (p, along) = GeoPoint.projectOnSegment(st.location, a, b)
                        val off = GeoPoint.distMeters(st.location, p)
                        if (off > MAX_OFF_ROUTE_M) continue
                        val cur = best[st]
                        val at = route.cumulative[i] + len * along
                        if (cur == null) best[st] = Best(off, at)
                        else if (off < cur.off) { cur.off = off; cur.along = at }
                    }
                }
            }
        }
        return best.map { (st, b) -> RouteStation(st, b.along) }.sortedBy { it.alongMeters }
    }

    /**
     * [hasStationData] is false when there is no station list for the route: say nothing about gaps.
     * [fullTankKm] is the range after filling up, for the stops after the first.
     */
    fun trip(
        totalMeters: Double, stations: List<RouteStation>, rangeKm: Int?, hasStationData: Boolean,
        fullTankKm: Int? = rangeKm,
    ): TripFuel {
        val gap = if (hasStationData) longestGap(totalMeters, stations) else null
        if (rangeKm == null) return TripFuel(null, TripFuel.Status.RANGE_UNKNOWN, null, null, gap)
        val totalKm = totalMeters / 1000.0
        val full = maxOf(fullTankKm ?: rangeKm, rangeKm)
        if (rangeKm - RESERVE_KM >= totalKm) {
            return TripFuel(rangeKm, TripFuel.Status.ENOUGH, null, (rangeKm - totalKm).toInt(), gap, fullTankKm = full)
        }
        val (stops, reaches) = chain(totalMeters, stations, rangeKm, full)
        val status = when {
            !hasStationData || stations.isEmpty() -> TripFuel.Status.NO_STATIONS
            stops.isNotEmpty() -> TripFuel.Status.REFUEL
            else -> TripFuel.Status.OUT_OF_REACH
        }
        return TripFuel(rangeKm, status, stops.firstOrNull() ?: stations.firstOrNull(), null, gap, stops, reaches, full)
    }

    /** Fill up as late as the reserve allows, each time: the fewest stops. */
    internal fun chain(totalMeters: Double, stations: List<RouteStation>, rangeKm: Int, fullTankKm: Int):
        Pair<List<RouteStation>, Boolean> {
        val stops = ArrayList<RouteStation>()
        var at = 0.0
        var fuelKm = rangeKm
        while (stops.size < MAX_STOPS) {
            val usable = (fuelKm - RESERVE_KM) * 1000.0
            if (totalMeters - at <= usable) return stops to true
            val next = stations.lastOrNull { it.alongMeters > at + MIN_LEG_M && it.alongMeters - at <= usable }
                ?: return stops to false
            stops.add(next)
            at = next.alongMeters
            fuelKm = fullTankKm
        }
        return stops to false
    }

    private fun longestGap(totalMeters: Double, stations: List<RouteStation>): TripFuel.Gap? {
        val marks = listOf(0.0) + stations.map { it.alongMeters } + totalMeters
        val (from, to) = marks.zipWithNext().maxByOrNull { it.second - it.first } ?: return null
        val km = ((to - from) / 1000).toInt()
        return if (km >= LONG_GAP_KM) TripFuel.Gap((from / 1000).toInt(), km) else null
    }

    /** Null = nothing to say. */
    fun ride(traveledMeters: Double, totalMeters: Double, stations: List<RouteStation>, rangeKm: Double): RideFuel? {
        val usable = (rangeKm - RESERVE_KM) * 1000
        val toDestination = totalMeters - traveledMeters
        if (toDestination <= usable) return null
        val range = rangeKm.toInt()
        val ahead = stations.filter { it.alongMeters > traveledMeters + PASSED_M }
        val next = ahead.firstOrNull() ?: return RideFuel(RideFuel.Kind.NONE_AHEAD, range)
        val distance = next.alongMeters - traveledMeters
        val following = ahead.getOrNull(1)?.let { it.alongMeters - traveledMeters }
        return when {
            distance > usable -> RideFuel(RideFuel.Kind.LOW, range, next, distance, following)
            // The one after is still reachable: no need to bother the rider yet.
            following != null && following <= usable -> null
            distance <= ANNOUNCE_WITHIN_M -> RideFuel(RideFuel.Kind.REFUEL_HERE, range, next, distance, following)
            else -> null
        }
    }
}
