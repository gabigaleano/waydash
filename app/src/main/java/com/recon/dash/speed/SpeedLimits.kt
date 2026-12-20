package com.recon.dash.speed

import android.database.sqlite.SQLiteDatabase
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import com.recon.dash.search.OfflineSearch
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot

/** Speed limit for a stretch of route. [estimated] = no maxspeed tag; legal default for the road class. */
data class SpeedLimit(val kmh: Int, val estimated: Boolean)

/** Speed limits along one route, by distance on the route's own axis ([Route.cumulative]). */
class SpeedLimitProfile(
    val routeId: Long,
    private val starts: DoubleArray,
    private val limits: Array<SpeedLimit?>,
) {
    /** Limit at [cumMeters] along the route, or null where unknown. */
    fun at(cumMeters: Double): SpeedLimit? {
        if (starts.isEmpty() || cumMeters < starts[0]) return null
        var lo = 0; var hi = starts.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (starts[mid] <= cumMeters) lo = mid else hi = mid - 1
        }
        return limits[lo]
    }

    val knownStretches: Int get() = limits.count { it != null }

    /** "0m:40e 820m:60 3400m:110 …" — for the nav log. */
    fun describe(max: Int = 60): String = starts.indices.take(max).joinToString(" ") { i ->
        "${starts[i].toInt()}m:" + (limits[i]?.let { "${it.kmh}${if (it.estimated) "e" else ""}" } ?: "-")
    }
}

internal const val SPEED_CELL = 0.01

internal fun speedCell(lat: Double, lon: Double): Long =
    (floor(lat / SPEED_CELL).toLong() + 20000) * 100000 + (floor(lon / SPEED_CELL).toLong() + 20000)

/** A point of the route: position, travel bearing, distance from the start. */
internal class SpeedSample(val lat: Double, val lon: Double, val bearing: Double, val cum: Double)

