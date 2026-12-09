package com.recon.dash

import com.recon.dash.search.OfflineSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app's text normalization must produce exactly what tools/region-build/build_search_index.py
 * wrote into the index, or FTS lookups silently miss. Expected values below were produced by the
 * Python normalize() on the same inputs.
 */
class OfflineSearchParseTest {

    @Test fun `normalize strips accents, punctuation and expands abbreviations`() {
        assertEquals("avenida hipolito yrigoyen", OfflineSearch.normalize("Av. Hipólito Yrigoyen"))
        assertEquals("bulevar nicasio orono", OfflineSearch.normalize("Bv. Nicasio Oroño"))
        assertEquals("general paz", OfflineSearch.normalize("Gral. Paz"))
        assertEquals("presidente juan domingo peron", OfflineSearch.normalize("Pte. Juan Domingo Perón"))
        assertEquals("lanus", OfflineSearch.normalize("Lanús"))
        assertEquals("ruta 40", OfflineSearch.normalize("Ruta N° 40"))
    }

    @Test fun `street, number and area are split`() {
        val q = OfflineSearch.parse("Av Hipólito Yrigoyen 4200, Lanús")
        assertEquals(listOf("hipolito", "yrigoyen"), q.nameTokens)   // street type dropped
        assertEquals(listOf("lanus"), q.areaTokens)
        assertEquals(4200, q.number)
        assertTrue(q.hasComma)
    }

    @Test fun `query without number or comma`() {
        val q = OfflineSearch.parse("ypf lanus")
        assertEquals(listOf("ypf", "lanus"), q.nameTokens)
        assertTrue(q.areaTokens.isEmpty())
        assertNull(q.number)
        assertFalse(q.hasComma)
    }

    @Test fun `a lone street type is kept as the name`() {
        assertEquals(listOf("costanera"), OfflineSearch.parse("Costanera").nameTokens)
    }

    @Test fun `numbers inside the street name are not house numbers`() {
        val q = OfflineSearch.parse("25 de Mayo 300")
        assertEquals(300, q.number)
        assertEquals(listOf("25", "de", "mayo"), q.nameTokens)
    }

    @Test
    fun streetNameMatchQuality() {
        val full = OfflineSearch.parse("gobernador ugarte 3476").nameTokens
        assertEquals(0, OfflineSearch.nameMatch("Gobernador Ugarte", full))
        assertEquals(1, OfflineSearch.nameMatch("Gobernador Marcelino Ugarte", full))
        val short = OfflineSearch.parse("ugarte 3476").nameTokens
        assertEquals(1, OfflineSearch.nameMatch("Manuel Ugarte", short))
        assertEquals(2, OfflineSearch.nameMatch("Ugarteche", short))
        // Street-type words don't count against an exact match.
        assertEquals(0, OfflineSearch.nameMatch("Avenida Hipólito Yrigoyen", OfflineSearch.parse("hipolito yrigoyen 4200").nameTokens))
    }
}
