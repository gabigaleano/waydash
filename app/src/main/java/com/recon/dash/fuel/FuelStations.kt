package com.recon.dash.fuel

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.search.OfflineSearch
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Every petrol station of the offline search index. The query walks the whole place table, so it
 *  runs once and the few thousand rows stay in memory. */
object FuelStations {
    private val mutex = Mutex()
    private var cache: List<FuelStation>? = null

    /** Empty when the region's search index is not installed. */
    suspend fun all(): List<FuelStation> = withContext(Dispatchers.IO) {
        mutex.withLock {
            cache ?: load().also { if (it.isNotEmpty()) cache = it }
        }
    }

    private fun load(): List<FuelStation> = runCatching {
        val d = OfflineSearch.open() ?: return@runCatching emptyList()
        d.rawQuery("SELECT name, lat, lon FROM place WHERE cat IN ('amenity=fuel','shop=fuel')", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val name = c.getString(0).orEmpty()
                    if (!isGasOnly(name)) add(FuelStation(name, GeoPoint(c.getInt(1) / 1e6, c.getInt(2) / 1e6)))
                }
            }
        }
    }.onFailure { DebugLog.w("FuelStations") { "load failed: ${it.message}" } }.getOrDefault(emptyList())

    /** "GNC Lincoln" sells compressed gas, useless for a bike; "YPF GNC …" sells petrol too. */
    internal fun isGasOnly(name: String): Boolean {
        val n = name.lowercase()
        return Regex("\\bgnc\\b").containsMatchIn(n) && PETROL_BRANDS.none { it in n }
    }

    private val PETROL_BRANDS = listOf("ypf", "shell", "axion", "puma", "petrobras", "esso", "refinor", "gulf", "dapsa")
}
