package com.recon.dash.ui.settings

import com.recon.dash.R
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.dash.DashConfig
import com.recon.dash.dash.nav.Router
import com.recon.dash.dash.nav.VoiceManager
import com.recon.dash.dash.nav.VoiceMode
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.FavoriteRepository
import com.recon.dash.data.FavoriteSlot
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.io.File
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val config: DashConfig,
    private val favoriteRepo: FavoriteRepository,
    private val router: Router,
    bikeArt: com.recon.dash.data.BikeArtStore,
    private val plan: com.recon.dash.data.TripPlanPrefs,
) : ViewModel() {

    val tripWeather = plan.weather
    val tripFuel = plan.fuelStops

    fun toggleTripWeather() = plan.setWeather(!plan.weather.value)
    fun toggleTripFuel() = plan.setFuelStops(!plan.fuelStops.value)

    val bike = bikeArt.look
    val bikeChosen = bikeArt.chosen

    private val voiceManager = VoiceManager.get(context)
    private val _voiceMode = MutableStateFlow(voiceManager.mode.value.name)
    val voiceMode = _voiceMode.asStateFlow()

    private val _musicApp = MutableStateFlow(config.musicApp)
    val musicApp = _musicApp.asStateFlow()

    private val _visibleSlots = MutableStateFlow(config.visibleCustomSlots)
    val visibleSlots = _visibleSlots.asStateFlow()


    private val _speedAlert = MutableStateFlow(config.speedAlertKmh)
    val speedAlert = _speedAlert.asStateFlow()


    private val _autoConnect = MutableStateFlow(config.autoConnect)
    val autoConnect = _autoConnect.asStateFlow()

    private val _redCameraAlerts = MutableStateFlow(config.redCameraAlerts)
    val redCameraAlerts = _redCameraAlerts.asStateFlow()

    fun toggleRedCameraAlerts() {
        val next = !_redCameraAlerts.value
        config.redCameraAlerts = next
        _redCameraAlerts.value = next
    }

    private val _speedCameraAlerts = MutableStateFlow(config.speedCameraAlerts)
    val speedCameraAlerts = _speedCameraAlerts.asStateFlow()

    fun toggleSpeedCameraAlerts() {
        val next = !_speedCameraAlerts.value
        config.speedCameraAlerts = next
        _speedCameraAlerts.value = next
    }

    fun toggleAutoConnect() {
        val next = !_autoConnect.value
        config.autoConnect = next
        _autoConnect.value = next
    }


    val customFavorites = favoriteRepo.observeAll()
        .map { list ->
            list.filter { it.slot != FavoriteSlot.HOME && it.slot != FavoriteSlot.OFFICE }
                .associateBy { it.slot }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val hasGraph: Boolean = router.graphExists()

    val tileCacheSize: String = computeTileCacheSize()

    private val musicApps = listOf(
        "",
        "com.spotify.music",
        "com.google.android.apps.youtube.music",
        "com.amazon.mp3",
    )

    private val speedAlertOptions = listOf(0, 60, 80, 100, 120)

    private val _streetNames = MutableStateFlow(voiceManager.streetNames.value)
    val streetNames = _streetNames.asStateFlow()

    fun toggleStreetNames() {
        val next = !_streetNames.value
        voiceManager.setStreetNames(next)
        _streetNames.value = next
    }

    fun cycleVoiceMode() {
        val modes = VoiceMode.entries
        val current = voiceManager.mode.value
        val next = modes[(current.ordinal + 1) % modes.size]
        voiceManager.setMode(next)
        _voiceMode.value = next.name
    }

    fun cycleMusicApp() {
        val current = _musicApp.value
        val idx = musicApps.indexOf(current)
        val next = musicApps[(idx + 1) % musicApps.size]
        config.musicApp = next
        _musicApp.value = next
    }


    fun cycleSpeedAlert() {
        val current = _speedAlert.value
        val idx = speedAlertOptions.indexOf(current)
        val next = speedAlertOptions[((if (idx < 0) 0 else idx) + 1) % speedAlertOptions.size]
        config.speedAlertKmh = next
        _speedAlert.value = next
    }

    fun toggleSlotVisibility(slot: FavoriteSlot) {
        val current = _visibleSlots.value.toMutableSet()
        if (slot.name in current) current.remove(slot.name)
        else current.add(slot.name)
        config.visibleCustomSlots = current
        _visibleSlots.value = current
    }

    private fun computeTileCacheSize(): String {
        var totalBytes = 0L
        val pmtilesDir = File(context.filesDir, "pmtiles")
        if (pmtilesDir.exists()) {
            totalBytes += pmtilesDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        val cacheDir = File(context.cacheDir, "tiles_gmaps")
        if (cacheDir.exists()) {
            totalBytes += cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        return when {
            totalBytes > 1_000_000_000 -> "%.1f GB".format(totalBytes / 1_000_000_000.0)
            totalBytes > 1_000_000 -> "%.1f MB".format(totalBytes / 1_000_000.0)
            totalBytes > 0 -> "%.0f KB".format(totalBytes / 1_000.0)
            else -> context.getString(R.string.settings_cache_empty)
        }
    }
}
