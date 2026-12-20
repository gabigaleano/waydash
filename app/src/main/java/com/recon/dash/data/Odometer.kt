package com.recon.dash.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

import javax.inject.Inject
import javax.inject.Singleton

/**
 * The bike never sends its odometer (the dash leaves those telemetry fields at 0), so it is
 * estimated: the last number the rider read on the dash plus the recorded distance since then.
 */
data class OdometerState(
    /** Last real reading; 0 = never entered. */
    val readingKm: Int = 0,
    /** When it was read, epoch millis; 0 = unknown (entered before readings were dated). */
    val readingAtMs: Long = 0,
    /** Recorded GPS distance since that reading, uncorrected. */
    val metersSince: Double = 0.0,
    /** Bike odometer km per GPS km, learnt from pairs of readings. */
    val factor: Double = 1.0,
) {
    val isSet: Boolean get() = readingKm > 0

    /** [extraMeters]: the part of a ride in progress that is not in [metersSince] yet. */
    fun estimateKm(extraMeters: Double = 0.0): Int =
        if (!isSet) 0 else (readingKm + (metersSince + extraMeters) * factor / 1000.0).roundToInt()

    /** Adds recorded distance. Without a first reading there is nothing to count from. */
    fun plusMeters(meters: Double): OdometerState =
        if (!isSet || meters <= 0) this else copy(metersSince = metersSince + meters)

    /** A number read on the dash: it replaces the estimate, higher or lower, and may tune [factor]. */
    fun withReading(km: Int, atMs: Long): OdometerState {
        val gpsKm = metersSince / 1000.0
        val ratio = if (isSet && gpsKm >= MIN_CALIBRATION_KM) (km - readingKm) / gpsKm else null
        // Further off than instruments ever are: rides that were not recorded, or a typo.
        val learnt = ratio?.takeIf { it in PLAUSIBLE_RATIO }
        return OdometerState(
            readingKm = km,
            readingAtMs = atMs,
            factor = if (learnt != null) (factor + learnt) / 2 else factor,
        )
    }

    companion object {
        /** Readings are whole km: over a shorter stretch the rounding alone would be over 1%. */
        const val MIN_CALIBRATION_KM = 100.0
        val PLAUSIBLE_RATIO = 0.97..1.06
    }
}

/** Keeps [OdometerState] in SharedPreferences. */
@Singleton
class OdometerStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("garage", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        OdometerState(
            readingKm = prefs.getInt(KEY_ODO, 0),
            readingAtMs = prefs.getLong(KEY_READ_AT, 0),
            metersSince = prefs.getFloat(KEY_METERS, 0f).toDouble(),
            factor = prefs.getFloat(KEY_FACTOR, 1f).toDouble(),
        )
    )
    val state = _state.asStateFlow()

    @Synchronized
    fun addMeters(meters: Double) = save(_state.value.plusMeters(meters))

    @Synchronized
    fun setReading(km: Int, atMs: Long = System.currentTimeMillis()) = save(_state.value.withReading(km, atMs))

    private fun save(s: OdometerState) {
        prefs.edit()
            .putInt(KEY_ODO, s.readingKm)
            .putLong(KEY_READ_AT, s.readingAtMs)
            .putFloat(KEY_METERS, s.metersSince.toFloat())
            .putFloat(KEY_FACTOR, s.factor.toFloat())
            .apply()
        _state.value = s
    }

    private companion object {
        /** The plain odometer of earlier versions: it becomes the first reading. */
        const val KEY_ODO = "odometer_km"
        const val KEY_READ_AT = "odometer_read_at"
        const val KEY_METERS = "odometer_meters_since"
        const val KEY_FACTOR = "odometer_factor"
    }
}
