package com.recon.dash.weather

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import kotlin.math.roundToInt

/** The hazard to warn about while riding. [meters]: until it starts or, when [inside], what is left of it. */
data class WeatherAhead(val hazard: Hazard, val inside: Boolean, val meters: Double) {
    /**
     * For display: in steps of 5 km when over 10 km, else nearest 1 km, never below 1. What is left
     * rounds down, or it could be more than the route still has.
     */
    val km: Int
        get() = if (meters > 10_000) (meters / 5_000).let { if (inside) it.toInt() else it.roundToInt() } * 5
        else (meters / 1_000).roundToInt().coerceAtLeast(1)
}

/** Forecasts kept during a ride, by place, so a new route finds them again without internet. */
class RideForecast {
    private class Entry(val location: GeoPoint, val forecast: HourlyForecast, val fetchedAtMs: Long)

    // Replaced whole, never mutated: readers on other threads need no lock.
    @Volatile private var entries: List<Entry> = emptyList()

    @Synchronized
    fun add(points: List<WeatherPoint>, forecasts: List<HourlyForecast>, fetchedAtMs: Long) {
        if (points.size != forecasts.size) return
        val fresh = points.mapIndexed { i, p -> Entry(p.location, forecasts[i], fetchedAtMs) }
        entries = entries.filter { old ->
            fetchedAtMs - old.fetchedAtMs <= MAX_AGE_MS &&
                fresh.none { GeoPoint.distMeters(old.location, it.location) <= SAME_PLACE_METERS }
        } + fresh
    }

    /** The points whose stretch is not behind yet and whose forecast is missing or due for a refresh. */
    fun stale(points: List<WeatherPoint>, traveledMeters: Double, nowMs: Long): List<WeatherPoint> {
        val stored = entries
        return points.filter { p ->
            p.toMeters >= traveledMeters &&
                nearest(stored, p.location).let { it == null || nowMs - it.fetchedAtMs >= REFRESH_MS }
        }
    }

    fun ahead(route: Route, points: List<WeatherPoint>, traveledMeters: Double, nowMs: Long): WeatherAhead? {
        val remaining = points.filter { it.toMeters > traveledMeters }
        val stored = entries.filter { nowMs - it.fetchedAtMs <= MAX_AGE_MS }
        val forecasts = remaining.map { nearest(stored, it.location)?.forecast }
        // evaluate counts from departure: the one that puts the rider at traveledMeters right now.
        val length = route.cumulative.lastOrNull() ?: 0.0
        val departureMs = nowMs - (RouteWeather.secondsAt(route, traveledMeters, length) * 1000).toLong()

        val segment = RouteWeather.evaluate(remaining, forecasts, departureMs).segments
            .filter { it.likely && it.toMeters > traveledMeters && it.fromMeters <= traveledMeters + WITHIN_METERS }
            .minWithOrNull(compareBy<WeatherSegment>({ it.hazard.ordinal }, { it.fromMeters }))
            ?: return null
        val inside = segment.fromMeters <= traveledMeters
        val end = if (inside) segment.toMeters else segment.fromMeters
        return WeatherAhead(segment.hazard, inside, end - traveledMeters)
    }

    private fun nearest(stored: List<Entry>, location: GeoPoint): Entry? =
        stored.map { it to GeoPoint.distMeters(location, it.location) }
            .filter { it.second <= NEAR_METERS }
            .minByOrNull { it.second }
            ?.first

    companion object {
        const val WITHIN_METERS = 30_000.0
        const val REFRESH_MS = 30 * 60_000L
        const val MAX_AGE_MS = 3 * 3_600_000L
        const val NEAR_METERS = 20_000.0
        private const val SAME_PLACE_METERS = 1_000.0
    }
}
