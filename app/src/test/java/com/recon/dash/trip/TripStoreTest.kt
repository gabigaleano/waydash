package com.recon.dash.trip

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.RideMode
import com.recon.dash.dash.nav.RouteOptions
import com.recon.dash.fuel.FuelStation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The trip under way survives the app being closed: what is written is what comes back. */
class TripStoreTest {

    private val trip = SavedTrip(
        destName = "La Plata \"centro\"",
        destination = GeoPoint(-34.9214, -57.9545),
        stops = listOf(
            TripStop("Quilmes", GeoPoint(-34.7206, -58.2546)),
            TripStop.fuel(FuelStation("YPF Ruta 2", GeoPoint(-34.85, -58.1))),
        ),
        savedAtMs = 1_000_000L,
        options = RouteOptions(RideMode.EXPLORE, avoidTolls = true, allowGravel = true),
    )

    @Test fun `round trip keeps destination, stops in order and which are fuel`() {
        val back = TripStore.decode(TripStore.encode(trip))!!
        assertEquals(trip, back)
        assertEquals(listOf(false, true), back.stops.map { it.isFuel })
    }

    @Test fun `the route followed comes back point by point`() {
        // The phone decodes the router's lines to floats; a reroute only matches the very same points.
        val line = listOf(-34.603722 to -58.381592, -34.610001 to -58.399999, -54.801912 to -68.302951, -21.780813 to -65.593124)
            .map { (lat, lng) -> GeoPoint(lat.toFloat().toDouble(), lng.toFloat().toDouble()) }
        val saved = trip.copy(chosenShape = TripStore.encodeShape(line), chosenByRider = true)
        val back = TripStore.decode(TripStore.encode(saved))!!
        assertEquals(saved, back)
        assertEquals(line, TripStore.decodeShape(back.chosenShape!!).map { GeoPoint(it.lat.toFloat().toDouble(), it.lng.toFloat().toDouble()) })
        assertNull(TripStore.decode(TripStore.encode(trip))!!.chosenShape)
    }

    @Test fun `a trip saved by an older version comes back with the usual options`() {
        val old = org.json.JSONObject(TripStore.encode(trip)).apply { remove("options") }.toString()
        assertEquals(trip.copy(options = RouteOptions()), TripStore.decode(old))
    }

    @Test fun `a trip from yesterday is not offered`() {
        assertEquals(trip, TripStore.fresh(trip, trip.savedAtMs + 20 * 60_000L))          // a 20-minute pause
        assertNull(TripStore.fresh(trip, trip.savedAtMs + TripStore.MAX_AGE_MS + 1))
        assertNull(TripStore.fresh(null, 0L))
    }

    @Test fun `garbage reads as no trip`() {
        assertNull(TripStore.decode("not json"))
        assertNull(TripStore.decode("{}"))
    }
}
