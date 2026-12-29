package com.recon.dash.search

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CategorySearchTest {
    private lateinit var db: SQLiteDatabase
    private var next = 1L

    @Before fun index() {
        db = SQLiteDatabase.create(null)
        db.execSQL("CREATE TABLE label(id INTEGER PRIMARY KEY, text TEXT)")
        db.execSQL("INSERT INTO label VALUES(1,'Mercedes')")
        db.execSQL("CREATE TABLE street(id INTEGER PRIMARY KEY, name TEXT, locality_id INT, admin_id INT, lat INT, lon INT)")
        db.execSQL("CREATE TABLE place(id INTEGER PRIMARY KEY, kind TEXT, name TEXT, cat TEXT, locality_id INT, admin_id INT, lat INT, lon INT)")
        db.execSQL("CREATE VIRTUAL TABLE search USING fts4(content=\"\", name, area)")
    }

    @After fun close() = db.close()

    private fun add(name: String, cat: String, km: Double, kind: String = "p") {
        val id = next++
        db.execSQL("INSERT INTO place VALUES($id,?,?,?,1,NULL,${(-34_600_000 - km * 9_000).toLong()},-58400000)", arrayOf(kind, name, cat))
        db.execSQL("INSERT INTO search(docid, name, area) VALUES(${id * 4 + if (kind == "l") 2 else 3},?,'mercedes')",
            arrayOf(OfflineSearch.normalize(name)))
    }

    private fun search(q: String) = OfflineSearch.searchIn(db, OfflineSearch.parse(q), -34.6, -58.4, 10).map { it.name }

    @Test fun `hospital gives the nearest hospitals before the neighbourhoods called so`() {
        add("Hospital", "neighbourhood", 97.0, kind = "l")
        add("Hospital", "amenity=hospital", 400.0)
        add("Estacionamiento Hospital", "amenity=parking", 0.5)
        add("Fernández", "amenity=hospital", 3.0)
        add("Hospital Italiano", "amenity=hospital", 1.0)
        add("Zonal", "amenity=hospital", 80.0)
        db.execSQL("INSERT INTO street VALUES(1,'Acceso Hospital',1,NULL,-24000000,-65000000)")
        db.execSQL("INSERT INTO search(docid, name, area) VALUES(5,'acceso hospital','mercedes')")
        assertEquals(listOf("Hospital Italiano", "Fernández", "Estacionamiento Hospital", "Zonal", "Hospital", "Acceso Hospital", "Hospital"), search("hospital"))
    }

    @Test fun `a town still comes first when its name is only like a category`() {
        add("Campana", "city", 70.0, kind = "l")
        add("Camping del Río", "tourism=camp_site", 2.0)
        assertEquals("Campana", search("campana").first())
        assertEquals("Campana", search("camp").first())
    }
}
