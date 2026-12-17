package com.recon.dash.dash.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stops placed on the route's line: order, out-and-back trips, and stops the graph doesn't reach. */
class StopsOnRouteTest {

    private fun route(vararg pts: GeoPoint): Route {
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + GeoPoint.distMeters(pts[i - 1], pts[i])
        return Route(pts.toList(), emptyList(), cum.last(), 0.0, cum)
    }

    // A straight road east along the equator: 0.01° of longitude ≈ 1.11 km.
    private fun east(lng: Double) = GeoPoint(0.0, lng)
    private val road = route(east(0.0), east(0.10))                     // one 11 km segment

    @Test fun `a stop between two far-apart vertices sits on the segment, not at a vertex`() {
        val p = locate(GeoPoint(0.0005, 0.05))                            // ~55 m off the middle
        assertEquals(5_560.0, p.alongMeters, 50.0)
        assertTrue("gap ${p.gapMeters}", p.gapMeters < 100)
    }

    private fun locate(p: GeoPoint) = StopsOnRoute.locate(road, p)

    @Test fun `out and back visits the stops on the right pass`() {
        // A on the way out, B at the far end, C back at A's spot on the way home.
        val outAndBack = route(east(0.0), east(0.05), east(0.10), east(0.05), east(0.0))
        val (a, b, c) = StopsOnRoute.locateInOrder(outAndBack, listOf(east(0.03), east(0.10), east(0.03)))
        assertTrue("a ${a.alongMeters}", a.alongMeters < 5_000)
        assertEquals(11_120.0, b.alongMeters, 50.0)
        assertTrue("c ${c.alongMeters}", c.alongMeters > 15_000)
    }

    @Test fun `a fuel station is inserted between the rider's stops by where it is`() {
        val stops = listOf("A" to east(0.02), "B" to east(0.08))
        val merged = StopsOnRoute.insert(road, stops, "fuel" to east(0.05)) { it.second }
        assertEquals(listOf("A", "fuel", "B"), merged.map { it.first })
    }

    @Test fun `merge keeps the rider's own order and slots stations in`() {
        val user = listOf("A" to east(0.03), "B" to east(0.06))
        val fuel = listOf("f2" to east(0.09), "f1" to east(0.01))
        val merged = StopsOnRoute.merge(road, user, fuel) { it.second }
        assertEquals(listOf("f1", "A", "B", "f2"), merged.map { it.first })
    }

    @Test fun `a stop far from the route shows as a large gap`() {
        // Snapped to the border, the route passes ~33 km from a stop on the other side.
        val gap = StopsOnRoute.maxGapMeters(road, listOf(east(0.05), GeoPoint(0.3, 0.05)))
        assertTrue("gap $gap", gap > OFF_GRAPH_GAP_M)
        assertEquals(0.0, StopsOnRoute.maxGapMeters(road, emptyList()), 0.0)
    }

    @Test fun `off graph stop makes the offline route unusable`() {
        val off = RouterError.OffGraph(RouterResult.Success(road), startGapMeters = 10.0, endGapMeters = 10.0, stopGapMeters = 30_000.0)
        assertTrue(!off.usableOffline)
    }
}
