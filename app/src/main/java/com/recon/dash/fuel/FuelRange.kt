package com.recon.dash.fuel

import android.content.Context
import com.recon.dash.dash.TelemetryBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

/** [barPercent]: percent left inside the current bar of the dash's fuel gauge; null until it comes. See [FuelLevel]. */
data class RangeReading(val km: Int, val atMs: Long, val barPercent: Int? = null)

/** Joins the range and the bar percent, which the dash repeats every ~5 s in separate messages. */
internal class RangePairing(private var reading: RangeReading?) {
    private var bar = 0
    private var barAtMs: Long? = null

    fun onRange(km: Int, atMs: Long): RangeReading =
        RangeReading(km, atMs, bar.takeIf { together(barAtMs, atMs) }).also { reading = it }

    fun onBar(percent: Int, atMs: Long): RangeReading? {
        bar = percent
        barAtMs = atMs
        val r = reading ?: return null
        return (if (together(r.atMs, atMs)) r.copy(barPercent = percent) else r).also { reading = it }
    }

    private fun together(a: Long?, b: Long) = a != null && abs(a - b) <= TOGETHER_MS

    private companion object {
        const val TOGETHER_MS = 12_000L     // two dash cycles, in case a message is lost
    }
}

/** Last range (km) the dash reported, kept on disk so a trip can be planned with the bike off. */
object FuelRange {
    private const val SAVE_EVERY_MS = 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _last = MutableStateFlow<RangeReading?>(null)
    val last = _last.asStateFlow()

    /** Highest range seen: what the dash shows right after filling up. Null before the first reading. */
    @Volatile var highestKm: Int? = null
        private set

    fun init(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences("fuel_range", Context.MODE_PRIVATE)
        if (prefs.contains("km")) _last.value = RangeReading(
            prefs.getInt("km", 0), prefs.getLong("at", 0), prefs.getInt("bar", -1).takeIf { it >= 0 },
        )
        highestKm = maxOf(prefs.getInt("highest_km", 0), _last.value?.km ?: 0).takeIf { it > 0 }
        scope.launch {
            var saved = _last.value
            val pairing = RangePairing(saved)
            TelemetryBus.packets.collect { p ->
                if (p.type != 0x0C) return@collect
                val bytes = p.raw.map { it.toInt() and 0xFF }
                val r = when {
                    p.sub == 0x07 && bytes.size == 2 -> {
                        val km = bytes[0] * 256 + bytes[1]
                        if (km !in 1..999) return@collect
                        if (km > (highestKm ?: 0)) {
                            highestKm = km
                            prefs.edit().putInt("highest_km", km).apply()
                        }
                        pairing.onRange(km, p.timestampMs)
                    }
                    p.sub == 0x25 && bytes.size == 1 -> pairing.onBar(bytes[0], p.timestampMs) ?: return@collect
                    else -> return@collect
                }
                _last.value = r
                val s = saved
                if (s?.km != r.km || s.barPercent != r.barPercent || r.atMs - s.atMs >= SAVE_EVERY_MS) {
                    saved = r
                    prefs.edit().putInt("km", r.km).putLong("at", r.atMs).putInt("bar", r.barPercent ?: -1).apply()
                }
            }
        }
    }
}
