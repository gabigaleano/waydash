package com.recon.dash.camera

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import com.recon.dash.search.OfflineSearch
import com.recon.dash.speed.SPEED_CELL
import com.recon.dash.speed.speedCell
import com.recon.dash.util.DebugLog
import kotlin.math.abs
import kotlin.math.ceil

/**
 * A fixed traffic camera. [heading] is the travel direction it watches, in degrees; null = not on
 * record. With [eitherWay] it only tells which road: the traffic may go that way or the opposite one.
 */
data class RoadCamera(
    val location: GeoPoint,
    val red: Boolean,
    val speed: Boolean,
    /** Limit it enforces, when known. */
    val maxKmh: Int? = null,
    val heading: Int? = null,
    val eitherWay: Boolean = false,
) {
    fun watches(bearing: Double): Boolean {
        val h = heading ?: return true
        val d = angleDiff(h.toDouble(), bearing)
        return d <= MAX_ANGLE_DEG || (eitherWay && d >= 180 - MAX_ANGLE_DEG)
    }

    /** This camera with only what the rider wants to be warned about; null when nothing is left. */
    fun only(red: Boolean, speed: Boolean): RoadCamera? {
        val r = this.red && red
        val s = this.speed && speed
        return if (r || s) copy(red = r, speed = s, maxKmh = maxKmh.takeIf { s }) else null
    }

    private companion object { const val MAX_ANGLE_DEG = 45.0 }
}

/** [camera] at [alongMeters] from the start of the route. */
data class RouteCamera(val camera: RoadCamera, val alongMeters: Double)

/**
 * Cameras from OpenStreetMap: the region's come in the search index (`camera` table, built by
 * `tools/region-build/build_cameras.py`), those abroad with the online speed limits ([addOnline]).
 */
object Cameras {
    private const val TAG = "Cameras"
    private const val CAMERA_VERSION = "1"

    /** Further than this from the route, it watches another road. */
    private const val MAX_OFF_M = 30.0
    /** The rider has to come from the watched side, not just leave a crossing that way. */
    private const val APPROACH_M = 25.0
    /** Passes further apart than this along the route are two warnings (there and back). */
    private const val SAME_PASS_M = 300.0
    /** Cameras this close are one warning: one post often holds several. */
    private const val MERGE_M = 40.0

    /** Posted limit from which a road counts as open road, not street. */
    private const val ROAD_KMH = 80
    private const val RED_STREET_M = 150.0
    private const val RED_ROAD_M = 300.0
    private const val SPEED_STREET_M = 300.0
    private const val SPEED_ROAD_M = 500.0

    private const val STEP_M = SPEED_CELL * 110_540 / 2
    private val MARGINS = doubleArrayOf(-0.0004, 0.0004)

    @Volatile private var offline: List<RoadCamera>? = null
    private val online = java.util.concurrent.ConcurrentHashMap.newKeySet<RoadCamera>()

    /** Forget the region's list (after the search index is replaced). */
    fun reset() { offline = null }

    fun addOnline(cameras: List<RoadCamera>) { online += cameras }

    /** Every camera known now. Reads the index the first time: not on the main thread. */
    fun all(): List<RoadCamera> = (offline ?: load()) + online

    private fun load(): List<RoadCamera> {
        val db = OfflineSearch.open() ?: return emptyList()
        val list = runCatching {
            val version = db.rawQuery("SELECT value FROM meta WHERE key='camera_version'", null)
                .use { if (it.moveToFirst()) it.getString(0) else null }
            if (version != CAMERA_VERSION) {
                DebugLog.i(TAG) { "No cameras (v$CAMERA_VERSION) in the search index" }
                emptyList()
            } else db.rawQuery("SELECT lat, lon, kind, maxspeed, heading, axis FROM camera", null).use { c ->
                buildList {
                    while (c.moveToNext()) add(RoadCamera(
                        GeoPoint(c.getInt(0) / 1e6, c.getInt(1) / 1e6),
                        red = c.getInt(2) and 1 != 0, speed = c.getInt(2) and 2 != 0,
                        maxKmh = c.getInt(3).takeIf { it > 0 },
                        heading = c.getInt(4).takeIf { it >= 0 }, eitherWay = c.getInt(5) != 0,
                    ))
                }
            }
        }.getOrElse { DebugLog.e(TAG, { "reading cameras failed: ${it.message}" }, it); return emptyList() }
        offline = list
        return list
    }

