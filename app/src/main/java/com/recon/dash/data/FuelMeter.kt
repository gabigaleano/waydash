package com.recon.dash.data

import kotlin.math.abs

/** Fuel burnt over a ride, and the part of the ride it was measured over. */
data class FuelUse(val litres: Double, val distanceMeters: Double)

/**
 * Fuel burnt during one ride, from two values the dash repeats every ~5 s:
 *  - 0C 07: range in km (checked against the dash's own screen, 2026-12-13: both 139).
 *  - 0C 25: percent left inside the current gauge bar, 25..0. The gauge has four bars of 25 %, so
 *    after 0 the value restarts at 25 for the next bar down. Which bar is lit is not sent.
 *
 * One percent is ~0.11 L, so a short ride is a rough figure; averages over several rides are not.
 */
class FuelMeter {
    companion object {
        const val TANK_LITRES = 11.0            // Guerrilla 450
        private const val BAR = 25              // percent per gauge bar
        private const val SLOSH = 2             // the level may tick back up a little on slopes
        private const val RANGE_STEP_KM = 8     // range change that means real fuel added / burnt
        private const val PAIR_MS = 6_000L      // both values must come from the same dash cycle
        private const val MIN_COVERAGE = 0.8    // share of the ride the dash must have been seen for
    }

    private class Reading(val value: Int, val atMs: Long)

    private var bar: Reading? = null
    private var range: Reading? = null
    private var lastBar = -1
    private var lastRange = 0
    private var usedPercent = 0
    private var firstMeters = 0.0
    private var lastMeters = 0.0

    @Synchronized fun onBarPercent(value: Int, atMs: Long, rideMeters: Double) {
        if (value !in 0..BAR) return
        bar = Reading(value, atMs)
        pair(rideMeters)
    }

    @Synchronized fun onRange(km: Int, atMs: Long, rideMeters: Double) {
        range = Reading(km, atMs)
        pair(rideMeters)
    }

    private fun pair(rideMeters: Double) {
        val b = bar ?: return
        val r = range ?: return
        if (abs(b.atMs - r.atMs) > PAIR_MS) return
        bar = null; range = null

        if (lastBar < 0) {
            firstMeters = rideMeters
        } else {
            val burnt = lastBar - b.value
            val rangeGain = r.value - lastRange
            usedPercent += when {
                burnt < -SLOSH && rangeGain > RANGE_STEP_KM -> 0            // refuelled: start from here
                burnt < -SLOSH -> burnt + BAR                               // moved on to the next bar
                burnt > BAR - SLOSH && rangeGain > -RANGE_STEP_KM -> burnt - BAR  // slosh back over the edge
                else -> burnt
            }
        }
        lastBar = b.value
        lastRange = r.value
        lastMeters = rideMeters
    }

    /** Null when the dash was not connected for most of the ride. */
    @Synchronized fun use(rideMeters: Double): FuelUse? {
        val covered = lastMeters - firstMeters
        if (lastBar < 0 || covered <= 0.0 || covered < rideMeters * MIN_COVERAGE) return null
        return FuelUse(usedPercent.coerceAtLeast(0) * TANK_LITRES / 100.0, covered)
    }
}

/** Below this the 1 % steps of the gauge dominate, so a km/l figure would be noise. */
private const val MIN_LITRES_FOR_KML = 0.5

/** km per litre over these rides, or null when too little fuel was measured to tell. */
fun List<RideRecord>.kmPerLitre(): Double? {
    val measured = filter { it.fuelLitres != null && it.fuelDistanceMeters != null }
    val litres = measured.sumOf { it.fuelLitres ?: 0.0 }
    if (litres < MIN_LITRES_FOR_KML) return null
    return measured.sumOf { it.fuelDistanceMeters ?: 0.0 } / 1000.0 / litres
}

fun formatLitres(litres: Double): String = if (litres < 0.1) "<0.1 L" else "≈%.1f L".format(litres)
