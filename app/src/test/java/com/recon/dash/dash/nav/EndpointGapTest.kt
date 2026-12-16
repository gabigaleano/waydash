package com.recon.dash.dash.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A destination outside the offline region (Santiago de Chile with only Argentina installed) gets
 * snapped by Valhalla to the nearest Argentine road, so the route "succeeds" but ends at the border.
 * [endpointGapsMeters] is what tells the two apart.
 */
class EndpointGapTest {

    private fun route(vararg pts: GeoPoint) = Route(
        geometry = pts.toList(),
        maneuvers = emptyList(),
        totalMeters = 0.0,
        totalSeconds = 0.0,
        cumulative = DoubleArray(pts.size),
    )

    private val mendoza = GeoPoint(-32.8895, -68.8458)
    private val cristoRedentor = GeoPoint(-32.8220, -70.0710)   // border, Paso Los Libertadores
    private val santiago = GeoPoint(-33.4489, -70.6693)

    private fun offGraph(r: Route, from: GeoPoint, to: GeoPoint): RouterError.OffGraph {
        val (start, end) = endpointGapsMeters(r, from, to)
        return RouterError.OffGraph(RouterResult.Success(r), start, end)
    }

    @Test fun `route ending at the border is far from a destination in Chile`() {
        val (start, end) = endpointGapsMeters(route(mendoza, cristoRedentor), mendoza, santiago)
        assertTrue("start $start", start < OFF_GRAPH_GAP_M)
        assertTrue("end $end", end > OFF_GRAPH_GAP_M)
    }

    @Test fun `heading to Chile the offline route to the border is a usable fallback`() {
        assertTrue(offGraph(route(mendoza, cristoRedentor), mendoza, santiago).startsAtRider)
    }

    @Test fun `normal snapping to the street is within the limit`() {
        val door = GeoPoint(-32.8225, -70.0705)                     // ~70 m from the route's end
        val (start, end) = endpointGapsMeters(route(mendoza, cristoRedentor), mendoza, door)
        assertTrue(start < OFF_GRAPH_GAP_M && end < OFF_GRAPH_GAP_M)
    }

    @Test fun `rider already in Chile gets no offline fallback`() {
        // Valhalla starts the route at the nearest Argentine road, far from the rider.
        val off = offGraph(route(cristoRedentor, mendoza), santiago, mendoza)
        assertTrue("start ${off.startGapMeters}", off.startGapMeters > OFF_GRAPH_GAP_M)
        assertFalse(off.startsAtRider)
    }

    @Test fun `empty geometry is never trusted`() {
        assertEquals(Double.MAX_VALUE to Double.MAX_VALUE, endpointGapsMeters(route(), mendoza, santiago))
    }
}
