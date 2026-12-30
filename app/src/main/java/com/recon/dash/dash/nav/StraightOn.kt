package com.recon.dash.dash.nav

import kotlin.math.abs

/**
 * The rider left the route and keeps going along another street. The router prefers avenues, so it
 * sent them back to the parallel one at every corner, even with the street they were on being
 * shorter and quicker (2026-12-29 drive: ten reroutes in 8 minutes along one street). A second
 * route with dearer turns shows what going straight on takes; this decides between the two.
 * Pure, JVM-testable.
 */
class StraightOn {
    private var lastAtMs = 0L
    private var lastHeading: Float? = null

    /** Reroutes in a row, after the first, with the rider still going the same way: turns not taken. */
    var ignored = 0
        private set

    /** A reroute because the rider left the route, heading [heading]. */
    fun onReroute(nowMs: Long, heading: Float?) {
        val before = lastHeading
        val sameWay = heading != null && before != null &&
            abs((heading - before + 540f) % 360f - 180f) <= SAME_WAY_DEG
        ignored = if (sameWay && nowMs - lastAtMs <= IN_A_ROW_MS) ignored + 1 else 0
        lastAtMs = nowMs
        lastHeading = heading
    }

    /** [straight] when it does stay longer on this street and is worth it, else [usual]. */
    fun pick(usual: Route, straight: Route): Route {
        val longer = firstTurnMeters(straight) > firstTurnMeters(usual) + 1.0
        val newToll = straight.hasToll != false && usual.hasToll == false
        // Each turn not taken says a little more that the rider wants this street.
        val slack = ignored.coerceAtMost(2) * maxOf(SLACK_S, usual.totalSeconds * SLACK_SHARE)
        return if (longer && !newToll && straight.totalSeconds <= usual.totalSeconds + slack) straight else usual
    }

    private fun firstTurnMeters(r: Route): Double =
        r.maneuvers.firstOrNull { it.type != ManeuverType.DEPART && it.type != ManeuverType.CONTINUE }?.cumulativeMeters ?: r.totalMeters

    companion object {
        /** What a change of street counts for in the second route. 30 still went back to the avenue. */
        const val TURN_PENALTY_S = 60
        private const val SAME_WAY_DEG = 45f
        /** Corners a few red lights apart are still in a row. */
        private const val IN_A_ROW_MS = 180_000L
        private const val SLACK_S = 60.0
        private const val SLACK_SHARE = 0.05
    }
}
