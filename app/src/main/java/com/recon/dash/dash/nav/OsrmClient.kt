package com.recon.dash.dash.nav

import com.recon.dash.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Online routing fallback via OSRM public demo server.
 * Used when no on-device Valhalla routing tiles are installed.
 * Requires internet at route-planning time; the resulting route
 * is cached locally for offline use during the ride.
 */
object OsrmClient {
    private const val TAG = "OsrmClient"
    private const val BASE = "https://router.project-osrm.org/route/v1/driving"
    private const val TABLE = "https://router.project-osrm.org/table/v1/driving"
    private const val UA = "Waydash/1.0 (Android; motorcycle-nav)"

    /** @param fromHeading rider's travel heading (degrees) at [from]; [via] places to pass through, in order;
     *  see [Router.route]. */
    suspend fun route(from: GeoPoint, to: GeoPoint, fromHeading: Float? = null, via: List<Via> = emptyList()): RouterResult = withContext(Dispatchers.IO) {
        // OSRM `bearings`: one "{bearing},{range}" per coordinate; empty = unconstrained (destination).
        val bearings = bearings(fromHeading, via)
        // waypoints=0;last keeps one leg, so the stops are passed without an "arrive" there.
        val stop = via.joinToString("") { "${it.at.lng},${it.at.lat};" }
        val mode = if (via.isNotEmpty()) "&waypoints=0;${via.size + 1}" else "&alternatives=true"
        val url = "$BASE/${from.lng},${from.lat};$stop${to.lng},${to.lat}" +
                "?overview=full&geometries=polyline&steps=true" + mode + bearings
        try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", UA)
                connectTimeout = 10_000
                readTimeout = 10_000
            }
            val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            conn.disconnect()
            parse(body)
        } catch (e: Exception) {
            DebugLog.w(TAG) { "OSRM route failed: ${e.message}" }
            RouterResult.Failure(RouterError.RoutingFailed(e))
        }
    }

    /** Metres by road from [from] to each of [to], in one request; null where it knows no way, or doesn't answer. */
    suspend fun distances(from: GeoPoint, to: List<GeoPoint>): List<Double?> = withContext(Dispatchers.IO) {
        val places = (listOf(from) + to).joinToString(";") { "${it.lng},${it.lat}" }
        try {
            val conn = (URL("$TABLE/$places?sources=0&annotations=distance").openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", UA)
                connectTimeout = 10_000
                readTimeout = 10_000
            }
            val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            conn.disconnect()
            parseDistances(body, to.size)
        } catch (e: Exception) {
            DebugLog.w(TAG) { "OSRM distances failed: ${e.message}" }
            to.map { null }
        }
    }

    /** A place it had to move further than [OFF_GRAPH_GAP_M] to reach a road has no distance to show. */
    internal fun parseDistances(json: String, count: Int): List<Double?> {
        val root = JSONObject(json)
        val row = root.optJSONArray("distances")?.optJSONArray(0)
        val moved = root.optJSONArray("destinations")
        // The first one is the origin itself.
        return (1..count).map { i ->
            if (row == null || row.isNull(i) || (moved?.optJSONObject(i)?.optDouble("distance", 0.0) ?: 0.0) > OFF_GRAPH_GAP_M) null
            else row.optDouble(i).takeIf { it.isFinite() }
        }
    }

    internal fun bearings(fromHeading: Float?, via: List<Via>): String {
        val all = listOf(fromHeading?.toInt()) + via.map { it.bearing } + null
        if (all.all { it == null }) return ""
        return "&bearings=" + all.joinToString(";") { b -> b?.let { "${((it % 360) + 360) % 360},45" }.orEmpty() }
    }

    internal fun parse(json: String): RouterResult {
        val root = JSONObject(json)
        if (root.optString("code") != "Ok") {
            return RouterResult.Failure(
                RouterError.NoRouteFound(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.0))
            )
        }
        val routesArr = root.optJSONArray("routes")
        if (routesArr == null || routesArr.length() == 0) {
            return RouterResult.Failure(
                RouterError.NoRouteFound(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.0))
            )
        }

        val allRoutes = ArrayList<Route>()
        for (ri in 0 until routesArr.length()) {
            val r = routesArr.getJSONObject(ri)
            // OSRM geometry is precision-5; native decode with Kotlin fallback.
            val geometry = com.recon.dash.util.NativeGeo.decode(r.getString("geometry"), precision = 5)
            if (geometry.size < 2) continue

            val cum = DoubleArray(geometry.size)
            for (i in 1 until geometry.size) {
                cum[i] = cum[i - 1] + GeoPoint.distMeters(geometry[i - 1], geometry[i])
            }

            val maneuvers = ArrayList<Maneuver>()
            // OSRM's times are free-flow, like Valhalla's: 0.64 of Google's in the city, 1.06 corrected.
            var seconds = 0.0
            val startSeconds = ArrayList<Double>()
            val legs = r.optJSONArray("legs")
            if (legs != null) {
                for (li in 0 until legs.length()) {
                    val steps = legs.getJSONObject(li).optJSONArray("steps") ?: continue
                    for (si in 0 until steps.length()) {
                        val step = steps.getJSONObject(si)
                        val start = seconds
                        seconds += EtaModel.segmentSeconds(step.optDouble("distance", 0.0), step.optDouble("duration", 0.0))
                        val man = step.optJSONObject("maneuver") ?: continue
                        val loc = man.optJSONArray("location") ?: continue
                        val p = GeoPoint(loc.getDouble(1), loc.getDouble(0))
                        val type = ManeuverType.fromOsrm(man.optString("type"), man.optString("modifier"))
                        val name = step.optString("name").ifBlank { "road" }
                        startSeconds.add(start)
                        maneuvers.add(
                            Maneuver(
                                type = type,
                                instruction = buildInstruction(type, name),
                                location = p,
                                cumulativeMeters = nearestCum(p, geometry, cum),
                                sign = step.optString("name").ifBlank { step.optString("ref") }
                                    .ifBlank { step.optString("destinations").substringBefore(':').substringBefore(',') },
                                isExit = man.optString("type") == "off ramp",
                            )
                        )
                    }
                }
            }

            allRoutes.add(Route(
                geometry = geometry,
                maneuvers = maneuvers,
                totalMeters = r.optDouble("distance", cum.last()),
                totalSeconds = if (seconds > 0) seconds else r.optDouble("duration", 0.0),
                cumulative = cum,
                maneuverStartSeconds = if (seconds > 0) startSeconds.toDoubleArray() else DoubleArray(0),
            ))
        }

        if (allRoutes.isEmpty()) {
            return RouterResult.Failure(
                RouterError.NoRouteFound(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.0))
            )
        }

        return RouterResult.Success(
            route = allRoutes.first(),
            alternatives = allRoutes.drop(1),
        )
    }

    private fun buildInstruction(type: ManeuverType, road: String): String =
        if (java.util.Locale.getDefault().language == "es") buildInstructionEs(type, road) else buildInstructionEn(type, road)

    /** Spanish (neutral) instruction text, matching the app language. */
    private fun buildInstructionEs(type: ManeuverType, road: String): String = when (type) {
        ManeuverType.DEPART -> "Salga por $road"
        ManeuverType.ARRIVE -> "Llegó a su destino"
        ManeuverType.TURN_LEFT -> "Gire a la izquierda en $road"
        ManeuverType.TURN_RIGHT -> "Gire a la derecha en $road"
        ManeuverType.SLIGHT_LEFT -> "Gire levemente a la izquierda en $road"
        ManeuverType.SLIGHT_RIGHT -> "Gire levemente a la derecha en $road"
        ManeuverType.KEEP_LEFT -> "Manténgase a la izquierda en $road"
        ManeuverType.KEEP_RIGHT -> "Manténgase a la derecha en $road"
        ManeuverType.MERGE_LEFT -> "Incorpórese por la izquierda en $road"
        ManeuverType.MERGE_RIGHT -> "Incorpórese por la derecha en $road"
        ManeuverType.FERRY -> "Tome el ferry"
        ManeuverType.SHARP_LEFT -> "Gire cerrado a la izquierda en $road"
        ManeuverType.SHARP_RIGHT -> "Gire cerrado a la derecha en $road"
        ManeuverType.UTURN -> "Dé la vuelta en U"
        ManeuverType.ROUNDABOUT -> "En la rotonda, tome $road"
        ManeuverType.CONTINUE -> "Siga por $road"
    }

    private fun buildInstructionEn(type: ManeuverType, road: String): String = when (type) {
        ManeuverType.DEPART -> "Head out on $road"
        ManeuverType.ARRIVE -> "Arrive at destination"
        ManeuverType.TURN_LEFT -> "Turn left onto $road"
        ManeuverType.TURN_RIGHT -> "Turn right onto $road"
        ManeuverType.SLIGHT_LEFT -> "Slight left onto $road"
        ManeuverType.SLIGHT_RIGHT -> "Slight right onto $road"
        ManeuverType.KEEP_LEFT -> "Keep left onto $road"
        ManeuverType.KEEP_RIGHT -> "Keep right onto $road"
        ManeuverType.MERGE_LEFT -> "Merge left onto $road"
        ManeuverType.MERGE_RIGHT -> "Merge right onto $road"
        ManeuverType.FERRY -> "Take the ferry"
        ManeuverType.SHARP_LEFT -> "Sharp left onto $road"
        ManeuverType.SHARP_RIGHT -> "Sharp right onto $road"
        ManeuverType.UTURN -> "Make a U-turn"
        ManeuverType.ROUNDABOUT -> "At the roundabout, take $road"
        ManeuverType.CONTINUE -> "Continue on $road"
    }

    private fun nearestCum(p: GeoPoint, geom: List<GeoPoint>, cum: DoubleArray): Double {
        var best = 0.0
        var bestD = Double.MAX_VALUE
        for (i in geom.indices) {
            val d = GeoPoint.distMeters(p, geom[i])
            if (d < bestD) { bestD = d; best = cum[i] }
        }
        return best
    }
}
