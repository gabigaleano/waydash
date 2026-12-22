package com.recon.dash.dash

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import com.recon.dash.weather.Hazard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Without progress the dash draws its blank "waiting for GPS" frame. */
class RerouteProgressTest {
    private val corner = GeoPoint(-34.9, -57.95)

    private fun route(vararg points: GeoPoint): Route {
        val cumulative = DoubleArray(points.size)
        for (i in 1 until points.size) cumulative[i] = cumulative[i - 1] + GeoPoint.distMeters(points[i - 1], points[i])
        return Route(points.toList(), emptyList(), cumulative.last(), cumulative.last() / 10, cumulative)
    }

    private val north = route(corner, GeoPoint(-34.88, -57.95))
    private val east = route(corner, GeoPoint(-34.9, -57.92))

    @Test fun `a new route is followed at once, from the last fix`() {
        val nav = NavSessionManager()
        nav.startNavigation(north, "Casa")
        assertNull(nav.progress.value)
        nav.onLocationUpdate(-34.9, -57.949, 10f, 5f, 90f)

        nav.updateRoute(east)
        val progress = nav.progress.value
        assertNotNull(progress)
        assertEquals(east.totalMeters - 91.2, progress!!.remainingMeters, 1.0)
        assertEquals(-57.949, progress.markerPosition.lng, 1e-6)
        assertEquals(90.0, progress.markerBearing, 0.5)
        assertFalse(progress.offRoute)
    }

    @Test fun `another trip does not start from the last one's position`() {
        val nav = NavSessionManager()
        nav.startNavigation(north, "Casa")
        nav.onLocationUpdate(-34.9, -57.95, 10f, 5f, 0f)
        nav.setWeatherBadge(NavSessionManager.WeatherBadge(Hazard.RAIN, "5 km"))
        nav.stopNavigation("test")
        assertNull(nav.weatherBadge.value)
        nav.startNavigation(east, "Trabajo")
        nav.updateRoute(north)
        assertNull(nav.progress.value)
    }
}
