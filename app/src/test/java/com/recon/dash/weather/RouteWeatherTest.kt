package com.recon.dash.weather

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Maneuver
import com.recon.dash.dash.nav.ManeuverType
import com.recon.dash.dash.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteWeatherTest {

    /** A straight road with only two vertices. */
    private fun straight(meters: Double, seconds: Double = meters / 25.0) = Route(
        geometry = listOf(GeoPoint(-30.0, -60.0), GeoPoint(-31.0, -61.0)),
        maneuvers = emptyList(),
        totalMeters = meters,
        totalSeconds = seconds,
        cumulative = doubleArrayOf(0.0, meters),
    )

    /** 2 pm UTC on some day. */
    private val two = 1_800_000_000L / 86_400 * 86_400 + 14 * 3_600
    private fun hour(h: Int) = two + (h - 14) * 3_600L

    private class At(
        val temperature: Double? = 20.0,
        val precipitation: Double? = 0.0,
        val probability: Int? = 0,
        val snowfall: Double? = 0.0,
        val code: Int? = 0,
        val gusts: Double? = 10.0,
        val visibility: Double? = 20_000.0,
        val rainModels: Int? = null,
        val stormModels: Int = 0,
    )

    /** Hourly values from 14:00 to 22:00; hours not listed are a clear day. */
    private fun forecast(vararg special: Pair<Int, At>): HourlyForecast {
        val rows = (14..22).map { h -> special.toMap()[h] ?: At() }
        return HourlyForecast(
            times = (14..22).map { hour(it) },
            temperature = rows.map { it.temperature },
            precipitation = rows.map { it.precipitation },
            probability = rows.map { it.probability },
            snowfall = rows.map { it.snowfall },
            code = rows.map { it.code },
            gusts = rows.map { it.gusts },
            visibility = rows.map { it.visibility },
            agreement = rows.map { at -> at.rainModels?.let { Agreement(it.toDouble(), at.stormModels) } },
        )
    }

    private fun point(seconds: Double = 0.0) = WeatherPoint(GeoPoint(0.0, 0.0), 0.0, seconds, 0.0, seconds, 0.0, seconds)

    private fun evaluate(forecast: HourlyForecast?, departureSeconds: Long) =
        RouteWeather.evaluate(listOf(point()), listOf(forecast), departureSeconds * 1000)

    private fun hazards(forecast: HourlyForecast, departureSeconds: Long) =
        evaluate(forecast, departureSeconds).segments.map { it.hazard }.toSet()

    /** Three vertices 10 km apart along a meridian, then east. */
    private val bent = Route(
        geometry = listOf(GeoPoint(-30.0, -60.0), GeoPoint(-30.1, -60.0), GeoPoint(-30.1, -59.9)),
        maneuvers = emptyList(),
        totalMeters = 20_000.0,
        totalSeconds = 800.0,
        cumulative = doubleArrayOf(0.0, 10_000.0, 20_000.0),
    )

    private fun assertLine(expected: List<Pair<Double, Double>>, actual: List<GeoPoint>) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) ->
            assertEquals(e.first, a.lat, 1e-9)
            assertEquals(e.second, a.lng, 1e-9)
        }
    }

    @Test fun `cut inside a single long segment`() {
        assertLine(listOf(-30.25 to -60.25, -30.75 to -60.75), RouteWeather.cut(straight(100_000.0), 25_000.0, 75_000.0))
    }

    @Test fun `cut across vertices and the whole route`() {
        assertLine(listOf(-30.05 to -60.0, -30.1 to -60.0, -30.1 to -59.95), RouteWeather.cut(bent, 5_000.0, 15_000.0))
        assertEquals(bent.geometry.size, RouteWeather.cut(bent, 0.0, 20_000.0).size)
        assertLine(listOf(-30.0 to -60.0, -30.1 to -60.0), RouteWeather.cut(bent, -5.0, 10_000.0))
    }

    @Test fun `cut of zero length draws nothing`() {
        assertTrue(RouteWeather.cut(bent, 5_000.0, 5_000.0).isEmpty())
        assertTrue(RouteWeather.cut(straight(0.0), 0.0, 0.0).isEmpty())
    }

    @Test fun `stretches put the most severe last`() {
        val report = WeatherReport(
            segments = listOf(Hazard.STORM, Hazard.FOG, Hazard.RAIN).map {
                WeatherSegment(it, 0.0, 10_000.0, 0, 0, null, null, null, false)
            },
            minTemperature = null,
            maxTemperature = null,
            noForecast = listOf(Stretch(10_000.0, 20_000.0)),
            allClear = false,
        )
        assertEquals(
            listOf(null, Hazard.FOG, Hazard.RAIN, Hazard.STORM),
            RouteWeather.stretches(bent, report).map { it.hazard },
        )
    }

    @Test fun `samples along a long straight with two vertices`() {
        val points = RouteWeather.sample(straight(100_000.0))
        assertEquals(listOf(0.0, 25_000.0, 50_000.0, 75_000.0, 100_000.0), points.map { it.meters })
        assertEquals(-30.25, points[1].location.lat, 1e-9)
        assertEquals(-60.25, points[1].location.lng, 1e-9)
        assertEquals(-31.0, points.last().location.lat, 1e-9)
        assertEquals(12_500.0, points[1].fromMeters, 1e-9)
        assertEquals(37_500.0, points[1].toMeters, 1e-9)
        assertEquals(0.0, points.first().fromMeters, 1e-9)
        assertEquals(100_000.0, points.last().toMeters, 1e-9)
    }

    @Test fun `long routes are capped at 40 points`() {
        val points = RouteWeather.sample(straight(3_000_000.0))
        assertEquals(40, points.size)
        assertEquals(3_000_000.0, points.last().meters, 1e-9)
    }

    @Test fun `short routes are looked at more closely`() {
        assertEquals(listOf(0.0, 10_000.0, 20_000.0, 30_000.0), RouteWeather.sample(straight(30_000.0)).map { it.meters })
        assertEquals(5, RouteWeather.sample(straight(60_000.0)).size)
    }

    @Test fun `short and degenerate routes`() {
        assertEquals(2, RouteWeather.sample(straight(300.0)).size)
        assertEquals(1, RouteWeather.sample(straight(0.0)).size)
        val p = GeoPoint(-30.0, -60.0)
        assertEquals(1, RouteWeather.sample(Route(listOf(p), emptyList(), 0.0, 0.0, doubleArrayOf(0.0))).size)
        val empty = RouteWeather.sample(Route(emptyList(), emptyList(), 0.0, 0.0, doubleArrayOf()))
        assertTrue(empty.isEmpty())
        assertFalse(RouteWeather.evaluate(empty, emptyList(), 0L).allClear)
    }

    @Test fun `passing time is proportional without per-maneuver times`() {
        val points = RouteWeather.sample(straight(100_000.0, seconds = 4_000.0))
        assertEquals(1_000.0, points[1].seconds, 1e-9)
        assertEquals(4_000.0, points.last().seconds, 1e-9)
    }

    @Test fun `passing time follows per-maneuver times`() {
        val a = GeoPoint(-30.0, -60.0)
        val b = GeoPoint(-31.0, -61.0)
        val route = Route(
            geometry = listOf(a, b),
            maneuvers = listOf(
                Maneuver(ManeuverType.DEPART, "", a, 0.0),
                Maneuver(ManeuverType.CONTINUE, "", a, 50_000.0),
                Maneuver(ManeuverType.ARRIVE, "", b, 100_000.0),
            ),
            // The router's distance is a little longer than the geometry's: the end still arrives.
            totalMeters = 100_400.0,
            totalSeconds = 4_000.0,
            cumulative = doubleArrayOf(0.0, 100_000.0),
            maneuverStartSeconds = doubleArrayOf(0.0, 3_000.0, 4_000.0),
        )
        val points = RouteWeather.sample(route)
        assertEquals(1_500.0, points[1].seconds, 1e-9)
        assertEquals(3_000.0, points[2].seconds, 1e-9)
        assertEquals(4_000.0, points.last().seconds, 1e-9)
    }

    @Test fun `rain is read from the hour that covers the pass, fog from the nearest`() {
        val f = forecast(16 to At(code = 45), 17 to At(precipitation = 2.0, probability = 80, code = 61))
        assertEquals(setOf(Hazard.RAIN, Hazard.FOG), hazards(f, hour(16) + 20 * 60))
        // At 16:30 the nearest hour is 17:00, whose code is rain: no fog.
        assertEquals(setOf(Hazard.RAIN), hazards(f, hour(16) + 30 * 60))
        // Exactly 16:00 reads the hour that ends then, which is dry.
        assertEquals(setOf(Hazard.FOG), hazards(f, hour(16)))
    }

    @Test fun `only the most severe of what falls, wind and fog on their own`() {
        val f = forecast(14 to At(code = 96, precipitation = 8.0, probability = 90, snowfall = 0.5, gusts = 70.0, visibility = 500.0, rainModels = 4, stormModels = 2))
        val report = evaluate(f, hour(14))
        assertEquals(listOf(Hazard.STORM, Hazard.WIND, Hazard.FOG), report.segments.map { it.hazard })
        assertTrue(report.segments.first().possibleHail)
    }

    @Test fun `rain thresholds`() {
        /** Null is no mention, false possible, true likely. */
        fun rain(probability: Int?, models: Int?, mm: Double = 1.0) = evaluate(
            forecast(14 to At(precipitation = mm, probability = probability, code = 61, rainModels = models)), hour(14),
        ).segments.singleOrNull()?.also { assertEquals(Hazard.RAIN, it.hazard) }?.likely
        assertEquals(null, rain(52, 1))
        assertEquals(false, rain(52, 4))
        assertEquals(true, rain(60, 5))
        assertEquals(true, rain(90, 3))
        assertEquals(null, rain(10, 3))
        // Without the other models.
        assertEquals(null, rain(50, null))
        assertEquals(null, rain(60, null))
        assertEquals(false, rain(75, null))
        assertEquals(true, rain(90, null))
        assertEquals(false, rain(null, null))
        assertEquals(null, rain(null, null, mm = 0.1))
    }

    @Test fun `unsure rain is mentioned only with enough of it`() {
        fun rain(probability: Int, models: Int, mm: Double) = evaluate(
            forecast(14 to At(precipitation = mm, probability = probability, code = 61, rainModels = models)), hour(14),
        ).segments.isNotEmpty()
        // 51 %
        assertTrue(rain(52, 4, 0.3))
        assertFalse(rain(52, 4, 0.2))
        // 31 %, however much is expected; and 85 %, however little.
        assertFalse(rain(52, 2, 9.0))
        assertTrue(rain(90, 5, 0.0))
        assertTrue(evaluate(forecast(14 to At(precipitation = 0.6, probability = 52, code = 61, rainModels = 2)), hour(14)).allClear)
    }

    /** Buenos Aires, 23 December 2026: "storm, 52 %" under a clear sky. */
    @Test fun `a storm needs a second model to be called one`() {
        fun report(rainModels: Int, stormModels: Int, probability: Int = 52) = evaluate(
            forecast(14 to At(precipitation = 1.0, probability = probability, code = 95, rainModels = rainModels, stormModels = stormModels)), hour(14),
        ).segments.map { Triple(it.hazard, it.likely, it.maxProbability) }
        assertEquals(emptyList<Any>(), report(1, 0))
        assertEquals(emptyList<Any>(), report(1, 1))
        // Leaving that storm out must not take the possible rain with it.
        assertEquals(listOf(Triple(Hazard.RAIN, false, 51)), report(4, 1))
        assertEquals(listOf(Triple(Hazard.STORM, true, 41)), report(3, 2))
        // Rain that will come is told beside a storm that may not.
        assertEquals(listOf(Hazard.STORM to false, Hazard.RAIN to true), report(5, 1, 90).map { it.first to it.second })
    }

    @Test fun `agreement counts the models that answered`() {
        assertEquals(Agreement(2.0, 1), Agreement.of(listOf(0.2, 0.1, 3.0, 0.0, 0.0), listOf(53, 0, 95, 0, 0)))
        assertEquals(Agreement(5.0, 0), Agreement.of(listOf(0.2, 0.3, 3.0), listOf(53, 53, 61)))
        assertEquals(null, Agreement.of(listOf(1.0, 1.0), listOf(95, 95)))
    }

    // Just past the last stamp the hour that covers the pass is missing.
    @Test fun `beyond the horizon is no forecast, never clear`() {
        val report = evaluate(forecast(), hour(22) + 60)
        assertFalse(report.allClear)
        assertEquals(1, report.noForecast.size)
        assertTrue(evaluate(forecast(), hour(21)).allClear)
    }

    @Test fun `missing essential values are no forecast`() {
        for (at in listOf(At(code = null), At(precipitation = null), At(gusts = null))) {
            val report = evaluate(forecast(14 to at), hour(14))
            assertFalse(report.allClear)
            assertEquals(1, report.noForecast.size)
        }
        assertFalse(evaluate(null, hour(14)).allClear)
        assertTrue(evaluate(forecast(14 to At(probability = null, visibility = null, temperature = null)), hour(14)).allClear)
    }

    @Test fun `consecutive points group into segments, two hazards at once`() {
        val points = RouteWeather.sample(straight(100_000.0, seconds = 3_600.0))
        val dry = forecast()
        val wet = forecast(15 to At(precipitation = 1.0, probability = 60, gusts = 65.0, rainModels = 5))
        val wetter = forecast(15 to At(precipitation = 3.0, probability = 90, rainModels = 5))
        val later = forecast(16 to At(precipitation = 1.0, probability = 60, gusts = 65.0, rainModels = 5))
        val report = RouteWeather.evaluate(points, listOf(dry, wet, wetter, null, later), (hour(14) + 60) * 1000)

        assertEquals(
            listOf(Hazard.RAIN, Hazard.WIND, Hazard.RAIN, Hazard.WIND),
            report.segments.map { it.hazard },
        )
        val first = report.segments.first()
        assertEquals(12_500.0, first.fromMeters, 1e-9)
        assertEquals(62_500.0, first.toMeters, 1e-9)
        assertEquals((hour(14) + 60 + 450) * 1000, first.fromTime)
        assertEquals((hour(14) + 60 + 2_250) * 1000, first.toTime)
        assertEquals(85, first.maxProbability)
        assertEquals(3.0, first.maxPrecipitation!!, 1e-9)
        assertEquals(65.0, first.maxGust!!, 1e-9)
        assertEquals(listOf(Stretch(62_500.0, 87_500.0)), report.noForecast)
        assertEquals(20.0, report.minTemperature!!, 1e-9)
    }
}
