package com.recon.dash.dash.nav

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class OnlineRouterTest {
    private fun route(toll: Boolean?, ferry: Boolean = false) =
        Route(listOf(GeoPoint(-34.6, -58.4), GeoPoint(-34.7, -58.4)), emptyList(), 11_000.0, 600.0, doubleArrayOf(0.0, 11_000.0), hasToll = toll, hasFerry = ferry)

    private val osrm = RouterResult.Success(route(null))
    private var asked = 0

    private fun choose(options: RouteOptions, vararg valhalla: Route) = runBlocking {
        OnlineRouter.choose(options, { asked++; valhalla.toList() }, { osrm })
    }

    @Test fun `avoiding tolls, the one that can avoid them`() {
        val free = route(false)
        val r = choose(RouteOptions(avoidTolls = true), route(true), free) as RouterResult.Success
        assertSame(free, r.route)
        assertEquals(emptyList<Route>(), r.alternatives)
    }

    @Test fun `a ferry is no way around the tolls`() {
        assertSame(osrm, choose(RouteOptions(avoidTolls = true), route(false, ferry = true)))
        val road = route(false)
        assertSame(road, (choose(RouteOptions(avoidTolls = true), route(false, ferry = true), road) as RouterResult.Success).route)
    }

    @Test fun `by ferry when nothing else answers`() = runBlocking {
        val ferry = route(false, ferry = true)
        val r = OnlineRouter.choose(RouteOptions(avoidTolls = true), { listOf(ferry) }, { RouterResult.Failure(RouterError.RoutingFailed(Exception())) })
        assertSame(ferry, (r as RouterResult.Success).route)
    }

    @Test fun `the parser reads the ferry`() {
        fun trip(ferry: String) = org.json.JSONObject("""{"legs":[{"shape":"~rf~~Bfxfw~Bo}@o}@","maneuvers":[]}],"summary":{"time":60,"length":1$ferry}}""")
        assertEquals(true, ValhallaTripParser.parseTrip(trip(""","has_ferry":true"""))!!.hasFerry)
        assertEquals(false, ValhallaTripParser.parseTrip(trip(""))!!.hasFerry)
    }

    @Test fun `when it doesn't answer, OSRM`() {
        assertSame(osrm, choose(RouteOptions(avoidTolls = true)))
        assertEquals(1, asked)
    }

    @Test fun `with tolls allowed it isn't asked`() {
        assertSame(osrm, choose(RouteOptions(), route(false)))
        assertEquals(0, asked)
    }
}
