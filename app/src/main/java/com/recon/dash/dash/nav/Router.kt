package com.recon.dash.dash.nav

import android.content.Context
import com.recon.dash.util.DebugLog
import com.valhalla.valhalla.ValhallaConfig
import com.valhalla.valhalla.ValhallaActor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File

sealed class RouterError {
    data class GraphNotLoaded(val message: String) : RouterError()
    data class NoRouteFound(val from: GeoPoint, val to: GeoPoint) : RouterError()
    data class RoutingFailed(val cause: Throwable) : RouterError()
    /**
     * The offline graph routed, but the route starts or ends far from the requested points: the
     * origin or destination is outside the downloaded region (e.g. a trip into Chile), and Valhalla
     * snapped it to the nearest road it knows, at the border. Callers try online routing first and
     * use [offline] only when online routing isn't possible either AND [usableOffline].
     * The same goes for a stop on the way ([stopGapMeters]) that the graph doesn't reach.
     */
    data class OffGraph(
        val offline: RouterResult.Success,
        val startGapMeters: Double,
        val endGapMeters: Double,
        val stopGapMeters: Double = 0.0,
    ) : RouterError() {
        /** Starts at the rider and goes through every stop, only the destination is past the
         *  region: riding towards the border. A route that starts tens of km from the rider, or
         *  skips a stop, is useless. */
        val usableOffline: Boolean get() = startGapMeters <= OFF_GRAPH_GAP_M && stopGapMeters <= OFF_GRAPH_GAP_M
    }
}

/** How far a route's ends may land from the requested points before we treat it as [RouterError.OffGraph]. */
internal const val OFF_GRAPH_GAP_M = 2_000.0

/** Distance from the route's start to [from] and from its end to [to], in metres. */
internal fun endpointGapsMeters(route: Route, from: GeoPoint, to: GeoPoint): Pair<Double, Double> {
    val first = route.geometry.firstOrNull() ?: return Double.MAX_VALUE to Double.MAX_VALUE
    return GeoPoint.distMeters(first, from) to GeoPoint.distMeters(route.geometry.last(), to)
}

sealed class RouterResult {
    data class Success(val route: Route, val alternatives: List<Route> = emptyList()) : RouterResult()
    data class Failure(val error: RouterError) : RouterResult()
}

/**
 * Ride mode — a preset of Valhalla motorcycle-costing values. Valhalla has no named "modes"; it's
 * one `motorcycle` costing shaped by 0..1 preference knobs. These presets pick sensible bundles:
 *   use_highways    0=avoid .. 1=prefer   (0.5 = neutral)
 *   use_distance    0=only time counts .. 1=only distance. Not Valhalla's `shortest`, nor 1: both
 *                   drop the toll penalty, and `shortest` also takes any dirt road that saves metres.
 *   use_curvature   0.5=neutral .. 1=prefer winding roads
 * Unpaved roads are the rider's own choice in every mode: [RouteOptions.allowGravel].
 * In every mode the `motorcycle` costing still honors OSM access tags, so it won't route onto a
 * road tagged motorcycle=no (e.g. a bike-banned expressway) regardless of preset.
 */
enum class RideMode(
    val label: String,
    val useHighways: Double,
    val useDistance: Double = 0.0,
    val useCurvature: Double = 0.5,
) {
    FASTEST("Fastest", useHighways = 0.9),
    BALANCED("Balanced", useHighways = 0.5),
    AVOID_HIGHWAYS("Avoid highways", useHighways = 0.1),
    EXPLORE("Explore", useHighways = 0.5, useCurvature = 0.9),
    SHORTEST("Shortest", useHighways = 0.5, useDistance = 0.9),
}

data class RouteOptions(
    val mode: RideMode = RideMode.BALANCED,
    val avoidTolls: Boolean = false,
    /** Unpaved roads count like any other. Off, they are taken only when there is hardly another way. */
    val allowGravel: Boolean = false,
    val avoidFerries: Boolean = false,
    val alternativeRoutes: Boolean = true,
) {
    /** The rider asked for nothing that takes the route away from the quickest one. */
    val isPlain: Boolean get() = (mode == RideMode.FASTEST || mode == RideMode.BALANCED) && !avoidTolls && !allowGravel

    /** What the rider chose, as "EXPLORE-notolls-gravel": for the saved trip and the navigation's address. */
    fun encode(): String =
        listOfNotNull(mode.name, NO_TOLLS.takeIf { avoidTolls }, GRAVEL.takeIf { allowGravel }).joinToString("-")

    companion object {
        private const val NO_TOLLS = "notolls"
        private const val GRAVEL = "gravel"

        /** Anything missing or unknown is left at its default. */
        fun decode(s: String?): RouteOptions {
            val parts = s.orEmpty().split('-')
            return RouteOptions(
                mode = RideMode.entries.firstOrNull { it.name in parts } ?: RideMode.BALANCED,
                avoidTolls = NO_TOLLS in parts,
                allowGravel = GRAVEL in parts,
            )
        }
    }
}

