package com.recon.dash.fuel

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import kotlin.math.ceil
import kotlin.math.floor

data class FuelStation(val name: String, val location: GeoPoint)

/** A station within reach of the route, and how far along the route it is. */
data class RouteStation(val station: FuelStation, val alongMeters: Double)

/**
 * Another station for a suggested stop: [rangeKm] is what is left on reaching it, [stops] the whole
 * list with it in place, as the ones after depend on where the tank was last filled.
 */
data class FuelChoice(val at: RouteStation, val rangeKm: Int, val stops: List<RouteStation>)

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
    /** For each of [stops], the other stations it could be, in route order. */
    val choices: List<List<FuelChoice>> = emptyList(),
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
    /** Of the stations a stop could be changed for: the nearest, but not all from one town. */
    private const val MAX_CHOICES = 8
    private const val CHOICES_PER_BAND = 3
    private const val CHOICE_BAND_M = 25_000.0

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
     * [picks] are the stations the rider chose over the suggested ones, and [added] the ones already
     * in the trip: those are the stops then.
     */
    fun trip(
        totalMeters: Double, stations: List<RouteStation>, rangeKm: Int?, hasStationData: Boolean,
        fullTankKm: Int? = rangeKm, picks: Set<FuelStation> = emptySet(), added: Set<FuelStation> = emptySet(),
    ): TripFuel {
        val gap = if (hasStationData) longestGap(totalMeters, stations) else null
        if (rangeKm == null) return TripFuel(null, TripFuel.Status.RANGE_UNKNOWN, null, null, gap)
        val totalKm = totalMeters / 1000.0
        val full = maxOf(fullTankKm ?: rangeKm, rangeKm)
        if (rangeKm - RESERVE_KM >= totalKm) {
            return TripFuel(rangeKm, TripFuel.Status.ENOUGH, null, (rangeKm - totalKm).toInt(), gap, fullTankKm = full)
        }
        val (stops, reaches) = chain(totalMeters, stations, rangeKm, full, added.ifEmpty { picks })
        val status = when {
            !hasStationData || stations.isEmpty() -> TripFuel.Status.NO_STATIONS
            stops.isNotEmpty() -> TripFuel.Status.REFUEL
            else -> TripFuel.Status.OUT_OF_REACH
        }
        return TripFuel(rangeKm, status, stops.firstOrNull() ?: stations.firstOrNull(), null, gap, stops, reaches, full,
            choices(totalMeters, stations, rangeKm, full, stops, reaches, picks))
    }

    /** The rider's [picks] once stop [index] of [stops] is [new]: the ones it leaves behind are dropped. */
    fun repick(stops: List<RouteStation>, index: Int, new: RouteStation, picks: Set<FuelStation>): Set<FuelStation> =
        (stops.take(index) + stops.filter { it.alongMeters > new.alongMeters })
            .map { it.station }.filter { it in picks }.toSet() + new.station

    private fun choices(
        totalMeters: Double, stations: List<RouteStation>, rangeKm: Int, fullTankKm: Int,
        stops: List<RouteStation>, reaches: Boolean, picks: Set<FuelStation>,
    ): List<List<FuelChoice>> = stops.mapIndexed { i, stop ->
        val from = if (i == 0) 0.0 else stops[i - 1].alongMeters
        val fuelKm = if (i == 0) rangeKm else fullTankKm
        val before = stops.take(i).map { it.station }.toSet()
        val inBand = HashMap<Int, Int>()
        reachable(stations, from, fuelKm).filter { it.station != stop.station }
            .sortedBy { kotlin.math.abs(it.alongMeters - stop.alongMeters) }
            .asSequence()
            .filter { inBand.merge((it.alongMeters / CHOICE_BAND_M).toInt(), 1, Int::plus)!! <= CHOICES_PER_BAND }
            .mapNotNull { new ->
                val (with, stillReaches) = chain(totalMeters, stations, rangeKm, fullTankKm, before + repick(stops, i, new, picks))
                // Filling up there must not leave the destination out of reach.
                if (with.getOrNull(i) != new || (reaches && !stillReaches)) null
                else FuelChoice(new, (fuelKm - (new.alongMeters - from) / 1000).toInt(), with)
            }
            .take(MAX_CHOICES).toList().sortedBy { it.at.alongMeters }
    }

    /** Stations ahead of [from] that [fuelKm] of range gets to with the reserve untouched. */
    private fun reachable(stations: List<RouteStation>, from: Double, fuelKm: Int): List<RouteStation> =
        stations.filter { it.alongMeters > from + MIN_LEG_M && it.alongMeters - from <= (fuelKm - RESERVE_KM) * 1000.0 }

    /** Fill up as late as the reserve allows, each time: the fewest stops. One of [picks] within reach goes first. */
    internal fun chain(totalMeters: Double, stations: List<RouteStation>, rangeKm: Int, fullTankKm: Int,
        picks: Set<FuelStation> = emptySet()): Pair<List<RouteStation>, Boolean> {
        val stops = ArrayList<RouteStation>()
        var at = 0.0
        var fuelKm = rangeKm
        while (stops.size < MAX_STOPS) {
            val usable = (fuelKm - RESERVE_KM) * 1000.0
            if (totalMeters - at <= usable) return stops to true
            val near = reachable(stations, at, fuelKm)
            val next = near.firstOrNull { it.station in picks } ?: near.lastOrNull() ?: return stops to false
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
