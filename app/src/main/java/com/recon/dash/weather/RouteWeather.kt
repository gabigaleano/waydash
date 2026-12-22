package com.recon.dash.weather

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import kotlin.math.ceil

/**
 * A place on the route where the forecast is asked for. It stands for the stretch from
 * [fromMeters] to [toMeters] (up to halfway to its neighbours); the seconds count from departure.
 */
data class WeatherPoint(
    val location: GeoPoint,
    val meters: Double,
    val seconds: Double,
    val fromMeters: Double,
    val fromSeconds: Double,
    val toMeters: Double,
    val toSeconds: Double,
)

/** One point's hourly forecast; every list runs alongside [times] (epoch seconds, ascending). */
data class HourlyForecast(
    val times: List<Long>,
    val temperature: List<Double?>,
    val precipitation: List<Double?>,
    val probability: List<Int?>,
    val snowfall: List<Double?>,
    val code: List<Int?>,
    val gusts: List<Double?>,
    val visibility: List<Double?>,
)

enum class Hazard { STORM, FREEZING_RAIN, SNOW, RAIN, WIND, FOG }

/** Consecutive points that expect the same [hazard]. */
data class WeatherSegment(
    val hazard: Hazard,
    val fromMeters: Double,
    val toMeters: Double,
    /** When the rider gets to each end, epoch ms. */
    val fromTime: Long,
    val toTime: Long,
    val maxProbability: Int?,
    /** Millimetres in one hour, so mm/h. */
    val maxPrecipitation: Double?,
    val maxGust: Double?,
    val possibleHail: Boolean,
)

data class Stretch(val fromMeters: Double, val toMeters: Double)

/** A piece of the route to colour on the map; a null [hazard] is a stretch without forecast. */
data class WeatherStretch(val geometry: List<GeoPoint>, val hazard: Hazard?)

data class WeatherReport(
    val segments: List<WeatherSegment>,
    val minTemperature: Double?,
    val maxTemperature: Double?,
    val noForecast: List<Stretch>,
    /** Every point had a complete forecast and none expects a hazard. */
    val allClear: Boolean,
)

/** What weather the rider meets on a route, at the time they pass each stretch. */
object RouteWeather {
    private const val SPACING_METERS = 25_000.0
    private const val MAX_POINTS = 40

    // What counts as a hazard.
    private const val SNOW_CM = 0.1
    private const val RAIN_MM = 0.2
    /** With [RAIN_MM] forecast, the probability needed to mention it. */
    private const val RAIN_PROBABILITY_WITH_MM = 30
    /** A probability worth mentioning whatever the amount. */
    private const val RAIN_PROBABILITY_ALONE = 50
    private const val WIND_GUST_KMH = 60.0
    private const val FOG_VISIBILITY_METERS = 1_000.0
    private val STORM_CODES = setOf(95, 96, 99)
    private val HAIL_CODES = setOf(96, 99)
    private val FREEZING_CODES = setOf(56, 57, 66, 67)
    private val SNOW_CODES = (71..77).toSet() + 85 + 86
    private val RAIN_CODES = (51..65).toSet() + (80..82).toSet()
    private val FOG_CODES = setOf(45, 48)

    private const val HOUR = 3_600L

    /**
     * About one point every 25 km, both ends included, wider apart on long routes. Positions are
     * interpolated between vertices: on a straight road these can be many kilometres apart.
     */
    fun sample(route: Route): List<WeatherPoint> {
        val geometry = route.geometry
        if (geometry.isEmpty()) return emptyList()
        val length = if (route.cumulative.size == geometry.size) route.cumulative.last() else 0.0
        if (geometry.size < 2 || length <= 0.0) {
            return listOf(WeatherPoint(geometry.first(), 0.0, 0.0, 0.0, 0.0, 0.0, 0.0))
        }
        val intervals = ceil(length / SPACING_METERS).toInt().coerceIn(1, MAX_POINTS - 1)
        val step = length / intervals
        var vertex = 0 // the last vertex at or before the point; only moves forward
        return (0..intervals).map { i ->
            val d = if (i == intervals) length else step * i
            while (vertex < geometry.size - 2 && route.cumulative[vertex + 1] <= d) vertex++
            val a = geometry[vertex]
            val b = geometry[vertex + 1]
            val span = route.cumulative[vertex + 1] - route.cumulative[vertex]
            val f = if (span > 0) ((d - route.cumulative[vertex]) / span).coerceIn(0.0, 1.0) else 0.0
            val from = (d - step / 2).coerceAtLeast(0.0)
            val to = (d + step / 2).coerceAtMost(length)
            WeatherPoint(
                location = GeoPoint(a.lat + (b.lat - a.lat) * f, a.lng + (b.lng - a.lng) * f),
                meters = d,
                seconds = secondsAt(route, d, length),
                fromMeters = from,
                fromSeconds = secondsAt(route, from, length),
                toMeters = to,
                toSeconds = secondsAt(route, to, length),
            )
        }
    }

