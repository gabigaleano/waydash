package com.recon.dash.dash.nav

/** Maneuver glyphs the dash understands. Glyph byte codes were verified on fw 11.63 via the
 *  active probe (see captures/2026-08-05-bench-ownapp/SPEC.md); [Maneuver.dashCode] maps each
 *  type to its verified code and falls back to continue (0x09) for anything unmapped. */
enum class ManeuverType { CONTINUE, TURN_LEFT, TURN_RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT,
    SHARP_LEFT, SHARP_RIGHT, UTURN, ROUNDABOUT, DEPART, ARRIVE,
    // Fork / keep / ramp maneuvers — distinct from a plain slight turn. The dash has dedicated
    // fork/keep glyphs (SPEC 0x1F/0x20), so these must NOT collapse to SLIGHT_* (that showed a
    // slight-turn arrow for a "keep left"). See captures/2026-08-05-bench-ownapp/SPEC.md.
    KEEP_LEFT, KEEP_RIGHT,
    // Merge onto a road: MERGE_RIGHT = you move rightwards into traffic coming from your left side
    // (Valhalla kMergeRight). The dash has dedicated merge glyphs (calibrated 2026-12-10).
    MERGE_LEFT, MERGE_RIGHT,
    FERRY;

    companion object {
        /** Map an OSRM step maneuver (type + modifier) to our enum. */
        fun fromOsrm(type: String?, modifier: String?): ManeuverType = when (type) {
            "depart"   -> DEPART
            "arrive"   -> ARRIVE
            "roundabout", "rotary" -> ROUNDABOUT
            // Fork / merge / ramp are "keep" maneuvers (bear left/right onto a branch), NOT slight
            // turns — give them the dash's dedicated keep glyph so they don't look like a turn.
            "merge" ->
                when (modifier) {
                    "left", "slight left", "sharp left"    -> MERGE_LEFT
                    "right", "slight right", "sharp right" -> MERGE_RIGHT
                    else                                    -> CONTINUE
                }
            "fork", "on ramp", "off ramp" ->
                when (modifier) {
                    "left", "slight left", "sharp left"    -> KEEP_LEFT
                    "right", "slight right", "sharp right" -> KEEP_RIGHT
                    else                                    -> CONTINUE
                }
            "end of road", "turn", "new name", "continue" ->
                when (modifier) {
                    "left"         -> TURN_LEFT
                    "right"        -> TURN_RIGHT
                    "slight left"  -> SLIGHT_LEFT
                    "slight right" -> SLIGHT_RIGHT
                    "sharp left"   -> SHARP_LEFT
                    "sharp right"  -> SHARP_RIGHT
                    "uturn"        -> UTURN
                    else           -> CONTINUE
                }
            else -> CONTINUE
        }
    }
}

/** One routing instruction located at a point along the geometry. */
data class Maneuver(
    val type: ManeuverType,
    val instruction: String,
    val location: GeoPoint,
    /**
     * Cumulative distance (m) from the route start to this maneuver's location, measured on the
     * SAME haversine polyline axis that [NavEngine] snaps onto. This is what makes
     * distance-to-turn (`cumulativeMeters - snappedCumulative`) correct.
     */
    val cumulativeMeters: Double,
    /** Roundabout exit number (Valhalla roundabout_exit_count); 0 when not a roundabout. */
    val roundaboutExitCount: Int = 0,
    /** Valhalla's own maneuver length (m); kept for logging/diagnostics only, not for distances. */
    val valhallaLengthM: Double = 0.0,
    /** Name of the road this maneuver travels along (Valhalla street_names); empty if unnamed. */
    val streetName: String = "",
    /** Valhalla's spoken cue for the approach ("Gire a la derecha en Avenida Corrientes."), with the
     *  road name and exit signs; empty when the route came from elsewhere (OSRM). */
    val verbalAlert: String = "",
    /** Valhalla's spoken cue for the turn itself. When the next turn follows right after, it already
     *  says both ("Gire a la derecha. Luego, gire a la izquierda."). Empty when not from Valhalla. */
    val verbalPre: String = "",
    /** What the road sign says ("AU7"), for the phone's turn card; empty when there is none on record. */
    val sign: String = "",
    /** Leaves a motorway or trunk road. */
    val isExit: Boolean = false,
) {
    /**
     * Dash maneuver glyph byte for the big arrow (05 02), per the rider's calibration table below.
     */
    val dashCode: Int get() = when (type) {
        // Table rebuilt 2026-12-10 from the rider's own calibration on this bike (Settings → Dash
        // → Calibrar flechas, Map mode): each code shown alone on the dash, rider tapped what it
        // drew. The old table was read off a video and had left/right swapped (0x14 is LEFT).
        // No plain "straight" arrow exists in 0x00..0x32; 0x09 draws the pin/flag, kept for
        // continue/depart/arrive as before.
        ManeuverType.CONTINUE, ManeuverType.DEPART -> 0x09
        ManeuverType.ARRIVE       -> 0x09
        ManeuverType.TURN_LEFT    -> 0x14
        ManeuverType.TURN_RIGHT   -> 0x15
        ManeuverType.SHARP_LEFT   -> 0x16
        ManeuverType.SHARP_RIGHT  -> 0x17
        ManeuverType.SLIGHT_LEFT  -> 0x18
        ManeuverType.SLIGHT_RIGHT -> 0x19
        // U-turn to the LEFT (Argentine side) = 0x3D, found in the small-arrow pass, whose table
        // matched the big arrow on every other code. (0x1A is the right-hand/India U-turn.)
        ManeuverType.UTURN        -> 0x3D
        ManeuverType.FERRY        -> 0x3E   // boat icon (photo 22:18:52)
        ManeuverType.KEEP_RIGHT   -> 0x27
        ManeuverType.KEEP_LEFT    -> 0x28
        // Second calibration pass: 0x23 = merge glyph with traffic coming from the LEFT (you move
        // right), 0x24 = from the RIGHT. 0x25/0x26 repeat the pair.
        ManeuverType.MERGE_RIGHT  -> 0x23
        ManeuverType.MERGE_LEFT   -> 0x24
        // Rider's choice: roundabouts drawn the Argentine way (counter-clockwise). Calibrated
        // 2026-12-10: 0x32..0x3A = ↺ with exit number 1..9 (photo confirmed "8" on 0x39);
        // 0x31 = ↺ without a number, used when the exit count is unknown.
        // (0x0B..0x13 are the clockwise/India versions, not used.)
        ManeuverType.ROUNDABOUT   ->
            if (roundaboutExitCount in 1..9) 0x31 + roundaboutExitCount else 0x31
    }
}

