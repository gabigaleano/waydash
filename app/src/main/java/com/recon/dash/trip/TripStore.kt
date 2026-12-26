package com.recon.dash.trip

import android.content.Context
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.PolylineCodec
import com.recon.dash.dash.nav.RouteOptions
import com.recon.dash.fuel.FuelStation
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** A trip under way: where to, the stops still ahead, how to ride there, and when it was last saved. */
data class SavedTrip(
    val destName: String,
    val destination: GeoPoint,
    val stops: List<TripStop>,
    val savedAtMs: Long,
    val options: RouteOptions = RouteOptions(),
    /** Line of the route followed when it isn't the router's first choice ([encodeShape]). */
    val chosenShape: String? = null,
    /** The rider picked it, not the app. */
    val chosenByRider: Boolean = false,
)

/**
 * Keeps the trip under way on disk, so it survives the app being closed (swiped away, killed by
 * Android, phone restarted): on the next start Home offers to continue it. Saved while navigating,
 * forgotten once the rider ends the trip or arrives.
 */
@Singleton
class TripStore @Inject constructor(@ApplicationContext context: Context) {

    companion object {
        private const val PREFS = "trip_store"
        private const val KEY = "trip"
        /** Older than this, it is not the same trip any more. */
        const val MAX_AGE_MS = 24 * 60 * 60_000L

        internal fun encode(t: SavedTrip): String = JSONObject()
            .put("name", t.destName)
            .put("lat", t.destination.lat)
            .put("lng", t.destination.lng)
            .put("at", t.savedAtMs)
            .put("options", t.options.encode())
            .put("chosen", t.chosenShape) // left out when null
            .put("byRider", t.chosenByRider)
            .put("stops", JSONArray().apply {
                t.stops.forEach { s ->
                    put(JSONObject().put("name", s.name).put("lat", s.location.lat).put("lng", s.location.lng)
                        .put("fuel", s.isFuel))
                }
            })
            .toString()

        internal fun decode(json: String): SavedTrip? = runCatching {
            val o = JSONObject(json)
            val arr = o.optJSONArray("stops") ?: JSONArray()
            val stops = (0 until arr.length()).map { i ->
                val s = arr.getJSONObject(i)
                val at = GeoPoint(s.getDouble("lat"), s.getDouble("lng"))
                val name = s.optString("name")
                if (s.optBoolean("fuel")) TripStop.fuel(FuelStation(name, at)) else TripStop(name, at)
            }
            SavedTrip(o.getString("name"), GeoPoint(o.getDouble("lat"), o.getDouble("lng")), stops, o.getLong("at"),
                RouteOptions.decode(o.optString("options")),
                o.optString("chosen").ifEmpty { null }, o.optBoolean("byRider"))
        }.getOrNull()

        /** Six decimals, like the router's own: decoded, the points are again the very ones of its routes. */
        fun encodeShape(line: List<GeoPoint>): String = PolylineCodec.encode(line, precision = 6)
        fun decodeShape(shape: String): List<GeoPoint> = com.recon.dash.util.NativeGeo.decode(shape, precision = 6)

        /** [t] if it is still worth offering at [nowMs]. */
        internal fun fresh(t: SavedTrip?, nowMs: Long): SavedTrip? =
            t?.takeIf { nowMs - it.savedAtMs in 0..MAX_AGE_MS }
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _trip = MutableStateFlow(fresh(prefs.getString(KEY, null)?.let(::decode), System.currentTimeMillis()))
    /** The trip that can be continued, null when there is none. */
    val trip = _trip.asStateFlow()

    fun save(
        destName: String, destination: GeoPoint, stops: List<TripStop>, options: RouteOptions,
        chosenShape: String?, chosenByRider: Boolean,
    ) {
        val t = SavedTrip(destName, destination, stops, System.currentTimeMillis(), options, chosenShape, chosenByRider)
        prefs.edit().putString(KEY, encode(t)).apply()
        _trip.value = t
    }

    fun clear() {
        prefs.edit().remove(KEY).apply()
        _trip.value = null
    }
}