/** A straight piece of road with its km/h each way (0 = unknown). */
internal data class SpeedSeg(val lat1: Double, val lon1: Double, val lat2: Double, val lon2: Double,
                             val fwd: Int, val bwd: Int, val estimated: Boolean) {
    /** Grid cells its bounding box touches. */
    fun cells(): Set<Long> {
        fun idx(v: Double) = floor(v / SPEED_CELL).toLong() + 20000
        val out = HashSet<Long>()
        for (y in idx(minOf(lat1, lat2))..idx(maxOf(lat1, lat2)))
            for (x in idx(minOf(lon1, lon2))..idx(maxOf(lon1, lon2))) out += y * 100000 + x
        return out
    }

    fun distanceM(lat: Double, lon: Double): Double {
        val k = cos(Math.toRadians(lat))
        val ax = (lon1 - lon) * 111_320.0 * k; val ay = (lat1 - lat) * 110_540.0
        val dx = (lon2 - lon1) * 111_320.0 * k; val dy = (lat2 - lat1) * 110_540.0
        val len2 = dx * dx + dy * dy
        val t = if (len2 <= 0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
        return hypot(ax + dx * t, ay + dy * t)
    }
}

/**
 * Offline speed limits from the region search index's `speed_seg` / `speed_urban` tables, built by
 * `tools/region-build/build_speed_limits.py` (keep in sync): simplified OSM road segments with
 * km/h per direction (maxspeed tags, or the Ley 24.449 default for the road class, flagged
 * estimated), bucketed in a ~1 km grid, plus the grid cells inside towns. A route stretch in a
 * town cell that matches no stored segment is a minor street: 40 km/h, estimated.
 *
 * Valhalla's route response has no per-edge limits, so when a route is computed we walk its
 * geometry every [STEP_M] metres, match each sample to the nearest OSM segment running the same
 * way (within [MATCH_M] and [MAX_ANGLE_DEG]) and compress the result into a [SpeedLimitProfile].
 * During the ride the limit is then a lookup by distance travelled — no GPS matching on the road.
 *
 * Where no offline road matches (abroad), [OnlineSpeedLimits] fills in, see [follow].
 */
object SpeedLimits {
    private const val TAG = "SpeedLimits"
    private const val E6 = 1_000_000.0
    private const val STEP_M = 15.0
    private const val MARGIN = 0.0003
    /** Waits before each round of online queries; the later ones only repeat what failed. */
    private val ONLINE_ROUNDS_MS = longArrayOf(0, 120_000, 300_000, 600_000)
    private const val MATCH_M = 15.0
    private const val MAX_ANGLE_DEG = 35.0
    /** A different value shorter than this between two equal stretches is a cross-street mis-match. */
    private const val BLIP_M = 50.0
    /** Unknown gaps shorter than this between two equal stretches are filled. */
    private const val GAP_M = 80.0
    private const val SPEED_VERSION = "2"
    private val URBAN_DEFAULT = SpeedLimit(40, estimated = true)

    @Volatile private var hasTable: Boolean? = null

    /** Forget the cached "table exists" answer (after the search index is replaced). */
    fun reset() { hasTable = null }

    private fun db(): SQLiteDatabase? {
        val d = OfflineSearch.open() ?: return null
        val known = hasTable
        if (known != null) return if (known) d else null
        val exists = runCatching {
            d.rawQuery("SELECT value FROM meta WHERE key='speed_version'", null)
                .use { it.moveToFirst() && it.getString(0) == SPEED_VERSION }
        }.getOrDefault(false)
        hasTable = exists
        if (!exists) DebugLog.i(TAG) { "No speed-limit tables (v$SPEED_VERSION) in the search index — offline speed limits off" }
        return if (exists) d else null
    }

    /**
     * Limits for [route], given to [onProfile] as they become known: first the offline ones, then,
     * if [online], again after each stretch fetched from the internet. Runs until all are in;
     * cancel it when the route changes.
     */
    suspend fun follow(route: Route, online: Boolean, onProfile: (SpeedLimitProfile) -> Unit) = withContext(Dispatchers.IO) {
        if (route.geometry.size < 2 || route.totalMeters <= 0) return@withContext
        val t0 = System.currentTimeMillis()
        val samples = samplesOf(route)
        val offline = runCatching { db()?.let { offlineLimits(it, samples) } }
            .onFailure { e -> DebugLog.e(TAG, { "offline limits failed: ${e.message}" }, e) }
            .getOrNull() ?: arrayOfNulls(samples.size)

        /** Publishes what is known now; true at the samples where no road is known. */
        fun publish(): BooleanArray {
            val missing = BooleanArray(samples.size)
            val raw = Array(samples.size) { i ->
                val own = offline[i]
                // The minor-street default also reaches over the border near a town: a posted limit wins.
                if (own != null && own !== URBAN_DEFAULT) return@Array own
                val road = match(samples[i]) { OnlineSpeedLimits.roadsIn(it) }
                missing[i] = own == null && road == null
                road?.limit ?: own
            }
            val p = profileOf(route.routeId, samples, raw)
            DebugLog.i(TAG) { "route ${route.routeId}: ${p.knownStretches} limit stretches after ${System.currentTimeMillis() - t0} ms: ${p.describe()}" }
            onProfile(p)
            return missing
        }

        var pending = OnlineSpeedLimits.plan(samples, publish())
        if (!online) return@withContext
        for (wait in ONLINE_ROUNDS_MS) {
            if (pending.isEmpty()) break
            delay(wait)
            pending = pending.filterNot { boxes -> OnlineSpeedLimits.fetch(samples, boxes).also { if (it) publish() } }
        }
        if (pending.isNotEmpty()) DebugLog.w(TAG) { "gave up on ${pending.size} online queries" }
    }

    private fun samplesOf(route: Route): List<SpeedSample> {
        val geom = route.geometry
        val cum = route.cumulative
        val samples = ArrayList<SpeedSample>()
        var seg = 0
        var at = 0.0
        while (at <= route.totalMeters) {
            while (seg < geom.size - 2 && cum[seg + 1] < at) seg++
            val a = geom[seg]; val b = geom[seg + 1]
            val len = (cum[seg + 1] - cum[seg]).coerceAtLeast(1e-6)
            val f = ((at - cum[seg]) / len).coerceIn(0.0, 1.0)
            samples += SpeedSample(a.lat + (b.lat - a.lat) * f, a.lng + (b.lng - a.lng) * f, bearing(a, b), at)
            at += STEP_M
        }
        return samples
    }

    /** The limit at each sample from the region index; null where it knows no road. */
    private fun offlineLimits(d: SQLiteDatabase, samples: List<SpeedSample>): Array<SpeedLimit?> {
        // Load the grid cells the samples touch (with a margin for the match radius).
        val cells = HashSet<Long>()
        for (s in samples) {
            for (dy in doubleArrayOf(-MARGIN, MARGIN)) for (dx in doubleArrayOf(-MARGIN, MARGIN)) {
                cells += speedCell(s.lat + dy, s.lon + dx)
            }
        }
        val byCell = HashMap<Long, MutableList<SpeedSeg>>()
        val urban = HashSet<Long>()
        for (chunk in cells.chunked(400)) {
            val inList = chunk.joinToString(",")
            d.rawQuery("SELECT cell, lat1, lon1, dlat, dlon, fwd, bwd, flags FROM speed_seg WHERE cell IN ($inList)", null).use { c ->
                while (c.moveToNext()) {
                    val la = c.getLong(1); val lo = c.getLong(2)
                    byCell.getOrPut(c.getLong(0)) { mutableListOf() } += SpeedSeg(
                        la / E6, lo / E6, (la + c.getLong(3)) / E6, (lo + c.getLong(4)) / E6,
                        c.getInt(5), c.getInt(6), (c.getInt(7) and 1) != 0,
                    )
                }
            }
            d.rawQuery("SELECT cell FROM speed_urban WHERE cell IN ($inList)", null).use { c ->
                while (c.moveToNext()) urban += c.getLong(0)
            }
        }

        return Array(samples.size) { i ->
            val s = samples[i]
            val road = match(s) { byCell[it] }
            // No stored road here at all: inside a town that's a minor street (40), else unknown.
            LocalSpeedRules.apply(if (road == null && speedCell(s.lat, s.lon) in urban) URBAN_DEFAULT else road?.limit, s.lat, s.lon)
        }
    }

    /** A road found at a sample; [limit] null = the road has none on record. */
    internal class Match(val limit: SpeedLimit?)

    /** The nearest road running the rider's way, or null when there is none. */
    internal fun match(s: SpeedSample, roadsIn: (Long) -> List<SpeedSeg>?): Match? {
        val cells = HashSet<Long>(4)
        for (dy in doubleArrayOf(-MARGIN, MARGIN)) for (dx in doubleArrayOf(-MARGIN, MARGIN)) cells += speedCell(s.lat + dy, s.lon + dx)
        val k = cos(Math.toRadians(s.lat))
        var best: Match? = null
        var bestScore = Double.MAX_VALUE
        for (cell in cells) for (g in roadsIn(cell) ?: continue) {
            val dist = g.distanceM(s.lat, s.lon)
            if (dist > MATCH_M) continue
            val segBrg = (Math.toDegrees(atan2((g.lon2 - g.lon1) * k, g.lat2 - g.lat1)) + 360) % 360
            val diff = angleDiff(segBrg, s.bearing)
            val kmh: Int
            val angleOff: Double
            when {
                diff <= MAX_ANGLE_DEG -> { kmh = g.fwd; angleOff = diff }
                diff >= 180 - MAX_ANGLE_DEG -> { kmh = g.bwd; angleOff = 180 - diff }
                else -> continue
            }
            val score = dist + angleOff * 0.3
            if (score < bestScore) {
                bestScore = score
                best = Match(if (kmh > 0) SpeedLimit(kmh, g.estimated) else null)
            }
        }
        return best
    }

    internal fun profileOf(routeId: Long, samples: List<SpeedSample>, raw: Array<SpeedLimit?>): SpeedLimitProfile {
        // Clean up: drop short blips (cross streets at intersections), fill short unknown gaps.
        val runs = toRuns(raw)
        smooth(runs, BLIP_M, matchUnknown = false)
        smooth(runs, GAP_M, matchUnknown = true)
        val merged = mergeRuns(runs)
        if (merged.none { it.limit != null }) return SpeedLimitProfile(routeId, DoubleArray(0), emptyArray())
        return SpeedLimitProfile(
            routeId,
            DoubleArray(merged.size) { samples[merged[it].from].cum },
            Array(merged.size) { merged[it].limit },
        )
    }

    private class Run(var from: Int, var to: Int, var limit: SpeedLimit?)   // sample index range [from, to]

    private fun toRuns(raw: Array<SpeedLimit?>): MutableList<Run> {
        val runs = mutableListOf<Run>()
        for ((i, l) in raw.withIndex()) {
            val last = runs.lastOrNull()
            if (last != null && last.limit == l) last.to = i else runs += Run(i, i, l)
        }
        return runs
    }

    /** Runs shorter than [maxM] between two runs with the same limit take that limit. With
     *  [matchUnknown] only unknown (null) runs are filled; otherwise only known ones are replaced. */
    private fun smooth(runs: MutableList<Run>, maxM: Double, matchUnknown: Boolean) {
        for (i in 1 until runs.size - 1) {
            val r = runs[i]
            if ((r.limit == null) != matchUnknown) continue
            val lenM = (r.to - r.from + 1) * STEP_M
            val prev = runs[i - 1].limit; val next = runs[i + 1].limit
            if (lenM < maxM && prev != null && prev == next) r.limit = prev
        }
    }

    private fun mergeRuns(runs: List<Run>): List<Run> {
        val out = mutableListOf<Run>()
        for (r in runs) {
            val last = out.lastOrNull()
            if (last != null && last.limit == r.limit) last.to = r.to else out += Run(r.from, r.to, r.limit)
        }
        return out
    }

    private fun bearing(a: GeoPoint, b: GeoPoint): Double {
        val k = cos(Math.toRadians(a.lat))
        return (Math.toDegrees(atan2((b.lng - a.lng) * k, b.lat - a.lat)) + 360) % 360
    }

    private fun angleDiff(a: Double, b: Double): Double {
        val d = abs(a - b) % 360
        return if (d > 180) 360 - d else d
    }
}
