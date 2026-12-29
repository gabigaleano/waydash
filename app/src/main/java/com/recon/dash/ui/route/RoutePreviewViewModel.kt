package com.recon.dash.ui.route

import com.recon.dash.R

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.ManeuverType
import com.recon.dash.dash.nav.OnlineRouter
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
import com.recon.dash.weather.HourlyForecast
import com.recon.dash.weather.OpenMeteo
import com.recon.dash.weather.RouteWeather
import com.recon.dash.weather.WeatherPoint
import com.recon.dash.weather.WeatherReport
import com.recon.dash.weather.WeatherStretch
import com.recon.dash.util.DebugLog
import com.recon.dash.util.LocationHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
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

/** Asking OpenStreetMap for the stations outside the downloaded region. */
enum class FuelSearch { DONE, SEARCHING, FAILED }

/** Where a stop is on the route: "km 223" and "2h 44m" of riding from the start. */
data class StopPlace(val km: Int, val time: String)

sealed class RoutePreviewState {
    /** No fix yet: the route waits for one. */
    object Locating : RoutePreviewState()
    object Loading : RoutePreviewState()
    object NoGraph : RoutePreviewState()
    data class Ready(
        val destinationName: String,
        val distanceText: String,
        val etaText: String,
        val turnCount: Int,
        val totalMeters: Double,
        val totalSeconds: Double,
        val maneuvers: List<String>,
        val alternatives: List<RouteChoice> = emptyList(),
        /** One for each stop of the trip, in the same order. */
        val stopPlaces: List<StopPlace> = emptyList(),
        val avoidTolls: Boolean = false,
        /** Tolls are to be avoided, but this route has one or may have. */
        val tollWarning: Boolean = false,
        val allowGravel: Boolean = false,
        val mode: com.recon.dash.dash.nav.RideMode = com.recon.dash.dash.nav.RideMode.BALANCED,
        val isOnlineRoute: Boolean = false,
        /** The bundle to offer for offline download for this route's origin, if any + not installed. */
        val downloadableRegionName: String? = null,
        /** Null while it is being worked out, or when there is nothing to say. */
        val fuel: com.recon.dash.fuel.TripFuel? = null,
        val fuelStopAdded: Boolean = false,
        val fuelSearch: FuelSearch = FuelSearch.DONE,
        /** The dash never told the range: [fuel] counts on the full tank of the chosen bike. */
        val fuelEstimated: Boolean = false,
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

/** The weather card of the selected route. */
sealed class WeatherState {
    object Loading : WeatherState()
    data class Ready(val report: WeatherReport, val stretches: List<WeatherStretch>) : WeatherState()
    object Failed : WeatherState()
}

/** What was last asked for the selected route, whatever the departure time. */
private sealed class Forecast {
    object Loading : Forecast()
    data class Loaded(
        val route: Route,
        val points: List<WeatherPoint>,
        val hourly: List<HourlyForecast>,
        val fetchedAt: Long,
    ) : Forecast()
    object Failed : Forecast()
}

private const val DEPARTURE_KEY = "departure"
private const val FORECAST_FRESH_MS = 30 * 60_000L
/** "Now" moves on: the card is worked out again this often while on screen. */
private const val WEATHER_TICK_MS = 60_000L
/** The station servers can take minutes to give up. The rider is told after this; the search goes on. */
private const val FUEL_PATIENCE_MS = 25_000L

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
    private val plan: com.recon.dash.data.TripPlanPrefs,
) : ViewModel() {

    /** Chosen in the settings. When off, nothing is looked up. */
    val showWeather = plan.weather.value
    val showFuel = plan.fuelStops.value

    private val _state = MutableStateFlow<RoutePreviewState>(RoutePreviewState.Loading)
    val state = _state.asStateFlow()

    private val _selectedGeometry = MutableStateFlow<List<com.recon.dash.dash.nav.GeoPoint>>(emptyList())
    val selectedGeometry = _selectedGeometry.asStateFlow()

    private val destName: String = savedStateHandle.get<String>("destName") ?: context.getString(R.string.route_destination_default)
    val destLat: Double = savedStateHandle.get<String>("destLat")?.toDoubleOrNull() ?: 0.0
    val destLng: Double = savedStateHandle.get<String>("destLng")?.toDoubleOrNull() ?: 0.0
    /** Where the trip starts: the phone's place when the route was first worked out, or last retried. */
    private var origin: GeoPoint? = null

    /**
     * Places to go through on the way, in order: the rider's own and, once added, the fuel stops.
     * All of them can be replaced or removed, and the rider's own moved; this exact list goes to the navigation.
     */
    private val _stops = MutableStateFlow<List<TripStop>>(emptyList())
    val stops = _stops.asStateFlow()
    val canAddStop: Boolean get() = _stops.value.count { !it.isFuel } < TripStop.MAX_USER_STOPS

    private var allRoutes: List<Route> = emptyList()
    private var selectedIndex = 0
    private var suggestedIndex = 0
    /** The route picked before the first stop, by the rider or the app: a trip with stops, which has no
     *  alternatives, stays on it. Null for the router's own first choice. */
    private var kept: com.recon.dash.dash.NavSessionManager.KeptRoute? = null
    private var avoidTolls = plan.avoidTolls
    private var allowGravel = false
    private var mode = com.recon.dash.dash.nav.RideMode.BALANCED
    private var usedOnlineRouting = false
    private var fuelJob: Job? = null
    /** Stations the rider chose over the suggested ones. */
    private val fuelPicks = MutableStateFlow<Set<com.recon.dash.fuel.FuelStation>>(emptySet())
    private var stationSearch: Job? = null
    private var patience: Job? = null
    private val stationsSlow = MutableStateFlow(false)
    private var routeJob: Job? = null

    // Weather lives apart from [RoutePreviewState.Ready], which is rebuilt on every change.
    // Declared before init: calculating the route already touches these.
    private var weatherJob: Job? = null
    private var weatherRouteId: Long? = null
    private val forecasts = mutableMapOf<Long, Forecast.Loaded>()
    private val forecast = MutableStateFlow<Forecast>(Forecast.Loading)

    /** Epoch ms the rider plans to leave; null is now, and so is a time already past. */
    val departure = savedStateHandle.getStateFlow<Long?>(DEPARTURE_KEY, null)

    val weather = combine(
        forecast,
        departure,
        flow {
            while (true) {
                emit(Unit)
                delay(WEATHER_TICK_MS)
            }
        },
    ) { f, chosen, _ ->
        when (f) {
            is Forecast.Loading -> WeatherState.Loading
            is Forecast.Failed -> WeatherState.Failed
            is Forecast.Loaded -> {
                val now = System.currentTimeMillis()
                val report = RouteWeather.evaluate(f.points, f.hourly, maxOf(chosen ?: now, now))
                WeatherState.Ready(report, RouteWeather.stretches(f.route, report))
            }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WeatherState.Loading)

    init {
        calculateRoute()
    }

    /** A place chosen in search or on the map for a stop ([encodeStopPick]): adds it, or replaces that stop. */
    fun applyStopPick(encoded: String) {
        val (index, place) = decodeStopPick(encoded) ?: return
        val list = _stops.value
        _stops.value = if (index in list.indices) {
            // A fuel stop moved to another place is still where the rider refuels.
            val old = list[index].station
            val stop = if (old != null) TripStop.fuel(com.recon.dash.fuel.FuelStation(place.name, place.location)) else place
            if (old != null) fuelPicks.value = fuelPicks.value - old + stop.station!!
            list.toMutableList().also { it[index] = stop }
        } else if (canAddStop) {
            // Among fuel stops it goes where the route passes it: last could mean riding back.
            val route = getSelectedRoute()?.takeIf { list.any { it.isFuel } }
            if (route != null) com.recon.dash.dash.nav.StopsOnRoute.insert(route, list, place) { it.location } else list + place
        } else return
        calculateRoute()
    }

    fun removeStop(index: Int) {
        if (index !in _stops.value.indices) return
        _stops.value[index].station?.let { fuelPicks.value -= it }
        _stops.value = _stops.value.filterIndexed { i, _ -> i != index }
        calculateRoute()
    }

    /** Moves the rider's own stop at [index] one place earlier ([delta] -1) or later (+1). */
    fun moveStop(index: Int, delta: Int) {
        val list = _stops.value.toMutableList()
        val to = index + delta
        if (index !in list.indices || to !in list.indices) return
        list.add(to, list.removeAt(index))
        _stops.value = list
        calculateRoute()
    }

    fun retry() {
        origin = null // the rider may have moved, or location may only be on now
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
        plan.avoidTolls = avoidTolls
        forgetChoice()
        calculateRoute()
    }

    fun toggleAllowGravel() {
        allowGravel = !allowGravel
        forgetChoice()
        calculateRoute()
    }

    fun setMode(newMode: com.recon.dash.dash.nav.RideMode) {
        if (newMode == mode) return
        mode = newMode
        forgetChoice()
        calculateRoute()
    }

    fun getSelectedRoute(): Route? = allRoutes.getOrNull(selectedIndex)

    fun setDeparture(epochMs: Long?) {
        savedStateHandle[DEPARTURE_KEY] = epochMs
    }

    fun retryWeather() {
        val route = getSelectedRoute() ?: return
        weatherRouteId = null
        loadWeather(route)
    }

    /** The forecast along [route]: the one fetched less than half an hour ago, or a new one. */
    private fun loadWeather(route: Route) {
        if (!showWeather) return
        // Already on its way (the ready state is rebuilt more than once).
        if (route.routeId == weatherRouteId && weatherJob?.isActive == true) return
        weatherJob?.cancel()
        weatherRouteId = route.routeId
        val kept = forecasts[route.routeId]
        if (kept != null && System.currentTimeMillis() - kept.fetchedAt < FORECAST_FRESH_MS) {
            forecast.value = kept
            return
        }
        forecast.value = Forecast.Loading
        weatherJob = viewModelScope.launch {
            val points = withContext(Dispatchers.Default) { RouteWeather.sample(route) }
            val hourly = OpenMeteo.forecast(points.map { it.location })
            forecast.value = if (hourly == null) {
                Forecast.Failed
            } else {
                Forecast.Loaded(route, points, hourly, System.currentTimeMillis()).also { forecasts[route.routeId] = it }
            }
        }
    }

    /** Asked for another kind of route, the one picked no longer counts. */
    private fun forgetChoice() {
        allRoutes = emptyList()
        kept = null
    }

    /** Only a trip without stops has alternatives to pick from. */
    private fun keepChoice() {
        if (allRoutes.size < 2) return
        kept = if (selectedIndex == 0 && suggestedIndex == 0) null
            else com.recon.dash.dash.NavSessionManager.KeptRoute(allRoutes[selectedIndex].geometry, selectedIndex != suggestedIndex)
    }

    private fun calculateRoute() {
        keepChoice()
        _state.value = if (origin == null) RoutePreviewState.Locating else RoutePreviewState.Loading
        routeJob?.cancel()
        weatherJob?.cancel()
        weatherRouteId = null
        forecasts.clear() // new routes get new ids: these would never be read again
        forecast.value = Forecast.Loading
        routeJob = viewModelScope.launch {
            val from = origin ?: LocationHelper.await(context)
            if (from == null) {
                allRoutes = emptyList()
                _state.value = RoutePreviewState.Error(context.getString(R.string.route_error_no_location))
                return@launch
            }
            origin = from
            _state.value = RoutePreviewState.Loading
            val to = GeoPoint(destLat, destLng)
            val stops = _stops.value.map { it.location }
            val via = stops.map { com.recon.dash.dash.nav.Via(it) }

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
                    options(),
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
                    val picked = kept
                    allRoutes = if (picked != null && stops.isNotEmpty()) {
                        val online = usedOnlineRouting
                        listOf(withContext(Dispatchers.Default) {
                            com.recon.dash.dash.nav.KeepRoute.along(picked.geometry, from, stops, result.route, avoidTolls) { through ->
                                if (online) OnlineRouter.again(context, from, to, options(), via = through)
                                else router.route(from, to, options(), via = through)
                            }
                        })
                    } else listOf(result.route) + result.alternatives
                    // Online times still take a long avenue for open road: no ground to change the order.
                    suggestedIndex = if (usedOnlineRouting) 0 else com.recon.dash.dash.nav.ChosenRoute.suggested(allRoutes, options())
                    // The last stop taken out: back to the route picked, among its alternatives.
                    selectedIndex = if (picked != null && stops.isEmpty()) {
                        allRoutes.indexOf(com.recon.dash.dash.nav.ChosenRoute.pick(picked.geometry, allRoutes))
                    } else suggestedIndex
                    updateReadyState()
                }
                is RouterResult.Failure -> {
                    allRoutes = emptyList()
                    // Both offline AND online failed. If the origin is inside the configured region
                    // but its offline data isn't installed, offer to download it (the durable fix).
                    val manifest = regionManager.manifest()
                    if (manifest != null && regionManager.isInRegion(from.lat, from.lng) && !regionManager.isRoutingInstalled()) {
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
                            is com.recon.dash.dash.nav.RouterError.RoutingFailed -> {
                                // The cause is for the log: it can be a bare web address.
                                DebugLog.w("RoutePreview") { "Routing failed: ${err.cause.message}" }
                                context.getString(R.string.route_error_routing)
                            }
                            is com.recon.dash.dash.nav.RouterError.OffGraph ->
                                context.getString(if (via.isEmpty()) R.string.route_error_no_route else R.string.route_error_no_route_stops)
                        }
                        _state.value = RoutePreviewState.Error(msg)
                    }
                }
            }
        }
    }

    private suspend fun routeOnline(from: GeoPoint, to: GeoPoint, via: List<com.recon.dash.dash.nav.Via>): RouterResult {
        return OnlineRouter.route(context, from, to, options(), via = via)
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
            totalMeters = route.totalMeters,
            totalSeconds = route.totalSeconds,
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
            stopPlaces = com.recon.dash.dash.nav.StopsOnRoute.locateInOrder(route, _stops.value.map { it.location }).map {
                val seconds = com.recon.dash.weather.RouteWeather.secondsAt(route, it.alongMeters, route.cumulative.lastOrNull() ?: 0.0)
                StopPlace((it.alongMeters / 1000).toInt(), formatEta(seconds))
            },
            avoidTolls = avoidTolls,
            tollWarning = com.recon.dash.dash.nav.ChosenRoute.mayHaveUnwantedToll(route, options()),
            allowGravel = allowGravel,
            mode = mode,
            isOnlineRoute = usedOnlineRouting,
            // Offer the offline download when routing isn't installed but this route is inside the
            // configured region — "you could have this offline."
            downloadableRegionName = if (origin?.let { regionManager.isInRegion(it.lat, it.lng) } == true && !regionManager.isRoutingInstalled())
                regionManager.regionName() else null,
            fuelStopAdded = _stops.value.any { it.isFuel },
        )
        loadFuel(route)
        loadWeather(route)
    }

    /** Km a full tank of [bike] gives, at the use measured on past rides or else the claimed one. */
    private fun tankKm(bike: com.recon.dash.data.BikeLook?, measuredKml: Double?): Int? =
        bike?.model?.let { (it.tankLitres * (measuredKml ?: it.ratedKmPerLitre)).toInt() }

    /**
     * Compares the route with the range the dash last reported, or with a full tank of the chosen
     * bike when it never did, and the stations on the way.
     */
    private fun loadFuel(route: Route) {
        if (!showFuel) return
        fuelJob?.cancel()
        fuelJob = viewModelScope.launch {
            val kml = rides.observeAll().first().kmPerLitre()
            val added = _stops.value.mapNotNull { it.station }.toSet()
            // Offline stations at once; outside the downloaded region, OpenStreetMap's a moment later.
            val found = MutableStateFlow<Pair<List<RouteStation>, Boolean>?>(null)
            val search = MutableStateFlow(if (usedOnlineRouting) FuelSearch.SEARCHING else FuelSearch.DONE)
            stationSearch = launch(Dispatchers.Default) {
                // The ones in the trip first: a place found by searching may be in no list.
                val offline = FuelPlan.merge(added.toList(), FuelPlan.merge(FuelStations.all(), OnlineFuelStations.known))
                found.value = FuelPlan.stationsAlong(route, offline) to offline.isNotEmpty()
                if (search.value == FuelSearch.SEARCHING) {
                    val online = OnlineFuelStations.along(route)
                    if (online != null) found.value = FuelPlan.stationsAlong(route, FuelPlan.merge(offline, online)) to true
                    search.value = if (online != null) FuelSearch.DONE else FuelSearch.FAILED
                }
            }
            waitForStations()
            // The bike may connect, or be chosen, while this screen is open.
            combine(
                found.filterNotNull(), FuelRange.last.distinctUntilChangedBy { it?.km }, search, stationsSlow,
                combine(bikes.chosen, fuelPicks, ::Pair),
            ) { (stations, known), reading, searching, slow, (chosen, picks) ->
                val estimate = if (reading == null) tankKm(chosen, kml) else null
                // The highest the dash has shown, or the tank times the km/l.
                val full = maxOf(FuelRange.highestKm ?: 0, tankKm(bikes.look.value, kml) ?: 0).takeIf { it > 0 }
                val fuel = FuelPlan.trip(route.totalMeters, stations, reading?.km ?: estimate, known, estimate ?: full, picks, added)
                Triple(fuel, if (slow && searching == FuelSearch.SEARCHING) FuelSearch.FAILED else searching, estimate != null)
            }.flowOn(Dispatchers.Default).collect { (fuel, searching, estimated) ->
                val ready = _state.value as? RoutePreviewState.Ready ?: return@collect
                _state.value = ready.copy(
                    fuel = fuel,
                    fuelSearch = searching,
                    fuelEstimated = estimated,
                    fuelStopAdded = _stops.value.any { it.isFuel },
                )
            }
        }
    }

    private fun waitForStations() {
        patience?.cancel()
        stationsSlow.value = false
        patience = viewModelScope.launch {
            delay(FUEL_PATIENCE_MS)
            stationsSlow.value = true
        }
    }

    /** Keeps waiting for a search still on its way, or starts another one. */
    fun retryFuel() {
        if (stationSearch?.isActive == true) waitForStations() else getSelectedRoute()?.let(::loadFuel)
    }

    /**
     * Adds the suggested fuel stops to the stop list, in route order (or takes every fuel stop out).
     * Once in the list the rider can replace or remove them, but not move them: the road decides the order.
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

    /** Refuels at [choice] instead of at suggested stop [index]; the ones after it follow from there. */
    fun changeFuelStop(index: Int, choice: com.recon.dash.fuel.FuelChoice) {
        val fuel = (_state.value as? RoutePreviewState.Ready)?.fuel ?: return
        fuelPicks.value = FuelPlan.repick(fuel.stops, index, choice.at, fuelPicks.value)
        if (_stops.value.none { it.isFuel }) return
        val route = getSelectedRoute() ?: return
        _stops.value = com.recon.dash.dash.nav.StopsOnRoute.merge(
            route, _stops.value.filterNot { it.isFuel }, choice.stops.map { TripStop.fuel(it.station) },
        ) { it.location }
        calculateRoute()
    }

    /** Hands the stop list, as the rider left it, and the route picked to the navigation about to start. Returns how to ride there. */
    fun commitTrip(): RouteOptions {
        navSessionManager.setStops(_stops.value)
        val route = getSelectedRoute()
        val from = origin
        navSessionManager.planRoute(
            if (route == null || from == null) null
            else com.recon.dash.dash.NavSessionManager.PlannedRoute(
                route, from, usedOnlineRouting,
                line = if (_stops.value.isEmpty()) route.geometry.takeIf { selectedIndex > 0 } else kept?.geometry,
                byRider = if (_stops.value.isEmpty()) selectedIndex != suggestedIndex else kept?.byRider ?: false,
            )
        )
        return options()
    }

    private fun options() = RouteOptions(mode = mode, avoidTolls = avoidTolls, allowGravel = allowGravel)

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
