package com.recon.dash.dash

import com.recon.dash.camera.RoadCamera
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Maneuver
import com.recon.dash.dash.nav.NavEngine
import com.recon.dash.dash.nav.Route
import com.recon.dash.fuel.FuelStation
import com.recon.dash.trip.TripStop
import com.recon.dash.util.NavLog
import com.recon.dash.weather.Hazard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class NavUpdate(
    val lat: Double,
    val lng: Double,
    val speedMps: Float,
    val timestamp: Long,
)

/**
 * A single, authoritative snapshot of navigation progress, computed ONCE per GPS fix and shared
 * by every consumer (phone map, phone nav card, dash renderer, dash route-card). Replaces the
 * old design where the phone and the dash each ran [NavEngine] independently and could disagree.
 */
data class NavProgress(
    val snapped: GeoPoint,
    val bearing: Double,
    // Where to DRAW the rider (phone + dash): the snapped point while riding the route, the real
    // GPS position once the rider has left it — so a detour shows immediately, like Google Maps.
    val markerPosition: GeoPoint,
    val markerBearing: Double,
    val traveledGeometry: List<GeoPoint>,   // route consumed so far (grey/trimmed)
    val aheadGeometry: List<GeoPoint>,       // route still to ride (blue)
    val distanceToManeuverM: Double,
    val nextManeuver: Maneuver?,
    val secondManeuver: Maneuver?,   // maneuver after next — dash's small secondary glyph
    val remainingMeters: Double,
    val etaSeconds: Double,
    val offRoute: Boolean,
    val offRouteSuspect: Boolean,           // off the line but not yet confirmed; old route stays up
    val arrived: Boolean,
    val snapDistanceM: Double,
    val currentStreet: String,
)

/**
 * Shared navigation state + the SINGLE source of truth for progress.
 *
 * ActiveNavViewModel produces GPS fixes ([onLocationUpdate]); this class owns the one [NavEngine]
 * and publishes [progress]. Both ActiveNavViewModel and the dash side (NavDashBridge / the
 * DashViewModel render loop) consume [progress] — neither runs its own NavEngine.
 *
 * Singleton so both ViewModels see the same instance via Hilt injection.
 */
@Singleton
class NavSessionManager @Inject constructor() {

    private val _activeRoute = MutableStateFlow<Route?>(null)
    val activeRoute = _activeRoute.asStateFlow()

    private val _destinationName = MutableStateFlow("")
    val destinationName = _destinationName.asStateFlow()

    private val _latestPosition = MutableStateFlow<NavUpdate?>(null)
    val latestPosition = _latestPosition.asStateFlow()

    private val _isNavigating = MutableStateFlow(false)
    val isNavigating = _isNavigating.asStateFlow()

    /** The one, shared progress snapshot. Null when not navigating / before the first fix. */
    private val _progress = MutableStateFlow<NavProgress?>(null)
    val progress = _progress.asStateFlow()

    /** Places the trip goes through before the destination, in route order: the rider's own and the
     *  fuel stations they chose. Every (re)route goes through all of them; each leaves the list once
     *  reached (or, for a station, passed). */
    private val _stops = MutableStateFlow<List<TripStop>>(emptyList())
    val stops = _stops.asStateFlow()

    /** The fuel stations among [stops], in route order. */
    private val _fuelStops = MutableStateFlow<List<FuelStation>>(emptyList())
    val fuelStops = _fuelStops.asStateFlow()

    fun setStops(stops: List<TripStop>) {
        if (_stops.value == stops) return
        _stops.value = stops
        _fuelStops.value = stops.mapNotNull { it.station }
        NavLog.event("stops", stops.joinToString(" | ") {
            "${if (it.isFuel) "fuel" else "stop"} ${it.name} ${it.location.lat},${it.location.lng}"
        }.ifBlank { "none" })
    }

    /** Drops [stop] (its first occurrence); the others stay, in order. */
    fun removeStop(stop: TripStop) {
        val i = _stops.value.indexOf(stop)
        if (i >= 0) setStops(_stops.value.filterIndexed { j, _ -> j != i })
    }

    /**
     * The route picked in the preview, worked out [from] there. [online]: it came from the internet.
     * [line]: the road to keep to, without the way to any stop, when it isn't the router's first
     * choice. [byRider]: nor the one the app suggested.
     */
    class PlannedRoute(val route: Route, val from: GeoPoint, val online: Boolean, val line: List<GeoPoint>?, val byRider: Boolean)

    private var plannedRoute: PlannedRoute? = null

    /** For the navigation about to open; see [takePlannedRoute]. */
    fun planRoute(planned: PlannedRoute?) { plannedRoute = planned }

    /** Hands the planned route over, once. */
    fun takePlannedRoute(): PlannedRoute? = plannedRoute.also { plannedRoute = null }

    /** The line of the alternative a trip being resumed was following; [byRider] as in [PlannedRoute]. */
    class KeptRoute(val geometry: List<GeoPoint>, val byRider: Boolean)

    private var keptRoute: KeptRoute? = null

