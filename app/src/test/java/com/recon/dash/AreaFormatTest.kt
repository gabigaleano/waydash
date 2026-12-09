package com.recon.dash

import com.recon.dash.search.AreaFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class AreaFormatTest {
    @Test fun offlinePartido() {
        val a = "Villa Primero de Mayo, Partido de Lanús, Buenos Aires"
        assertEquals("Lanús", AreaFormat.short(a))
        assertEquals("Lanús · Villa Primero de Mayo", AreaFormat.forList(a))
        assertEquals("Villa Primero de Mayo · Lanús, Buenos Aires", AreaFormat.full(a))
    }

    @Test fun caba() {
        val a = "Coghlan, Comuna 12, Ciudad Autónoma de Buenos Aires"
        assertEquals("CABA", AreaFormat.short(a))
        assertEquals("CABA · Coghlan", AreaFormat.forList(a))
    }

    @Test fun departamento() {
        assertEquals("Eldorado · Universitario", AreaFormat.forList("Universitario, Departamento Eldorado, Misiones"))
    }

    @Test fun onlineAddressIsCleaned() {
        val a = "Gral. Julio A. Roca 4530, B1604 Florida, Provincia de Buenos Aires, Argentina"
        assertEquals("Gral. Julio A. Roca 4530, Florida, Provincia de Buenos Aires", AreaFormat.forList(a))
        assertEquals("Gral. Julio A. Roca 4530", AreaFormat.short(a))
    }
}
