package com.recon.dash.ui.nav

import com.recon.dash.dash.nav.GeoPoint

/**
 * The way really ridden since the navigation began. The route is no use for it, being replaced at each
 * reroute, nor is the ride being recorded, which may have begun long before. It takes the same fixes as
 * [com.recon.dash.data.RideTracker], so the figures match those of the saved ride. Pure, JVM-testable.
 */
class TripTrace {
    private val track = ArrayList<GeoPoint>()

    var startedAtMs: Long? = null
        private set
    var meters = 0.0
        private set
    var maxKmh = 0.0
        private set

    val points: List<GeoPoint> get() = track.toList()

    fun add(at: GeoPoint, speedMps: Float, accuracyM: Float, ageMs: Long, nowMs: Long) {
        if (ageMs > MAX_AGE_MS || accuracyM > MAX_ACCURACY_M) return
        val last = track.lastOrNull()
        if (last != null) {
            val step = GeoPoint.distMeters(last, at)
            if (step < MIN_STEP_M) return
            meters += step
        } else {
            startedAtMs = nowMs
        }
        track.add(at)
        maxKmh = maxOf(maxKmh, speedMps * 3.6)
    }

    companion object {
        private const val MAX_AGE_MS = 10_000L
        private const val MAX_ACCURACY_M = 50f
        private const val MIN_STEP_M = 5.0
    }
}

/** What became of the ride once at the destination. */
sealed class RideSaved {
    /** In the list of rides, under [id]. */
    data class Yes(val id: Long) : RideSaved()
    /** Still being recorded: the dash is connected, so the ride goes on until the bike is off. */
    data object WhenOff : RideSaved()
    /** Still being recorded, with the dash just gone: over in a couple of minutes. */
    data object Soon : RideSaved()
    data object TooShort : RideSaved()
}

/** When a saved ride began and ended. */
data class RideSpan(val id: Long, val startMs: Long, val endMs: Long)

/** Shorter rides are not saved: RideRecorder.MIN_RIDE_DISTANCE_M, which is private there. */
internal const val MIN_SAVED_RIDE_M = 100.0
/** The end of a ride is worked out from another clock. */
private const val CLOCKS_APART_MS = 5_000L

/**
 * [startedAtMs]: first point of this navigation, null if nothing was recorded (too slow, or a poor signal). [meters]: length of the
 * whole recording at arrival. Null when there is nothing certain to say.
 */
fun rideSaved(
    rides: List<RideSpan>, startedAtMs: Long?, arrivedAtMs: Long, meters: Double, recording: Boolean, dashUp: Boolean,
): RideSaved? {
    if (startedAtMs == null) return null
    rides.firstOrNull { it.startMs <= startedAtMs && it.endMs >= arrivedAtMs - CLOCKS_APART_MS }?.let { return RideSaved.Yes(it.id) }
    if (meters < MIN_SAVED_RIDE_M) return if (recording) null else RideSaved.TooShort
    return if (recording && dashUp) RideSaved.WhenOff else RideSaved.Soon
}