    /** For the navigation about to open; see [takeKeptRoute]. */
    fun keepTo(route: KeptRoute?) { keptRoute = route }

    /** Hands it over, once. */
    fun takeKeptRoute(): KeptRoute? = keptRoute.also { keptRoute = null }

    /** Short fuel advice for the dash map, null when there is none. */
    private val _fuelPill = MutableStateFlow<String?>(null)
    val fuelPill = _fuelPill.asStateFlow()

    fun setFuelPill(text: String?) { _fuelPill.value = text }

    /** Speed limit for the sign on the dash map; null when unknown. */
    data class SpeedSign(val limit: com.recon.dash.speed.SpeedLimit, val over: Boolean)

    companion object {
        /** Over the limit only past this margin, as GPS speed is a little off. */
        const val SPEED_TOLERANCE_KMH = 3f

        /**
         * The sign to show: the limit the camera ahead enforces while its warning is on, otherwise
         * the one of the stretch being ridden. The dash's camera pill gives only the distance.
         */
        fun signShown(road: SpeedSign?, camera: CameraAlert?, speedKmh: Float): SpeedSign? {
            val max = camera?.maxKmh ?: return road
            return SpeedSign(com.recon.dash.speed.SpeedLimit(max, estimated = false), speedKmh > max + SPEED_TOLERANCE_KMH)
        }
    }

    private var roadSign: SpeedSign? = null
    private var speedKmh = 0f

    private val _speedSign = MutableStateFlow<SpeedSign?>(null)
    val speedSign = _speedSign.asStateFlow()

    /** [sign] is the limit of the stretch being ridden; a camera warning may stand in for it. */
    fun setSpeedSign(sign: SpeedSign?, speedKmh: Float) {
        roadSign = sign
        this.speedKmh = speedKmh
        _speedSign.value = signShown(sign, _cameraAlert.value, speedKmh)
    }

    /** Cameras on the route, for the phone and dash maps. */
    private val _cameraPins = MutableStateFlow<List<RoadCamera>>(emptyList())
    val cameraPins = _cameraPins.asStateFlow()

    fun setCameraPins(cameras: List<RoadCamera>) { _cameraPins.value = cameras }

    /** Camera close ahead, for the dash map: [text] is the distance, [maxKmh] the limit it enforces. */
    data class CameraAlert(val red: Boolean, val speed: Boolean, val text: String, val maxKmh: Int? = null)

    private val _cameraAlert = MutableStateFlow<CameraAlert?>(null)
    val cameraAlert = _cameraAlert.asStateFlow()

    fun setCameraAlert(alert: CameraAlert?) {
        _cameraAlert.value = alert
        _speedSign.value = signShown(roadSign, alert, speedKmh)
    }

    /** Weather ahead, for the dash map: [text] is how far it is, or how much of it is left. */
    data class WeatherBadge(val hazard: Hazard, val text: String)

    private val _weatherBadge = MutableStateFlow<WeatherBadge?>(null)
    val weatherBadge = _weatherBadge.asStateFlow()

    fun setWeatherBadge(badge: WeatherBadge?) { _weatherBadge.value = badge }

    private class Fix(val pos: GeoPoint, val speedMps: Float, val accuracyM: Float, val bearingDeg: Float?)

    private var lastFix: Fix? = null

    private var engine: NavEngine? = null

    // Live-traffic correction on the offline ETA (1.0 = no traffic data). Kept across reroutes —
    // traffic doesn't change because we took a different street.
    @Volatile private var trafficFactor = 1.0
    @Volatile private var lastOfflineEtaS = 0.0

    /** Offline ETA (no traffic factor) for the remaining trip, for comparison with Google. */
    val offlineEtaSeconds: Double get() = lastOfflineEtaS.takeIf { it > 0 } ?: (_activeRoute.value?.totalSeconds ?: 0.0)

    /** Apply a traffic factor from [com.recon.dash.dash.nav.TrafficEta]; null clears it. */
    fun setTrafficFactor(factor: Double?) {
        trafficFactor = factor ?: 1.0
        NavLog.event("traffic_factor", "f=${"%.2f".format(java.util.Locale.US, trafficFactor)}")
    }

    // After a reroute we suppress off-route detection for a short grace window so the fresh
    // NavEngine (cursor at 0 on the new route) can acquire the rider's position — otherwise the
    // very next fix re-trips off-route and we feedback-loop into a reroute storm.
    @Volatile private var offRouteSuppressedUntilMs = 0L
    // Short: heading-aware reroutes start on the rider's side of the road, so the new engine
    // acquires within a fix or two; the time-based off-route confirm is the main storm guard.
    private val graceMs = 3_000L

    // Last marker bearing, held when the rider is off the line but too slow for a GPS bearing.
    private var lastMarkerBearing = 0.0

