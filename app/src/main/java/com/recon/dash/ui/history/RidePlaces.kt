package com.recon.dash.ui.history

import com.recon.dash.R
import android.content.Context

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.data.RideRecord
import com.recon.dash.search.AreaFormat
import com.recon.dash.search.OfflineSearch
import java.util.concurrent.ConcurrentHashMap

/** A ride end point: the street / place [name], its partido ([short]) and "Barrio · Localidad, Provincia" ([full]). */
data class RidePlace(val name: String?, val short: String?, val full: String?) {
    /** "Gobernador Ugarte 3476, Lanús" for the history card. */
    fun cardLine(): String? = when {
        name == null -> short
        short == null || name.contains(short, ignoreCase = true) -> name
        else -> "$name, $short"
    }
}

/** Where a ride began and really ended, and where "Navigate Again" goes. */
data class RideEnds(
    val start: RidePlace?,
    val end: RidePlace?,
    /** The destination the rider picked, when the ride ended somewhere else. */
    val missedDestination: String?,
    val again: GeoPoint,
    val againName: String,
)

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
        val place = r?.let { RidePlace(it.name, AreaFormat.short(it.address),
            OfflineSearch.areaLine(it.address, lat, lng) ?: AreaFormat.full(it.address).ifBlank { null }) }
        cache[key] = place ?: NONE
        return place
    }

    /** Ends up to this far from the destination count as having reached it (parking, one-ways). */
    private const val REACHED_M = 300.0

    suspend fun forRide(ride: RideRecord, context: Context): RideEnds {
        val stop = GeoPoint(ride.endLat, ride.endLng)
        val start = lookup(ride.startLat, ride.startLng)
        val stopPlace = lookup(stop.lat, stop.lng)
        val chosen = ride.destinationName.ifBlank { null }
        val chosenAt = if (ride.destLat != null && ride.destLng != null) GeoPoint(ride.destLat, ride.destLng)
            else chosen?.let { findAddress(it, stop) }
        val missed = chosen != null && chosenAt != null && meters(chosenAt, stop) > REACHED_M
        return RideEnds(
            start = start,
            end = when {
                missed -> stopPlace ?: RidePlace(context.getString(R.string.history_unknown_place), null, null)
                chosen != null -> RidePlace(chosen, stopPlace?.short, stopPlace?.full)
                else -> stopPlace
            },
            missedDestination = chosen.takeIf { missed },
            again = chosenAt ?: stop,
            // Without the destination's position the ride's end is all there is: name it as such.
            againName = (if (chosenAt != null) chosen else stopPlace?.cardLine() ?: chosen) ?: context.getString(R.string.history_ride_end),
        )
    }

    /**
     * Rides saved before v8 only have the destination's name. Only street addresses are looked up:
     * a saved place ("Casa") or a chain could match somewhere else. The match nearest to the ride's
     * end wins, so a street name repeated in another town doesn't count as a missed destination.
     */
    private suspend fun findAddress(name: String, near: GeoPoint): GeoPoint? {
        val address = name.substringBefore(',').trim()
        if (address.substringAfterLast(' ').toIntOrNull() == null) return null
        val wanted = OfflineSearch.normalize(address)
        return OfflineSearch.search(address, near.lat, near.lng)
            .filter { OfflineSearch.normalize(it.name) == wanted }
            .map { it.location }
            .minByOrNull { meters(it, near) }
    }

    private fun meters(a: GeoPoint, b: GeoPoint): Float {
        val out = FloatArray(1)
        android.location.Location.distanceBetween(a.lat, a.lng, b.lat, b.lng, out)
        return out[0]
    }
}