/**
 * On-device routing via Valhalla. Fully offline once the tile extract is loaded.
 *
 * Tiles are pre-built from OSM data on a server (gisops/valhalla Docker image),
 * packaged as valhalla_tiles.tar, and downloaded to the device. The Valhalla
 * C++ engine (via valhalla-mobile) computes routes locally from the tar.
 *
 * Uses the motorcycle costing model. Toll/highway avoidance is applied at
 * query time via costing_options (no graph rebuild needed).
 */
class Router(private val context: Context) {

    companion object {
        private const val TAG = "Router"
        // Origin edge-matching tolerance around the rider's heading on reroutes (Valhalla default 60).
        private const val HEADING_TOLERANCE_DEG = 45
        private const val TILES_DIR_NAME = "valhalla"
        // The ONE pre-assembled all-India tar the .so routes from (tile_extract, mmap'd). The loose
        // tile_dir path crashes the mobile .so; a proper tar works.
        private const val TILE_EXTRACT_NAME = "valhalla_tiles.tar"
        private const val ROUTE_TIMEOUT_MS = 8_000L
        // Seconds a toll booth "costs" when avoiding tolls. use_tolls = 0 alone still went through
        // one in 8 of 11 trips; 3600 did too with curves on. SHORTEST counts only a tenth of it.
        private const val AVOID_TOLL_BOOTH_PENALTY_S = 36_000
        // Above this, curves win over asphalt: long dirt detours when gravel is allowed.
        private const val MAX_CURVATURE_WITH_GRAVEL = 0.8

        /** The app's language, which the rider can set apart from the phone's: the voice speaks it. */
        internal fun appLanguage(context: Context): String =
            (context.resources.configuration.locales[0] ?: java.util.Locale.getDefault()).language

        /** Pure request builder (JVM-testable). */
        internal fun buildRequest(
            from: GeoPoint, to: GeoPoint, options: RouteOptions, fromHeading: Float?, via: List<Via> = emptyList(),
            language: String = java.util.Locale.getDefault().language, turnPenaltyS: Int? = null,
        ): String {
            val root = JSONObject()
            val locations = org.json.JSONArray()
            val origin = JSONObject().put("lat", from.lat).put("lon", from.lng)
            if (fromHeading != null) {
                // Only match road edges running within ±HEADING_TOLERANCE of the rider's travel direction.
                origin.put("heading", ((fromHeading.toInt() % 360) + 360) % 360)
                origin.put("heading_tolerance", HEADING_TOLERANCE_DEG)
            }
            locations.put(origin)
            // "via": passes there, may turn around, but no separate leg, so no "arrived" halfway.
            // "through", for a point of the road only, may not turn around either.
            via.forEach {
                val place = JSONObject().put("lat", it.at.lat).put("lon", it.at.lng)
                if (it.bearing == null) place.put("type", "via")
                else place.put("type", "through").put("heading", it.bearing).put("heading_tolerance", HEADING_TOLERANCE_DEG)
                locations.put(place)
            }
            locations.put(JSONObject().put("lat", to.lat).put("lon", to.lng))
            root.put("locations", locations)
            root.put("costing", "motorcycle")
            root.put("costing_options", costingOptions(options, turnPenaltyS))

            root.put("units", "kilometers")
            // Turn instructions (shown and spoken) in the app language, Spanish or English.
            root.put("language", if (language == "es") "es-ES" else "en-US")
            if (options.alternativeRoutes && via.isEmpty()) root.put("alternates", 2)
            return root.toString()
        }

        /** Asks how far each of [to] is, by the roads [buildRequest] would take. */
        internal fun buildMatrixRequest(from: GeoPoint, to: List<GeoPoint>, options: RouteOptions): String {
            // No road that near: the place is past the map, and its distance would be the border's.
            fun place(p: GeoPoint) = JSONObject().put("lat", p.lat).put("lon", p.lng).put("search_cutoff", OFF_GRAPH_GAP_M.toInt())
            return JSONObject()
                .put("sources", org.json.JSONArray().put(place(from)))
                .put("targets", org.json.JSONArray().apply { to.forEach { put(place(it)) } })
                .put("costing", "motorcycle")
                .put("costing_options", costingOptions(options, null))
                .put("units", "kilometers")
                .toString()
        }

        /** Metres to each of the [count] places asked for; null for all when the engine refused. */
        internal fun parseMatrix(json: String, count: Int): List<Double?>? {
            val row = runCatching { JSONObject(json).optJSONArray("sources_to_targets")?.optJSONArray(0) }.getOrNull() ?: return null
            val found = arrayOfNulls<Double>(count)
            for (i in 0 until row.length()) {
                val cell = row.optJSONObject(i) ?: continue
                val at = cell.optInt("to_index", i)
                if (at in found.indices && !cell.isNull("distance")) found[at] = cell.getDouble("distance") * 1000
            }
            return found.toList()
        }

        private fun costingOptions(options: RouteOptions, turnPenaltyS: Int?): JSONObject {
            val moto = JSONObject()
            val mode = options.mode
            moto.put("use_tolls", if (options.avoidTolls) 0.0 else 0.5)
            if (options.avoidTolls) moto.put("toll_booth_penalty", AVOID_TOLL_BOOTH_PENALTY_S)
            moto.put("use_highways", mode.useHighways)
            // 0 avoids unpaved roads strongly, 0.5 is indifferent to them.
            moto.put("use_trails", if (options.allowGravel) 0.5 else 0.0)
            if (mode.useDistance > 0.0) moto.put("use_distance", mode.useDistance)
            if (mode.useCurvature != 0.5) {
                moto.put("use_curvature", if (options.allowGravel) minOf(mode.useCurvature, MAX_CURVATURE_WITH_GRAVEL) else mode.useCurvature)
            }
            moto.put("use_ferry", if (options.avoidFerries) 0.0 else 0.5)
            // Weighs each change of street in the choice only; the times shown leave it out.
            if (turnPenaltyS != null) moto.put("maneuver_penalty", turnPenaltyS)
            return JSONObject().put("motorcycle", moto)
        }
    }

