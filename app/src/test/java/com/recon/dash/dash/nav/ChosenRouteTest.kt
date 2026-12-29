package com.recon.dash.dash.nav

import com.recon.dash.dash.NavSessionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChosenRouteTest {
    private fun route(vararg points: GeoPoint): Route {
        val cumulative = DoubleArray(points.size)
        for (i in 1 until points.size) cumulative[i] = cumulative[i - 1] + GeoPoint.distMeters(points[i - 1], points[i])
        return Route(points.toList(), emptyList(), cumulative.last(), cumulative.last() / 10, cumulative)
    }

    private val end = GeoPoint(-25.0, -66.0)
    private val gravel = (0..10).map { GeoPoint(-26.0 + it * 0.09, -66.1) }
    private val chosen = route(*gravel.toTypedArray(), end)

    /** Off the chosen road, 1 km to the side. */
    private val here = GeoPoint(-25.9, -66.09)
    private val paved = route(here, GeoPoint(-25.9, -65.3), GeoPoint(-25.2, -65.3), end)
    private val back = route(here, *gravel.drop(1).toTypedArray(), end)

    @Test fun `a missed turn goes back to the road the rider picked`() {
        assertSame(back, ChosenRoute.pick(chosen.geometry, listOf(paved, back)))
    }

    @Test fun `with no way back to it, the router's first choice`() {
        val other = route(here, GeoPoint(-25.5, -65.8), end)
        assertSame(paved, ChosenRoute.pick(chosen.geometry, listOf(paved, other)))
        assertSame(paved, ChosenRoute.pick(chosen.geometry, listOf(paved)))
    }

    @Test fun `the first choice stays when it follows the road just as well`() {
        assertSame(back, ChosenRoute.pick(chosen.geometry, listOf(back, chosen)))
    }

    private fun lasting(minutes: Int) = Route(chosen.geometry, emptyList(), chosen.totalMeters, minutes * 60.0, chosen.cumulative)

    @Test fun `starts with the clearly quickest route`() {
        val routes = listOf(lasting(58), lasting(47), lasting(52))
        assertEquals(1, ChosenRoute.suggested(routes, RouteOptions()))
        assertEquals(1, ChosenRoute.suggested(routes, RouteOptions(mode = RideMode.FASTEST)))
    }

    @Test fun `the router's first choice stays unless the saving is worth it`() {
        assertEquals(0, ChosenRoute.suggested(listOf(lasting(47), lasting(58)), RouteOptions()))
        assertEquals(0, ChosenRoute.suggested(listOf(lasting(10), lasting(9)), RouteOptions()))
        assertEquals(0, ChosenRoute.suggested(listOf(lasting(600), lasting(590)), RouteOptions()))
        assertEquals(0, ChosenRoute.suggested(listOf(lasting(47)), RouteOptions()))
    }

    @Test fun `what the rider asked for comes before a quicker route`() {
        val routes = listOf(lasting(58), lasting(47))
        for (mode in listOf(RideMode.AVOID_HIGHWAYS, RideMode.EXPLORE, RideMode.SHORTEST)) {
            assertEquals(0, ChosenRoute.suggested(routes, RouteOptions(mode = mode)))
        }
        assertEquals(0, ChosenRoute.suggested(routes, RouteOptions(avoidTolls = true)))
        assertEquals(0, ChosenRoute.suggested(routes, RouteOptions(allowGravel = true)))
    }

    private fun tolled(toll: Boolean?) = Route(chosen.geometry, emptyList(), chosen.totalMeters, 60.0, chosen.cumulative, hasToll = toll)

    @Test fun `routes with a toll are dropped while another is left`() {
        val noTolls = RouteOptions(avoidTolls = true)
        val toll = tolled(true)
        val free = tolled(false)
        assertEquals(listOf(free), ChosenRoute.withoutTolls(listOf(toll, free, toll), noTolls))
        assertEquals(listOf(toll, toll), ChosenRoute.withoutTolls(listOf(toll, toll), noTolls))
        assertEquals(listOf(toll, free), ChosenRoute.withoutTolls(listOf(toll, free), RouteOptions()))
    }

    @Test fun `a toll is warned of only when the rider avoids them`() {
        val noTolls = RouteOptions(avoidTolls = true)
        assertTrue(ChosenRoute.mayHaveUnwantedToll(tolled(true), noTolls))
        assertTrue("online, nobody knows", ChosenRoute.mayHaveUnwantedToll(tolled(null), noTolls))
        assertFalse(ChosenRoute.mayHaveUnwantedToll(tolled(false), noTolls))
        assertFalse(ChosenRoute.mayHaveUnwantedToll(tolled(true), RouteOptions()))
    }

    @Test fun `a resumed trip goes back to the route it followed`() {
        val nav = NavSessionManager()
        val shape = com.recon.dash.trip.TripStore.encodeShape(chosen.geometry)
        nav.keepTo(NavSessionManager.KeptRoute(com.recon.dash.trip.TripStore.decodeShape(shape), byRider = true))
        assertSame(back, ChosenRoute.pick(nav.takeKeptRoute()!!.geometry, listOf(paved, back)))
        assertNull(nav.takeKeptRoute())
    }

    @Test fun `the planned route is handed over once`() {
        val nav = NavSessionManager()
        assertNull(nav.takePlannedRoute())
        val planned = NavSessionManager.PlannedRoute(chosen, here, online = false, line = chosen.geometry, byRider = true)
        nav.planRoute(planned)
        assertSame(planned, nav.takePlannedRoute())
        assertNull(nav.takePlannedRoute())
    }
}
