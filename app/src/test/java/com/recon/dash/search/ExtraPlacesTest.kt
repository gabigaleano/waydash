package com.recon.dash.search

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.recon.dash.dash.nav.GeoPoint
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ExtraPlacesTest {
    private lateinit var db: SQLiteDatabase
    private var next = 1L

    @Before fun index() {
        db = SQLiteDatabase.create(null)
        db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
        db.execSQL("CREATE TABLE label(id INTEGER PRIMARY KEY, text TEXT)")
        db.execSQL("INSERT INTO label VALUES(1,'Cafayate'),(2,'Cafayate, Salta'),(3,'Tandil'),(4,'Tandil, Buenos Aires')")
    }

    @After fun close() = db.close()

    private fun withExtras() {
        db.execSQL("INSERT INTO meta VALUES('extra_version','1')")
        db.execSQL("CREATE TABLE extra(id INTEGER PRIMARY KEY, name TEXT, cat TEXT, locality_id INT, admin_id INT, lat INT, lon INT)")
        db.execSQL("CREATE VIRTUAL TABLE extra_search USING fts4(content=\"\", name, area)")
        add("Hostal del Cerro", "tourism=hostel", 1, -26.070, -65.978)
        add("Bar 1810", "amenity=bar", 1, -26.072, -65.976)
        add("El Encuentro", "amenity=restaurant", 1, -26.071, -65.977)
        add("Hostal de la Sierra", "tourism=hostel", 3, -37.330, -59.130)
    }

    private fun add(name: String, cat: String, locality: Int, lat: Double, lon: Double) {
        val id = next++
        db.execSQL("INSERT INTO extra VALUES($id,?,?,$locality,${locality + 1},${(lat * 1e6).toLong()},${(lon * 1e6).toLong()})", arrayOf(name, cat))
        val area = if (locality == 1) "cafayate cafayate salta" else "tandil tandil buenos aires"
        db.execSQL("INSERT INTO extra_search(docid, name, area) VALUES($id,?,?)", arrayOf(OfflineSearch.normalize(name), area))
    }

    private fun search(q: String, lat: Double? = -26.07, lon: Double? = -65.97, limit: Int = 4) =
        OfflineSearch.searchExtraIn(db, OfflineSearch.parse(q), lat, lon, limit)

    @Test fun `an index without extra places gives none`() = assertTrue(search("hostal").isEmpty())

    @Test fun `a name is found, marked and with its town`() {
        withExtras()
        val r = search("hostal del cerro").single()
        assertEquals("Hostal del Cerro", r.name)
        assertEquals("Cafayate, Cafayate, Salta", r.address)
        assertTrue(r.unverified)
    }

    @Test fun `a number at the end belongs to the name`() {
        withExtras()
        assertEquals(listOf("Bar 1810"), search("bar 1810").map { it.name })
    }

    @Test fun `by category it gives the near ones only`() {
        withExtras()
        assertEquals(listOf("Hostal del Cerro"), search("hostel").map { it.name })
        assertEquals(listOf("Hostal de la Sierra"), search("hostel tandil").map { it.name })
    }

    @Test fun `by category the nearest goes first, whatever its name`() {
        withExtras()
        add("Hostel", "tourism=hostel", 1, -26.075, -65.978)
        assertEquals(listOf("Hostal del Cerro", "Hostel"), search("hostel").map { it.name })
        assertTrue(search("hostel", -46.6, -70.9).isEmpty())
    }

    @Test fun `an unverified hospital has to be asked for by name`() {
        withExtras()
        add("Hospital del Valle", "overture=hospital", 1, -26.071, -65.977)
        assertTrue(search("hospital").isEmpty())
        assertTrue(search("hospi").isEmpty())
        assertEquals(listOf("Hospital del Valle"), search("hospital del valle").map { it.name })
    }

    @Test fun `far away it has to be the place asked for`() {
        withExtras()
        assertTrue(search("sierra").isEmpty())
        assertEquals(listOf("Hostal de la Sierra"), search("hostal de la sierra").map { it.name })
        assertEquals(listOf("Hostal de la Sierra"), search("hostal, tandil").map { it.name })
        assertEquals(listOf("Hostal de la Sierra"), search("sierra tandil").map { it.name })
        // The article is dropped from what is typed, so it does not count in the name either.
        assertEquals(listOf("El Encuentro"), search("el encuentro", -34.6, -58.4).map { it.name })
    }

    @Test fun `the limit holds`() {
        withExtras()
        assertEquals(1, search("hostal", null, null, limit = 1).size)
    }

    // ── Order of the list ──

    private fun place(name: String, lat: Double = -26.07, lon: Double = -65.97, unverified: Boolean = false) =
        SearchResult(name, "", GeoPoint(lat, lon), "hotel", unverified)

    @Test fun `unverified places come last and are not crowded out`() {
        val offline = (1..10).map { place("Hotel $it", lat = -26.0 - it * 0.01) }
        val online = (11..20).map { place("Hotel $it", lat = -26.0 - it * 0.01) }
        val merged = OfflineSearch.mergeResults(offline, online, listOf(place("Grace", unverified = true)))
        assertEquals(15, merged.size)
        assertEquals("Grace", merged.last().name)
        assertEquals("Hotel 14", merged[13].name)
    }

    @Test fun `of the same place the unverified one goes`() {
        val extra = listOf(place("Hostería Plaza Mayor", unverified = true), place("Otro lugar", unverified = true))
        val merged = OfflineSearch.mergeResults(emptyList(), listOf(place("Plaza Mayor", lat = -26.071)), extra)
        assertEquals(listOf("Plaza Mayor", "Otro lugar"), merged.map { it.name })
        // Far apart they are two places with the same name.
        assertEquals(3, OfflineSearch.mergeResults(emptyList(), listOf(place("Plaza Mayor", lat = -26.2)), extra).size)
    }

    @Test fun `a recent search keeps the mark`() {
        val store = RecentSearchStore(ApplicationProvider.getApplicationContext())
        store.add(place("Grace", unverified = true))
        store.add(place("Hotel", lat = -26.08))
        assertEquals(listOf(false, true), store.get().map { it.unverified })
    }
}
