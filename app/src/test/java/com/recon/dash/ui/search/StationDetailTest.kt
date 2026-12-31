package com.recon.dash.ui.search

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.fuel.FuelStation
import com.recon.dash.fuel.NumberedStation
import com.recon.dash.fuel.StationInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class StationDetailTest {
    private fun info(name: String, brand: String?, street: String? = null) =
        StationInfo(FuelStation(name, GeoPoint(-34.7, -58.4)), brand, street, null, "Centro, Partido de Lanús, Buenos Aires")

    @Test fun `the street, without what it was called before`() =
        assertEquals("Mitre 840", stationDetail(info("Shell", "Shell", "Mitre 840").copy(oldName = "Axion")))

    @Test fun `the area when the street is not known`() =
        assertEquals("Lanús · Centro", stationDetail(info("Shell", "Shell")))

    @Test fun `the brand only when the name doesn't say it`() {
        assertEquals("YPF · Mitre 840", stationDetail(info("El Cruce", "YPF", "Mitre 840")))
        assertEquals("Mitre 840", stationDetail(info("AXION Energy", "Axion", "Mitre 840")))
    }

    @Test fun `it goes on as any other result, with its street`() {
        val r = NumberedStation(3, info("Shell", "Shell", "Mitre 840")).asResult()
        assertEquals(listOf("Shell", "fuel", "Mitre 840"), listOf(r.name, r.type, r.street))
        assertEquals(GeoPoint(-34.7, -58.4), r.location)
    }
}
