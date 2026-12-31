package com.recon.dash.fuel

import android.database.sqlite.SQLiteDatabase
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.search.OfflineSearch
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val AVENUE = Regex("^Avenida ")

/** A station with what the offline index knows about it. [oldName] is what it was called before changing flag: only to find it, never shown. */
data class StationInfo(
    val station: FuelStation,
    val brand: String? = null,
    val street: String? = null,
    val oldName: String? = null,
    /** "Locality, Partido, Provincia", as in the rest of the index. */
    val address: String = "",
) {
    /** [street] as it fits in a row: "Av. Rivadavia 840". */
    val shortStreet: String? get() = street?.replaceFirst(AVENUE, "Av. ")

    // Worked out only for the stations a search looks into, and once.
    internal val streetWords: List<String> by lazy(LazyThreadSafetyMode.PUBLICATION) { StationSearch.words(street.orEmpty()) }
    internal val words: List<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        StationSearch.words(listOfNotNull(station.name, brand, street, oldName, address).joinToString(" "))
    }
}

/** Every petrol station of the offline search index. The query walks the whole place table, so it
 *  runs once and the few thousand rows stay in memory. */
object FuelStations {
    /** What was read, and the connection it came from: a new map file is read through another one. */
    private class Loaded(val from: SQLiteDatabase, val stations: List<StationInfo>) {
        val plain = stations.map { it.station }
    }

    private val mutex = Mutex()
    private var cache: Loaded? = null

    /** Empty when the region's search index is not installed. */
    suspend fun all(): List<FuelStation> = loaded()?.plain.orEmpty()

    /** [all], with brand, street and area. */
    suspend fun known(): List<StationInfo> = loaded()?.stations.orEmpty()

    private suspend fun loaded(): Loaded? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val d = OfflineSearch.open() ?: return@withLock null
            cache?.takeIf { it.from === d } ?: load(d)?.also { cache = it }
        }
    }

    private fun load(d: SQLiteDatabase): Loaded? = runCatching { read(d) }
        .onFailure { DebugLog.w("FuelStations") { "load failed: ${it.message}" } }
        .getOrNull()?.takeIf { it.isNotEmpty() }?.let { Loaded(d, it) }

    /** The brand, street and old name come from the `fuel` table, which older indexes don't have. */
    internal fun read(d: SQLiteDatabase): List<StationInfo> {
        val detailed = OfflineSearch.hasFuelTable(d)
        val sql = "SELECT p.name, p.lat, p.lon, l.text, a.text" + (if (detailed) ", f.brand, f.street, f.old_name" else "") +
            " FROM place p LEFT JOIN label l ON l.id = p.locality_id LEFT JOIN label a ON a.id = p.admin_id" +
            (if (detailed) " LEFT JOIN fuel f ON f.place_id = p.id" else "") +
            " WHERE p.cat IN ('amenity=fuel','shop=fuel')"
        return d.rawQuery(sql, null).use { c ->
            fun text(i: Int): String? = if (i < c.columnCount) c.getString(i)?.trim()?.ifEmpty { null } else null
            buildList {
                while (c.moveToNext()) {
                    val name = c.getString(0).orEmpty()
                    if (isGasOnly(name)) continue
                    val brand = text(5)
                    add(StationInfo(
                        station = FuelStation(name, GeoPoint(c.getInt(1) / 1e6, c.getInt(2) / 1e6)),
                        brand = FuelBrands.of(brand) ?: brand ?: FuelBrands.of(name),
                        street = text(6),
                        oldName = text(7)?.replace(";", ", ")?.takeUnless { it.equals(name, ignoreCase = true) },
                        address = listOfNotNull(text(3), text(4)).joinToString(", "),
                    ))
                }
            }
        }
    }

    /** "GNC Lincoln" sells compressed gas, useless for a bike; "YPF GNC …" sells petrol too. */
    internal fun isGasOnly(name: String): Boolean {
        val n = name.lowercase()
        return GNC.containsMatchIn(n) && PETROL_BRANDS.none { it in n }
    }

    private val GNC = Regex("\\bgnc\\b")
    private val PETROL_BRANDS = listOf("ypf", "shell", "axion", "puma", "petrobras", "esso", "refinor", "gulf", "dapsa")
}
