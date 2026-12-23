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
    /** Empty when the other models could not be asked. */
    val agreement: List<Agreement?> = emptyList(),
)

enum class Hazard { STORM, FREEZING_RAIN, SNOW, RAIN, WIND, FOG }

/** Consecutive points that expect the same [hazard], and are as sure of it. */
data class WeatherSegment(
    val hazard: Hazard,
    val fromMeters: Double,
    val toMeters: Double,
    /** When the rider gets to each end, epoch ms. */
    val fromTime: Long,
    val toTime: Long,
    /** Chance of rain, corrected: see [RainChance]. */
    val maxProbability: Int?,
    /** Millimetres in one hour, so mm/h. */
    val maxPrecipitation: Double?,
    val maxGust: Double?,
    val possibleHail: Boolean,
    /** False when it may well not happen: worth a mention before leaving, not a warning while riding. */
    val likely: Boolean = true,
)

data class Stretch(val fromMeters: Double, val toMeters: Double)

/** A piece of the route to colour on the map; a null [hazard] is a stretch without forecast. */
data class WeatherStretch(val geometry: List<GeoPoint>, val hazard: Hazard?, val likely: Boolean = true)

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
    /** A short trip gets up to this many stretches, this far apart. */
    private const val SHORT_INTERVALS = 4
    private const val SHORT_SPACING_METERS = 10_000.0

    // What counts as a hazard.
    private const val SNOW_CM = 0.1
    internal const val RAIN_MM = 0.2
    /** Chance of rain worth a warning (right 72 % of the time). */
    private const val LIKELY_CHANCE = 60
    /**
     * From here to that, rain is worth a mention only with this much of it, in mm/h. Below, never: with
     * 30 to 45 % it stayed dry 63 % of the time, and more often still when 2 mm/h or more were expected.
     */
    private const val POSSIBLE_CHANCE = 45
    private const val POSSIBLE_MM = 0.3
    /**
     * Models that must expect a storm to call it one. A single model is worth a mention only where
     * rain is likely: there a storm came 41 % of the time, and 11 % elsewhere.
     */
    private const val STORM_MODELS = 2
    private const val WIND_GUST_KMH = 60.0
    private const val FOG_VISIBILITY_METERS = 1_000.0
    internal val STORM_CODES = setOf(95, 96, 99)
    private val HAIL_CODES = setOf(96, 99)
    private val FREEZING_CODES = setOf(56, 57, 66, 67)
    private val SNOW_CODES = (71..77).toSet() + 85 + 86
    private val FOG_CODES = setOf(45, 48)

    private const val HOUR = 3_600L

    /** Likely before possible, then by severity: [Hazard] is declared from most to least severe. */
    val WORST_FIRST: Comparator<WeatherSegment> = compareBy({ !it.likely }, { it.hazard.ordinal })

    /**
     * About one point every 25 km, both ends included, closer on short routes and wider apart on
     * long ones. Positions are
     * interpolated between vertices: on a straight road these can be many kilometres apart.
     */
    fun sample(route: Route): List<WeatherPoint> {
        val geometry = route.geometry
        if (geometry.isEmpty()) return emptyList()
        val length = if (route.cumulative.size == geometry.size) route.cumulative.last() else 0.0
        if (geometry.size < 2 || length <= 0.0) {
            return listOf(WeatherPoint(geometry.first(), 0.0, 0.0, 0.0, 0.0, 0.0, 0.0))
        }
        val close = ceil(length / SHORT_SPACING_METERS).toInt().coerceAtMost(SHORT_INTERVALS)
        val intervals = ceil(length / SPACING_METERS).toInt().coerceIn(close.coerceAtLeast(1), MAX_POINTS - 1)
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
        fun line(from: Double, to: Double, hazard: Hazard?, likely: Boolean = true) =
            cut(route, from, to).takeIf { it.isNotEmpty() }?.let { WeatherStretch(it, hazard, likely) }
        val missing = report.noForecast.mapNotNull { line(it.fromMeters, it.toMeters, null) }
        return missing + report.segments.sortedWith(WORST_FIRST.reversed())
            .mapNotNull { line(it.fromMeters, it.toMeters, it.hazard, it.likely) }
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
        /** Each hazard expected, and whether it is likely. */
        val hazards: Map<Hazard, Boolean>,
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
            listOf(true, false).flatMap { likely -> runs(samples) { it.hazards[hazard] == likely }.map { likely to it } }.map { (likely, run) ->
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
                    likely = likely,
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
        val agreement = forecast?.agreement?.getOrNull(c)
        val chance = RainChance.percent(forecast?.probability?.getOrNull(c), agreement)
        val snowfall = forecast?.snowfall?.getOrNull(c)
        val gust = forecast?.gusts?.getOrNull(c)
        val visibility = forecast?.visibility?.getOrNull(n)

        // The main forecast is one of the models, so it adds no agreement of its own.
        val stormModels = maxOf(agreement?.storm ?: 0, if (code in STORM_CODES) 1 else 0)
        val likelyRain = chance != null && chance >= LIKELY_CHANCE
        val amount = precipitation ?: 0.0
        val possibleRain = if (chance == null) amount >= RAIN_MM else chance >= POSSIBLE_CHANCE && amount >= POSSIBLE_MM
        val storm = stormModels >= STORM_MODELS
        val possibleStorm = !storm && stormModels > 0 && (chance == null || likelyRain)
        val hazards = buildMap {
            if (storm || possibleStorm) put(Hazard.STORM, storm)
            when {
                storm -> Unit
                code in FREEZING_CODES -> put(Hazard.FREEZING_RAIN, true)
                code in SNOW_CODES || (snowfall != null && snowfall >= SNOW_CM) -> put(Hazard.SNOW, true)
                // Beside a storm that may not come, only rain that will.
                likelyRain -> put(Hazard.RAIN, true)
                possibleRain && !possibleStorm -> put(Hazard.RAIN, false)
            }
            if (gust != null && gust >= WIND_GUST_KMH) put(Hazard.WIND, true)
            if (instantCode in FOG_CODES || (visibility != null && visibility < FOG_VISIBILITY_METERS)) put(Hazard.FOG, true)
        }
        return Sample(
            point = point,
            hazards = hazards,
            complete = code != null && instantCode != null && precipitation != null && gust != null,
            temperature = forecast?.temperature?.getOrNull(n),
            probability = chance,
            precipitation = precipitation,
            gust = gust,
            hail = code in HAIL_CODES,
        )
    }
}