    /**
     * The route's geometry between two distances along it, both ends interpolated. Empty when
     * there is no line to draw.
     */
    fun cut(route: Route, fromMeters: Double, toMeters: Double): List<GeoPoint> {
        val geometry = route.geometry
        val cumulative = route.cumulative
        if (geometry.size < 2 || cumulative.size != geometry.size) return emptyList()
        val from = fromMeters.coerceIn(0.0, cumulative.last())
        val to = toMeters.coerceIn(0.0, cumulative.last())
        if (to <= from) return emptyList()

        fun at(d: Double): GeoPoint {
            // The segment that holds d: its end is the first vertex at or past it.
            var end = cumulative.binarySearch(d).let { if (it >= 0) it else -it - 1 }
            end = end.coerceIn(1, geometry.size - 1)
            val a = geometry[end - 1]
            val b = geometry[end]
            val span = cumulative[end] - cumulative[end - 1]
            val f = if (span > 0) ((d - cumulative[end - 1]) / span).coerceIn(0.0, 1.0) else 0.0
            return GeoPoint(a.lat + (b.lat - a.lat) * f, a.lng + (b.lng - a.lng) * f)
        }

        return buildList {
            add(at(from))
            for (i in geometry.indices) if (cumulative[i] > from && cumulative[i] < to) add(geometry[i])
            add(at(to))
        }
    }

    /** The report's stretches as lines, least severe first so the worst is drawn on top. */
    fun stretches(route: Route, report: WeatherReport): List<WeatherStretch> {
        fun line(from: Double, to: Double, hazard: Hazard?) =
            cut(route, from, to).takeIf { it.isNotEmpty() }?.let { WeatherStretch(it, hazard) }
        val missing = report.noForecast.mapNotNull { line(it.fromMeters, it.toMeters, null) }
        // [Hazard] is declared from most to least severe.
        return missing + report.segments.sortedByDescending { it.hazard.ordinal }
            .mapNotNull { line(it.fromMeters, it.toMeters, it.hazard) }
    }

    /** Riding seconds from departure to [meters] along the geometry, [length] long. */
    internal fun secondsAt(route: Route, meters: Double, length: Double): Double {
        // The router's total distance can differ a little from the geometry's: pin the end.
        if (meters >= length) return route.totalSeconds
        val remaining = route.remainingSecondsAt(meters)
        return if (remaining != null) route.totalSeconds - remaining else route.totalSeconds * meters / length
    }

    private class Sample(
        val point: WeatherPoint,
        val hazards: Set<Hazard>,
        val complete: Boolean,
        val temperature: Double?,
        val probability: Int?,
        val precipitation: Double?,
        val gust: Double?,
        val hail: Boolean,
    )