    /** The cameras that will see the rider on [route], in riding order. */
    fun along(route: Route, cameras: List<RoadCamera>): List<RouteCamera> {
        val g = route.geometry
        if (cameras.isEmpty() || g.size < 2) return emptyList()
        val byCell = cameras.groupBy { speedCell(it.location.lat, it.location.lng) }

        class Pass(val camera: RoadCamera, var off: Double, var along: Double, var last: Double)
        val passes = ArrayList<Pass>()
        val open = HashMap<RoadCamera, Pass>()
        val cells = HashSet<Long>()
        for (i in 0 until g.size - 1) {
            val a = g[i]
            val b = g[i + 1]
            val len = route.cumulative[i + 1] - route.cumulative[i]
            if (len <= 0) continue
            val bearing = GeoPoint.bearing(a, b)
            cells.clear()
            val steps = ceil(len / STEP_M).toInt()
            for (s in 0..steps) {
                val lat = a.lat + (b.lat - a.lat) * s / steps
                val lng = a.lng + (b.lng - a.lng) * s / steps
                for (dy in MARGINS) for (dx in MARGINS) cells += speedCell(lat + dy, lng + dx)
            }
            for (cell in cells) for (cam in byCell[cell] ?: continue) {
                if (!cam.watches(bearing)) continue
                val (p, t) = GeoPoint.projectOnSegment(cam.location, a, b)
                val off = GeoPoint.distMeters(cam.location, p)
                if (off > MAX_OFF_M) continue
                val at = route.cumulative[i] + len * t
                if (!cam.watches(bearingAt(route, i, at - APPROACH_M))) continue
                val pass = open[cam]?.takeIf { at - it.last <= SAME_PASS_M }
                if (pass == null) {
                    Pass(cam, off, at, at).let { passes += it; open[cam] = it }
                } else {
                    pass.last = at
                    if (off < pass.off) { pass.off = off; pass.along = at }
                }
            }
        }
        return merge(passes.map { RouteCamera(it.camera, it.along) }.sortedBy { it.alongMeters })
    }

    /** Bearing of the route [at] metres from its start, looking back from segment [from]. */
    private fun bearingAt(route: Route, from: Int, at: Double): Double {
        var i = from
        while (i > 0 && (route.cumulative[i] > at || route.cumulative[i + 1] <= route.cumulative[i])) i--
        return GeoPoint.bearing(route.geometry[i], route.geometry[i + 1])
    }

    private fun merge(sorted: List<RouteCamera>): List<RouteCamera> {
        val out = ArrayList<RouteCamera>()
        for (c in sorted) {
            val last = out.lastOrNull()
            if (last == null || c.alongMeters - last.alongMeters > MERGE_M) { out += c; continue }
            out[out.lastIndex] = last.copy(camera = last.camera.copy(
                red = last.camera.red || c.camera.red, speed = last.camera.speed || c.camera.speed,
                maxKmh = last.camera.maxKmh ?: c.camera.maxKmh,
            ))
        }
        return out
    }

    /** How far ahead to warn. [limitKmh]: the road's limit at the camera; without it, the camera's own. */
    fun warnMeters(camera: RoadCamera, limitKmh: Int?): Double {
        val road = (limitKmh ?: camera.maxKmh ?: 0) >= ROAD_KMH
        return when {
            road -> if (camera.speed) SPEED_ROAD_M else RED_ROAD_M
            camera.red -> RED_STREET_M
            else -> SPEED_STREET_M
        }
    }
}

private fun angleDiff(a: Double, b: Double): Double {
    val d = abs(a - b) % 360
    return if (d > 180) 360 - d else d
}
