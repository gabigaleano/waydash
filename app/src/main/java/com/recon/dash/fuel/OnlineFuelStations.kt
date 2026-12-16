package com.recon.dash.fuel

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Petrol stations along a route from OpenStreetMap (Overpass), for the parts of a trip the offline
 * index doesn't cover: the downloaded region is Argentina only. Needs internet.
 */
object OnlineFuelStations {
    private const val TAG = "OnlineFuel"
    /** Public servers, tried in turn: they are often busy, and then answer with an error. */
    private val SERVERS = listOf(
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
        "https://overpass-api.de/api/interpreter",
    )
    private const val UA = "ReconDash/1.0 (motorcycle-nav; single user)"
    // Small boxes along the route: a corridor search is far slower on these servers.
    private const val BOX_M = 20_000.0
    private const val PAD_DEG = 0.008            // ~800 m; stationsAlong keeps 500 m
    private const val BOXES_PER_QUERY = 40
    /** Busy servers ask to retry later, waiting longer each time. */
    private val RETRY_WAIT_MS = longArrayOf(0, 10_000, 30_000)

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
        for ((round, wait) in RETRY_WAIT_MS.withIndex()) {
        if (wait > 0) kotlinx.coroutines.delay(wait)
        for (server in SERVERS) {
            runCatching {
                val conn = (URL(server).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    connectTimeout = 10_000
                    readTimeout = 70_000
                }
                conn.outputStream.use { it.write(("data=" + URLEncoder.encode(q, "UTF-8")).toByteArray()) }
                if (conn.responseCode != 200) {
                    val why = conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                    error("HTTP ${conn.responseCode} ${why.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").take(200)}")
                }
                val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                conn.disconnect()
                // A busy server may answer 200 with an HTML error page.
                if (!body.trimStart().startsWith("{")) error("not JSON")
                return parse(body)
            }.onFailure { DebugLog.w(TAG) { "${URL(server).host} (try ${round + 1}): ${it.message}" } }
        }
        }
        return null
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
