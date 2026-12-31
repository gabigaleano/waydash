package com.recon.dash.fuel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FuelQueryTest {
    private fun of(q: String) = FuelQuery.of(q)
    private fun brand(q: String) = of(q)!!.brand
    private fun words(q: String) = of(q)!!.words

    @Test fun `a fuel word or a brand asks for stations`() {
        for (q in listOf("nafta", "Nafta ", "combustible", "estación de servicio", "Estaciones de servicio", "gasolinera", "fuel", "petrol station")) {
            assertNotNull(q, of(q))
            assertNull(q, brand(q))
            assertEquals(q, emptyList<String>(), words(q))
        }
        assertEquals("Shell", brand("shell"))
        assertEquals("YPF", brand(" YPF"))
        assertEquals("Axion", brand("Axion Energy"))
        assertEquals("Puma", brand("estación de servicio Puma"))
        assertEquals("Gulf", brand("estacion gulf"))
        assertEquals("Shell", brand("nafta en shell"))
    }

    @Test fun `with a street or a town, whatever the way of writing it`() {
        assertEquals(listOf("yrigoyen"), words("shell yrigoyen"))
        assertEquals(listOf("h", "yrigoyen"), words("Shell Av. H. Yrigoyen"))
        assertEquals(listOf("hipolito", "yrigoyen", "5450"), words("ypf Hipólito Irigoyen 5450"))
        assertEquals(listOf("lanus"), words("estación de servicio en Lanús"))
        assertEquals(listOf("lanus"), words("ypf, Lanús"))
        assertEquals(listOf("plaza", "huincul"), words("ypf Plaza Huincul"))
        assertEquals(listOf("yrigoyen"), words("yrigoyen shell"))
        assertEquals("Shell", brand("yrigoyen shell"))
        assertEquals(true, of("yrigoyen shell")!!.streetOnly)
    }

    @Test fun `other places are not stations`() {
        for (q in listOf(
            "", " ", "Shell Select kiosco", "shell select", "ypf full", "YPF Gas", "ypf gnc", "gnc", "gomería ypf", "lavadero shell",
            "calle ypf", "avenida YPF", "pumacahua", "los pumas", "shel", "naft", "estación", "estación Retiro", "voy", "voy a casa", "acá",
            "calle Puma 123", "Barrio YPF viejo", "Barrio YPF", "plaza ypf", "unicenter", "Yrigoyen 5450",
        )) assertNull(q, of(q))
    }

    @Test fun `what follows the brand is kept as it was typed`() {
        assertEquals("Hipólito Yrigoyen 5450", of("shell Hipólito Yrigoyen 5450")!!.rest)
        assertEquals("H.Yrigoyen", of("nafta shell H.Yrigoyen")!!.rest)
        assertEquals("Mitre", of("Mitre shell")!!.rest)
        assertEquals("", of("nafta")!!.rest)
    }

    @Test fun `the word the app types for the rider is one of them`() {
        // search_fuel_word in both languages.
        assertNotNull(of("nafta"))
        assertNotNull(of("fuel"))
    }
}
