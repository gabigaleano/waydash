package com.recon.dash.ui.history

import com.recon.dash.search.OfflineSearch
import java.util.concurrent.ConcurrentHashMap

/**
 * Names for a ride's start/end points. Rides only store coordinates (plus the destination name the
 * user picked), so the start is reverse-geocoded from the offline index: "Calle 1234 · Barrio".
 * Offline only (history must work without signal); cached per coordinate for the app's lifetime.
 */
object RidePlaces {
    private val cache = ConcurrentHashMap<String, String>()

    suspend fun nameFor(lat: Double, lng: Double): String? {
        if (lat == 0.0 && lng == 0.0) return null
        val key = "%.5f,%.5f".format(java.util.Locale.ROOT, lat, lng)
        cache[key]?.let { return it.ifEmpty { null } }
        val r = OfflineSearch.reverse(lat, lng)
        val text = r?.let { res ->
            val area = res.address.substringBefore(',').trim()
            if (area.isNotEmpty() && !res.name.contains(area, ignoreCase = true)) "${res.name} · $area" else res.name
        }
        cache[key] = text ?: ""
        return text
    }
}
