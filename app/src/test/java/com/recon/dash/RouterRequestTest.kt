package com.recon.dash

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.RouteOptions
import com.recon.dash.dash.nav.Router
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
        val r = JSONObject(Router.buildRequest(from, to, RouteOptions(), null, listOf(GeoPoint(17.43, 78.32), GeoPoint(17.40, 78.40))))
        val l = r.getJSONArray("locations")
        assertEquals(4, l.length())
        assertEquals("via", l.getJSONObject(1).getString("type"))
        assertEquals("via", l.getJSONObject(2).getString("type"))
        assertEquals(17.40, l.getJSONObject(2).getDouble("lat"), 0.0)
        assertEquals(to.lat, l.getJSONObject(3).getDouble("lat"), 0.0)
        assertFalse(r.has("alternates"))
    }

    @Test
    fun `turn instructions come in the app language`() {
        assertEquals("es-ES", JSONObject(Router.buildRequest(from, to, RouteOptions(), null, language = "es")).getString("language"))
        assertEquals("en-US", JSONObject(Router.buildRequest(from, to, RouteOptions(), null, language = "en")).getString("language"))
    }
}
