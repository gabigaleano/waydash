package com.recon.dash.ui.route

import com.recon.dash.R

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.ManeuverType
import com.recon.dash.dash.nav.OsrmClient
import com.recon.dash.dash.nav.Route
import com.recon.dash.dash.nav.RouteOptions
import com.recon.dash.dash.nav.Router
import com.recon.dash.dash.nav.RouterResult
import com.recon.dash.fuel.FuelPlan
import com.recon.dash.fuel.FuelRange
import com.recon.dash.fuel.FuelStations
import com.recon.dash.fuel.OnlineFuelStations
import com.recon.dash.fuel.RouteStation
import com.recon.dash.trip.TripStop
import com.recon.dash.data.kmPerLitre
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class RouteChoice(
    val distanceText: String,
    val etaText: String,
    val turnCount: Int,
    val isSelected: Boolean,
)

sealed class RoutePreviewState {
    object Loading : RoutePreviewState()
    object NoGraph : RoutePreviewState()
    data class Ready(
        val destinationName: String,
        val distanceText: String,
        val etaText: String,
        val turnCount: Int,
        val maneuvers: List<String>,
        val alternatives: List<RouteChoice> = emptyList(),
        val avoidTolls: Boolean = false,
        val mode: com.recon.dash.dash.nav.RideMode = com.recon.dash.dash.nav.RideMode.BALANCED,
        val isOnlineRoute: Boolean = false,
        /** The bundle to offer for offline download for this route's origin, if any + not installed. */
        val downloadableRegionName: String? = null,
        /** Null while it is being worked out, or when there is nothing to say. */
        val fuel: com.recon.dash.fuel.TripFuel? = null,
        val fuelStopAdded: Boolean = false,
        /** Still asking OpenStreetMap for the stations outside the downloaded region. */
        val fuelSearching: Boolean = false,
    ) : RoutePreviewState()
    data class Error(val message: String) : RoutePreviewState()
    /**
     * Routing failed and the origin falls in a region whose map isn't installed — offer to download
     * it right here instead of a dead-end "Retry". [available] is false for regions not yet hosted.
     */
    data class RegionMissing(
        val regionId: String,
        val regionName: String,
        val sizeMb: Int,
        val available: Boolean,
    ) : RoutePreviewState()
}

/** Key on the preview's back-stack entry where search / pick-on-map leave the place chosen for a stop. */
const val STOP_PICK_KEY = "stopPick"

/** "index|lat|lng|name": index -1 adds a stop, otherwise replaces that one. */
fun encodeStopPick(index: Int, name: String, location: GeoPoint): String =
    "$index|${location.lat}|${location.lng}|$name"

internal fun decodeStopPick(s: String): Pair<Int, TripStop>? {
    val parts = s.split('|', limit = 4)
    if (parts.size < 4) return null
    val index = parts[0].toIntOrNull() ?: return null
    val lat = parts[1].toDoubleOrNull() ?: return null
    val lng = parts[2].toDoubleOrNull() ?: return null
    return index to TripStop(parts[3], GeoPoint(lat, lng))
}

