package com.recon.dash.ui.nav

import com.recon.dash.R

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.dash.DashConfig
import com.recon.dash.dash.NavProgress
import com.recon.dash.dash.NavSessionManager
import com.recon.dash.dash.nav.*
import com.recon.dash.data.RideRecorder
import com.recon.dash.fuel.FuelPlan
import com.recon.dash.fuel.FuelRange
import com.recon.dash.fuel.FuelStation
import com.recon.dash.trip.TripStop
import com.recon.dash.fuel.FuelStations
import com.recon.dash.fuel.OnlineFuelStations
import com.recon.dash.fuel.RideFuel
import com.recon.dash.fuel.RouteStation
import com.recon.dash.ui.route.label
import com.recon.dash.util.DebugLog
import com.recon.dash.weather.OpenMeteo
import com.recon.dash.weather.RideForecast
import com.recon.dash.weather.RouteWeather
import com.recon.dash.weather.WeatherPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Route summary shown on arrival (mirrors the RE app's "Navigation Ended" card). */
data class RideSummary(
    val distanceMeters: Double,
    val durationSeconds: Long,
    val avgSpeedKmh: Double,
    val fuelLitres: Double? = null,
)

data class NavDisplayState(
    val etaText: String = "--",
    val remainingText: String = "",
    /** The hour of arrival on the phone's clock; empty until there is a route. */
    val arrivalText: String = "",
    val turn: TurnView? = null,
    /** The turn right after [turn], when there is no time to look twice. */
    val thenTurn: TurnView? = null,
    val destinationName: String = "",
    /** The next place the rider chose to stop at on the way, null with none left. */
    val nextStopName: String? = null,
    val arrived: Boolean = false,
    /** Populated once on arrival so the screen can show a route summary instead of going blank. */
    val summary: RideSummary? = null,
    val offRoute: Boolean = false,
    /** Off-route confirmed and a new route is being computed — the card shows "Rerouting…". */
    val rerouting: Boolean = false,
    /** Current GPS speed in km/h, null while not moving / no fix. */
    val currentSpeedKmh: Int? = null,
    /**
     * True when the OS Battery Saver is ON. On Samsung One UI, Battery Saver throttles screen-off
     * GPS delivery to ~20s network-only batches (verified 2026-08-02) — devastating for nav — and
     * per-app "unrestricted" does NOT override it. We surface a warning so the rider disables it.
     */
    val batterySaverOn: Boolean = false,
)

/** Fuel advice on the nav screen: a suggested station, or the stop already added ([isStop]). */
data class FuelCard(val text: String, val station: FuelStation?, val isStop: Boolean = false)

@HiltViewModel
class ActiveNavViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val savedStateHandle: SavedStateHandle,
    private val navSessionManager: NavSessionManager,
    private val rideRecorder: RideRecorder,
    private val rideTracker: com.recon.dash.data.RideTracker,
    private val dashConfig: DashConfig,
    private val divergenceCapture: com.recon.dash.dash.nav.DivergenceCapture,
    private val trafficEta: com.recon.dash.dash.nav.TrafficEta,
    private val router: Router,
    private val tripStore: com.recon.dash.trip.TripStore,
    private val tripPlanPrefs: com.recon.dash.data.TripPlanPrefs,
) : ViewModel() {

    companion object {
        private const val TAG = "ActiveNavVM"
        private const val MIN_REROUTE_INTERVAL_MS = 6_000L
        /** km/h above the posted limit before the speed turns red (GPS speed noise). */
        private const val SPEED_LIMIT_TOLERANCE_KMH = NavSessionManager.SPEED_TOLERANCE_KMH
        private const val REROUTE_ACCURACY_GATE_M = 50f
        private const val MIN_HEADING_SPEED_MPS = 2f  // ~7 km/h; below this GPS bearing is noise
        /** The preview's route is followed as it is only when started this close to where it was worked out. */
        private const val PLANNED_START_M = 100.0
        /** Extra requests to stay on the picked route when rerouting with stops: the rider is waiting for it. */
        private const val KEEP_ROUNDS_RIDING = 2
        // If a real GPS fix arrived within this window, ignore NETWORK-provider fixes entirely.
        private const val GPS_FRESH_MS = 10_000L
        // Cold-start freeze fix: FusedLocationProvider emits coarse ~90m network fixes ~6s apart
        // while GPS warms (~30s). The old NETWORK gate only fired on the raw path (provider check);
        // on the fused path every coarse fix moved the marker, freezing it on a wrong spot. Until we
        // have a fix at least this accurate, DON'T move the map marker — hold the last good position
        // (or the route origin). Matches Google/OsmAnd (they don't jump the dot to a coarse fix).
        private const val MARKER_ACCURACY_GATE_M = 35f

        /** The same camera is announced again only after not being ahead for this long. */
        private const val CAMERA_REPEAT_MS = 2 * 60_000L
        private const val RANGE_VALID_MS = 10 * 60_000L
        private const val FUEL_QUIET_MS = 5 * 60_000L
        private const val FUEL_NEAR_M = 2_000.0
        private const val PILL_WITHIN_M = 15_000.0
        private const val STOP_REACHED_M = 80.0
        private const val WEATHER_CHECK_MS = 60_000L
        private const val WEATHER_SAY_M = 10_000.0
        /** The same hazard is spoken again only after not being close for this long. */
        private const val WEATHER_REPEAT_MS = 15 * 60_000L
        private const val STOP_NEAR_M = 1_000.0
        private const val STOP_SKIPPED_M = 3_000.0    // a divided road may need km to turn back
        /** A stop of the rider's counts as reached this close, or once the route's point for it is behind. */
        private const val USER_STOP_REACHED_M = 150.0
        private const val USER_STOP_BEHIND_M = 30.0
    }

    private val _navState = MutableStateFlow(NavDisplayState())
    val navState = _navState.asStateFlow()

    private val _dashStatus = MutableStateFlow("Disconnected")
    val dashStatus = _dashStatus.asStateFlow()

    private val _routeGeometry = MutableStateFlow<List<GeoPoint>>(emptyList())
    val routeGeometry = _routeGeometry.asStateFlow()

    private val _riderPosition = MutableStateFlow<GeoPoint?>(null)
    val riderPosition = _riderPosition.asStateFlow()

    private val _riderBearing = MutableStateFlow(0f)
    val riderBearing = _riderBearing.asStateFlow()

    // Route split for line trimming: traveled (grey, behind) + ahead (blue).
    /** How much of [routeGeometry] is behind the rider, 0..1: the map moves its grey/blue split. */
    private val _traveledFraction = MutableStateFlow(0f)
    val traveledFraction = _traveledFraction.asStateFlow()

    val destination = GeoPoint(
        savedStateHandle.get<String>("destLat")?.toDoubleOrNull() ?: 0.0,
        savedStateHandle.get<String>("destLng")?.toDoubleOrNull() ?: 0.0,
    )

    private var route: Route? = null
    private var voiceManager: VoiceManager? = null
    private var locationListener: LocationListener? = null
    private var navTickJob: Job? = null

    // Location delivery: FusedLocationProviderClient (Play Services) is the PRIMARY source — it
    // fuses GPS + network + device sensors and does short dead-reckoning, so it survives the
    // momentary GPS dropouts near buildings that made raw LocationManager go stale (the Prestige
    // "freeze"), and it's more resistant to OEM screen-off throttling. We keep the raw
    // LocationManager path as a fallback if Play Services is unavailable, and either way funnel
    // into the same onLocationUpdate(Location) sink so the rest of the pipeline is unchanged.
    private val fusedClient: FusedLocationProviderClient by lazy {
        LocationServices.getFusedLocationProviderClient(context)
    }
    private var fusedCallback: LocationCallback? = null

    private val destName = savedStateHandle.get<String>("destName") ?: ""
    private val destLat = savedStateHandle.get<String>("destLat")?.toDoubleOrNull() ?: 0.0
    private val destLng = savedStateHandle.get<String>("destLng")?.toDoubleOrNull() ?: 0.0

    /** How the rider asked to ride there: every route of this trip is worked out with these. */
    private val options = com.recon.dash.dash.nav.RouteOptions.decode(savedStateHandle.get<String>("options"))
    private val planned = navSessionManager.takePlannedRoute()
    private val kept = navSessionManager.takeKeptRoute()
    /** Line of the alternative this trip started with instead of the router's first choice; reroutes, and
     *  the trip once resumed, stay on it if they can. */
    private val chosen: List<GeoPoint>? =
        if (planned != null) planned.line else kept?.geometry
    private val chosenByRider = planned?.byRider ?: kept?.byRider ?: false
    private val chosenShape by lazy { chosen?.let(com.recon.dash.trip.TripStore::encodeShape) }

    /** The route being followed may have a toll the rider asked to avoid, and they were told. */
    private var tollTold = false

    // The ride may have begun before this navigation; the arrival summary covers only its part.
    private var statsAtStart = com.recon.dash.data.RideStats()
    private var joinedRideAtMs: Long? = null

    init {
        _navState.value = NavDisplayState(destinationName = destName)
        // The map opens here, not at the destination, while the route is worked out.
        _riderPosition.value = planned?.from ?: com.recon.dash.util.LocationHelper.getLastKnown(context)
        observeDashStatus()
        startNavigation()
    }

    private fun observeDashStatus() {
        viewModelScope.launch {
            com.recon.dash.dash.DashConnectionState.state.collect { state ->
                _dashStatus.value = when (state) {
                    com.recon.dash.dash.DashState.STREAMING,
                    com.recon.dash.dash.DashState.READY -> "Streaming"
                    else -> "Disconnected"
                }
            }
        }
    }

    /** OS Battery Saver on? It throttles screen-off GPS (Samsung: ~20s network-only batches). */
    private fun isBatterySaverOn(): Boolean =
        (context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isPowerSaveMode

    private fun tripSummary(): RideSummary {
        val s = rideRecorder.stats.value
        val meters = s.distanceMeters - statsAtStart.distanceMeters
        val seconds = joinedRideAtMs?.let { (System.currentTimeMillis() - it) / 1000 } ?: s.durationSeconds
        return RideSummary(
            distanceMeters = meters,
            durationSeconds = seconds,
            avgSpeedKmh = if (seconds > 0) meters / seconds * 3.6 else 0.0,
            fuelLitres = if (joinedRideAtMs == null) s.fuelLitres
                else s.fuelLitres?.let { now -> statsAtStart.fuelLitres?.let { (now - it).coerceAtLeast(0.0) } },
        )
    }

    private fun startNavigation() {
        hasHadReliableMarker = false   // new session: re-arm the cold-start marker gate
        if (rideRecorder.isRecording.value) {
            statsAtStart = rideRecorder.stats.value
            joinedRideAtMs = System.currentTimeMillis()
        }
        rideTracker.navStarted(this, destName, destLat, destLng)
        // On disk while under way (stops still ahead included), so closing the app doesn't lose it.
        viewModelScope.launch {
            navSessionManager.stops.collect { stops ->
                if (!_navState.value.arrived) tripStore.save(destName, GeoPoint(destLat, destLng), stops, options, chosenShape, chosenByRider)
            }
        }
        // Keep GPS alive with the screen off for the WHOLE nav, independent of the dash. Previously
        // only the dash held this foreground/wakelock, so a flapping dash link froze GPS mid-ride.
        com.recon.dash.dash.DashKeepAliveService.startFor(
            context, com.recon.dash.dash.DashKeepAliveService.REASON_NAV,
        )
        if (isBatterySaverOn()) {
            DebugLog.w(TAG) { "BATTERY SAVER is ON — screen-off GPS will be throttled (~20s gaps). Warn user." }
            com.recon.dash.util.NavLog.event("battery_saver", "on=true")
        }
        registerScreenStateLogging()
        // Posted, not run at once: this is called while the ViewModel is being built, and with a planned
        // route and no offline map nothing below waits, so it would use fields not yet initialised.
        viewModelScope.launch(Dispatchers.Main) {
            if (!router.graphExists()) {
                DebugLog.w(TAG) { "No graph — nav will rely on pre-computed route if available" }
            } else {
                router.load()
            }

            val origin = com.recon.dash.util.LocationHelper.getLastKnown(context)
            if (planned != null && (origin == null || GeoPoint.distMeters(origin, planned.from) <= PLANNED_START_M)) {
                computeRoute(planned.from, planned = planned)
            } else if (origin != null) {
                computeRoute(origin)
            } else {
                DebugLog.w(TAG) { "No GPS fix yet" }
            }

            startLocationUpdates()
            startDivergenceTicker()
            startTrafficTicker()
        }
    }

    @Volatile private var speedProfile: com.recon.dash.speed.SpeedLimitProfile? = null

    private var speedJob: Job? = null

    /**
     * Match the new route against the offline speed-limit data (off the nav path, ~100s of ms).
     * [online]: it came from the internet, so limits abroad are then fetched too, for minutes maybe.
     */
    private fun loadSpeedLimits(r: Route, online: Boolean) {
        speedProfile = null
        cameras = null
        speedJob?.cancel()
        speedJob = viewModelScope.launch {
            com.recon.dash.speed.SpeedLimits.follow(r, online) { p ->
                if (route?.routeId != r.routeId) return@follow
                speedProfile = p
                // Also after each stretch fetched from the internet: its cameras came with it.
                loadCameras(r)
            }
        }
    }

    // ── Red-light and speed cameras on the route ──

    /** [red], [speed]: the alerts that were on when the list was made. */
    private class RouteCameras(
        val routeId: Long, val red: Boolean, val speed: Boolean, val list: List<com.recon.dash.camera.RouteCamera>,
    )

    @Volatile private var cameras: RouteCameras? = null
    val cameraPins = navSessionManager.cameraPins
    val cameraAlert = navSessionManager.cameraAlert
    /** How much of the warning stretch is behind: 0 as it starts, 1 at the camera. */
    private val _cameraNear = MutableStateFlow(0f)
    val cameraNear = _cameraNear.asStateFlow()
    /** The limit to show, as on the dash: a camera's own while its warning is on. */
    val speedSign = navSessionManager.speedSign

    /** When each camera was last ahead, so a reroute next to it does not repeat the warning. */
    private val cameraSeenMs = HashMap<GeoPoint, Long>()

    private fun loadCameras(r: Route) {
        val red = dashConfig.redCameraAlerts
        val speed = dashConfig.speedCameraAlerts
        val wanted = if (red || speed) com.recon.dash.camera.Cameras.all().mapNotNull { it.only(red, speed) } else emptyList()
        val found = com.recon.dash.camera.Cameras.along(r, wanted)
        if (route?.routeId != r.routeId) return
        cameras = RouteCameras(r.routeId, red, speed, found)
        navSessionManager.setCameraPins(found.map { it.camera })
        com.recon.dash.util.NavLog.event("cameras", "n=${found.size} at=${found.take(20).joinToString(" ") { it.alongMeters.toInt().toString() }}")
    }

    private fun updateCamera(progress: NavProgress) {
        val r = route
        val loaded = cameras?.takeIf { it.routeId == r?.routeId }
        if (r != null && loaded != null &&
            (loaded.red != dashConfig.redCameraAlerts || loaded.speed != dashConfig.speedCameraAlerts)
        ) {
            // Switched in Settings during the ride.
            cameras = null
            clearCameraAlert()
            viewModelScope.launch(Dispatchers.Default) { loadCameras(r) }
            return
        }
        val list = loaded?.list
        if (r == null || list == null ||
            progress.arrived || progress.offRoute || progress.offRouteSuspect
        ) {
            clearCameraAlert()
            return
        }
        val traveled = r.totalMeters - progress.remainingMeters
        val next = list.firstOrNull { it.alongMeters >= traveled }
        val meters = (next?.alongMeters ?: 0.0) - traveled
        val limit = next?.let { c -> speedProfile?.takeIf { it.routeId == r.routeId }?.at(c.alongMeters)?.kmh }
        val warnFrom = next?.let { com.recon.dash.camera.Cameras.warnMeters(it.camera, limit).toDouble() } ?: 0.0
        if (next == null || meters > warnFrom) {
            clearCameraAlert()
            return
        }
        val cam = next.camera
        _cameraNear.value = if (warnFrom > 0) (1 - meters / warnFrom).toFloat().coerceIn(0f, 1f) else 1f
        val words = when {
            cam.red && cam.speed -> R.string.nav_camera_both
            cam.red -> R.string.nav_camera_red
            else -> R.string.nav_camera_speed
        }
        val distance = "${Math.round(meters / 10) * 10} m"
        // The alert gives the distance only: its limit goes on the sign beside it.
        navSessionManager.setCameraAlert(NavSessionManager.CameraAlert(cam.red, cam.speed, distance, cam.maxKmh))

        val now = System.currentTimeMillis()
        val seen = cameraSeenMs.put(cam.location, now)
        if (seen != null && now - seen < CAMERA_REPEAT_MS) return
        com.recon.dash.util.NavLog.event("camera", "red=${cam.red} speed=${cam.speed} m=${meters.toInt()} limit=$limit")
        voiceManager?.announceCamera(Math.round(meters / 50).toInt().coerceAtLeast(1) * 50) { distance ->
            context.getString(words, distance) + (cam.maxKmh?.let { context.getString(R.string.nav_say_camera_max, it) } ?: "")
        }
    }

    private fun clearCameraAlert() {
        navSessionManager.setCameraAlert(null)
    }

    // ── Fuel: where to refuel, from the range the dash reports and the stations on the route ──

    private val _fuelCard = MutableStateFlow<FuelCard?>(null)
    val fuelCard = _fuelCard.asStateFlow()

    private class Stations(val routeId: Long, val onRoute: List<RouteStation>, val stops: List<RouteStation>)

    /** Chosen stops still ahead, for the map. */
    val fuelPins = navSessionManager.fuelStops

    /** Every stop still ahead, in order, for the map. */
    val stops = navSessionManager.stops

    @Volatile private var stations: Stations? = null
    private val fuelSaid = HashSet<String>()
    private var fuelQuietUntilMs = 0L
    private var stopClosestM = Double.MAX_VALUE
    private var rangeReadAtMs = 0L
    private var rangeReadAtMeters = 0.0
    private var lastHeading: Float? = null
    private var lastRawPos: GeoPoint? = null

    private var fetchedOnline = false

    /** [online]: the route came from the internet, so it may leave the region the offline index covers. */
    private fun loadStations(r: Route, online: Boolean) {
        val stops = navSessionManager.fuelStops.value
        viewModelScope.launch(Dispatchers.Default) {
            suspend fun publish(all: List<FuelStation>) {
                val onRoute = FuelPlan.stationsAlong(r, all)
                val atStops = FuelPlan.stationsAlong(r, stops)
                if (route?.routeId == r.routeId) stations = Stations(r.routeId, onRoute, atStops)
            }
            val offline = FuelPlan.merge(FuelStations.all(), OnlineFuelStations.known)
            publish(offline)
            // Once per trip: a reroute keeps what was found, even without signal.
            if (online && !fetchedOnline) {
                fetchedOnline = true
                OnlineFuelStations.along(r)?.let { publish(FuelPlan.merge(offline, it)) }
            }
        }
    }

    /** Range now: the last reading, less what was ridden since if the dash went quiet. */
    private fun rangeNow(): Double? {
        val r = FuelRange.last.value ?: return null
        val ridden = rideRecorder.stats.value.distanceMeters
        if (r.atMs != rangeReadAtMs) { rangeReadAtMs = r.atMs; rangeReadAtMeters = ridden }
        if (System.currentTimeMillis() - r.atMs > RANGE_VALID_MS) return null
        return r.km - (ridden - rangeReadAtMeters).coerceAtLeast(0.0) / 1000.0
    }

    private fun updateFuel(progress: NavProgress, rawPos: GeoPoint, speedMps: Float) {
        lastRawPos = rawPos
        val now = System.currentTimeMillis()
        val range = rangeNow()
        navSessionManager.fuelStops.value.firstOrNull()?.let { stop ->
            val d = GeoPoint.distMeters(rawPos, stop.location)
            stopClosestM = minOf(stopClosestM, d)
            if (d <= STOP_REACHED_M) {
                stopClosestM = Double.MAX_VALUE
                navSessionManager.removeStop(TripStop.fuel(stop))
                fuelQuietUntilMs = now + FUEL_QUIET_MS   // the range only catches up after filling up
                showFuel(null, null)
                return
            }
            if (stopClosestM < STOP_NEAR_M && d > stopClosestM + STOP_SKIPPED_M) {
                removeFuelStop()                         // rode past it: stop sending the rider back
                return
            }
        }
        if (progress.arrived) return showFuel(null, null)
        if (progress.offRoute || progress.offRouteSuspect) return
        val r = route ?: return
        val s = stations?.takeIf { it.routeId == r.routeId } ?: return
        val traveled = r.totalMeters - progress.remainingMeters

        val stop = navSessionManager.fuelStops.value.firstOrNull()
        if (stop != null) {
            val m = (s.stops.firstOrNull { it.station == stop } ?: return).alongMeters - traveled
            if (m < 0) return
            // Far away it is only clutter.
            if (m > PILL_WITHIN_M) return showFuel(null, null)
            showFuel(FuelCard(context.getString(R.string.nav_fuel_card_stop, formatDistance(m), stopName(stop)), stop, isStop = true),
                context.getString(R.string.nav_fuel_pill_stop, formatDistance(m)))
            if (m <= FUEL_NEAR_M) sayFuel("stop:${stop.location}", context.getString(R.string.nav_say_fuel_stop, spokenKm(m)))
            return
        }
        // Parked (maybe at the pump) the range is about to change; keep what is on screen.
        if (now < fuelQuietUntilMs || speedMps < MIN_HEADING_SPEED_MPS) return
        val advice = range?.let { FuelPlan.ride(traveled, r.totalMeters, s.onRoute, it) }
            ?: return showFuel(null, null)
        val at = advice.station?.station
        val distance = formatDistance(advice.distanceMeters)
        when (advice.kind) {
            RideFuel.Kind.REFUEL_HERE -> {
                showFuel(FuelCard(context.getString(R.string.nav_fuel_card_refuel, distance, stopName(at)), at),
                    context.getString(R.string.nav_fuel_pill_refuel, distance))
                val words = context.getString(
                    R.string.nav_say_fuel_station, spokenKm(advice.distanceMeters),
                    advice.followingMeters?.let { context.getString(R.string.nav_say_next_one, spokenKm(it)) }
                        ?: context.getString(R.string.nav_say_no_more),
                )
                sayFuel("here:${at?.location}", words)
                if (advice.distanceMeters <= FUEL_NEAR_M) sayFuel("near:${at?.location}", words)
            }
            RideFuel.Kind.LOW -> {
                showFuel(FuelCard(context.getString(R.string.nav_fuel_card_low, distance), at),
                    context.getString(R.string.nav_fuel_pill_low, distance))
                sayFuel("low:${at?.location}", context.getString(R.string.nav_say_low_fuel, spokenKm(advice.distanceMeters)))
            }
            RideFuel.Kind.NONE_AHEAD -> {
                showFuel(FuelCard(context.getString(R.string.nav_fuel_card_none), null),
                    context.getString(R.string.nav_fuel_pill_none))
                sayFuel("none", context.getString(R.string.nav_say_no_fuel))
            }
        }
    }

    private fun showFuel(card: FuelCard?, pill: String?) {
        _fuelCard.value = card
        navSessionManager.setFuelPill(pill)
    }

    private fun sayFuel(key: String, words: String) {
        if (!fuelSaid.add(key)) return
        com.recon.dash.util.NavLog.event("fuel_advice", words)
        voiceManager?.announceFuel(words)
    }

    // ── Weather ahead: a badge on the dash and one spoken warning ──

    private val forecast = RideForecast()
    /** Where the forecast is needed along the route with this id. */
    private var weatherPoints: Pair<Long, List<WeatherPoint>>? = null
    private var weatherJob: Job? = null
    private var weatherCheckedAtMs = 0L
    /** When each hazard was last close, so a reroute or a passing gap does not repeat the warning. */
    private val weatherSeenMs = HashMap<com.recon.dash.weather.Hazard, Long>()

    private fun updateWeather(progress: NavProgress) {
        val r = route ?: return
        if (!tripPlanPrefs.weather.value || progress.arrived) return navSessionManager.setWeatherBadge(null)
        if (progress.offRoute || progress.offRouteSuspect) return
        val now = System.currentTimeMillis()
        val traveled = r.totalMeters - progress.remainingMeters
        val points = weatherPoints?.takeIf { it.first == r.routeId }?.second
            ?: RouteWeather.sample(r).also { weatherPoints = r.routeId to it }

        if (weatherJob?.isActive != true && now - weatherCheckedAtMs >= WEATHER_CHECK_MS) {
            weatherCheckedAtMs = now
            val stale = forecast.stale(points, traveled, now)
            // Without internet the last forecast stays in use until it is too old.
            if (stale.isNotEmpty()) weatherJob = viewModelScope.launch(Dispatchers.IO) {
                if (!com.recon.dash.search.OfflineSearch.hasInternet()) return@launch
                val got = OpenMeteo.forecast(stale.map { it.location })
                com.recon.dash.util.NavLog.event("weather", "asked=${stale.size} ok=${got != null}")
                if (got != null) forecast.add(stale, got, System.currentTimeMillis())
            }
        }

        val ahead = forecast.ahead(r, points, traveled, now) ?: return navSessionManager.setWeatherBadge(null)
        navSessionManager.setWeatherBadge(NavSessionManager.WeatherBadge(
            ahead.hazard,
            context.getString(if (ahead.inside) R.string.nav_weather_left else R.string.nav_weather_ahead, ahead.km),
        ))
        if (!ahead.inside && ahead.meters > WEATHER_SAY_M) return
        val seen = weatherSeenMs.put(ahead.hazard, now)
        if (seen != null && now - seen < WEATHER_REPEAT_MS) return
        val words = context.getString(
            if (ahead.inside) R.string.nav_say_weather_inside else R.string.nav_say_weather_ahead,
            context.getString(ahead.hazard.label), spokenKm(ahead.km * 1000.0),
        )
        com.recon.dash.util.NavLog.event("weather_ahead", words)
        voiceManager?.announceWeather(words)
    }

    private fun stopName(s: FuelStation?) = s?.name?.ifBlank { null } ?: context.getString(R.string.nav_fuel_station)
    private fun spokenKm(m: Double): String =
        Math.round(m / 1000).coerceAtLeast(1).toInt().let { context.resources.getQuantityString(R.plurals.nav_spoken_km, it, it) }

    /** Where along the current route the next stop of the rider's sits, worked out once per route. */
    private var userStopAlong: Triple<Long, TripStop, Double>? = null

    /**
     * The next stop the rider chose: once reached (close by, or its point on the route is behind),
     * it leaves the list and is announced. Never skipped: a reroute still goes through it.
     */
    private fun updateUserStop(progress: NavProgress, rawPos: GeoPoint) {
        val stops = navSessionManager.stops.value
        val next = stops.firstOrNull { !it.isFuel } ?: return
        val r = route ?: return
        var along = userStopAlong?.takeIf { it.first == r.routeId && it.second == next }?.third
        if (along == null) {
            // Stops are in route order: search from where the ones before it are.
            val located = com.recon.dash.dash.nav.StopsOnRoute.locateInOrder(r, stops.takeWhile { it != next }.map { it.location } + next.location)
            along = located.last().alongMeters
            userStopAlong = Triple(r.routeId, next, along)
        }
        val traveled = r.totalMeters - progress.remainingMeters
        val onRoute = !progress.offRoute && !progress.offRouteSuspect
        val reached = GeoPoint.distMeters(rawPos, next.location) <= USER_STOP_REACHED_M ||
            (onRoute && traveled >= along - USER_STOP_BEHIND_M)
        if (!reached) return
        navSessionManager.removeStop(next)
        userStopAlong = null
        val words = context.getString(R.string.nav_say_stop_reached, next.name)
        com.recon.dash.util.NavLog.event("stop_reached", next.name)
        voiceManager?.announceFuel(words)
    }

    fun addFuelStop(station: FuelStation) {
        stopClosestM = Double.MAX_VALUE
        val stop = TripStop.fuel(station)
        val others = navSessionManager.stops.value.filter { it != stop }
        // In route order among the rider's own stops; without a route, it is the next one.
        val r = route
        navSessionManager.setStops(
            if (r != null) com.recon.dash.dash.nav.StopsOnRoute.insert(r, others, stop) { it.location }
            else listOf(stop) + others
        )
        showFuel(FuelCard(context.getString(R.string.nav_fuel_adding_stop), station, isStop = true), null)
        recomputeRoute()
    }

    /** Drops the next fuel stop; the ones after it, and the rider's own stops, stay. */
    fun removeFuelStop() {
        stopClosestM = Double.MAX_VALUE
        navSessionManager.stops.value.firstOrNull { it.isFuel }?.let { navSessionManager.removeStop(it) }
        showFuel(null, null)
        recomputeRoute()
    }

    /** New route from here right away, keeping its turn if a reroute is already under way. */
    private fun recomputeRoute() {
        viewModelScope.launch {
            while (rerouteInFlight) kotlinx.coroutines.delay(100)
            val from = lastRawPos ?: com.recon.dash.util.LocationHelper.getLastKnown(context) ?: return@launch
            rerouteInFlight = true
            lastRerouteAtMs = System.currentTimeMillis()
            try { computeRoute(from, isReroute = true, heading = lastHeading) } finally { rerouteInFlight = false }
        }
    }

    private val straightOn = com.recon.dash.dash.nav.StraightOn()
    private val startCheck = com.recon.dash.dash.nav.StartCheck()

    private fun ageMs(fix: Location): Long =
        (android.os.SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos) / 1_000_000

    /** [planned]: follow this one instead of asking the router. [leftRoute]: the rider went another way. */
    private suspend fun computeRoute(
        from: GeoPoint, isReroute: Boolean = false, heading: Float? = null, planned: NavSessionManager.PlannedRoute? = null,
        leftRoute: Boolean = false,
    ) {
        val to = GeoPoint(destLat, destLng)
        val stops = navSessionManager.stops.value.map { it.location }
        val via = stops.map { com.recon.dash.dash.nav.Via(it) }
        // Track which engine actually produced the route (was a static "valhalla/osrm" string that
        // told us nothing — so we could never tell from logs whether a ride was offline or online).
        var actualSource = if (planned?.online == true) "osrm" else "valhalla"
        var result = if (planned != null) RouterResult.Success(planned.route)
            else router.route(from, to, options, fromHeading = heading, via = via)
        if (result is RouterResult.Failure) {
            val why = (result as RouterResult.Failure).error
            DebugLog.w(TAG) { "Offline (valhalla) route failed, trying online: $why" }
            com.recon.dash.util.NavLog.route("valhalla_fail", 0.0, 0, reroute = isReroute)
            actualSource = "osrm"
            result = com.recon.dash.dash.nav.OnlineRouter.route(context, from, to, options, heading, via)
            // Outside the offline region with no network: the offline route to the border beats nothing.
            if (result is RouterResult.Failure && why is com.recon.dash.dash.nav.RouterError.OffGraph && why.usableOffline) {
                actualSource = "valhalla_offgraph"
                result = why.offline
            }
        }
        if (result is RouterResult.Failure && navSessionManager.stops.value.any { it.isFuel }) {
            // No way through the stations: better the route without them than none. The rider's own
            // stops are never dropped behind their back.
            navSessionManager.setStops(navSessionManager.stops.value.filterNot { it.isFuel })
            android.widget.Toast.makeText(context, context.getString(R.string.nav_fuel_stops_failed), android.widget.Toast.LENGTH_LONG).show()
            return computeRoute(from, isReroute, heading, leftRoute = leftRoute)
        }
        if (result is RouterResult.Failure && stops.isNotEmpty()) {
            android.widget.Toast.makeText(context, context.getString(R.string.nav_stops_failed), android.widget.Toast.LENGTH_LONG).show()
        }
        // Turns not taken, one after another: the rider is choosing another way than the one picked before.
        val keepChosen = chosen != null && !(leftRoute && straightOn.ignored > 0)
        val usual = (result as? RouterResult.Success)?.route
        if (planned == null && chosen != null && keepChosen && result is RouterResult.Success) {
            val first = result.route
            val found = listOf(first) + result.alternatives
            result = RouterResult.Success(withContext(Dispatchers.Default) {
                if (stops.isEmpty()) com.recon.dash.dash.nav.ChosenRoute.pick(chosen, found)
                else com.recon.dash.dash.nav.KeepRoute.along(
                    chosen, from, stops, first, options.avoidTolls,
                    rounds = if (isReroute) KEEP_ROUNDS_RIDING else com.recon.dash.dash.nav.KeepRoute.ROUNDS,
                ) { through ->
                    if (actualSource == "osrm") com.recon.dash.dash.nav.OnlineRouter.again(context, from, to, options, heading, through)
                    else router.route(from, to, options, fromHeading = heading, via = through)
                }
            })
        }
        // Not when the route picked before takes over: that one is the rider's choice too.
        if (leftRoute && actualSource == "valhalla" && result is RouterResult.Success && result.route === usual) {
            val straight = router.route(from, to, options, fromHeading = heading, via = via,
                turnPenaltyS = com.recon.dash.dash.nav.StraightOn.TURN_PENALTY_S)
            if (straight is RouterResult.Success) {
                val pick = straightOn.pick(result.route, straight.route)
                com.recon.dash.util.NavLog.event("straight_on",
                    "taken=${pick === straight.route} ignored=${straightOn.ignored} s=${straight.route.totalSeconds.toInt()} usual=${result.route.totalSeconds.toInt()}")
                result = RouterResult.Success(pick)
            }
        }
        when (result) {
            is RouterResult.Success -> {
                route = result.route
                _routeGeometry.value = result.route.geometry
                val mayHaveToll = com.recon.dash.dash.nav.ChosenRoute.mayHaveUnwantedToll(result.route, options)
                // The preview already said it of the planned route.
                if (mayHaveToll && !tollTold && planned == null) {
                    android.widget.Toast.makeText(context, context.getString(R.string.route_toll_warning), android.widget.Toast.LENGTH_LONG).show()
                }
                tollTold = mayHaveToll
                loadSpeedLimits(result.route, online = actualSource == "osrm")
                loadStations(result.route, online = actualSource == "osrm")
                voiceManager = VoiceManager.get(context)
                voiceManager?.resetTrip()
                // Reroute swaps the route (and resets the progress cursor) WITHOUT re-emitting the
                // "nav started" event; only the initial route starts navigation.
                if (isReroute) {
                    navSessionManager.updateRoute(result.route)
                    // This fraction is only recomputed at the NEXT GPS fix (~1s away): until then
                    // the whole new route is "ahead", nothing traveled yet.
                    _traveledFraction.value = 0f
                } else navSessionManager.startNavigation(result.route, destName)
                val r = result.route
                val firstManeuver = r.maneuvers.firstOrNull { it.type != com.recon.dash.dash.nav.ManeuverType.DEPART }
                _navState.value = NavDisplayState(
                    etaText = formatEta(r.totalSeconds),
                    remainingText = formatDistance(r.totalMeters),
                    arrivalText = com.recon.dash.ui.dashEta(context, r.totalSeconds).second,
                    turn = firstManeuver?.let {
                        turnView(context, it, it.cumulativeMeters, formatDistance(it.cumulativeMeters), "", destName)
                    },
                    destinationName = destName,
                )
                com.recon.dash.util.NavLog.route(actualSource, r.totalMeters, r.maneuvers.size, reroute = isReroute)
                DebugLog.i(TAG) { "Route computed via $actualSource — ${r.totalMeters.toInt()}m, ${r.maneuvers.size} maneuvers" }
                // Debug-only: capture how this on-device route diverges from Google's, for offline
                // costing analysis. Runs off the nav path and never blocks routing.
                captureDivergence(r, from, if (isReroute) "reroute" else "plan")
            }
            is RouterResult.Failure -> {
                _navState.value = NavDisplayState(
                    etaText = "--",
                    remainingText = context.getString(R.string.nav_route_unavailable),
                    destinationName = destName,
                )
                DebugLog.w(TAG) { "Route failed (offline + online): ${result.error}" }
            }
        }
    }

    private fun startLocationUpdates() {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

        // Seed the map immediately with the last-known fix so the dash shows the map right away.
        com.recon.dash.util.LocationHelper.lastFix(context)?.let { seed ->
            DebugLog.i(TAG) { "Seeding position from last-known fix" }
            // How fast and which way the phone was going back then says nothing of now.
            if (ageMs(seed) > com.recon.dash.dash.nav.StartCheck.FRESH_MS) {
                seed.removeSpeed()
                seed.removeBearing()
            }
            onLocationUpdate(seed)
        }

        if (startFusedUpdates()) return       // primary path
        startRawLocationUpdates(lm)           // fallback if Play Services unavailable
    }

    /**
     * Primary location path. Returns true if fused updates were requested. High-accuracy, 1 Hz.
     * Delivered on the MAIN looper — kept alive by the foreground service so it survives screen-off
     * (a private HandlerThread broke screen-off GPS on Samsung; see the raw path's history).
     */
    private fun startFusedUpdates(): Boolean {
        return try {
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
                .setMinUpdateIntervalMillis(1000L)
                .setWaitForAccurateLocation(false)
                .build()
            val cb = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    result.lastLocation?.let { onLocationUpdate(it) }
                }
            }
            fusedCallback = cb
            @Suppress("MissingPermission")
            fusedClient.requestLocationUpdates(request, cb, Looper.getMainLooper())
            DebugLog.i(TAG) { "Location: FusedLocationProviderClient @1Hz (high accuracy)" }
            true
        } catch (e: SecurityException) {
            DebugLog.w(TAG) { "Fused location permission denied: ${e.message}" }; false
        } catch (e: Exception) {
            // Play Services missing / disabled — fall back to raw LocationManager.
            DebugLog.w(TAG) { "Fused location unavailable (${e.message}); falling back to LocationManager" }; false
        }
    }

    /** Fallback path: raw LocationManager, same behavior as before Fused was introduced. */
    private fun startRawLocationUpdates(lm: LocationManager) {
        val listener = LocationListener { location -> onLocationUpdate(location) }
        locationListener = listener
        val looper = Looper.getMainLooper()
        try {
            @Suppress("MissingPermission")
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (lm.isProviderEnabled(provider)) {
                    lm.requestLocationUpdates(provider, 1000L, 0f, listener, looper)
                    DebugLog.i(TAG) { "Location: raw LocationManager updates from $provider" }
                }
            }
        } catch (e: SecurityException) {
            DebugLog.w(TAG) { "Location permission not granted: ${e.message}" }
        }
    }

    /** Stop whichever location source is active (fused and/or raw). Safe to call repeatedly. */
    private fun stopLocationUpdates() {
        fusedCallback?.let { runCatching { fusedClient.removeLocationUpdates(it) } }
        fusedCallback = null
        locationListener?.let { listener ->
            runCatching {
                (context.getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(listener)
            }
        }
        locationListener = null
    }

    private fun onLocationUpdate(location: Location) {
        rideTracker.onNavFix(this, location)

        if (route == null) return
        val rawPos = GeoPoint(location.latitude, location.longitude)
        val speed = location.speed
        val accuracy = if (location.hasAccuracy()) location.accuracy else Float.MAX_VALUE

        // Log the provider + inter-fix gap so we can SEE the location-pipeline health (was invisible:
        // we could only infer network-fix poisoning + starved fix rate from accuracy values).
        val nowMs = System.currentTimeMillis()
        val gapMs = if (lastFixAtMs == 0L) 0 else nowMs - lastFixAtMs
        lastFixAtMs = nowMs
        com.recon.dash.util.NavLog.event(
            "fix_src",
            "prov=${location.provider} acc=${accuracy.toInt()} gapMs=$gapMs v=${"%.1f".format(java.util.Locale.ROOT, speed)}",
        )

        // Reject coarse NETWORK fixes while GPS is fresh. NETWORK (cell/wifi) fixes are ~100 m-1 km
        // and fire alongside real GPS; feeding them to the matcher snapped the rider up to ~1.2 km
        // off-road and broke turn-by-turn. Track the last GPS fix time; if a good GPS fix arrived in
        // the last GPS_FRESH_MS, ignore NETWORK entirely. NETWORK is only used before the first lock.
        // NOTE: With FusedLocationProviderClient (the primary path) the provider is "fused" — this
        // filter is then inert BY DESIGN: fused already blends GPS/network internally and hands us
        // one clean stream, so we accept every fused fix. This gate only bites on the raw-fallback
        // path. Downstream accuracy gating (reroute) uses `accuracy`, not provider, so it still works.
        val isGps = location.provider == LocationManager.GPS_PROVIDER
        if (isGps) lastGpsFixAtMs = nowMs
        val gpsFresh = lastGpsFixAtMs != 0L && (nowMs - lastGpsFixAtMs) <= GPS_FRESH_MS
        if (!isGps && gpsFresh) {
            com.recon.dash.util.NavLog.event("fix_drop", "prov=${location.provider} reason=gps_fresh")
            return
        }

        // ONE progress computation, shared by phone + dash via NavSessionManager.
        val bearing = if (location.hasBearing()) location.bearing else null
        val progress = navSessionManager.onLocationUpdate(
            location.latitude, location.longitude, speed, accuracy, bearing,
        ) ?: return

        // Marker accuracy gate (cold-start freeze fix): a coarse fix (~90m at start) must NOT move
        // the marker to a wrong spot. If this fix is coarse AND we've already shown a good position,
        // hold the marker where it is — the engine still consumed the fix above, we just don't
        // display the bad point. The FIRST marker is allowed even if coarse (better a rough dot than
        // none); once we've had a good fix, coarse ones are display-suppressed until accuracy recovers.
        val markerReliable = accuracy <= MARKER_ACCURACY_GATE_M
        if (markerReliable) hasHadReliableMarker = true
        val suppressMarker = hasHadReliableMarker && !markerReliable
        if (suppressMarker) {
            com.recon.dash.util.NavLog.event("marker_hold", "acc=${accuracy.toInt()} reason=coarse")
        } else {
            // Marker rides the line while on it and shows the real GPS position as soon as the rider
            // leaves it (decided by NavEngine with hysteresis) — the old route stays drawn meanwhile.
            _riderPosition.value = progress.markerPosition
            _riderBearing.value = progress.markerBearing.toFloat()
        }
        _traveledFraction.value = traveledFraction(progress)

        val speedKmh = speed * 3.6f
        // Posted limit by distance along the route (unknown while off it — the old route's limit
        // would be for a different street).
        val limit = route?.let { r ->
            val profile = speedProfile?.takeIf { it.routeId == r.routeId }
            if (profile == null || progress.offRoute || progress.offRouteSuspect) null
            else profile.at(r.totalMeters - progress.remainingMeters)
        }

        val over = limit != null && speedKmh > limit.kmh + SPEED_LIMIT_TOLERANCE_KMH
        navSessionManager.setSpeedSign(limit?.let { NavSessionManager.SpeedSign(it, over) }, speedKmh)

        _navState.value = NavDisplayState(
            etaText = formatEta(progress.etaSeconds),
            remainingText = formatDistance(progress.remainingMeters),
            arrivalText = com.recon.dash.ui.dashEta(context, progress.etaSeconds).second,
            turn = progress.nextManeuver?.let {
                turnView(context, it, progress.distanceToManeuverM, formatDistance(progress.distanceToManeuverM),
                    progress.currentStreet, destName)
            },
            thenTurn = thenView(context, progress.nextManeuver, progress.secondManeuver, progress.distanceToManeuverM,
                progress.currentStreet, destName),
            destinationName = destName,
            nextStopName = navSessionManager.stops.value.firstOrNull { !it.isFuel }?.name,
            arrived = progress.arrived,
            offRoute = progress.offRoute,
            rerouting = progress.offRoute || rerouteInFlight,
            batterySaverOn = isBatterySaverOn(),
            currentSpeedKmh = if (speedKmh >= 3f) Math.round(speedKmh) else null,
        )

        // Stay quiet about the OLD route's turns while the rider is off it (suspected or
        // confirmed) — the next instruction they hear should be from the new route.
        if (progress.arrived || (!progress.offRoute && !progress.offRouteSuspect)) {
            voiceManager?.maybeAnnounce(
                progress.nextManeuver,
                progress.distanceToManeuverM,
                progress.arrived,
            )
        }

        lastHeading = headingForRouting(location)
        updateUserStop(progress, rawPos)
        updateCamera(progress)
        updateFuel(progress, rawPos, speed)
        updateWeather(progress)

        if (progress.arrived && !arrivedHandled) {
            // Reached the destination — end navigation once, save the ride, and let the screen
            // show the arrival summary. Guarded so it fires exactly once.
            arrivedHandled = true
            com.recon.dash.util.NavLog.event("arrived", "rem=${progress.remainingMeters.toInt()}")
            DebugLog.i(TAG) { "Arrived at destination — ending navigation" }
            onArrival()
        } else if (progress.offRoute) {
            // Reroute from the RAW GPS position (where the rider actually IS), not the snapped
            // point on the old route (which is where they left it).
            // Pass the travel heading so the new route continues the way the rider is going
            // (no heading → Valhalla routed U-turns → rider rode away → reroute loop).
            maybeReroute(rawPos, accuracy, headingForRouting(location))
        } else if (startCheck.startsElsewhere(ageMs(location), accuracy, progress.snapDistanceM)) {
            com.recon.dash.util.NavLog.event("start_elsewhere", "m=${progress.snapDistanceM.toInt()} acc=${accuracy.toInt()}")
            recomputeRoute()
        }
    }

    @Volatile private var arrivedHandled = false
    @Volatile private var lastFixAtMs = 0L    // for logging inter-fix gaps (location-pipeline health)
    @Volatile private var lastGpsFixAtMs = 0L // last real GPS fix; gates out coarse NETWORK fixes
    @Volatile private var hasHadReliableMarker = false // true once a sub-gate-accuracy fix was shown

    // Diagnostic: log screen on/off so the next ride can prove whether the GPS dropouts line up
    // with screen-off (Android suspending location delivery) vs. happening screen-on too (which
    // would point at a different cause, e.g. a second location client). Registered during nav.
    private var screenReceiver: android.content.BroadcastReceiver? = null
    private fun registerScreenStateLogging() {
        if (screenReceiver != null) return
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: android.content.Intent?) {
                val evt = when (i?.action) {
                    android.content.Intent.ACTION_SCREEN_ON -> "screen_on"
                    android.content.Intent.ACTION_SCREEN_OFF -> "screen_off"
                    android.content.Intent.ACTION_USER_PRESENT -> "user_present"
                    else -> return
                }
                com.recon.dash.util.NavLog.event(evt)
            }
        }
        val filter = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_SCREEN_ON)
            addAction(android.content.Intent.ACTION_SCREEN_OFF)
            addAction(android.content.Intent.ACTION_USER_PRESENT)
        }
        context.registerReceiver(r, filter)
        screenReceiver = r
    }
    private fun unregisterScreenStateLogging() {
        screenReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        screenReceiver = null
    }

    /**
     * Destination reached: capture the route summary, stop location updates, and
     * LINGER on an arrival screen (map stays centred on the destination, summary card shown) rather
     * than tearing the whole nav view down instantly — that blank-out was the bad UX. The rider
     * dismisses via End Navigation; only then do we pop back (see [stopNavigation]).
     */
    private fun onArrival() {
        _navState.value = _navState.value.copy(arrived = true, summary = tripSummary())
        tripStore.clear()   // nothing left to continue

        stopLocationUpdates()
        // Release nav's hold on the keep-alive service (only actually stops it if the dash also
        // no longer needs it — see KeepAliveReasons).
        com.recon.dash.dash.DashKeepAliveService.stopFor(
            context, com.recon.dash.dash.DashKeepAliveService.REASON_NAV,
        )
        unregisterScreenStateLogging()
        divergenceTickJob?.cancel()
        divergenceTickJob = null
        trafficTickJob?.cancel()
        trafficTickJob = null
        voiceManager?.resetTrip()
        rideTracker.navEnded(this)
        // Deliberately DO NOT call navSessionManager.stopNavigation() here — keeping the nav session
        // alive holds the route geometry + destination on-screen so the arrival view isn't blank.
        // stopNavigation() runs when the rider taps End Navigation (dismisses the arrival screen).
    }

    // ── Live-traffic ETA (Google Routes, budgeted; route stays Valhalla's) ──
    private var trafficTickJob: Job? = null

    /** Every [TrafficEta.INTERVAL_MS] while navigating with mobile data, ask Google for the
     *  traffic-aware time to the destination and scale the offline ETA by it. Silent no-op
     *  without a key, data or budget — the offline ETA then stands. */
    private fun startTrafficTicker() {
        if (!trafficEta.enabled) return
        trafficTickJob?.cancel()
        trafficTickJob = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(5_000) // let the first GPS fixes land on the route
            while (true) {
                val here = _riderPosition.value ?: com.recon.dash.util.LocationHelper.getLastKnown(context)
                val p = navSessionManager.progress.value
                if (here != null && route != null && p?.arrived != true &&
                    navSessionManager.stops.value.isEmpty() &&   // Google would time the route without them
                    comparableToGoogle &&
                    com.recon.dash.search.OfflineSearch.hasInternet()
                ) {
                    val offline = navSessionManager.offlineEtaSeconds
                    val google = runCatching { trafficEta.query(here, GeoPoint(destLat, destLng)) }.getOrNull()
                    val f = google?.let { com.recon.dash.dash.nav.TrafficEta.factor(it, offline) }
                    if (f != null) {
                        navSessionManager.setTrafficFactor(f)
                        DebugLog.i(TAG) { "Traffic ETA: google=${(google / 60).toInt()}min offline=${(offline / 60).toInt()}min factor=${"%.2f".format(java.util.Locale.US, f)}" }
                    }
                }
                kotlinx.coroutines.delay(com.recon.dash.dash.nav.TrafficEta.INTERVAL_MS)
            }
        }
    }

    /** Google only knows its own quickest route: no use for a trip that is meant to be another one. */
    private val comparableToGoogle get() = options.isPlain && !chosenByRider

    // ── Google divergence capture (debug-only tuning data) ──
    private var divergenceTickJob: Job? = null

    /** Fire a one-off divergence capture for [route] from [from]; swallows all failures. */
    private fun captureDivergence(route: Route, from: GeoPoint, ctx: String) {
        // Google would compare against a route without the stops.
        if (!divergenceCapture.enabled || !comparableToGoogle || navSessionManager.stops.value.isNotEmpty()) return
        // MUST run off the main thread: the route comparison is CPU-heavy (grew to a multi-minute
        // main-thread ANR on a 1434km route — GeoPoint.projectOnSegment over ~72k×70k points). This
        // is the debug-only Google comparison; it must never touch the UI thread.
        viewModelScope.launch(Dispatchers.Default) {
            runCatching {
                divergenceCapture.capture(route, from, GeoPoint(destLat, destLng), ctx, System.currentTimeMillis())
            }.onFailure { DebugLog.w(TAG) { "Divergence capture ($ctx) threw: ${it.message}" } }
        }
    }

    /** Periodic mid-ride divergence tick: compare the CURRENT Valhalla route from the rider's
     *  live position to Google every PERIODIC_INTERVAL_MS. Debug-only; started with navigation. */
    private fun startDivergenceTicker() {
        if (!divergenceCapture.enabled || !comparableToGoogle) return
        divergenceTickJob?.cancel()
        divergenceTickJob = viewModelScope.launch(Dispatchers.Default) {
            while (true) {
                kotlinx.coroutines.delay(com.recon.dash.dash.nav.DivergenceCapture.PERIODIC_INTERVAL_MS)
                val current = route ?: continue
                if (navSessionManager.stops.value.isNotEmpty()) continue
                val here = _riderPosition.value ?: com.recon.dash.util.LocationHelper.getLastKnown(context) ?: continue
                runCatching {
                    divergenceCapture.capture(current, here, GeoPoint(destLat, destLng), "periodic", System.currentTimeMillis())
                }.onFailure { DebugLog.w(TAG) { "Periodic divergence threw: ${it.message}" } }
            }
        }
    }

    // ── Debounced, single-flight reroute (fixes the reroute storm) ──
    @Volatile private var rerouteInFlight = false
    private var lastRerouteAtMs = 0L

    /** Travel heading to constrain routing, or null when too slow for GPS bearing to be trustworthy. */
    private fun headingForRouting(location: Location): Float? =
        if (location.hasBearing() && location.speed > MIN_HEADING_SPEED_MPS) location.bearing else null

    private fun maybeReroute(from: GeoPoint, accuracyM: Float, heading: Float?) {
        val now = System.currentTimeMillis()
        when {
            rerouteInFlight ->
                com.recon.dash.util.NavLog.reroute(fired = false, reason = "inFlight")
            now - lastRerouteAtMs < MIN_REROUTE_INTERVAL_MS ->
                com.recon.dash.util.NavLog.reroute(fired = false, reason = "minInterval:${now - lastRerouteAtMs}ms")
            accuracyM > REROUTE_ACCURACY_GATE_M ->
                com.recon.dash.util.NavLog.reroute(fired = false, reason = "lowAccuracy:${accuracyM.toInt()}m")
            else -> {
                rerouteInFlight = true
                lastRerouteAtMs = now
                com.recon.dash.util.NavLog.reroute(fired = true, reason = "offRoute hdg=${heading?.toInt()}")
                voiceManager?.announceRerouting()
                straightOn.onReroute(now, heading)
                viewModelScope.launch {
                    try {
                        computeRoute(from, isReroute = true, heading = heading, leftRoute = true)
                    } finally {
                        rerouteInFlight = false
                    }
                }
            }
        }
    }

    // Why the navigation ends, for the log. Unless the button says otherwise: the back gesture, or
    // the screen replaced or closed.
    private var stopReason = "back_or_closed"

    /** The rider ended the trip on purpose (button, or confirmed back): forget it. Closing the app
     *  any other way keeps it, so Home can offer to continue. */
    fun onEndTapped() {
        stopReason = if (_navState.value.arrived) "done_button" else "end_button"
        tripStore.clear()
    }

    /** Length of the traveled part over the whole route, by geometry (what the map's gradient measures). */
    private fun traveledFraction(progress: NavProgress): Float {
        fun len(pts: List<GeoPoint>): Double {
            var m = 0.0
            for (i in 1 until pts.size) m += GeoPoint.distMeters(pts[i - 1], pts[i])
            return m
        }
        val behind = len(progress.traveledGeometry)
        val total = behind + len(progress.aheadGeometry)
        return if (total > 0) (behind / total).toFloat() else 0f
    }

    private fun stopNavigation() {
        navTickJob?.cancel()
        divergenceTickJob?.cancel()
        divergenceTickJob = null
        trafficTickJob?.cancel()
        trafficTickJob = null
        stopLocationUpdates()
        // Release nav's hold on the keep-alive service (only actually stops it if the dash also
        // no longer needs it — see KeepAliveReasons).
        com.recon.dash.dash.DashKeepAliveService.stopFor(
            context, com.recon.dash.dash.DashKeepAliveService.REASON_NAV,
        )
        unregisterScreenStateLogging()
        voiceManager?.resetTrip()
        navSessionManager.stopNavigation(stopReason)
        rideTracker.navEnded(this)
        // Router is a process-lifetime singleton now; do NOT release it here.
    }

    override fun onCleared() {
        stopNavigation()
        super.onCleared()
    }

    private fun formatDistance(meters: Double): String = when {
        meters >= 1000 -> "%.1f km".format(meters / 1000.0)
        meters >= 100 -> "${(meters / 50).toInt() * 50} m"
        else -> "${meters.toInt()} m"
    }

    private fun formatEta(seconds: Double): String {
        val mins = (seconds / 60).toInt()
        return when {
            mins >= 60 -> "${mins / 60}h ${mins % 60}m"
            mins > 0 -> "${mins} min"
            else -> "<1 min"
        }
    }
}
