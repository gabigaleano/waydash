package com.recon.dash.search

import com.recon.dash.dash.nav.GeoPoint
import kotlinx.coroutines.delay

/**
 * How far the places of the search list are by road, all from one starting point. The phone works them
 * out a few at a time, so that a route asked for meanwhile never waits for the whole list; the ones its
 * map doesn't reach go to the internet together, once the rider stops typing. What nobody knows stays out.
 */
class RoadDistances(
    private val onPhone: suspend (List<GeoPoint>) -> List<Double?>,
    private val online: suspend (List<GeoPoint>) -> List<Double?>,
) {
    private val known = HashMap<GeoPoint, Double>()
    /** Past the phone's map: not worth asking it again. */
    private val offMap = HashSet<GeoPoint>()

    /** Tells [show] all that is known, each time there is more. */
    suspend fun find(places: List<GeoPoint>, show: (Map<GeoPoint, Double>) -> Unit) {
        show(known.toMap())
        for (some in places.distinct().filter { it !in known && it !in offMap }.chunked(AT_ONCE)) {
            some.zip(onPhone(some)).forEach { (place, meters) -> if (meters != null) known[place] = meters else offMap += place }
            show(known.toMap())
        }
        val left = places.distinct().filter { it !in known }
        if (left.isEmpty()) return
        delay(SETTLED_MS)
        left.zip(online(left)).forEach { (place, meters) -> if (meters != null) known[place] = meters }
        show(known.toMap())
    }

    companion object {
        const val AT_ONCE = 4
        const val SETTLED_MS = 600L
    }
}
