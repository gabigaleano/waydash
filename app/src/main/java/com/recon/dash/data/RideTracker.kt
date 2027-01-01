package com.recon.dash.data

import android.content.Context
import android.location.Location
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.recon.dash.dash.DashConnectionState
import com.recon.dash.dash.DashKeepAliveService
import com.recon.dash.dash.TelemetryBus
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.util.DebugLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Records every ride made with the dash connected or with navigation running, and is the only one
 * that starts and stops [RideRecorder]. [RideGate] holds the rules.
 *
 * Positions come from the navigation while there is one, otherwise from its own GPS request.
 * Everything runs on the main thread.
 */
@Singleton
class RideTracker @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recorder: RideRecorder,
) {
    companion object {
        private const val TAG = "RideTracker"
        private const val TICK_MS = 5_000L
        private const val MAX_FIX_AGE_MS = 10_000L
        private const val MAX_ACCURACY_M = 50f
        private const val RIDING_FIX_AGE_MS = 5_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val gate = RideGate()
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(context) }
    private var ownGps: LocationCallback? = null
    private var ticker: Job? = null
    private var ridingSeenAt: Long? = null

    /** The last position, if recent, was at riding speed. */
    fun ridingNow(): Boolean = ridingSeenAt?.let { now() - it < RIDING_FIX_AGE_MS } == true

    private var navOwner: Any? = null
    private var destination: Pair<String, GeoPoint>? = null

    /** Fixes since the dash went away: part of the ride only if it comes back (else it's a walk). */
    private val held = ArrayList<Location>()

    /** Called once, when the app process starts. */
    fun start() {
        scope.launch {
            DashConnectionState.state.collect {
                gate.onDashConnected(DashConnectionState.isConnected, now())
                refresh()
            }
        }
        scope.launch {
            TelemetryBus.packets.collect {
                gate.onDashPacket(now())
                refresh()
            }
        }
    }

    /** [owner] tells overlapping navigations apart: the old one may be cleared after the new starts. */
    fun navStarted(owner: Any, name: String, lat: Double, lng: Double) {
        navOwner = owner
        destination = name to GeoPoint(lat, lng)
        if (recorder.isRecording.value) recorder.setDestination(name, lat, lng)
        gate.onNavigating(true, now())
        refresh()
    }

    /** Arrived or cancelled. With the dash connected the ride goes on until the bike is off. */
    fun navEnded(owner: Any) {
        if (navOwner !== owner) return
        navOwner = null
        destination = null
        gate.onNavigating(false, now())
        refresh()
    }

    fun onNavFix(owner: Any, location: Location) {
        if (navOwner === owner) onFix(location)
    }

    private fun onFix(location: Location) {
        // Navigation seeds itself with the last known position, which can be hours old.
        if (now() - location.elapsedRealtimeNanos / 1_000_000 > MAX_FIX_AGE_MS) return
        val accuracy = if (location.hasAccuracy()) location.accuracy else Float.MAX_VALUE
        if (accuracy > MAX_ACCURACY_M) return
        ridingSeenAt = if (RideGate.riding(location.speed, accuracy)) now() else null

        if (!recorder.isRecording.value && gate.begins(now(), location.speed, accuracy)) {
            // Held until the ride is saved: the dash may drop its own hold before that.
            runCatching { DashKeepAliveService.startFor(context, DashKeepAliveService.REASON_RIDE) }
                .onFailure { DebugLog.w(TAG) { "Keep-alive not started: ${it.message}" } }
            recorder.start(location.latitude, location.longitude)
            destination?.let { (name, p) -> recorder.setDestination(name, p.lat, p.lng) }
        }
        if (recorder.isRecording.value) {
            if (gate.alive(now())) recorder.addPoint(location) else held.add(location)
        }
        refresh()
    }

    private fun refresh() {
        val now = now()
        gate.update(now)
        if (recorder.isRecording.value) {
            if (gate.alive(now)) {
                held.forEach(recorder::addPoint)
                held.clear()
            } else if (gate.over(now)) {
                finish(System.currentTimeMillis() - (now - gate.lastAliveAt))
            }
        }
        val following = gate.dashUp(now) || recorder.isRecording.value
        setOwnGps(following && !gate.navigating)
        if (following && ticker == null) {
            ticker = scope.launch {
                while (true) {
                    delay(TICK_MS)
                    refresh()
                }
            }
        } else if (!following) {
            ticker?.cancel()
            ticker = null
        }
    }

    private fun finish(endedAt: Long) {
        held.clear()
        scope.launch {
            recorder.stop(endedAt)
            if (!recorder.isRecording.value) DashKeepAliveService.stopFor(context, DashKeepAliveService.REASON_RIDE)
        }
    }

    private fun setOwnGps(on: Boolean) {
        val current = ownGps
        if (on == (current != null)) return
        if (current != null) {
            fused.removeLocationUpdates(current)
            ownGps = null
            return
        }
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let(::onFix)
            }
        }
        try {
            fused.requestLocationUpdates(
                LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1_000L).build(),
                callback, Looper.getMainLooper(),
            )
            ownGps = callback
            DebugLog.i(TAG) { "Following the ride without navigation" }
        } catch (e: SecurityException) {
            DebugLog.w(TAG) { "No location permission: ${e.message}" }
        }
    }

    private fun now() = SystemClock.elapsedRealtime()
}