    private var engine: ValhallaActor? = null
    private val mutex = Mutex()
    @Volatile var isReady = false
        private set

    val tilesDir: File
        get() = File(context.filesDir, TILES_DIR_NAME)

    /** The all-India routable extract the .so reads (filesDir/valhalla/valhalla_tiles.tar). */
    val tileExtractFile: File
        get() = File(tilesDir, TILE_EXTRACT_NAME)

    /** True when the routable extract exists (assembled from installed packs). */
    fun graphExists(): Boolean = tileExtractFile.exists() && tileExtractFile.length() > 0

    /**
     * Reload the graph after packs are added/removed and the extract has been rebuilt. A fresh
     * ValhallaActor re-mmaps the new tar. Safe to call repeatedly.
     */
    suspend fun reload(): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock { isReady = false; engine?.close(); engine = null }
        load()
    }

    suspend fun load(): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (isReady) return@withContext Result.success(Unit)

            if (!graphExists()) {
                val msg = "Routing extract not found at ${tileExtractFile.absolutePath}"
                DebugLog.w(TAG) { msg }
                return@withContext Result.failure(IllegalStateException(msg))
            }

            try {
                val configPath = ValhallaConfig.write(context, tileExtractFile.absolutePath)
                engine = ValhallaActor(configPath)
                isReady = true
                DebugLog.i(TAG) { "Valhalla loaded from extract ${tileExtractFile.absolutePath} (${tileExtractFile.length()/1024/1024}MB)" }
                Result.success(Unit)
            } catch (e: Exception) {
                DebugLog.e(TAG, { "Failed to load tiles: ${e.message}" }, e)
                Result.failure(e)
            }
        }
    }

    /**
     * @param fromHeading the rider's travel heading (degrees) at [from], or null when stationary /
     *                    unknown. Pass it on reroutes: without it Valhalla may snap the origin to
     *                    the opposite direction of the road and start the new route with a U-turn,
     *                    which the rider rides away from → off-route again → reroute loop.
     * @param via places to pass through on the way, in order (stops, and points of a road to keep to).
     * @param turnPenaltyS seconds a change of street counts for, to get a route with fewer turns.
     */
    suspend fun route(
        from: GeoPoint,
        to: GeoPoint,
        options: RouteOptions = RouteOptions(),
        fromHeading: Float? = null,
        via: List<Via> = emptyList(),
        turnPenaltyS: Int? = null,
    ): RouterResult = withContext(Dispatchers.IO) {
        val eng = engine
        if (eng == null || !isReady) {
            return@withContext RouterResult.Failure(
                RouterError.GraphNotLoaded("Valhalla not loaded — call load() first")
            )
        }

        try {
            val requestJson = buildRequest(from, to, options, fromHeading, via, appLanguage(context), turnPenaltyS)
            // The native route() call is blocking and cannot be interrupted. We run it in a child
            // coroutine and abandon it via withTimeoutOrNull: the caller is freed after the timeout
            // (no request pile-up), though the orphaned native thread runs to completion in the
            // background. ROUTE_TIMEOUT_MS is generous — on-device Valhalla is normally sub-second.
            val rawResponse = coroutineScope {
                val deferred = async(Dispatchers.IO) { eng.route(requestJson) }
                withTimeoutOrNull(ROUTE_TIMEOUT_MS) { deferred.await() }
            }
            if (rawResponse == null) {
                DebugLog.w(TAG) { "Routing timed out after ${ROUTE_TIMEOUT_MS}ms" }
                return@withContext RouterResult.Failure(
                    RouterError.RoutingFailed(RuntimeException("route timeout"))
                )
            }
            val routes = ChosenRoute.withoutTolls(parseResponse(rawResponse), options)
            if (routes.isEmpty()) {
                DebugLog.w(TAG) { "No route in response: ${rawResponse.take(200)}" }
                return@withContext RouterResult.Failure(RouterError.NoRouteFound(from, to))
            }
            val success = RouterResult.Success(
                route = routes.first(),
                alternatives = routes.drop(1),
            )
            val (startGap, endGap) = endpointGapsMeters(success.route, from, to)
            // A stop outside the region is snapped to the border too, and the route "goes through" it.
            val stopGap = StopsOnRoute.maxGapMeters(success.route, via.map { it.at })
            if (startGap > OFF_GRAPH_GAP_M || endGap > OFF_GRAPH_GAP_M || stopGap > OFF_GRAPH_GAP_M) {
                DebugLog.w(TAG) { "Route is ${startGap.toInt()} m / ${stopGap.toInt()} m / ${endGap.toInt()} m from origin / a stop / destination — outside the offline region" }
                return@withContext RouterResult.Failure(RouterError.OffGraph(success, startGap, endGap, stopGap))
            }
            success
        } catch (e: Exception) {
            DebugLog.e(TAG, { "Routing exception: ${e.message}" }, e)
            RouterResult.Failure(RouterError.RoutingFailed(e))
        }
    }

    /** Metres by road from [from] to each of [to]; null where the downloaded map has no way there. */
    suspend fun distances(from: GeoPoint, to: List<GeoPoint>, options: RouteOptions): List<Double?> = withContext(Dispatchers.IO) {
        val eng = engine
        if (eng == null || !isReady || to.isEmpty()) return@withContext to.map { null }
        fun ask(places: List<GeoPoint>): List<Double?>? = try {
            val startedAt = System.currentTimeMillis()
            parseMatrix(eng.matrix(buildMatrixRequest(from, places, options)), places.size).also {
                DebugLog.d(TAG) { "Distances to ${places.size} in ${System.currentTimeMillis() - startedAt} ms: ${it?.map { m -> m?.toInt() }}" }
            }
        } catch (e: Exception) {
            DebugLog.w(TAG) { "Distances failed: ${e.message}" }
            null
        }
        // It gives up on places some 1000 km away, though it can route there.
        suspend fun far(place: GeoPoint): Double? =
            (route(from, place, options.copy(alternativeRoutes = false)) as? RouterResult.Success)?.route?.totalMeters
        // One place past the map and the engine refuses them all: then one by one.
        val together = ask(to)
        to.mapIndexed { i, place ->
            kotlin.coroutines.coroutineContext.ensureActive()
            val answer = if (together != null) listOf(together[i]) else if (to.size == 1) null else ask(listOf(place))
            if (answer == null) null else answer.first() ?: far(place)
        }
    }

    fun release() {
        // Closing waits for a route still running on the native side, then frees the engine.
        engine?.close()
        engine = null
        isReady = false
    }

    private fun parseResponse(json: String): List<Route> = ValhallaTripParser.parse(json)
}

