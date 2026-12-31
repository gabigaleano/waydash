package com.recon.dash.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.dash.DashConfig
import com.recon.dash.dash.DashState
import com.recon.dash.dash.NavSessionManager
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.FavoriteRepository
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.media.MediaSessionListener
import com.recon.dash.media.NowPlaying
import com.recon.dash.fuel.FuelLevel
import com.recon.dash.fuel.RangeReading
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val favoriteRepo: FavoriteRepository,
    private val navSessionManager: NavSessionManager,
    private val config: DashConfig,
    private val router: com.recon.dash.dash.nav.Router,
    private val bikeArt: com.recon.dash.data.BikeArtStore,
    private val tripStore: com.recon.dash.trip.TripStore,
    private val plan: com.recon.dash.data.TripPlanPrefs,
) : ViewModel() {

    /** A trip left under way (app closed mid-ride) that can be continued; null when none. */
    val savedTrip = kotlinx.coroutines.flow.combine(tripStore.trip, navSessionManager.isNavigating) { t, navigating ->
        t.takeUnless { navigating }   // already under way: nothing to continue
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Puts the saved trip's remaining stops, and the route it followed, back in place; the caller then opens the navigation. */
    fun resumeTrip(): com.recon.dash.trip.SavedTrip? {
        val t = tripStore.trip.value ?: return null
        navSessionManager.setStops(t.stops)
        navSessionManager.keepTo(
            t.chosenShape?.let { com.recon.dash.dash.NavSessionManager.KeptRoute(com.recon.dash.trip.TripStore.decodeShape(it), t.chosenByRider) }
        )
        return t
    }

    /** Returns what was discarded, for [restoreTrip]. */
    fun discardTrip(): com.recon.dash.trip.SavedTrip? = tripStore.trip.value.also { tripStore.clear() }

    /** Undo of [discardTrip]; does nothing if another trip has started meanwhile. */
    fun restoreTrip(t: com.recon.dash.trip.SavedTrip) {
        if (tripStore.trip.value != null || navSessionManager.isNavigating.value) return
        tripStore.save(t.destName, t.destination, t.stops, t.options, t.chosenShape, t.chosenByRider)
    }

    /** The bike to show, or null for a home without one. Known at once, unlike its picture: the layout never jumps. */
    val bikeOnHome = bikeArt.onHome

    /** Its picture and its headlight glow, decoded off the main thread. */
    val bikeImages = bikeArt.onHome
        .map { look ->
            look?.let {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val bike = bikeArt.loadAssetFor(it.imageAsset, BIKE_HERO_HEIGHT_DP) ?: return@withContext null
                    bike to bikeArt.loadAssetFor(it.lightAsset, BIKE_HERO_HEIGHT_DP)
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)


    /** Dash link state for the header pill (READY/STREAMING = connected). */
    val dashState = com.recon.dash.dash.DashConnectionState.state

    /** Last range the dash reported; null until it has sent one. */
    val range = com.recon.dash.fuel.FuelRange.last

    /** Percent of the tank left, for the gauge; null when it is not known for sure. */
    val fuelPercent = combine(range, bikeArt.kmPerPercent) { r, slope -> FuelLevel.percent(r, slope) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, FuelLevel.percent(range.value, bikeArt.kmPerPercent.value))

    /** The reading to adjust the gauge with; null unless the dash is on, to look at it, and a bike is chosen. */
    val fuelToAdjust = combine(range, bikeArt.chosen, dashState) { r, bike, dash ->
        val on = dash == DashState.READY || dash == DashState.STREAMING
        r.takeIf { on && bike != null && FuelLevel.canAdjust(it) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The rider says the dash shows [percent] while it sent [reading]. */
    fun adjustFuel(reading: RangeReading, percent: Int) =
        bikeArt.setKmPerPercent(FuelLevel.kmPerPercent(reading, percent))

    private companion object {
        const val HERE_RADIUS_M = 200.0
        /** Height of the bike picture on Home (BikeHero's row). */
        const val BIKE_HERO_HEIGHT_DP = 158
    }

    /** Offline (Valhalla + EtaModel) minutes from the rider to Casa / Oficina; absent = unknown, 0 = already there. */
    private val _etaMinutes = MutableStateFlow<Map<FavoriteSlot, Int>>(emptyMap())
    val etaMinutes = _etaMinutes.asStateFlow()

    /** Recompute Casa/Oficina ETAs from [origin]. Silent no-op without the offline graph. */
    fun refreshEtas(origin: com.recon.dash.dash.nav.GeoPoint?) {
        origin ?: return
        viewModelScope.launch {
            if (router.load().isFailure) return@launch
            val out = HashMap<FavoriteSlot, Int>()
            for (slot in listOf(FavoriteSlot.HOME, FavoriteSlot.OFFICE)) {
                val place = favorites.value[slot] ?: continue
                val dest = com.recon.dash.dash.nav.GeoPoint(place.lat, place.lng)
                // Already there: 0 means "Estás acá" (no point routing a few metres).
                if (com.recon.dash.dash.nav.GeoPoint.distMeters(origin, dest) < HERE_RADIUS_M) {
                    out[slot] = 0; continue
                }
                val options = com.recon.dash.dash.nav.RouteOptions(avoidTolls = plan.avoidTolls)
                val r = router.route(origin, dest, options)
                val found = (r as? com.recon.dash.dash.nav.RouterResult.Success)?.let { listOf(it.route) + it.alternatives } ?: continue
                // The one the preview will open with, so both show the same time.
                val secs = found[com.recon.dash.dash.nav.ChosenRoute.suggested(found, options)].totalSeconds
                out[slot] = kotlin.math.max(1, kotlin.math.round(secs / 60.0).toInt())
            }
            _etaMinutes.value = out
        }
    }

    val favorites = favoriteRepo.observeAll()
        .map { list -> list.associateBy { it.slot } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _dashConnected = MutableStateFlow(false)
    val dashConnected = _dashConnected.asStateFlow()

    val nowPlaying = MediaSessionListener.nowPlaying

    val isNavigating = navSessionManager.isNavigating

    private val _musicAppPackage = MutableStateFlow(config.musicApp)
    val musicAppPackage = _musicAppPackage.asStateFlow()

    private val _visibleCustomSlots = MutableStateFlow(config.visibleCustomSlots)
    val visibleCustomSlots = _visibleCustomSlots.asStateFlow()

    fun setDashConnected(connected: Boolean) {
        _dashConnected.value = connected
    }

    fun refreshConfig() {
        _musicAppPackage.value = config.musicApp
        _visibleCustomSlots.value = config.visibleCustomSlots
    }
}
