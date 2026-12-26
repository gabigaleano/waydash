package com.recon.dash.dash.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaModelTest {

    private fun kmh(lengthM: Double, seconds: Double) = (lengthM / 1000.0) / (seconds / 3600.0)

    @Test
    fun `city avenue runs at about half the free-flow speed`() {
        // 5.4 km at Valhalla's 55 km/h (Av. Hipólito Yrigoyen) → ~27 km/h.
        val t = EtaModel.segmentSeconds(5_400.0, 5.4 / 55.0 * 3600)
        assertEquals(27.5, kmh(5_400.0, t), 0.5)
    }

    @Test
    fun `open highway is capped at a realistic bike cruise`() {
        // 254 km at 119 km/h (RN9 to Rosario) → 110 cap × 0.9 = 99 km/h.
        val t = EtaModel.segmentSeconds(254_000.0, 254.0 / 119.0 * 3600)
        assertEquals(99.0, kmh(254_000.0, t), 0.5)
    }

    @Test
    fun `slow rural road stays near Valhalla speed`() {
        // 96.6 km of Ruta 40 at 61 km/h → 55 km/h, not halved like a city street.
        val t = EtaModel.segmentSeconds(96_600.0, 96.6 / 61.0 * 3600)
        assertEquals(54.9, kmh(96_600.0, t), 0.5)
    }

    @Test
    fun `a long avenue is as slow as a short one`() {
        // Juan B. Justo, 10.1 km without a turn at 52 km/h: 26 km/h, not 47.
        val t = EtaModel.segmentSeconds(10_100.0, 10.1 / 52.0 * 3600, maybeAvenue = true)
        assertEquals(26.0, kmh(10_100.0, t), 0.5)
    }

    @Test
    fun `motorways, gravel and country roads are not avenues`() {
        // The same stretch on a motorway or on gravel.
        assertEquals(46.8, kmh(10_100.0, EtaModel.segmentSeconds(10_100.0, 10.1 / 52.0 * 3600)), 0.5)
        // Paved country roads: 11 km of Ruta 40 at 60 km/h, 107 km of the Calchaquí valleys at 52.
        assertEquals(54.0, kmh(11_000.0, EtaModel.segmentSeconds(11_000.0, 11.0 / 60.0 * 3600, maybeAvenue = true)), 0.5)
        assertEquals(46.8, kmh(107_000.0, EtaModel.segmentSeconds(107_000.0, 107.0 / 52.0 * 3600, maybeAvenue = true)), 0.5)
    }

    @Test
    fun `the flags in Valhalla's answer reach the times`() {
        // 10 km at 50 km/h (720 s): 1440 s as an avenue, 800 s as a motorway or gravel.
        fun seconds(flag: String) = ValhallaTripParser.parseTrip(org.json.JSONObject(
            """{"legs":[{"shape":"_p~iF~ps|U_ulLnnqC","maneuvers":[{"type":1,"length":10.0,"time":720.0,"begin_shape_index":0$flag}]}]}""",
        ))!!.totalSeconds
        assertEquals(1440.0, seconds(""), 0.1)
        assertEquals(800.0, seconds(""","highway":true"""), 0.1)
        assertEquals(800.0, seconds(""","rough":true"""), 0.1)
    }

    @Test
    fun `times that are already realistic are left as they come`() {
        val trip = org.json.JSONObject(
            """{"legs":[{"shape":"_p~iF~ps|U_ulLnnqC","maneuvers":[{"type":1,"length":5.0,"time":720.0,"begin_shape_index":0}]}]}""",
        )
        assertEquals(720.0, ValhallaTripParser.parseTrip(trip, freeFlow = false)!!.totalSeconds, 0.1)
        assertEquals(1440.0, ValhallaTripParser.parseTrip(trip)!!.totalSeconds, 0.1)
    }

    @Test
    fun `never faster than Valhalla and tolerates missing time`() {
        val v = 100.0
        assertTrue(EtaModel.segmentSeconds(200.0, v) >= v)
        assertEquals(0.0, EtaModel.segmentSeconds(0.0, 0.0), 0.0)
        assertEquals(12.0, EtaModel.segmentSeconds(0.0, 12.0), 0.0)
    }
}