/**
 * A computed road route from origin to destination.
 *
 * NOT a data class: it holds a [DoubleArray] ([cumulative]) whose structural equality is
 * identity-based, which broke `data class` equals/hashCode and corrupted StateFlow dedup.
 * Equality is instead based on a monotonic [routeId] assigned at creation, so each distinct
 * route generation (initial route, each reroute) is a distinct value for flow purposes.
 */
class Route(
    val geometry: List<GeoPoint>,
    val maneuvers: List<Maneuver>,
    val totalMeters: Double,
    val totalSeconds: Double,
    /** Cumulative distance (m) at each geometry vertex — same length as [geometry]. */
    val cumulative: DoubleArray,
    val routeId: Long = nextRouteId(),
    /**
     * Realistic elapsed seconds ([EtaModel]) at the start of each maneuver — same indexing as
     * [maneuvers]. Empty when the router gave no per-maneuver times; the ETA then falls back to
     * scaling [totalSeconds] by distance.
     */
    val maneuverStartSeconds: DoubleArray = DoubleArray(0),
    /** Goes through a toll the map knows of; null when the router doesn't say (online). */
    val hasToll: Boolean? = null,
    /** It crosses water by ferry; false also when the router doesn't say. */
    val hasFerry: Boolean = false,
) {
    val destination: GeoPoint? get() = geometry.lastOrNull()

    /**
     * Seconds still to ride once [traveledMeters] of the route are behind the rider, from the
     * per-maneuver times: a slow stretch ahead isn't averaged with a fast one already ridden.
     * (Scaling the whole-route time by distance gave the last km through microcentro the speed
     * of the autopista before it: "1 min" for 650 m of city streets.) Linear within a maneuver.
     * Null when per-maneuver times aren't available.
     */
    fun remainingSecondsAt(traveledMeters: Double): Double? {
        val n = maneuvers.size
        if (n == 0 || maneuverStartSeconds.size != n || totalSeconds <= 0 || totalMeters <= 0) return null
        val d = traveledMeters.coerceIn(0.0, totalMeters)
        var k = 0 // last maneuver that starts at or before d
        while (k + 1 < n && maneuvers[k + 1].cumulativeMeters <= d) k++
        val startM = maneuvers[k].cumulativeMeters
        val endM = if (k + 1 < n) maneuvers[k + 1].cumulativeMeters else totalMeters
        val startS = maneuverStartSeconds[k]
        val endS = if (k + 1 < n) maneuverStartSeconds[k + 1] else totalSeconds
        val frac = if (endM > startM) ((d - startM) / (endM - startM)).coerceIn(0.0, 1.0) else 1.0
        return (totalSeconds - (startS + (endS - startS) * frac)).coerceAtLeast(0.0)
    }

    override fun equals(other: Any?): Boolean = other is Route && other.routeId == routeId
    override fun hashCode(): Int = routeId.hashCode()

    companion object {
        private val routeCounter = java.util.concurrent.atomic.AtomicLong(0L)
        fun nextRouteId(): Long = routeCounter.incrementAndGet()
    }
}
