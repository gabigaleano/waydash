package com.recon.dash.fuel

import com.recon.dash.dash.nav.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StationSearchTest {
    private val here = GeoPoint(-34.70, -58.40)

    private fun station(name: String, km: Double, street: String? = null, old: String? = null, brand: String? = FuelBrands.of(name),
                        area: String = "Lanús, Partido de Lanús, Buenos Aires") =
        StationInfo(FuelStation(name, GeoPoint(here.lat - km / 111.2, here.lng)), brand, street, old, area)

    private val changed = station("Shell", 1.8, "Avenida Hipólito Yrigoyen 5450", old = "Axion")
    private val ypf = station("YPF", 2.3, "Avenida Hipólito Yrigoyen 6100")
    private val shell = station("Shell", 2.6, "Avenida San Martín 840")
    private val puma = station("Puma", 3.4, "Avenida Belgrano 1500", area = "Banfield, Partido de Lomas de Zamora, Buenos Aires")
    private val axion = station("Axion", 12.0, "H. Yrigoyen 11101", area = "Adrogué, Partido de Almirante Brown, Buenos Aires")
    private val plain = station("Estación de servicio", 5.0)
    private val all = listOf(axion, puma, shell, plain, ypf, changed)

    private fun find(q: String, onlyBrand: String? = null, among: List<StationInfo> = all) =
        StationSearch.find(among, FuelQuery.of(q)!!, onlyBrand, here)
    private fun found(q: String, onlyBrand: String? = null) = find(q, onlyBrand).stations

    @Test fun `nearest first`() = assertEquals(listOf(changed, ypf, shell, puma, plain, axion), found("nafta"))

    @Test fun `by brand, the one typed also by its old name`() {
        assertEquals(listOf(changed, shell), found("shell"))
        assertEquals(listOf(changed, axion), found("axion"))
        assertEquals(listOf(axion), found("Axion", onlyBrand = "Axion"))
        assertTrue(found("gulf").isEmpty())
        val several = station("Voy", 1.0, old = "YPF, Petrobras")
        assertEquals(listOf(several), find("petrobras", among = all + several).stations)
    }

    @Test fun `by street, with or without accents, initials and avenues`() {
        assertEquals(listOf(changed), found("shell yrigoyen"))
        assertEquals(listOf(changed), found("shell av h yrigoyen"))
        assertEquals(listOf(changed), found("SHELL HIPÓLITO IRIGOYEN"))
        assertEquals(listOf(changed, axion), found("axion hipolito yrigoyen"))
        assertEquals(listOf(changed), found("yrigoyen shell"))
        assertEquals(listOf(shell), found("shell san mar"))
        assertTrue("an initial alone is no match", found("axion hernandarias").isEmpty())
    }

    @Test fun `a house number narrows it down but is not required`() {
        assertEquals(listOf(changed), found("nafta yrigoyen 5450"))
        assertEquals(listOf(changed), found("shell yrigoyen 6100"))
        val ruta = station("YPF", 8.0, "Ruta Nacional 3")
        assertEquals(listOf(ruta), find("ypf ruta 3", among = all + ruta).stations)
        assertTrue(find("ypf ruta 205", among = all + ruta).stations.isEmpty())
    }

    @Test fun `by town`() {
        assertEquals(listOf(puma), found("nafta banfield"))
        assertEquals(listOf(changed, shell), found("shell lanús"))
        // Before the brand goes a street, not a town: "Lanús Shell" may be anything.
        assertTrue(found("lanus shell").isEmpty())
    }

    @Test fun `what no station matches is left to the usual search`() = assertTrue(found("puma zapatillas").isEmpty())

    @Test fun `the brands there are for what was typed, the commonest first`() {
        assertEquals(listOf("Shell", "YPF", "Puma", "Axion"), find("nafta").brands)
        assertEquals(null, find("nafta").brand)
        assertEquals("Shell", find("shell").brand)
        assertEquals("choosing one doesn't take the others away", find("nafta").brands, find("shell").brands)
        assertEquals(listOf("Shell", "YPF", "Axion"), find("nafta yrigoyen").brands)
    }

    @Test fun `twenty at most, and the same station only once`() {
        val many = (1..40).map { station("YPF", it * 0.5) }
        assertEquals(many.take(20), find("ypf", among = many).stations)
        val twice = listOf(station("YPF", 1.0), station("YPF", 1.03), station("Shell", 1.03), station("YPF", 1.2))
        assertEquals(3, find("nafta", among = twice).stations.size)
    }

    @Test fun `numbered by road when all is known, and once`() {
        val list = listOf(changed, ypf, shell)
        fun at(s: StationInfo) = s.station.location
        val road = mapOf(at(changed) to 4_000.0, at(ypf) to 2_500.0, at(shell) to 3_000.0)
        assertEquals(listOf(1 to ypf, 2 to shell, 3 to changed), StationSearch.number(list, road).map { it.number to it.info })
        assertEquals(listOf(1 to changed, 2 to ypf, 3 to shell), StationSearch.number(list, road - at(shell)).map { it.number to it.info })
        assertEquals(listOf(1, 2, 3), StationSearch.number(list, emptyMap()).map { it.number })
    }

    @Test fun `the map opens on the first five and the rider, if he is near`() {
        val list = StationSearch.number((1..9).map { station("YPF", it.toDouble()) }, emptyMap())
        assertEquals(list.take(5).map { it.info.station.location } + here, StationSearch.framed(list, here))
        val far = StationSearch.number(listOf(station("YPF", 300.0), station("YPF", 301.0)), emptyMap())
        assertEquals(far.map { it.info.station.location }, StationSearch.framed(far, here))
        assertTrue(StationSearch.framed(emptyList(), here).isEmpty())
    }
}
