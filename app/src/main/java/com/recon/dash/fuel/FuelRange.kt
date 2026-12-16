package com.recon.dash.fuel

import android.content.Context
import com.recon.dash.dash.TelemetryBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class RangeReading(val km: Int, val atMs: Long)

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
        if (prefs.contains("km")) _last.value = RangeReading(prefs.getInt("km", 0), prefs.getLong("at", 0))
        highestKm = maxOf(prefs.getInt("highest_km", 0), _last.value?.km ?: 0).takeIf { it > 0 }
        scope.launch {
            var saved = _last.value
            TelemetryBus.packets.collect { p ->
                if (p.type != 0x0C || p.sub != 0x07 || p.raw.size != 2) return@collect
                val km = (p.raw[0].toInt() and 0xFF) * 256 + (p.raw[1].toInt() and 0xFF)
                if (km !in 1..999) return@collect
                val r = RangeReading(km, p.timestampMs)
                _last.value = r
                if (km > (highestKm ?: 0)) {
                    highestKm = km
                    prefs.edit().putInt("highest_km", km).apply()
                }
                if (saved?.km != km || r.atMs - (saved?.atMs ?: 0) >= SAVE_EVERY_MS) {
                    saved = r
                    prefs.edit().putInt("km", km).putLong("at", r.atMs).apply()
                }
            }
        }
    }
}
