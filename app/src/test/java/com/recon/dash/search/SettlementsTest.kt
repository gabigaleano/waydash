package com.recon.dash.search

import org.junit.Assert.assertEquals
import org.junit.Test

class SettlementsTest {
    private fun line(locality: String?, rowAdmin: String?, vararg near: Settlement) =
        Settlements.area(locality, rowAdmin, near.toList()).line()

    @Test fun `a downtown gets its town and its own province, not the shared street row's`() {
        val rosario = "Departamento Rosario, Santa Fe"
        assertEquals("Centro · Rosario, Santa Fe", line("Centro", "Departamento Catriló, La Pampa",
            Settlement("Centro", "suburb", rosario, 0.2), Settlement("Rosario", "city", rosario, 2.5)))
    }

    @Test fun `a town is not repeated as its own neighbourhood`() {
        val a = "Departamento San Alberto, Córdoba"
        assertEquals("Mina Clavero, Córdoba", line("Mina Clavero", a, Settlement("Mina Clavero", "town", a, 0.3)))
    }

    @Test fun `without a town nearby the partido stands in`() {
        val a = "Partido de Lanús, Buenos Aires"
        assertEquals("Villa Primero de Mayo · Lanús, Buenos Aires", line("Villa Primero de Mayo", a,
            Settlement("Villa Primero de Mayo", "neighbourhood", a, 0.3),
            Settlement("Avellaneda", "city", "Partido de Avellaneda, Buenos Aires", 3.0)))
    }

    @Test fun `the capital has neighbourhoods and no province`() {
        val a = "Comuna 1, Ciudad Autónoma de Buenos Aires"
        assertEquals("San Nicolás · CABA", line("San Nicolás", a, Settlement("San Nicolás", "suburb", a, 0.4)))
    }

    @Test fun `a province with unmarked departments still shows it`() {
        val a = "Lago Argentino, Santa Cruz"
        assertEquals("Centro · El Calafate, Santa Cruz", line("Centro", a,
            Settlement("Centro", "neighbourhood", a, 0.1), Settlement("El Calafate", "town", a, 0.5)))
    }

    @Test fun `an unknown settlement keeps what the row says`() {
        assertEquals("Universitario · Eldorado, Misiones", line("Universitario", "Departamento Eldorado, Misiones"))
        assertEquals(null, line(null, null))
    }
}