    fun startNavigation(route: Route, destination: String) {
        _activeRoute.value = route
        _destinationName.value = destination
        _isNavigating.value = true
        engine = NavEngine(route)          // fresh progress cursor for the new route
        lastFix = null
        _progress.value = null
        trafficFactor = 1.0
        lastOfflineEtaS = 0.0
        offRouteSuppressedUntilMs = System.currentTimeMillis() + graceMs
        NavLog.event("nav_start", "dest=$destination m=${route.totalMeters.toInt()} man=${route.maneuvers.size}")
    }

    /** Reroute: swap in the new route AND reset the progress cursor to match it. */
    fun updateRoute(route: Route) {
        val eng = NavEngine(route)
        engine = eng
        offRouteSuppressedUntilMs = System.currentTimeMillis() + graceMs
        _activeRoute.value = route
        // Placed on the new route right away with the last fix. Waiting for the next one left the
        // dash on its blank "waiting for GPS" frame for up to a second at every reroute.
        _progress.value = lastFix?.let { snapshot(eng, it).second }
        NavLog.event("route_swapped", "m=${route.totalMeters.toInt()} man=${route.maneuvers.size}")
    }

    /**
     * Feed a GPS fix; runs the single NavEngine update and republishes [progress].
     * Returns the fresh snapshot (or null if not navigating) so callers can act immediately.
     */
    fun onLocationUpdate(lat: Double, lng: Double, speedMps: Float, accuracyM: Float, bearingDeg: Float? = null): NavProgress? {
        _latestPosition.value = NavUpdate(lat, lng, speedMps, System.currentTimeMillis())
        val eng = engine ?: return null
        val fix = Fix(GeoPoint(lat, lng), speedMps, accuracyM, bearingDeg)
        lastFix = fix
        val (p, snapshot) = snapshot(eng, fix)
        _progress.value = snapshot
        NavLog.fix(
            lat = lat, lng = lng, accM = accuracyM, snapM = p.snapDistanceM,
            cumM = p.traveledMeters, remM = p.remainingMeters, dManM = p.distanceToManeuverM,
            maneuver = p.nextManeuver?.instruction, offRoute = snapshot.offRoute,
            arrived = p.arrived, speedMps = speedMps,
            // Glyph ground-truth: the exact byte + type the dash was sent this fix.
            maneuverType = p.nextManeuver?.type?.name,
            glyphCode = p.nextManeuver?.dashCode,
            exitCount = p.nextManeuver?.roundaboutExitCount,
        )
        return snapshot
    }

    private fun snapshot(eng: NavEngine, fix: Fix): Pair<NavEngine.Progress, NavProgress> {
        val p = eng.update(fix.pos, fix.speedMps, fix.accuracyM, fix.bearingDeg)
        lastOfflineEtaS = p.etaSeconds
        val (traveled, ahead) = eng.split(p)
        // Honor the post-reroute grace window: don't surface off-route while the new route settles.
        val offRoute = p.offRoute && System.currentTimeMillis() >= offRouteSuppressedUntilMs
        val markerBearing = when {
            p.puckOnRoute -> p.routeBearing
            fix.bearingDeg != null && fix.speedMps > 2f -> fix.bearingDeg.toDouble()
            else -> lastMarkerBearing
        }
        lastMarkerBearing = markerBearing
        return p to NavProgress(
            snapped = p.snapped,
            bearing = p.routeBearing,
            markerPosition = if (p.puckOnRoute) p.snapped else fix.pos,
            markerBearing = markerBearing,
            traveledGeometry = traveled,
            aheadGeometry = ahead,
            // Arrived: no updates follow, so whatever is left here stays on the dash. Show zero and
            // the destination, not the last few metres.
            distanceToManeuverM = if (p.arrived) 0.0 else p.distanceToManeuverM,
            nextManeuver = if (p.arrived) null else p.nextManeuver,
            secondManeuver = if (p.arrived) null else p.secondManeuver,
            remainingMeters = if (p.arrived) 0.0 else p.remainingMeters,
            etaSeconds = if (p.arrived) 0.0 else p.etaSeconds * trafficFactor,
            offRoute = offRoute,
            offRouteSuspect = p.offRouteSuspect || (p.offRoute && !offRoute),
            arrived = p.arrived,
            snapDistanceM = p.snapDistanceM,
            currentStreet = p.currentStreet,
        )
    }

    /** [reason] only goes to the log, to tell a tap on "End Navigation" from the screen going away. */
    fun stopNavigation(reason: String) {
        val p = _progress.value
        val detail = "reason=$reason rem=${p?.remainingMeters?.toInt() ?: -1} arrived=${p?.arrived ?: false}"
        _isNavigating.value = false
        _activeRoute.value = null
        _destinationName.value = ""
        _latestPosition.value = null
        _progress.value = null
        _stops.value = emptyList()
        _fuelStops.value = emptyList()
        _fuelPill.value = null
        roadSign = null
        _speedSign.value = null
        _cameraPins.value = emptyList()
        _cameraAlert.value = null
        _weatherBadge.value = null
        lastFix = null
        engine = null
        trafficFactor = 1.0
        lastOfflineEtaS = 0.0
        NavLog.event("nav_stop", detail)
    }
}
