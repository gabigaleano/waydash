package com.recon.dash.speed

/**
 * Local speed rules that override the national (Ley 24.449) defaults the region build uses for
 * roads without a maxspeed tag.
 *
 * CABA: its own traffic code caps autopistas at 100 km/h, but the region build
 * (tools/region-build/build_speed_limits.py) estimates every untagged motorway at the national
 * 130 — e.g. stretches of the Autopista 9 de Julio Sur / Frondizi showed "130 est.". Applied in
 * the app so already-downloaded regions are fixed without a rebuild. Only ESTIMATED limits are
 * touched: a real maxspeed tag always wins.
 */
object LocalSpeedRules {
    const val CABA_MAX_KMH = 100

    /**
     * Simplified CABA boundary (lat, lon): General Paz, the Riachuelo and the river coast.
     * Accurate to a few hundred metres — good enough to cap estimates, not for anything legal.
     */
    private val CABA = arrayOf(
        doubleArrayOf(-34.5357, -58.4632),  // General Paz meets the river (Núñez)
        doubleArrayOf(-34.5446, -58.4867),  // Puente Saavedra
        doubleArrayOf(-34.5625, -58.5070),
        doubleArrayOf(-34.5850, -58.5260),
        doubleArrayOf(-34.6150, -58.5310),
        doubleArrayOf(-34.6390, -58.5292),  // Liniers
        doubleArrayOf(-34.6560, -58.5290),
        doubleArrayOf(-34.6700, -58.5100),
        doubleArrayOf(-34.6880, -58.4850),
        doubleArrayOf(-34.7050, -58.4610),  // Puente La Noria (Riachuelo)
        doubleArrayOf(-34.6800, -58.4300),
        doubleArrayOf(-34.6630, -58.4070),  // Puente Alsina
        doubleArrayOf(-34.6560, -58.3880),
        doubleArrayOf(-34.6510, -58.3740),  // Puente Pueyrredón
        doubleArrayOf(-34.6380, -58.3610),  // Vuelta de Rocha
        doubleArrayOf(-34.6390, -58.3480),  // Riachuelo mouth
        doubleArrayOf(-34.6150, -58.3430),  // Costanera Sur
        doubleArrayOf(-34.5900, -58.3650),  // Puerto / Retiro
        doubleArrayOf(-34.5560, -58.4100),  // Aeroparque
        doubleArrayOf(-34.5440, -58.4330),  // Ciudad Universitaria
    )
    private const val MIN_LAT = -34.71; private const val MAX_LAT = -34.53
    private const val MIN_LON = -58.54; private const val MAX_LON = -58.34

    fun inCaba(lat: Double, lon: Double): Boolean {
        if (lat < MIN_LAT || lat > MAX_LAT || lon < MIN_LON || lon > MAX_LON) return false
        var inside = false
        var j = CABA.size - 1
        for (i in CABA.indices) {
            val (yi, xi) = CABA[i].let { it[0] to it[1] }
            val (yj, xj) = CABA[j].let { it[0] to it[1] }
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** [limit] with local caps applied at ([lat], [lon]). */
    fun apply(limit: SpeedLimit?, lat: Double, lon: Double): SpeedLimit? = when {
        limit == null || !limit.estimated || limit.kmh <= CABA_MAX_KMH -> limit
        inCaba(lat, lon) -> SpeedLimit(CABA_MAX_KMH, estimated = true)
        else -> limit
    }
}