/**
 * Pure parser for a Valhalla `/route` response → [Route] list. Extracted from [Router] (no
 * Android Context / instance state) so the distance-axis correctness is unit-testable in JVM.
 */
/**
 * Turns Valhalla's free-flow per-maneuver times into realistic riding times.
 *
 * Valhalla (without traffic data) assumes every edge is driven at its speed limit with no
 * traffic lights or congestion, so city ETAs came out ~2x too short (Lanús→Obelisco 13 km in
 * 14 min) and highway ETAs assumed 120-130 km/h sustained. Calibrated against typical
 * Google Maps times for Argentine routes (CABA, Córdoba, La Plata, Rosario, Ruta 40):
 *  - Urban segment (short maneuver, or slow road): about half the free-flow speed.
 *  - Open road (long maneuver, ≥ 8 km): free-flow capped at a sane bike cruise, ×0.9 for
 *    overtaking, towns and fuel/traffic slow-downs.
 *  - A long avenue is still city: 8 to 20 km without a turn below 58 km/h, unless it is a motorway
 *    or unpaved (mountain gravel is that slow too). Yrigoyen or Juan B. Justo end to end came out
 *    10 min short. Against Google on 132 routes this changed 6: 9 min off before, 4 after.
 */
internal object EtaModel {
    private const val OPEN_ROAD_MIN_LENGTH_M = 8_000.0
    private const val URBAN_MAX_KMH = 75.0
    private const val AVENUE_MAX_LENGTH_M = 20_000.0
    private const val AVENUE_MAX_KMH = 58.0
    private const val URBAN_FACTOR = 0.5
    private const val CRUISE_CAP_KMH = 110.0
    private const val OPEN_ROAD_FACTOR = 0.9
    private const val MIN_KMH = 8.0

