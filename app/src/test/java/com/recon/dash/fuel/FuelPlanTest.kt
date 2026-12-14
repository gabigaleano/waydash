package com.recon.dash.fuel

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import org.junit.Assert.*
import org.junit.Test

class FuelPlanTest {
    private fun route(vararg pts: GeoPoint): Route {
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + GeoPoint.distMeters(pts[i - 1], pts[i])
        return Route(pts.toList(), emptyList(), cum.last(), 0.0, cum)
    }
    private fun at(km: Double, name: String = "S$km") = RouteStation(FuelStation(name, GeoPoint(0.0, 0.0)), km * 1000)
    private val south = route(GeoPoint(-43.0, -65.0), GeoPoint(-45.0, -65.0))   // one 222 km segment

    @Test fun `finds stations beside a long straight segment, in order, with their distance`() {
        val near = FuelStation("near", GeoPoint(-44.5, -65.004))       // ~320 m off
        val first = FuelStation("first", GeoPoint(-43.5, -65.0))
        val far = FuelStation("far", GeoPoint(-44.0, -65.02))          // ~1.6 km off
        val found = FuelPlan.stationsAlong(south, listOf(near, far, first))
        assertEquals(listOf("first", "near"), found.map { it.station.name })
        assertEquals(55_600.0, found[0].alongMeters, 200.0)
        assertEquals(166_800.0, found[1].alongMeters, 300.0)
    }

    @Test fun `enough range keeps the reserve`() {
        val ok = FuelPlan.trip(109_000.0, emptyList(), 139, true)
        assertEquals(TripFuel.Status.ENOUGH, ok.status)
        assertEquals(30, ok.spareKm)
        assertNotEquals(TripFuel.Status.ENOUGH, FuelPlan.trip(110_000.0, emptyList(), 139, true).status)
    }

    @Test fun `refuel at the last station reached with the reserve untouched`() {
        val t = FuelPlan.trip(300_000.0, listOf(at(50.0), at(105.0), at(120.0), at(250.0)), 139, true)
        assertEquals(TripFuel.Status.REFUEL, t.status)
        assertEquals("S105.0", t.refuelAt?.station?.name)
        assertEquals(TripFuel.Gap(120, 130), t.gap)
    }

    @Test fun `first station beyond the usable range, no stations, no range, no data`() {
        assertEquals(TripFuel.Status.OUT_OF_REACH, FuelPlan.trip(300_000.0, listOf(at(120.0)), 139, true).status)
        assertEquals(TripFuel.Status.NO_STATIONS, FuelPlan.trip(300_000.0, emptyList(), 139, true).status)
        val unknown = FuelPlan.trip(300_000.0, listOf(at(6.0), at(198.0)), null, true)
        assertEquals(TripFuel.Status.RANGE_UNKNOWN, unknown.status)
        assertEquals(TripFuel.Gap(6, 192), unknown.gap)
        assertNull(FuelPlan.trip(300_000.0, emptyList(), 139, false).gap)
    }

    @Test fun `on the road only the last reachable station is announced, when close`() {
        val s = listOf(at(20.0), at(30.0), at(180.0))
        assertNull(FuelPlan.ride(6_000.0, 300_000.0, s, 139.0))            // the one at 30 is still fine
        val r = FuelPlan.ride(20_000.0, 300_000.0, s, 125.0)!!             // 20 passed, 30 is the last
        assertEquals(RideFuel.Kind.REFUEL_HERE, r.kind)
        assertEquals("S30.0", r.station?.station?.name)
        assertEquals(10_000.0, r.distanceMeters, 1.0)
        assertEquals(160_000.0, r.followingMeters!!, 1.0)
        assertNull(FuelPlan.ride(21_000.0, 300_000.0, s, 290.0 + 30))      // refuelled
    }

    @Test fun `on the road low range and nothing ahead`() {
        assertEquals(RideFuel.Kind.LOW, FuelPlan.ride(0.0, 300_000.0, listOf(at(60.0)), 80.0)!!.kind)
        assertEquals(RideFuel.Kind.NONE_AHEAD, FuelPlan.ride(70_000.0, 300_000.0, listOf(at(60.0)), 80.0)!!.kind)
        assertNull(FuelPlan.ride(0.0, 50_000.0, listOf(at(60.0)), 80.0))
    }

    @Test fun `gas-only stations are left out`() {
        assertTrue(FuelStations.isGasOnly("GNC Lincoln"))
        assertFalse(FuelStations.isGasOnly("YPF GNC Peaguda Losada"))
        assertFalse(FuelStations.isGasOnly("Axion"))
    }
}
