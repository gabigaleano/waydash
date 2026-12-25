package com.recon.dash.weather

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RideForecastTest {

    /** 2 pm UTC on some day. */
    private val two = 1_800_000_000L / 86_400 * 86_400 + 14 * 3_600
    private fun hour(h: Int) = two + (h - 14) * 3_600L
    private fun at(h: Int, minute: Int = 0) = (hour(h) + minute * 60) * 1000

    private val allDay = (14..22).toSet()

    /** Hourly values from 14:00 to 22:00, clear except for the hours in [wet], which show [code]. */
    private fun forecast(wet: Set<Int> = emptySet(), code: Int = 61, models: Double = 5.0): HourlyForecast {
        val hours = (14..22).toList()
        return HourlyForecast(
            times = hours.map { hour(it) },
            temperature = hours.map { 20.0 },
            precipitation = hours.map { if (it in wet) 2.0 else 0.0 },
            probability = hours.map { if (it in wet) 80 else 0 },
            snowfall = hours.map { 0.0 },
            code = hours.map { if (it in wet) code else 0 },
            gusts = hours.map { 10.0 },
            visibility = hours.map { 20_000.0 },
            agreement = hours.map { if (it in wet) Agreement(rain = models, storm = if (code == 95) 3 else 0) else Agreement(0.0, 0) },
        )
    }

    private val rain = forecast(allDay)
    private val storm = forecast(allDay, code = 95)

    /** A straight road due south, its distances true to its coordinates. */
    private fun road(lng: Double = -60.0, seconds: Double = 4_000.0) = Route(
        geometry = listOf(GeoPoint(-30.0, lng), GeoPoint(-30.0 - LENGTH / METERS_PER_DEGREE, lng)),
        maneuvers = emptyList(),
        totalMeters = LENGTH,
        totalSeconds = seconds,
        cumulative = doubleArrayOf(0.0, LENGTH),
    )

    // Points at 0, 25, 50, 75 and 100 km; their stretches change at 12.5, 37.5, 62.5 and 87.5 km.
    private val route = road()
    private val points = RouteWeather.sample(route)

    /** A store with a clear day at every point but those in [special]. */
    private fun store(vararg special: Pair<Int, HourlyForecast>, fetchedAtMs: Long = at(14)): RideForecast {
        val byPoint = special.toMap()
        return RideForecast().apply {
            add(points, points.indices.map { byPoint[it] ?: forecast() }, fetchedAtMs)
        }
    }

    private fun RideForecast.warning(traveled: Double, nowMs: Long = at(14, 1)) = ahead(route, points, traveled, nowMs)

    private fun assertAhead(hazard: Hazard, inside: Boolean, meters: Double, actual: WeatherAhead?) {
        assertEquals(hazard, actual?.hazard)
        assertEquals(inside, actual?.inside)
        assertEquals(meters, actual!!.meters, 1e-6)
    }

    @Test fun `clear weather warns of nothing`() {
        assertNull(store().warning(0.0))
        assertNull(RideForecast().warning(0.0))
    }

    @Test fun `rain ahead`() {
        assertAhead(Hazard.RAIN, false, 20_000.0, store(2 to rain).warning(17_500.0))
    }

    @Test fun `inside the rain, what is left of it`() {
        assertAhead(Hazard.RAIN, true, 22_500.0, store(2 to rain).warning(40_000.0))
    }

    @Test fun `a storm within reach beats nearer rain`() {
        assertAhead(Hazard.STORM, false, 27_500.0, store(1 to rain, 2 to storm).warning(10_000.0))
    }

    @Test fun `what may well not happen is no warning`() {
        assertNull(store(1 to forecast(allDay, models = 1.0)).warning(0.0))
        // The storm of a single model neither, but the likely rain beside it is.
        val unsure = rain.copy(code = rain.code.map { 95 })
        assertAhead(Hazard.RAIN, false, 12_500.0, store(1 to unsure).warning(0.0))
    }

    @Test fun `too far ahead`() {
        val store = store(3 to rain)
        assertNull(store.warning(30_000.0))
        assertAhead(Hazard.RAIN, false, 29_500.0, store.warning(33_000.0))
    }

    @Test fun `already behind`() {
        val store = store(1 to rain)
        assertNull(store.warning(40_000.0))
        assertAhead(Hazard.RAIN, true, 7_500.0, store.warning(30_000.0))
    }

    @Test fun `weather is read at the time the rider gets there from here`() {
        val slow = road(seconds = 7_200.0)
        val slowPoints = RouteWeather.sample(slow)
        // At km 25 at 16:10 the 50 km point is passed at 16:40. Counting from a departure now: 17:10.
        fun ahead(wetHour: Int) = store(2 to forecast(setOf(wetHour)))
            .ahead(slow, slowPoints, 25_000.0, at(16, 10))
        assertAhead(Hazard.RAIN, false, 12_500.0, ahead(17))
        assertNull(ahead(18))
    }

    @Test fun `old forecasts are not used`() {
        val now = at(17, 30)
        val young = store(1 to rain, fetchedAtMs = now - RideForecast.MAX_AGE_MS)
        assertAhead(Hazard.RAIN, false, 12_500.0, young.warning(0.0, now))
        val old = store(1 to rain, fetchedAtMs = now - RideForecast.MAX_AGE_MS - 1)
        assertNull(old.warning(0.0, now))
    }

    @Test fun `a new route over the same places reuses the forecasts`() {
        val store = store(1 to rain)
        val near = road(lng = -60.05)
        assertAhead(Hazard.RAIN, false, 12_500.0, store.ahead(near, RouteWeather.sample(near), 0.0, at(14, 1)))
        val far = road(lng = -61.0)
        assertNull(store.ahead(far, RouteWeather.sample(far), 0.0, at(14, 1)))
    }

    @Test fun `a new forecast of the same place replaces the old one`() {
        val store = store(1 to rain)
        store.add(points, points.map { forecast() }, at(14, 1))
        assertNull(store.warning(0.0))
    }

    @Test fun `stale lists the points ahead without a young forecast`() {
        val store = RideForecast()
        assertEquals(points.drop(2), store.stale(points, 40_000.0, at(14)))
        store.add(listOf(points[2]), listOf(forecast()), at(14))
        assertEquals(points.drop(3), store.stale(points, 40_000.0, at(14, 1)))
        assertEquals(points.drop(2), store.stale(points, 40_000.0, at(14) + RideForecast.REFRESH_MS))
    }

    @Test fun `distance rounding`() {
        fun km(meters: Double) = WeatherAhead(Hazard.RAIN, false, meters).km
        assertEquals(10, km(12_400.0))
        assertEquals(15, km(13_000.0))
        assertEquals(8, km(7_600.0))
        assertEquals(1, km(300.0))
        // Inside, never more than what is left.
        assertEquals(20, WeatherAhead(Hazard.RAIN, true, 22_500.0).km)
    }

    private companion object {
        const val LENGTH = 100_000.0
        const val METERS_PER_DEGREE = 111_194.93
    }
}