    /** @param maybeAvenue known to be neither a motorway nor unpaved; false when the router doesn't say. */
    fun segmentSeconds(lengthM: Double, valhallaSeconds: Double, maybeAvenue: Boolean = false): Double {
        if (lengthM <= 0.0 || valhallaSeconds <= 0.0) return valhallaSeconds.coerceAtLeast(0.0)
        val freeFlowKmh = (lengthM / 1000.0) / (valhallaSeconds / 3600.0)
        val avenue = maybeAvenue && lengthM < AVENUE_MAX_LENGTH_M && freeFlowKmh < AVENUE_MAX_KMH
        val openRoad = (lengthM >= OPEN_ROAD_MIN_LENGTH_M && !avenue) || freeFlowKmh > URBAN_MAX_KMH
        val kmh = if (openRoad) {
            freeFlowKmh.coerceAtMost(CRUISE_CAP_KMH) * OPEN_ROAD_FACTOR
        } else {
            freeFlowKmh * URBAN_FACTOR
        }.coerceAtLeast(MIN_KMH)
        // Never faster than Valhalla's own free-flow estimate.
        return maxOf(valhallaSeconds, (lengthM / 1000.0) / kmh * 3600.0)
    }
}

internal object ValhallaTripParser {

    /** @param freeFlow the times are the offline engine's, without lights or traffic: [EtaModel] corrects them. */
    fun parse(json: String, freeFlow: Boolean = true): List<Route> {
        val root = JSONObject(json)
        val routes = ArrayList<Route>()
        root.optJSONObject("trip")?.let { parseTrip(it, freeFlow)?.let { r -> routes.add(r) } }
        root.optJSONArray("alternates")?.let { alts ->
            for (i in 0 until alts.length()) {
                alts.getJSONObject(i).optJSONObject("trip")?.let { parseTrip(it, freeFlow)?.let { r -> routes.add(r) } }
            }
        }
        return routes
    }

