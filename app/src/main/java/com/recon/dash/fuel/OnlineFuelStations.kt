package com.recon.dash.fuel

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import com.recon.dash.util.DebugLog
import com.recon.dash.util.Overpass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Petrol stations along a route from OpenStreetMap (Overpass), for the parts of a trip the offline
 * index doesn't cover: the downloaded region is Argentina only. Needs internet.
 */
object OnlineFuelStations {
    private const val TAG = "OnlineFuel"
    // Small boxes along the route: a corridor search is far slower on these servers.
    private const val BOX_M = 20_000.0
    private const val PAD_DEG = 0.008            // ~800 m; stationsAlong keeps 500 m
    private const val BOXES_PER_QUERY = 40
    /** Every station fetched so far, so a reroute during the trip finds them again without internet. */
    @Volatile var known: List<FuelStation> = emptyList()
        private set

    /** Null when the query failed (no internet, server busy). */
    suspend fun along(route: Route): List<FuelStation>? = withContext(Dispatchers.IO) {
        val found = ArrayList<FuelStation>()
        for (chunk in boxes(route).chunked(BOXES_PER_QUERY)) found += query(chunk) ?: return@withContext null
        val result = FuelPlan.merge(emptyList(), found)
        known = FuelPlan.merge(known, result)
        DebugLog.i(TAG) { "${result.size} stations near ${(route.totalMeters / 1000).toInt()} km of route" }
        result
    }

    /** south, west, north, east of each [BOX_M] stretch of the route. */
    internal fun boxes(route: Route): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        var box: DoubleArray? = null
        var end = BOX_M
        route.geometry.forEachIndexed { i, p ->
            val b = box ?: doubleArrayOf(p.lat, p.lng, p.lat, p.lng).also { box = it }
            b[0] = minOf(b[0], p.lat); b[1] = minOf(b[1], p.lng); b[2] = maxOf(b[2], p.lat); b[3] = maxOf(b[3], p.lng)
            if (route.cumulative[i] >= end || i == route.geometry.lastIndex) {
                out.add(doubleArrayOf(b[0] - PAD_DEG, b[1] - PAD_DEG, b[2] + PAD_DEG, b[3] + PAD_DEG))
                box = doubleArrayOf(p.lat, p.lng, p.lat, p.lng)   // the next box starts where this ends
                end = route.cumulative[i] + BOX_M
            }
        }
        return out
    }

    private suspend fun query(boxes: List<DoubleArray>): List<FuelStation>? {
        val q = "[out:json][timeout:60];(" + boxes.joinToString("") { b ->
            "nwr[\"amenity\"=\"fuel\"](%.4f,%.4f,%.4f,%.4f);".format(java.util.Locale.US, b[0], b[1], b[2], b[3])
        } + ");out center tags;"
        val json = Overpass.query(q) ?: return null
        return runCatching { parse(json) }.onFailure { DebugLog.w(TAG) { "bad answer: ${it.message}" } }.getOrNull()
    }

    internal fun parse(json: String): List<FuelStation> {
        val els = JSONObject(json).optJSONArray("elements") ?: return emptyList()
        return buildList {
            for (i in 0 until els.length()) {
                val e = els.getJSONObject(i)
                val tags = e.optJSONObject("tags") ?: JSONObject()
                val c = e.optJSONObject("center")
                val lat = c?.optDouble("lat") ?: e.optDouble("lat")
                val lon = c?.optDouble("lon") ?: e.optDouble("lon")
                if (lat.isNaN() || lon.isNaN()) continue
                val brand = tags.optString("brand")
                val name = tags.optString("name").ifBlank { brand }.ifBlank { tags.optString("operator") }
                // "GNC" alone sells compressed gas only: no use to a bike.
                if (FuelStations.isGasOnly(name)) continue
                add(FuelStation(name, GeoPoint(lat, lon)))
            }
        }
    }
}
