package com.recon.dash.dash.nav

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class OsrmTimesTest {
    private fun step(type: String, meters: Double, seconds: Double) =
        """{"distance":$meters,"duration":$seconds,"name":"Mitre","maneuver":{"type":"$type","modifier":"left","location":[-120.2,38.5]}}"""

    private fun route(steps: String) = (OsrmClient.parse(
        """{"code":"Ok","routes":[{"geometry":"_p~iF~ps|U_ulLnnqC","distance":5000,"duration":360,"legs":[{"steps":[$steps]}]}]}""",
    ) as RouterResult.Success).route

    @Test fun `city streets are not ridden at free flow`() {
        // 5 km at 50 km/h without a single traffic light: about half that speed.
        val r = route(listOf(step("depart", 1_000.0, 72.0), step("turn", 4_000.0, 288.0), step("arrive", 0.0, 0.0)).joinToString(","))
        assertEquals(720.0, r.totalSeconds, 0.1)
        assertArrayEquals(doubleArrayOf(0.0, 144.0, 720.0), r.maneuverStartSeconds, 0.1)
    }

    @Test fun `without steps the time is the one OSRM gives`() {
        assertEquals(360.0, route("").totalSeconds, 0.1)
    }
}
