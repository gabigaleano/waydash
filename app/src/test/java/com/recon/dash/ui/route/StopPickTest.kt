package com.recon.dash.ui.route

import com.recon.dash.dash.nav.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The place chosen for a stop travels back to the route preview as one string. */
class StopPickTest {

    @Test fun `round trip keeps index, place and a name with separators`() {
        val s = encodeStopPick(2, "YPF | Ruta 7 km 120", GeoPoint(-34.6037, -58.3816))
        val (index, stop) = decodeStopPick(s)!!
        assertEquals(2, index)
        assertEquals("YPF | Ruta 7 km 120", stop.name)
        assertEquals(-34.6037, stop.location.lat, 1e-9)
        assertEquals(-58.3816, stop.location.lng, 1e-9)
    }

    @Test fun `new stop is index -1`() {
        assertEquals(-1, decodeStopPick(encodeStopPick(-1, "Casa", GeoPoint(1.0, 2.0)))!!.first)
    }

    @Test fun `garbage is ignored`() {
        assertNull(decodeStopPick("nope"))
        assertNull(decodeStopPick("x|1|2|name"))
    }
}
