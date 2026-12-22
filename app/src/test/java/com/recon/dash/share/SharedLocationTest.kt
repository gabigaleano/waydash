package com.recon.dash.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedLocationTest {

    private fun assertAt(lat: Double, lng: Double, s: String) {
        val p = SharedLocation.coordinatesIn(s) ?: throw AssertionError("no coordinates in $s")
        assertEquals(lat, p.lat, 1e-6)
        assertEquals(lng, p.lng, 1e-6)
    }

    @Test
    fun `maps place url prefers the pin over the viewport`() {
        assertAt(
            -34.6037389, -58.3815704,
            "https://www.google.com/maps/place/Obelisco/@-34.6040000,-58.3820000,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d-34.6037389!4d-58.3815704!16s",
        )
    }

    @Test
    fun `maps viewport when no pin`() {
        assertAt(-34.604, -58.382, "https://www.google.com/maps/@-34.604,-58.382,15z")
    }

    @Test
    fun `query and waze and geo forms`() {
        assertAt(-34.6037, -58.3816, "https://maps.google.com/?q=-34.6037,-58.3816")
        assertAt(-34.6037, -58.3816, "https://waze.com/ul?ll=-34.6037%2C-58.3816&navigate=yes")
        assertAt(-34.6037, -58.3816, "geo:-34.6037,-58.3816?q=-34.6037,-58.3816(Obelisco)")
        assertAt(-34.6037, -58.3816, "google.navigation:q=-34.6037,-58.3816&mode=l")
    }

    @Test
    fun `directions link takes the destination not the origin`() {
        assertAt(-34.6037, -58.3816, "https://www.google.com/maps/dir/-34.7065,-58.392/-34.6037,-58.3816/@-34.65,-58.38,13z")
    }

    @Test
    fun `no coordinates in a plain share text`() {
        assertNull(SharedLocation.coordinatesIn("Obelisco\nAv. 9 de Julio s/n, CABA\nhttps://maps.app.goo.gl/AbC123"))
        assertNull(SharedLocation.coordinatesIn("geo:0,0?q=Obelisco"))
    }

    @Test
    fun `share text splits into name address and link`() {
        val text = "Obelisco\nAv. 9 de Julio s/n, C1043 CABA\nhttps://maps.app.goo.gl/AbC123"
        assertEquals(listOf("Obelisco", "Av. 9 de Julio s/n, C1043 CABA"), SharedLocation.textLines(text))
        assertEquals("https://maps.app.goo.gl/AbC123", SharedLocation.extractUrl(text))
    }

    @Test
    fun `name from maps url`() {
        assertEquals("Obelisco de Buenos Aires",
            SharedLocation.nameFromUrl("https://www.google.com/maps/place/Obelisco+de+Buenos+Aires/@-34.6,-58.38,17z"))
        assertNull(SharedLocation.nameFromUrl("https://maps.google.com/?q=-34.6,-58.38"))
    }

    @Test
    fun `name from the label of a geo link`() {
        fun name(shared: String): String? {
            assertEquals(emptyList<String>(), SharedLocation.textLines(shared))
            return SharedLocation.nameFromUrl(SharedLocation.extractUrl(shared)!!)
        }
        assertEquals("Bariloche", name("geo:-41.1335,-71.3103?q=-41.1335,-71.3103(Bariloche)"))
        assertEquals("San Carlos de Bariloche", name("geo:0,0?q=-41.1335,-71.3103(San%20Carlos%20de%20Bariloche)"))
        assertEquals("San Carlos de Bariloche", name("geo:0,0?q=-41.1335,-71.3103(San Carlos de Bariloche)"))
        assertEquals("Refugio (centro)", name("geo:0,0?q=-41.1335,-71.3103(Refugio+(centro))&z=15"))
        assertEquals("Obelisco", name("geo:0,0?q=Obelisco"))
        assertNull(name("geo:-41.1335,-71.3103?q=-41.1335,-71.3103"))
        assertNull(name("geo:-41.1335,-71.3103?q=-41.1335,-71.3103()"))
    }
}
