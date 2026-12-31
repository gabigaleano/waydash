package com.recon.dash.fuel

import kotlin.math.abs

/**
 * Percent of the tank left, as the dash's own gauge shows it: four bars of 25 %.
 *
 * The dash sends the percent left inside the current bar (0C 25) but not which bar that is. The
 * range it sends with it tells, as it goes down in a straight line with the level. That line was
 * measured on 186 readings of one Guerrilla 450 (2026-12-20..31, 235 to 113 km), none further than
 * 8.6 from it, and checked against a photo of the dash: 139 km with two bars lit.
 *
 * Its slope depends on the tank and the use, so on another bike the rider points at the gauge that
 * looks like the dash's, once ([kmPerPercent]). Guessing it from the tank size, or learning it from
 * the readings alone, ended up a whole bar off too often.
 */
object FuelLevel {
    private const val BARS = 4
    private const val BAR = 25

    /** Range the dash still gives with the gauge empty, in percent of the tank. */
    private const val RESERVE = 33.4

    /** Further than this from the line, the reading could as well be the next bar. */
    private const val MAX_OFF = 9.0

    /** Below this the last bar is hardly seen on the dash, so the rider may not count it. */
    private const val MIN_SEEN = 4

    private val measured = mapOf("grr450" to 1.739)

    /** Km of range per percent of the tank, for a model it was measured on. */
    fun defaultFor(modelId: String): Double? = measured[modelId]

    /** Null when it cannot be told: a bike not adjusted yet, half a reading, or one that does not fit. */
    fun percent(reading: RangeReading?, kmPerPercent: Double?): Int? {
        if (reading == null || kmPerPercent == null) return null
        val expected = reading.km / kmPerPercent - RESERVE
        val level = options(reading).minByOrNull { abs(it - expected) } ?: return null
        return level.takeIf { abs(it - expected) <= MAX_OFF }
    }

    /** The levels this reading may stand for, one per bar, emptiest first. */
    fun options(reading: RangeReading): List<Int> {
        val inBar = reading.barPercent?.takeIf { it in 0..BAR } ?: return emptyList()
        return (0 until BARS).map { it * BAR + inBar }
    }

    /** Whether the four options can be told apart by looking at the dash. */
    fun canAdjust(reading: RangeReading?): Boolean = reading?.barPercent?.let { it in MIN_SEEN..BAR } == true

    /** The slope that makes [reading] stand for [percent], the level the rider sees on the dash. */
    fun kmPerPercent(reading: RangeReading, percent: Int): Double = reading.km / (percent + RESERVE)

    /** How full each bar is, 0..1, from the empty end. */
    fun bars(percent: Int): List<Float> =
        (0 until BARS).map { ((percent - it * BAR) / BAR.toFloat()).coerceIn(0f, 1f) }
}
