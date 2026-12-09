package com.recon.dash.ui.history

import com.recon.dash.search.AreaFormat
import com.recon.dash.search.OfflineSearch
import java.util.concurrent.ConcurrentHashMap

/** A ride end point: the street / place [name], its partido ([short]) and the full area line. */
data class RidePlace(val name: String?, val short: String?, val full: String?) {
    /** "Gobernador Ugarte 3476, Lanús" for the history card. */
    fun cardLine(): String? = when {
        name == null -> short
        short == null || name.contains(short, ignoreCase = true) -> name
        else -> "$name, $short"
    }
}

/**
 * Names for a ride's start/end points. Rides only store coordinates (plus the destination name the
 * user picked), so they are reverse-geocoded from the offline index. Offline only (history must
 * work without signal); cached per coordinate for the app's lifetime.
 */
object RidePlaces {
    private val cache = ConcurrentHashMap<String, RidePlace>()
    private val NONE = RidePlace(null, null, null)

    suspend fun lookup(lat: Double, lng: Double): RidePlace? {
        if (lat == 0.0 && lng == 0.0) return null
        val key = "%.5f,%.5f".format(java.util.Locale.ROOT, lat, lng)
        cache[key]?.let { return it.takeIf { p -> p !== NONE } }
        val r = OfflineSearch.reverse(lat, lng)
        val place = r?.let { RidePlace(it.name, AreaFormat.short(it.address), AreaFormat.full(it.address).ifBlank { null }) }
        cache[key] = place ?: NONE
        return place
    }

    /** Start point, and the destination with the name the user picked kept as its title. */
    suspend fun forRide(startLat: Double, startLng: Double, endLat: Double, endLng: Double,
                        destinationName: String): Pair<RidePlace?, RidePlace?> {
        val start = lookup(startLat, startLng)
        val endArea = lookup(endLat, endLng)
        val end = when {
            destinationName.isNotBlank() -> RidePlace(destinationName, endArea?.short, endArea?.full)
            else -> endArea
        }
        return start to end
    }
}