    /**
     * [forecasts] run alongside [points]. Cheap and offline, so a new departure time only needs
     * this again. Missing data never reads as good weather: see [WeatherReport.noForecast].
     */
    fun evaluate(points: List<WeatherPoint>, forecasts: List<HourlyForecast?>, departureMs: Long): WeatherReport {
        val samples = points.mapIndexed { i, p -> read(p, forecasts.getOrNull(i), departureMs) }
        fun time(seconds: Double) = departureMs + (seconds * 1000).toLong()

        val segments = Hazard.entries.flatMap { hazard ->
            runs(samples) { hazard in it.hazards }.map { run ->
                WeatherSegment(
                    hazard = hazard,
                    fromMeters = run.first().point.fromMeters,
                    toMeters = run.last().point.toMeters,
                    fromTime = time(run.first().point.fromSeconds),
                    toTime = time(run.last().point.toSeconds),
                    maxProbability = run.mapNotNull { it.probability }.maxOrNull(),
                    maxPrecipitation = run.mapNotNull { it.precipitation }.maxOrNull(),
                    maxGust = run.mapNotNull { it.gust }.maxOrNull(),
                    possibleHail = hazard == Hazard.STORM && run.any { it.hail },
                )
            }
        }.sortedBy { it.fromMeters }

        val temperatures = samples.mapNotNull { it.temperature }
        return WeatherReport(
            segments = segments,
            minTemperature = temperatures.minOrNull(),
            maxTemperature = temperatures.maxOrNull(),
            noForecast = runs(samples) { !it.complete }
                .map { Stretch(it.first().point.fromMeters, it.last().point.toMeters) },
            allClear = samples.isNotEmpty() && samples.all { it.complete } && segments.isEmpty(),
        )
    }

    private fun runs(samples: List<Sample>, matches: (Sample) -> Boolean): List<List<Sample>> {
        val runs = mutableListOf<MutableList<Sample>>()
        var open = false
        for (s in samples) {
            if (!matches(s)) {
                open = false
                continue
            }
            if (!open) runs.add(mutableListOf())
            runs.last().add(s)
            open = true
        }
        return runs
    }

    /**
     * Open-Meteo stamps precipitation, probability, snowfall and gusts with the END of the hour
     * they cover: a pass at 16:30 reads 17:00. Temperature and visibility are instants: nearest
     * hour. The weather code is both (preceding hour for precipitation, instant for fog).
     */
    private fun read(point: WeatherPoint, forecast: HourlyForecast?, departureMs: Long): Sample {
        val pass = Math.floorDiv(departureMs, 1000L) + point.seconds.toLong()
        val covering = Math.floorDiv(pass + HOUR - 1, HOUR) * HOUR
        val nearest = Math.floorDiv(pass + HOUR / 2, HOUR) * HOUR
        val c = forecast?.times?.binarySearch(covering) ?: -1
        val n = forecast?.times?.binarySearch(nearest) ?: -1

        val code = forecast?.code?.getOrNull(c)
        val instantCode = forecast?.code?.getOrNull(n)
        val precipitation = forecast?.precipitation?.getOrNull(c)
        val probability = forecast?.probability?.getOrNull(c)
        val snowfall = forecast?.snowfall?.getOrNull(c)
        val gust = forecast?.gusts?.getOrNull(c)
        val visibility = forecast?.visibility?.getOrNull(n)

        val wet = precipitation != null && precipitation >= RAIN_MM
        val falling = when {
            code in STORM_CODES -> Hazard.STORM
            code in FREEZING_CODES -> Hazard.FREEZING_RAIN
            code in SNOW_CODES || (snowfall != null && snowfall >= SNOW_CM) -> Hazard.SNOW
            wet && (probability == null || probability >= RAIN_PROBABILITY_WITH_MM) -> Hazard.RAIN
            probability != null && probability >= RAIN_PROBABILITY_ALONE -> Hazard.RAIN
            wet && code in RAIN_CODES -> Hazard.RAIN
            else -> null
        }
        val hazards = buildSet {
            falling?.let { add(it) }
            if (gust != null && gust >= WIND_GUST_KMH) add(Hazard.WIND)
            if (instantCode in FOG_CODES || (visibility != null && visibility < FOG_VISIBILITY_METERS)) add(Hazard.FOG)
        }
        return Sample(
            point = point,
            hazards = hazards,
            complete = code != null && instantCode != null && precipitation != null && gust != null,
            temperature = forecast?.temperature?.getOrNull(n),
            probability = probability,
            precipitation = precipitation,
            gust = gust,
            hail = code in HAIL_CODES,
        )
    }
}
