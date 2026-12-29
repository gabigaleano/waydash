package com.recon.dash

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.RideMode
import com.recon.dash.dash.nav.RouteOptions
import com.recon.dash.dash.nav.Router
import com.recon.dash.dash.nav.Via
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** The Valhalla request must carry the rider's heading on reroutes (the reroute-loop fix). */
class RouterRequestTest {

    private val from = GeoPoint(17.4124, 78.2986)
    private val to = GeoPoint(17.45, 78.35)

    private fun origin(heading: Float?): JSONObject =
        JSONObject(Router.buildRequest(from, to, RouteOptions(), heading))
            .getJSONArray("locations").getJSONObject(0)

    @Test
    fun `reroute origin carries heading and tolerance`() {
        val o = origin(92.7f)
        assertEquals(92, o.getInt("heading"))
        assertTrue(o.has("heading_tolerance"))
    }

    @Test
    fun `heading is normalised into 0-359`() {
        assertEquals(350, origin(-10f).getInt("heading"))
        assertEquals(0, origin(360f).getInt("heading"))
    }

    @Test
    fun `no heading leaves the origin unconstrained`() {
        val o = origin(null)
        assertFalse(o.has("heading"))
        assertFalse(o.has("heading_tolerance"))
    }

    @Test
    fun `fuel stops are passed through without ending a leg there`() {
        val r = JSONObject(Router.buildRequest(from, to, RouteOptions(), null, listOf(Via(GeoPoint(17.43, 78.32)), Via(GeoPoint(17.40, 78.40)))))
        val l = r.getJSONArray("locations")
        assertEquals(4, l.length())
        assertEquals("via", l.getJSONObject(1).getString("type"))
        assertEquals("via", l.getJSONObject(2).getString("type"))
        assertEquals(17.40, l.getJSONObject(2).getDouble("lat"), 0.0)
        assertEquals(to.lat, l.getJSONObject(3).getDouble("lat"), 0.0)
        assertFalse(r.has("alternates"))
    }

    private fun moto(options: RouteOptions): JSONObject =
        JSONObject(Router.buildRequest(from, to, options, null)).getJSONObject("costing_options").getJSONObject("motorcycle")

    @Test
    fun `the default route asks for nothing special`() {
        val m = moto(RouteOptions())
        assertEquals(setOf("use_tolls", "use_highways", "use_trails", "use_ferry"), m.keys().asSequence().toSet())
        assertEquals(0.5, m.getDouble("use_tolls"), 0.0)
        assertEquals(0.5, m.getDouble("use_highways"), 0.0)
        assertEquals(0.0, m.getDouble("use_trails"), 0.0)
    }

    @Test
    fun `avoiding tolls and allowing gravel work in every mode`() {
        for (mode in RideMode.entries) {
            val off = moto(RouteOptions(mode))
            assertFalse(off.has("toll_booth_penalty"))
            assertEquals(0.0, off.getDouble("use_trails"), 0.0)
            val on = moto(RouteOptions(mode, avoidTolls = true, allowGravel = true))
            assertEquals(0.0, on.getDouble("use_tolls"), 0.0)
            assertEquals(36_000, on.getInt("toll_booth_penalty"))
            assertEquals(0.5, on.getDouble("use_trails"), 0.0)
            // Valhalla drops every penalty with these.
            assertFalse(on.has("shortest"))
            assertTrue(on.optDouble("use_distance", 0.0) < 1.0)
        }
    }

    @Test
    fun `only exploring looks for curves, less so on gravel`() {
        assertEquals(0.9, moto(RouteOptions(RideMode.EXPLORE)).getDouble("use_curvature"), 0.0)
        assertEquals(0.8, moto(RouteOptions(RideMode.EXPLORE, allowGravel = true)).getDouble("use_curvature"), 0.0)
        (RideMode.entries - RideMode.EXPLORE).forEach { assertFalse(moto(RouteOptions(it)).has("use_curvature")) }
    }

    @Test
    fun `what the rider chose survives being written down`() {
        for (mode in RideMode.entries) for (tolls in listOf(false, true)) for (gravel in listOf(false, true)) {
            val o = RouteOptions(mode, avoidTolls = tolls, allowGravel = gravel)
            assertEquals(o, RouteOptions.decode(o.encode()))
        }
        assertEquals(RouteOptions(), RouteOptions.decode(null))
        assertEquals(RouteOptions(), RouteOptions.decode(""))
        assertEquals(RouteOptions(avoidTolls = true), RouteOptions.decode("SCENIC-notolls"))
    }

    @Test
    fun `turn instructions come in the app language`() {
        assertEquals("es-ES", JSONObject(Router.buildRequest(from, to, RouteOptions(), null, language = "es")).getString("language"))
        assertEquals("en-US", JSONObject(Router.buildRequest(from, to, RouteOptions(), null, language = "en")).getString("language"))
    }

    @Test fun `a point of the road is passed its way, and is no stop`() {
        val places = JSONObject(Router.buildRequest(from, to, RouteOptions(), null, listOf(Via(from), Via(to, bearing = 90)))).getJSONArray("locations")
        assertEquals("via", places.getJSONObject(1).getString("type"))
        assertFalse(places.getJSONObject(1).has("heading"))
        assertEquals("through", places.getJSONObject(2).getString("type"))
        assertEquals(90, places.getJSONObject(2).getInt("heading"))
    }

    @Test fun `online, each place carries its own bearing`() {
        val via = listOf(Via(from), Via(to, bearing = 90))
        assertEquals("&bearings=350,45;;90,45;", com.recon.dash.dash.nav.OsrmClient.bearings(-10f, via))
        assertEquals("&bearings=;;90,45;", com.recon.dash.dash.nav.OsrmClient.bearings(null, via))
        assertEquals("", com.recon.dash.dash.nav.OsrmClient.bearings(null, via.take(1)))
    }
}
