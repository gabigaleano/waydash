package com.recon.dash.dash.nav

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepRouteTest {
    private fun route(points: List<GeoPoint>, toll: Boolean? = false): Route {
        val cumulative = DoubleArray(points.size)
        for (i in 1 until points.size) cumulative[i] = cumulative[i - 1] + GeoPoint.distMeters(points[i - 1], points[i])
        return Route(points, emptyList(), cumulative.last(), cumulative.last() / 20, cumulative, hasToll = toll)
    }

    /** Two roads north, 20 km apart and 100 km long, that meet at both ends. */
    private fun road(lng: Double) = (0..100).map { GeoPoint(-30.0 + it * 0.009, lng) }
    private val start = GeoPoint(-30.01, -60.1)
    private val end = GeoPoint(-29.09, -60.1)
    private val picked = listOf(start) + road(-60.2) + end
    private val direct = route(listOf(start) + road(-60.0) + end)
    private val asked = mutableListOf<List<Via>>()

    private fun keep(
        stops: List<GeoPoint>, first: Route = direct, from: GeoPoint = start, avoidTolls: Boolean = false,
        answer: (List<Via>) -> RouterResult,
    ) = runBlocking { KeepRoute.along(picked, from, stops, first, avoidTolls) { asked += it; answer(it) } }

    @Test fun `the picked road is asked for again, on the right side of the stop`() {
        val stop = picked[80]
        val kept = route(picked)
        assertSame(kept, keep(listOf(stop)) { RouterResult.Success(kept) })
        val via = asked.single()
        assertEquals(2, via.size)
        assertEquals("half way, going north", 0, via[0].bearing)
        assertEquals(-60.2, via[0].at.lng, 1e-9)
        assertTrue(via[0].at.lat < stop.lat)
        assertEquals(Via(stop), via[1])
    }

    @Test fun `a route already on the picked road is not asked for again`() {
        val first = route(picked)
        assertSame(first, keep(listOf(picked[50]), first) { error("not needed") })
        assertEquals(0, asked.size)
    }

    @Test fun `the road is left free around a stop away from it`() {
        val stop = GeoPoint(picked[50].lat, -60.25) // 5 km to the west
        val detour = route(picked.take(45) + stop + picked.drop(57))
        assertSame(detour, keep(listOf(stop), detour) { error("nothing to go back to") })
    }

    @Test fun `with no answer, a longer way round or an unwanted toll, the first route stays`() {
        val stops = listOf(picked[50])
        assertSame(direct, keep(stops) { RouterResult.Failure(RouterError.GraphNotLoaded("no")) })
        val circles = route(picked + picked.reversed() + picked)
        assertSame(direct, keep(stops) { RouterResult.Success(circles) })
        val toll = route(picked, toll = true)
        assertSame(direct, keep(stops, avoidTolls = true) { RouterResult.Success(toll) })
        assertSame(toll, keep(stops) { RouterResult.Success(toll) })
    }

    @Test fun `the road behind the rider does not count`() {
        val here = picked[60]
        keep(listOf(picked[90]), route(listOf(here) + road(-60.0).drop(60) + end), here) { RouterResult.Success(direct) }
        assertTrue(asked.first().all { it.at.lat > here.lat })
        assertNull(asked.first().last { it.at == picked[90] }.bearing)
    }

    @Test fun `a stop at the far end of the country takes the road with it`() {
        assertSame(direct, keep(listOf(GeoPoint(-29.5, -64.0))) { error("nothing left to keep") })
    }
}
