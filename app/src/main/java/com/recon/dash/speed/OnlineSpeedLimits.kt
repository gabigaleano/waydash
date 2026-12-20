package com.recon.dash.speed

import com.recon.dash.camera.Cameras
import com.recon.dash.camera.OnlineCameras
import com.recon.dash.util.DebugLog
import com.recon.dash.util.Overpass
import org.json.JSONObject
import java.util.Locale
import kotlin.math.cos

/**
 * Posted speed limits from OpenStreetMap (Overpass) for the parts of a route the offline index
 * knows no road for: another country, or no region downloaded. Only real maxspeed tags: the legal
 * defaults used offline are Argentina's. The cameras there come with the same queries ([Cameras]).
 */
internal object OnlineSpeedLimits {
    private const val TAG = "OnlineSpeed"
    /** Small boxes: they hug the route, so the answer is mostly roads the rider will use. */
    private const val BOX_M = 2_000.0
    private const val PAD_DEG = 0.0003
    private const val BOXES_PER_QUERY = 25
    /** Shorter holes are left alone: a track, a ferry ramp, a mapping difference. */
    private const val MIN_HOLE_M = 1_000.0
    /** Roads further than this from the route are dropped to save memory. */
    private const val KEEP_M = 40.0
    private const val ROADS =
        "^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street)(_link)?$"

    /** Roads fetched so far, by grid cell, so a reroute finds them again without internet. */
    private val known = java.util.concurrent.ConcurrentHashMap<Long, List<SpeedSeg>>()

    fun roadsIn(cell: Long): List<SpeedSeg>? = known[cell]

    /** The samples to ask for in each query, in riding order. [missing]: no road known there. */
    fun plan(samples: List<SpeedSample>, missing: BooleanArray): List<List<IntRange>> {
        val holes = ArrayList<IntRange>()
        var i = 0
        while (i < samples.size) {
            if (!missing[i]) { i++; continue }
            var j = i
            while (j + 1 < samples.size && missing[j + 1]) j++
            val last = holes.lastOrNull()
            // Holes close to each other are one: a limit known for a few metres in between is a crossing road.
            if (last != null && samples[i].cum - samples[last.last].cum < MIN_HOLE_M) holes[holes.lastIndex] = last.first..j
            else holes += i..j
            i = j + 1
        }
        val boxes = ArrayList<IntRange>()
        for (h in holes) {
            if (samples[h.last].cum - samples[h.first].cum < MIN_HOLE_M) continue
            var from = h.first
            for (k in h) if (samples[k].cum - samples[from].cum >= BOX_M || k == h.last) { boxes += from..k; from = k }
        }
        return boxes.chunked(BOXES_PER_QUERY)
    }

    /** Fetches the roads around [boxes]; false when the servers could not be reached. */
    suspend fun fetch(samples: List<SpeedSample>, boxes: List<IntRange>): Boolean {
        val q = buildString {
            val cameras = StringBuilder()
            append("[out:json][timeout:60];(")
            for (b in boxes) {
                var s = 90.0; var w = 180.0; var n = -90.0; var e = -180.0
                for (k in b) samples[k].let { s = minOf(s, it.lat); n = maxOf(n, it.lat); w = minOf(w, it.lon); e = maxOf(e, it.lon) }
                append(String.format(Locale.US, "way[\"highway\"~\"%s\"](%.4f,%.4f,%.4f,%.4f);",
                    ROADS, s - PAD_DEG, w - PAD_DEG, n + PAD_DEG, e + PAD_DEG))
                cameras.append(OnlineCameras.query(String.format(Locale.US, "%.4f,%.4f,%.4f,%.4f",
                    s - PAD_DEG, w - PAD_DEG, n + PAD_DEG, e + PAD_DEG)))
            }
            append(");out tags geom;(").append(cameras).append(");out geom;")
        }
        val json = Overpass.query(q) ?: return false
        runCatching { Cameras.addOnline(OnlineCameras.parse(json)) }
            .onFailure { DebugLog.w(TAG) { "bad cameras: ${it.message}" } }
        val near = boxes.flatMap { b -> b.map { samples[it] } }
        val roads = runCatching { parse(json) }.getOrElse { DebugLog.w(TAG) { "bad answer: ${it.message}" }; return false }
            .filter { isNear(it, near) }
        val added = HashMap<Long, MutableList<SpeedSeg>>()
        for (r in roads) for (c in r.cells()) added.getOrPut(c) { ArrayList() } += r
        // The same road may come again with the next query: keep one copy.
        for ((c, l) in added) known[c] = (known[c].orEmpty() + l).distinct()
        DebugLog.i(TAG) { "${roads.size} road segments near ${boxes.size} boxes, ${roads.count { it.fwd > 0 || it.bwd > 0 }} with a limit" }
        return true
    }

    private fun isNear(r: SpeedSeg, samples: List<SpeedSample>): Boolean {
        val pad = KEEP_M / 110_540.0
        return samples.any { s ->
            val padLon = pad / cos(Math.toRadians(s.lat))
            s.lat >= minOf(r.lat1, r.lat2) - pad && s.lat <= maxOf(r.lat1, r.lat2) + pad &&
                s.lon >= minOf(r.lon1, r.lon2) - padLon && s.lon <= maxOf(r.lon1, r.lon2) + padLon &&
                r.distanceM(s.lat, s.lon) <= KEEP_M
        }
    }

    /** Every road, also those without a limit: they keep a side road's limit from being used there. */
    fun parse(json: String): List<SpeedSeg> {
        val els = JSONObject(json).optJSONArray("elements") ?: return emptyList()
        return buildList {
            for (i in 0 until els.length()) {
                val e = els.getJSONObject(i)
                val g = e.optJSONArray("geometry") ?: continue
                val t = e.optJSONObject("tags") ?: JSONObject()
                val both = kmh(t.optString("maxspeed"))
                val fwd = kmh(t.optString("maxspeed:forward")) ?: both ?: 0
                val bwd = kmh(t.optString("maxspeed:backward")) ?: both ?: 0
                for (k in 0 until g.length() - 1) {
                    val a = g.optJSONObject(k) ?: continue
                    val b = g.optJSONObject(k + 1) ?: continue
                    add(SpeedSeg(a.getDouble("lat"), a.getDouble("lon"), b.getDouble("lat"), b.getDouble("lon"), fwd, bwd, false))
                }
            }
        }
    }

    /** "80", "80 km/h", "50 mph"; null for anything else ("none", "signals", "CL:urban"). */
    fun kmh(tag: String): Int? {
        val m = Regex("^(\\d{1,3})\\s*(km/h|mph)?$").find(tag.trim().lowercase()) ?: return null
        val n = m.groupValues[1].toInt()
        val v = if (m.groupValues[2] == "mph") Math.round(n * 1.609f) else n
        return v.takeIf { it in 5..150 }
    }
}