@HiltViewModel
class RoutePreviewViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val savedStateHandle: SavedStateHandle,
    private val router: Router,
    private val regionManager: com.recon.dash.data.RegionManager,
    private val navSessionManager: com.recon.dash.dash.NavSessionManager,
    private val bikes: com.recon.dash.data.BikeArtStore,
    private val rides: com.recon.dash.data.RideRecordDao,
) : ViewModel() {

    private val _state = MutableStateFlow<RoutePreviewState>(RoutePreviewState.Loading)
    val state = _state.asStateFlow()

    private val _selectedGeometry = MutableStateFlow<List<com.recon.dash.dash.nav.GeoPoint>>(emptyList())
    val selectedGeometry = _selectedGeometry.asStateFlow()

    private val destName: String = savedStateHandle.get<String>("destName") ?: context.getString(R.string.route_destination_default)
    val destLat: Double = savedStateHandle.get<String>("destLat")?.toDoubleOrNull() ?: 0.0
    val destLng: Double = savedStateHandle.get<String>("destLng")?.toDoubleOrNull() ?: 0.0
    private val originLat: Double = savedStateHandle.get<String>("originLat")?.toDoubleOrNull() ?: 0.0
    private val originLng: Double = savedStateHandle.get<String>("originLng")?.toDoubleOrNull() ?: 0.0

    /**
     * Places to go through on the way, in order: the rider's own and, once added, the fuel stops.
     * All of them can be moved, replaced or removed; this exact list goes to the navigation.
     */
    private val _stops = MutableStateFlow<List<TripStop>>(emptyList())
    val stops = _stops.asStateFlow()
    val canAddStop: Boolean get() = _stops.value.count { !it.isFuel } < TripStop.MAX_USER_STOPS

    private var allRoutes: List<Route> = emptyList()
    private var selectedIndex = 0
    private var avoidTolls = false
    private var mode = com.recon.dash.dash.nav.RideMode.BALANCED
    private var usedOnlineRouting = false
    private var fuelJob: Job? = null
    private var routeJob: Job? = null

    init {
        calculateRoute()
    }

    /** A place chosen in search or on the map for a stop ([encodeStopPick]): adds it, or replaces that stop. */
    fun applyStopPick(encoded: String) {
        val (index, place) = decodeStopPick(encoded) ?: return
        val list = _stops.value
        _stops.value = if (index in list.indices) {
            // A fuel stop moved to another place is still where the rider refuels.
            val stop = if (list[index].isFuel) TripStop.fuel(com.recon.dash.fuel.FuelStation(place.name, place.location)) else place
            list.toMutableList().also { it[index] = stop }
        } else if (canAddStop) list + place else return
        calculateRoute()
    }

    fun removeStop(index: Int) {
        if (index !in _stops.value.indices) return
        _stops.value = _stops.value.filterIndexed { i, _ -> i != index }
        calculateRoute()
    }

    /** Moves the stop at [index] one place earlier ([delta] -1) or later (+1). */
    fun moveStop(index: Int, delta: Int) {
        val list = _stops.value.toMutableList()
        val to = index + delta
        if (index !in list.indices || to !in list.indices) return
        list.add(to, list.removeAt(index))
        _stops.value = list
        calculateRoute()
    }

    fun retry() {
        calculateRoute()
    }

    fun selectAlternative(index: Int) {
        if (index in allRoutes.indices) {
            selectedIndex = index
            updateReadyState()
        }
    }

    fun toggleAvoidTolls() {
        avoidTolls = !avoidTolls
        calculateRoute()
    }

    fun setMode(newMode: com.recon.dash.dash.nav.RideMode) {
        if (newMode == mode) return
        mode = newMode
        calculateRoute()
    }

    fun getSelectedRoute(): Route? = allRoutes.getOrNull(selectedIndex)

    private fun calculateRoute() {
        _state.value = RoutePreviewState.Loading
        routeJob?.cancel()
        routeJob = viewModelScope.launch {
            val from = GeoPoint(originLat, originLng)
            val to = GeoPoint(destLat, destLng)
            val via = _stops.value.map { it.location }

            // Try offline (Valhalla) first when a graph is loadable, then ALWAYS fall back to
            // online (OSRM) before giving up — a missing/other-region extract must not block a
            // route when the network is available.
            var result: RouterResult = RouterResult.Failure(
                com.recon.dash.dash.nav.RouterError.GraphNotLoaded("not attempted")
            )
            if (router.graphExists() && router.load().isSuccess) {
                usedOnlineRouting = false
                result = router.route(
                    from, to,
                    RouteOptions(mode = mode, avoidTolls = avoidTolls, alternativeRoutes = true),
                    via = via,
                )
            }
            if (result is RouterResult.Failure) {
                // Offline unavailable or failed (e.g. outside the loaded extract) — try the network.
                usedOnlineRouting = true
                val offline = result
                result = routeOnline(from, to, via)
                // Outside the offline region with no network: the offline route to the border beats nothing.
                val offGraph = ((offline as? RouterResult.Failure)?.error as? com.recon.dash.dash.nav.RouterError.OffGraph)
                if (result is RouterResult.Failure && offGraph != null && offGraph.usableOffline) {
                    usedOnlineRouting = false
                    result = offGraph.offline
                }
            }

            when (result) {
                is RouterResult.Success -> {
                    allRoutes = listOf(result.route) + result.alternatives
                    selectedIndex = 0
                    updateReadyState()
                }
                is RouterResult.Failure -> {
                    allRoutes = emptyList()
                    // Both offline AND online failed. If the origin is inside the configured region
                    // but its offline data isn't installed, offer to download it (the durable fix).
                    val manifest = regionManager.manifest()
                    if (manifest != null && regionManager.isInRegion(originLat, originLng) && !regionManager.isRoutingInstalled()) {
                        _state.value = RoutePreviewState.RegionMissing(
                            regionId = manifest.id,
                            regionName = manifest.name,
                            sizeMb = manifest.totalDownloadMb,
                            available = true,
                        )
                    } else {
                        val msg = when (val err = result.error) {
                            is com.recon.dash.dash.nav.RouterError.GraphNotLoaded -> err.message
                            is com.recon.dash.dash.nav.RouterError.NoRouteFound ->
                                context.getString(if (via.isEmpty()) R.string.route_error_no_route else R.string.route_error_no_route_stops)
                            is com.recon.dash.dash.nav.RouterError.RoutingFailed -> context.getString(R.string.route_error_routing, err.cause.message)
                            is com.recon.dash.dash.nav.RouterError.OffGraph ->
                                context.getString(if (via.isEmpty()) R.string.route_error_no_route else R.string.route_error_no_route_stops)
                        }
                        _state.value = RoutePreviewState.Error(msg)
                    }
                }
            }
        }
    }

    private suspend fun routeOnline(from: GeoPoint, to: GeoPoint, via: List<GeoPoint>): RouterResult {
        return OsrmClient.route(from, to, via = via)
    }

    private fun updateReadyState() {
        val route = allRoutes.getOrNull(selectedIndex) ?: return
        _selectedGeometry.value = route.geometry
        _state.value = RoutePreviewState.Ready(
            destinationName = destName,
            distanceText = formatDistance(route.totalMeters),
            etaText = formatEta(route.totalSeconds),
            turnCount = route.maneuvers.count {
                it.type != ManeuverType.DEPART && it.type != ManeuverType.CONTINUE
            },
            maneuvers = route.maneuvers
                .filter { it.type != ManeuverType.DEPART }
                .map { it.instruction },
            alternatives = allRoutes.mapIndexed { i, r ->
                RouteChoice(
                    distanceText = formatDistance(r.totalMeters),
                    etaText = formatEta(r.totalSeconds),
                    turnCount = r.maneuvers.count {
                        it.type != ManeuverType.DEPART && it.type != ManeuverType.CONTINUE
                    },
                    isSelected = i == selectedIndex,
                )
            },
            avoidTolls = avoidTolls,
            mode = mode,
            isOnlineRoute = usedOnlineRouting,
            // Offer the offline download when routing isn't installed but this route is inside the
            // configured region — "you could have this offline."
            downloadableRegionName = if (regionManager.isInRegion(originLat, originLng) && !regionManager.isRoutingInstalled())
                regionManager.regionName() else null,
            fuelStopAdded = _stops.value.any { it.isFuel },
        )
        loadFuel(route)
    }

    /** Range on a full tank: the highest the dash has shown, or the tank times the measured km/l. */
    private suspend fun fullTankKm(): Int? {
        val bike = bikes.look.value?.model
        val kml = rides.observeAll().first().kmPerLitre() ?: bike?.ratedKmPerLitre ?: 0.0
        return maxOf(FuelRange.highestKm ?: 0, ((bike?.tankLitres ?: 0.0) * kml).toInt()).takeIf { it > 0 }
    }

    /** Compares the route with the range the dash last reported, and the stations on the way. */
    private fun loadFuel(route: Route) {
        fuelJob?.cancel()
        fuelJob = viewModelScope.launch {
            val full = fullTankKm()
            // Offline stations at once; outside the downloaded region, OpenStreetMap's a moment later.
            val found = MutableStateFlow<Pair<List<RouteStation>, Boolean>?>(null)
            val searching = MutableStateFlow(usedOnlineRouting)
            launch(Dispatchers.Default) {
                val offline = FuelPlan.merge(FuelStations.all(), OnlineFuelStations.known)
                found.value = FuelPlan.stationsAlong(route, offline) to offline.isNotEmpty()
                if (usedOnlineRouting) {
                    val online = OnlineFuelStations.along(route)
                    if (online != null) found.value = FuelPlan.stationsAlong(route, FuelPlan.merge(offline, online)) to true
                    searching.value = false
                }
            }
            // The bike may connect while this screen is open: follow the range.
            combine(found.filterNotNull(), FuelRange.last.distinctUntilChangedBy { it?.km }, searching) { s, reading, busy ->
                FuelPlan.trip(route.totalMeters, s.first, reading?.km, s.second, full) to busy
            }.collect { (fuel, busy) ->
                val ready = _state.value as? RoutePreviewState.Ready ?: return@collect
                _state.value = ready.copy(
                    fuel = fuel,
                    fuelSearching = busy,
                    fuelStopAdded = _stops.value.any { it.isFuel },
                )
            }
        }
    }

    /**
     * Adds the suggested fuel stops to the stop list, in route order (or takes every fuel stop out).
     * Once in the list they are stops like any other: the rider can move, replace or remove them.
     */
    fun toggleFuelStop() {
        val ready = _state.value as? RoutePreviewState.Ready ?: return
        if (_stops.value.any { it.isFuel }) {
            _stops.value = _stops.value.filterNot { it.isFuel }
        } else {
            val fuel = ready.fuel?.stops.orEmpty().map { TripStop.fuel(it.station) }
            val route = getSelectedRoute() ?: return
            if (fuel.isEmpty()) return
            _stops.value = com.recon.dash.dash.nav.StopsOnRoute.merge(route, _stops.value, fuel) { it.location }
        }
        calculateRoute()
    }

    /** Hands the stop list, as the rider left it, to the navigation about to start. */
    fun commitStops() {
        navSessionManager.setStops(_stops.value)
    }

    // Router is a process-lifetime singleton now; do NOT release it on VM teardown.

    private fun formatDistance(meters: Double): String = when {
        meters >= 1000 -> "%.1f km".format(meters / 1000.0)
        else -> "${meters.toInt()} m"
    }

    private fun formatEta(seconds: Double): String {
        val mins = (seconds / 60).toInt()
        return when {
            mins >= 60 -> "${mins / 60}h ${mins % 60}m"
            else -> "${mins} min"
        }
    }
}
