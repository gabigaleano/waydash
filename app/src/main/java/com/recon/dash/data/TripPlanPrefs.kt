package com.recon.dash.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** What the rider wants for every trip: tolls or not, and what is looked up in the route preview and, for the weather, also while riding. Off means not asked for at all, not just hidden. */
@Singleton
class TripPlanPrefs @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("trip_plan", Context.MODE_PRIVATE)

    private val _weather = MutableStateFlow(prefs.getBoolean(WEATHER, true))
    val weather = _weather.asStateFlow()

    private val _fuelStops = MutableStateFlow(prefs.getBoolean(FUEL_STOPS, true))
    val fuelStops = _fuelStops.asStateFlow()

    /** As the rider left it in the last preview. */
    var avoidTolls: Boolean
        get() = prefs.getBoolean(AVOID_TOLLS, false)
        set(on) = prefs.edit().putBoolean(AVOID_TOLLS, on).apply()

    fun setWeather(on: Boolean) {
        prefs.edit().putBoolean(WEATHER, on).apply()
        _weather.value = on
    }

    fun setFuelStops(on: Boolean) {
        prefs.edit().putBoolean(FUEL_STOPS, on).apply()
        _fuelStops.value = on
    }

    private companion object {
        const val WEATHER = "weather"
        const val FUEL_STOPS = "fuel_stops"
        const val AVOID_TOLLS = "avoid_tolls"
    }
}
