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

    private val road = listOf(at(60.0), at(150.0), at(250.0), at(260.0), at(400.0), at(500.0), at(540.0), at(700.0))
    private fun plan(picks: Set<FuelStation> = emptySet(), added: Set<FuelStation> = emptySet()) =
        FuelPlan.trip(800_000.0, road, 300, true, 330, picks, added)
    private fun names(stops: List<RouteStation>) = stops.map { it.station.name }

    @Test fun `each stop can be another station within reach`() {
        val t = plan()
        assertEquals(listOf("S260.0", "S540.0"), names(t.stops))
        // Everything up to 270 km (300 less the reserve); the second, up to 300 km past the first.
        assertEquals(listOf("S60.0", "S150.0", "S250.0"), t.choices[0].map { it.at.station.name })
        assertEquals(listOf("S400.0", "S500.0"), t.choices[1].map { it.at.station.name })
        assertEquals(listOf(240, 150, 50), t.choices[0].map { it.rangeKm })
        assertEquals(listOf(190, 90), t.choices[1].map { it.rangeKm })
    }

    @Test fun `the stops after a changed one follow from it`() {
        val early = plan().choices[0].first { it.at.station.name == "S150.0" }
        assertEquals(listOf("S150.0", "S400.0", "S700.0"), names(early.stops))
        val picks = FuelPlan.repick(plan().stops, 0, early.at, emptySet())
        assertEquals(early.stops, plan(picks).stops)
        // And back: no trace of the first change.
        val back = plan(picks).choices[0].first { it.at.station.name == "S260.0" }
        assertEquals(plan().stops, back.stops)
    }

    @Test fun `a second change keeps the first`() {
        val first = plan().choices[0].first { it.at.station.name == "S250.0" }
        val one = plan(FuelPlan.repick(plan().stops, 0, first.at, emptySet()))
        val second = one.choices[1].first { it.at.station.name == "S500.0" }
        val picks = FuelPlan.repick(one.stops, 1, second.at, setOf(first.at.station))
        assertEquals(listOf("S250.0", "S500.0"), names(plan(picks).stops))
        // One further on than a later pick leaves that one behind.
        assertEquals(setOf("S540.0"), FuelPlan.repick(plan(picks).stops, 0, at(540.0), picks).map { it.name }.toSet())
    }

    @Test fun `a station that leaves the destination out of reach is not offered`() {
        // From 100, 330 km of tank less the reserve end at 400: short of 420.
        val t = FuelPlan.trip(600_000.0, listOf(at(100.0), at(200.0), at(420.0)), 300, true, 330)
        assertEquals(listOf("S200.0", "S420.0"), names(t.stops))
        assertEquals(listOf("S100.0"), t.choices[0].map { it.at.station.name })
        val gap = FuelPlan.trip(600_000.0, listOf(at(100.0), at(250.0), at(420.0)), 300, true, 330)
        assertEquals(listOf("S100.0"), gap.choices[0].map { it.at.station.name })
        val far = FuelPlan.trip(600_000.0, listOf(at(100.0), at(250.0), at(450.0)), 300, true, 330)
        assertEquals(listOf("S100.0"), far.choices[0].map { it.at.station.name })
    }

    @Test fun `once in the trip, the stops are the ones added`() {
        val added = setOf(at(250.0).station, at(500.0).station)
        assertEquals(listOf("S250.0", "S500.0"), names(plan(added = added).stops))
    }

    @Test fun `in a town full of stations the choice also has some from others`() {
        val town = listOf(at(100.0), at(170.0)) + (0..30).map { at(240 + it * 0.5) }
        val choices = FuelPlan.trip(500_000.0, town, 300, true, 330).choices[0]
        assertTrue(choices.size <= 8)
        assertTrue(choices.any { it.at.station.name == "S170.0" })
    }

    @Test fun `gas-only stations are left out`() {
        assertTrue(FuelStations.isGasOnly("GNC Lincoln"))
        assertFalse(FuelStations.isGasOnly("YPF GNC Peaguda Losada"))
        assertFalse(FuelStations.isGasOnly("Axion"))
    }

    @Test fun `a long trip gets a stop per tank, each as late as the reserve allows`() {
        // 139 km now, 300 km on a full tank: usable 109, then 270 per tank.
        val st = listOf(at(60.0), at(100.0), at(200.0), at(360.0), at(370.0), at(500.0), at(620.0))
        val t = FuelPlan.trip(700_000.0, st, 139, true, fullTankKm = 300)
        assertEquals(TripFuel.Status.REFUEL, t.status)
        assertEquals(listOf(100.0, 370.0, 620.0), t.stops.map { it.alongMeters / 1000 })
        assertEquals(100_000.0, t.refuelAt!!.alongMeters, 0.1)
        assertTrue(t.reachesDestination)
    }

    @Test fun `a gap longer than a full tank is reported`() {
        val t = FuelPlan.trip(700_000.0, listOf(at(100.0), at(150.0)), 139, true, fullTankKm = 300)
        assertEquals(listOf(100.0, 150.0), t.stops.map { it.alongMeters / 1000 })
        assertFalse(t.reachesDestination)
    }

    @Test fun `without a full-tank figure the current range is used`() {
        val t = FuelPlan.trip(250_000.0, listOf(at(100.0), at(200.0)), 139, true)
        assertEquals(listOf(100.0, 200.0), t.stops.map { it.alongMeters / 1000 })
    }

    @Test fun `the same station from both sources is kept once`() {
        val a = FuelStation("YPF", GeoPoint(-34.6, -58.4))
        val b = FuelStation("YPF Full", GeoPoint(-34.6005, -58.4))   // ~55 m away
        val c = FuelStation("Ancap", GeoPoint(-34.9, -56.2))
        assertEquals(listOf("YPF", "Ancap"), FuelPlan.merge(listOf(a), listOf(b, c)).map { it.name })
    }

    @Test fun `reads OpenStreetMap stations, nodes and buildings`() {
        val json = """{"elements":[
            {"type":"node","lat":-34.9,"lon":-56.1,"tags":{"amenity":"fuel","name":"Ancap Punta Carretas"}},
            {"type":"way","center":{"lat":-34.8,"lon":-55.9},"tags":{"amenity":"fuel","brand":"Petrobras"}},
            {"type":"node","lat":-34.7,"lon":-56.0,"tags":{"amenity":"fuel","name":"GNC Centro"}}]}"""
        val s = OnlineFuelStations.parse(json)
        assertEquals(listOf("Ancap Punta Carretas", "Petrobras"), s.map { it.name })
        assertEquals(-34.8, s[1].location.lat, 1e-9)
    }
}
