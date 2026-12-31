package com.recon.dash.fuel

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import com.recon.dash.search.OfflineSearch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FuelStationsReadTest {
    private lateinit var db: SQLiteDatabase

    @Before fun index() {
        db = SQLiteDatabase.create(null)
        db.execSQL("CREATE TABLE label(id INTEGER PRIMARY KEY, text TEXT)")
        db.execSQL("INSERT INTO label VALUES(1,'Lanús Oeste'),(2,'Partido de Lanús, Buenos Aires')")
        db.execSQL("CREATE TABLE street(id INTEGER PRIMARY KEY, name TEXT, locality_id INT, admin_id INT, lat INT, lon INT)")
        db.execSQL("CREATE TABLE place(id INTEGER PRIMARY KEY, kind TEXT, name TEXT, cat TEXT, locality_id INT, admin_id INT, lat INT, lon INT)")
        db.execSQL("CREATE VIRTUAL TABLE search USING fts4(content=\"\", name, area)")
        add(1, "Shell", "amenity=fuel")
        add(2, "AXION Energy", "amenity=fuel")
        add(3, "GNC Lincoln", "amenity=fuel")
        add(4, "El Cruce", "shop=fuel")
        add(5, "Shell Select", "shop=convenience")
    }

    @After fun close() = db.close()

    private fun add(id: Int, name: String, cat: String) {
        db.execSQL("INSERT INTO place VALUES($id,'p',?,?,1,2,${-34_700_000 - id * 10_000},-58400000)", arrayOf(name, cat))
        db.execSQL("INSERT INTO search(docid, name, area) VALUES(${id * 4 + 3},?,'lanus')", arrayOf(OfflineSearch.normalize(name)))
    }

    private fun withDetails() {
        db.execSQL("CREATE TABLE fuel(place_id INTEGER PRIMARY KEY, brand TEXT, street TEXT, old_name TEXT)")
        db.execSQL("INSERT INTO fuel VALUES(1,'Shell','Avenida Hipólito Yrigoyen 5450','Axion'),(2,'Axion',NULL,'axion energy'),(4,'YPF','','Puma;Esso')")
    }

    private fun general(q: String) = OfflineSearch.searchIn(db, OfflineSearch.parse(q), -34.7, -58.4, 10)

    @Test fun `an index without the table gives name, brand and area`() {
        val read = FuelStations.read(db)
        assertEquals(listOf("Shell", "AXION Energy", "El Cruce"), read.map { it.station.name })
        assertEquals(listOf("Shell", "Axion", null), read.map { it.brand })
        assertEquals("Lanús Oeste, Partido de Lanús, Buenos Aires", read[0].address)
        assertEquals(-34.71, read[0].station.location.lat, 1e-9)
        read.forEach { assertNull(it.street); assertNull(it.oldName) }
    }

    @Test fun `with the table, also the street and the name before`() {
        withDetails()
        val (shell, axion, cruce) = FuelStations.read(db)
        assertEquals("Avenida Hipólito Yrigoyen 5450", shell.street)
        assertEquals("Axion", shell.oldName)
        assertNull("only another way of writing it", axion.oldName)
        assertEquals("YPF", cruce.brand)
        assertNull(cruce.street)
        assertEquals("Puma, Esso", cruce.oldName)
    }

    @Test fun `the usual search shows the street of the stations that have it`() {
        assertEquals(listOf(null, null), general("shell").map { it.street })
        withDetails()
        assertEquals(listOf("Shell" to "Avenida Hipólito Yrigoyen 5450", "Shell Select" to null), general("shell").map { it.name to it.street })
    }
}