    fun parseTrip(trip: JSONObject, freeFlow: Boolean = true): Route? {
        val legs = trip.optJSONArray("legs") ?: return null
        if (legs.length() == 0) return null

        val geometry = ArrayList<GeoPoint>()
        // First pass: concatenate leg geometry and record each maneuver with its GLOBAL shape
        // index. We deliberately do NOT compute distances from Valhalla's per-maneuver `length`
        // here: NavEngine snaps the rider onto the haversine polyline, so maneuver distances
        // MUST live on that same axis. Mixing Valhalla road-length with haversine snap distance
        // was the root cause of wrong turn-by-turn distances. We assign cumulativeMeters from
        // the haversine cumulative[] array (built below) via the maneuver's shape index.
        data class RawManeuver(val type: ManeuverType, val instruction: String,
                               val beginIdx: Int, val exitCount: Int, val valhallaLengthM: Double,
                               val streetName: String, val verbalAlert: String, val verbalPre: String,
                               val sign: String, val isExit: Boolean)
        val raw = ArrayList<RawManeuver>()
        var realisticSeconds = 0.0
        val maneuverStartSeconds = ArrayList<Double>() // realistic elapsed time at each maneuver

        for (li in 0 until legs.length()) {
            val leg = legs.getJSONObject(li)
            // Valhalla shape is precision-6 encoded polyline. Decoded in native C++
            // (NativeGeo), which falls back to PolylineCodec if the .so is unavailable.
            val shape = leg.optString("shape")
            val legPoints = com.recon.dash.util.NativeGeo.decode(shape, precision = 6)
            val startIndex = geometry.size  // per-leg offset into the concatenated shape
            geometry.addAll(legPoints)

            val legManeuvers = leg.optJSONArray("maneuvers")
            if (legManeuvers != null) {
                for (mi in 0 until legManeuvers.length()) {
                    val m = legManeuvers.getJSONObject(mi)
                    // begin_shape_index is PER-LEG and inclusive — offset into the global shape.
                    val beginIdx = (startIndex + m.optInt("begin_shape_index", 0))
                        .coerceIn(0, (geometry.size - 1).coerceAtLeast(0))
                    val type = mapValhallaType(m.optInt("type", 0))
                    // Prefer the verbal instruction (concise, spoken) then the written one.
                    val instruction = m.optString("verbal_pre_transition_instruction", "")
                        .ifBlank { m.optString("instruction", "") }
                    val exitCount = m.optInt("roundabout_exit_count", 0)
                    val lengthM = m.optDouble("length", 0.0) * 1000.0
                    // street_names is an array of road names for the segment this maneuver travels.
                    val streetName = m.optJSONArray("street_names")?.let { arr ->
                        if (arr.length() > 0) arr.optString(0, "") else ""
                    } ?: ""
                    raw.add(RawManeuver(type, instruction, beginIdx, exitCount, lengthM, streetName,
                        verbalAlert = m.optString("verbal_transition_alert_instruction", ""),
                        verbalPre = m.optString("verbal_pre_transition_instruction", ""),
                        sign = signText(m.optJSONObject("sign")),
                        isExit = m.optInt("type") in 20..21))   // kExitRight / kExitLeft
                    maneuverStartSeconds.add(realisticSeconds)
                    val time = m.optDouble("time", 0.0)
                    realisticSeconds += if (!freeFlow) time else EtaModel.segmentSeconds(
                        lengthM, time,
                        maybeAvenue = !m.optBoolean("highway") && !m.optBoolean("rough"),
                    )
                }
            }
        }

        if (geometry.size < 2) return null

        // Haversine cumulative distance at each shape vertex — the single distance axis.
        val cumulative = DoubleArray(geometry.size)
        for (i in 1 until geometry.size) {
            cumulative[i] = cumulative[i - 1] + GeoPoint.distMeters(geometry[i - 1], geometry[i])
        }

        // Second pass: place each maneuver on the haversine axis via its shape index, so
        // NavEngine's `maneuver.cumulativeMeters - bestCum` distance-to-turn is correct.
        val maneuvers = raw.map { rm ->
            Maneuver(
                type = rm.type,
                instruction = rm.instruction,
                location = geometry[rm.beginIdx.coerceIn(0, geometry.size - 1)],
                cumulativeMeters = cumulative[rm.beginIdx.coerceIn(0, cumulative.size - 1)],
                roundaboutExitCount = rm.exitCount,
                valhallaLengthM = rm.valhallaLengthM,
                streetName = rm.streetName,
                verbalAlert = rm.verbalAlert,
                verbalPre = rm.verbalPre,
                sign = rm.sign,
                isExit = rm.isExit,
            )
        }

        val summary = trip.optJSONObject("summary")
        val valhallaSeconds = summary?.optDouble("time", 0.0) ?: 0.0
        // Valhalla's time is free-flow (speed limit, no lights/traffic) — far too optimistic.
        // Re-estimate per maneuver; fall back to Valhalla's number if maneuvers had no times.
        val totalSeconds = if (realisticSeconds > 0) realisticSeconds else valhallaSeconds
        // Use the haversine cumulative total (same axis as snapping) so remaining-distance and
        // arrival math are consistent. Valhalla's summary.length is road-distance (different axis).
        val totalMeters = cumulative.last()

        return Route(
            geometry = geometry,
            maneuvers = maneuvers,
            totalMeters = totalMeters,
            totalSeconds = totalSeconds,
            cumulative = cumulative,
            // Only meaningful when totalSeconds IS the per-maneuver sum (not Valhalla's fallback).
            maneuverStartSeconds = if (realisticSeconds > 0) maneuverStartSeconds.toDoubleArray() else DoubleArray(0),
            hasToll = summary?.takeIf { it.has("has_toll") }?.optBoolean("has_toll"),
            hasFerry = summary?.optBoolean("has_ferry") == true,
        )
    }

