package com.recon.dash.dash.nav

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class OnlineRouterTest {
    private fun route(toll: Boolean?) =
        Route(listOf(GeoPoint(-34.6, -58.4), GeoPoint(-34.7, -58.4)), emptyList(), 11_000.0, 600.0, doubleArrayOf(0.0, 11_000.0), hasToll = toll)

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

    @Test fun `when it doesn't answer, OSRM`() {
        assertSame(osrm, choose(RouteOptions(avoidTolls = true)))
        assertEquals(1, asked)
    }

    @Test fun `with tolls allowed it isn't asked`() {
        assertSame(osrm, choose(RouteOptions(), route(false)))
        assertEquals(0, asked)
    }
}
