package com.recon.dash.weather

import kotlin.math.exp
import kotlin.math.roundToInt

/** How many of [OpenMeteo.MODELS], had all answered, expect rain and a storm in an hour. */
data class Agreement(val rain: Double, val storm: Int) {
    companion object {
        /** Fewer answers than this say nothing about agreement (some models reach only a few days). */
        private const val MIN_MODELS = 3

        fun of(precipitation: List<Double>, codes: List<Int>): Agreement? {
            if (precipitation.size < MIN_MODELS) return null
            val wet = precipitation.count { it >= RouteWeather.RAIN_MM }
            return Agreement(wet.toDouble() * OpenMeteo.MODELS.size / precipitation.size, codes.count { it in RouteWeather.STORM_CODES })
        }
    }
}

/**
 * Open-Meteo's probability overstates rain in Argentina: with 50 to 60 % it rained 30 % of the time.
 * Logistic fit of that probability and the models that agree to what five airports reported (Aeroparque,
 * Ezeiza, Rosario, Cordoba and Mar del Plata; 22,000 hours, June to December 2026). On weeks left out
 * of the fit, 50 to 60 % came out as 52 %.
 */
internal object RainChance {
    /** Percent, or null when there is nothing to work it out from. */
    fun percent(probability: Int?, agreement: Agreement?): Int? {
        if (probability == null) return null
        val p = probability / 100.0
        val x = if (agreement != null) -3.36 + 3.28 * p + 0.428 * agreement.rain else -3.39 + 4.46 * p
        return (100 / (1 + exp(-x))).roundToInt()
    }
}
