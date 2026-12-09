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
    fun `never faster than Valhalla and tolerates missing time`() {
        val v = 100.0
        assertTrue(EtaModel.segmentSeconds(200.0, v) >= v)
        assertEquals(0.0, EtaModel.segmentSeconds(0.0, 0.0), 0.0)
        assertEquals(12.0, EtaModel.segmentSeconds(0.0, 12.0), 0.0)
    }
}