    /**
     * Map the Valhalla maneuver `type` integer (verified enum 0-43) to our ManeuverType.
     * Grouping follows Valhalla's own OSRM serializer turn_modifier logic:
     *   slight-right group = kSlightRight/kStayRight/kExitRight/kMergeRight
     *   slight-left group  = kSlightLeft/kStayLeft/kExitLeft/kMergeLeft
     */
    /** The most useful line of a sign: the road it leads to, the exit number, or the place. */
    internal fun signText(sign: org.json.JSONObject?): String =
        listOf("exit_branch_elements", "exit_number_elements", "exit_toward_elements").firstNotNullOfOrNull { key ->
            sign?.optJSONArray(key)?.optJSONObject(0)?.optString("text")?.takeIf { it.isNotBlank() }
        } ?: ""

    private fun mapValhallaType(type: Int): ManeuverType = when (type) {
        1, 2, 3 -> ManeuverType.DEPART                 // kStart / kStartRight / kStartLeft
        4, 5, 6 -> ManeuverType.ARRIVE                 // kDestination variants
        7, 8 -> ManeuverType.CONTINUE                  // kBecomes / kContinue
        9 -> ManeuverType.SLIGHT_RIGHT                 // kSlightRight
        10 -> ManeuverType.TURN_RIGHT                  // kRight
        11 -> ManeuverType.SHARP_RIGHT                 // kSharpRight
        12, 13 -> ManeuverType.UTURN                   // kUturnRight / kUturnLeft
        14 -> ManeuverType.SHARP_LEFT                  // kSharpLeft
        15 -> ManeuverType.TURN_LEFT                   // kLeft
        16 -> ManeuverType.SLIGHT_LEFT                 // kSlightLeft
        17 -> ManeuverType.CONTINUE                    // kRampStraight
        18 -> ManeuverType.KEEP_RIGHT                  // kRampRight  (fork onto ramp, not a slight turn)
        19 -> ManeuverType.KEEP_LEFT                   // kRampLeft
        20 -> ManeuverType.KEEP_RIGHT                  // kExitRight
        21 -> ManeuverType.KEEP_LEFT                   // kExitLeft
        22 -> ManeuverType.CONTINUE                    // kStayStraight
        23 -> ManeuverType.KEEP_RIGHT                  // kStayRight  (bear/keep right)
        24 -> ManeuverType.KEEP_LEFT                   // kStayLeft   (bear/keep left)
        25 -> ManeuverType.CONTINUE                    // kMerge (straight)
        26, 27 -> ManeuverType.ROUNDABOUT              // kRoundaboutEnter / kRoundaboutExit
        28, 29 -> ManeuverType.FERRY                   // kFerryEnter / kFerryExit
        // 30-36 = transit; 39-43 = elevator/steps/escalator/building
        37 -> ManeuverType.MERGE_RIGHT                 // kMergeRight
        38 -> ManeuverType.MERGE_LEFT                  // kMergeLeft
        else -> ManeuverType.CONTINUE
    }
}
