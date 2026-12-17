package com.recon.dash.trip

import com.recon.dash.dash.nav.GeoPoint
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
    )

    @Test fun `round trip keeps destination, stops in order and which are fuel`() {
        val back = TripStore.decode(TripStore.encode(trip))!!
        assertEquals(trip, back)
        assertEquals(listOf(false, true), back.stops.map { it.isFuel })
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
