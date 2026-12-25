package com.recon.dash.dash.nav

import com.recon.dash.dash.NavSessionManager
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
        assertSame(back, ChosenRoute.pick(chosen, listOf(paved, back)))
    }

    @Test fun `with no way back to it, the router's first choice`() {
        val other = route(here, GeoPoint(-25.5, -65.8), end)
        assertSame(paved, ChosenRoute.pick(chosen, listOf(paved, other)))
        assertSame(paved, ChosenRoute.pick(chosen, listOf(paved)))
    }

    @Test fun `the first choice stays when it follows the road just as well`() {
        assertSame(back, ChosenRoute.pick(chosen, listOf(back, chosen)))
    }

    @Test fun `the planned route is handed over once`() {
        val nav = NavSessionManager()
        assertNull(nav.takePlannedRoute())
        val planned = NavSessionManager.PlannedRoute(chosen, here, online = false, alternative = true)
        nav.planRoute(planned)
        assertSame(planned, nav.takePlannedRoute())
        assertNull(nav.takePlannedRoute())
    }
}
