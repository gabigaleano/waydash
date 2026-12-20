package com.recon.dash.camera

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.speed.OnlineSpeedLimits
import org.json.JSONObject

/**
 * Cameras in an Overpass answer, for the parts of a route the region index does not cover. Same
 * rules as `tools/region-build/build_cameras.py`: keep in sync.
 */
internal object OnlineCameras {
    private const val ON_LINE_M = 30.0
    private val POINTS = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")

    /** What to ask for inside [box] ("south,west,north,east"); the answer needs `out geom`. */
    fun query(box: String): String =
        "node[\"highway\"=\"speed_camera\"]($box);node[\"enforcement\"]($box);relation[\"type\"=\"enforcement\"]($box);"

    private class Kind(val red: Boolean, val speed: Boolean) {
        val any get() = red || speed
        operator fun plus(o: Kind) = Kind(red || o.red, speed || o.speed)
    }

    private fun kind(tags: JSONObject): Kind {
        val v = tags.optString("enforcement").replace(' ', '_').split(";")
        return Kind(
            red = v.any { it == "traffic_signals" || it == "red_light_camera" || it == "redlight" },
            speed = "maxspeed" in v || tags.optString("highway") == "speed_camera",
        )
    }

    fun parse(json: String): List<RoadCamera> {
        val els = JSONObject(json).optJSONArray("elements") ?: return emptyList()
        val all = (0 until els.length()).map { els.getJSONObject(it) }
        val nodes = all.filter { it.optString("type") == "node" }.associateBy { it.getLong("id") }
        val inRelation = HashSet<Long>()
        val out = LinkedHashSet<RoadCamera>()
        for (r in all) {
            if (r.optString("type") != "relation") continue
            val tags = r.optJSONObject("tags") ?: continue
            var kind = kind(tags)
            if (!kind.any) continue
            val m = r.optJSONArray("members") ?: continue
            val members = (0 until m.length()).map { m.getJSONObject(it) }
                .filter { it.optString("type") == "node" && it.has("lat") }
            fun first(role: String) = members.firstOrNull { it.optString("role") == role }
                ?.let { GeoPoint(it.getDouble("lat"), it.getDouble("lon")) }
            val device = first("device")
            val from = first("from") ?: device
            val to = first("to") ?: device
            if (from == null || to == null || from == to) continue
            var limit = OnlineSpeedLimits.kmh(tags.optString("maxspeed"))
            // Also from/to: the traffic light itself is often tagged too, without the direction.
            members.forEach { inRelation += it.getLong("ref") }
            for (d in members.filter { it.optString("role") == "device" }) {
                val t = nodes[d.getLong("ref")]?.optJSONObject("tags") ?: continue
                kind += kind(t)
                limit = limit ?: OnlineSpeedLimits.kmh(t.optString("maxspeed"))
            }
            // On the road where the rider is caught: the post itself may stand well away from it.
            val at = device?.let { GeoPoint.projectOnSegment(it, from, to).first }
                ?.takeIf { GeoPoint.distMeters(it, device) <= ON_LINE_M } ?: to
            out += RoadCamera(
                at, kind.red, kind.speed, limit.takeIf { kind.speed },
                heading = ((Math.round(GeoPoint.bearing(from, to)) + 360) % 360).toInt(),
            )
        }
        for ((id, n) in nodes) {
            if (id in inRelation) continue
            val t = n.optJSONObject("tags") ?: continue
            val kind = kind(t)
            if (!kind.any) continue
            val heading = degrees(t.optString("direction"))
            out += RoadCamera(
                GeoPoint(n.getDouble("lat"), n.getDouble("lon")), kind.red, kind.speed,
                OnlineSpeedLimits.kmh(t.optString("maxspeed")).takeIf { kind.speed }, heading, eitherWay = heading != null,
            )
        }
        return out.toList()
    }

    private fun degrees(v: String): Int? {
        val i = POINTS.indexOf(v.trim().uppercase())
        if (i >= 0) return Math.round(i * 22.5).toInt()
        return v.trim().toDoubleOrNull()?.takeIf { it in 0.0..360.0 }?.let { Math.round(it).toInt() % 360 }
    }
}
