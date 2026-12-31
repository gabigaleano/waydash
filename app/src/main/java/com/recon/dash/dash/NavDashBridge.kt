package com.recon.dash.dash

import com.recon.dash.calls.CallList
import com.recon.dash.calls.CallState
import com.recon.dash.calls.Contact
import com.recon.dash.calls.PhoneCalls
import com.recon.dash.calls.PhoneScreenEvent
import com.recon.dash.dash.nav.Route
import com.recon.dash.dash.protocol.DashCommands
import com.recon.dash.media.MediaSessionListener
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Bridges navigation progress and media state into [DashSession] commands.
 *
 * Responsibilities:
 * - Pushes live nav data (maneuver, distance, ETA) into the session's updateNavInfo
 * - Pushes now-playing (title, artist, album) into the session's updateNowPlaying
 * - Shows the phone's calls and lists of people, if the rider turned that on
 * - Updates the route card destination name
 * - Manages the dash's nav chrome state (enable/disable based on active route)
 *
 * Does NOT own the session or media listener — the ViewModel does.
 */
class NavDashBridge(
    private val session: DashSession,
    private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "NavDashBridge"
        /** Android says that it rings first without the number and at once again with it. */
        private const val NUMBER_WAIT_MS = 300L
    }

    private var mediaJob: Job? = null
    private var callsJob: Job? = null
    private var currentRoute: Route? = null

    fun startMediaForwarding() {
        mediaJob?.cancel()
        mediaJob = scope.launch {
            MediaSessionListener.nowPlaying.collectLatest { np ->
                // Keep the track on the dash while paused (official app sends 05 19 AA, not a clear).
                if (np != null && np.title.isNotBlank()) {
                    session.updateNowPlaying(np.title, np.album, np.artist, np.isPlaying, np.cover)
                } else {
                    session.updateNowPlaying(null, "", "", false)
                }
            }
        }
    }

    fun stopMediaForwarding() {
        mediaJob?.cancel(); mediaJob = null
        session.updateNowPlaying(null, "", "")
    }

    /** Follows the switch in Settings: nothing of the phone is read while it is off. */
    fun startCallForwarding(calls: PhoneCalls, unknownCaller: String) {
        callsJob?.cancel()
        callsJob = scope.launch(Dispatchers.IO) {
            calls.enabled.collectLatest { on ->
                if (!on) return@collectLatest
                try {
                    launch { answerPhoneScreen(calls) }
                    calls.current.collectLatest { call ->
                        if (call != null && call.number == null) delay(NUMBER_WAIT_MS)
                        val name = call?.let { DashText.readable(it.number?.let(calls::nameOf), it.number, unknownCaller) }
                        session.showCall(call?.state ?: CallState.NONE, name.orEmpty())
                    }
                } finally {
                    // Turned off in the middle of a call: the dash must not keep it.
                    withContext(NonCancellable) { session.showCall(CallState.NONE, "") }
                }
            }
        }
    }

    /** One at a time: the dash asks for several lists in a row, and tells them apart by what closes each. */
    private suspend fun answerPhoneScreen(calls: PhoneCalls) {
        val asked = Channel<PhoneScreenEvent>(Channel.UNLIMITED)
        session.onPhoneScreen = { value -> PhoneScreenEvent.of(value)?.let(asked::trySend) }
        // What the dash shows: calling the third must call the one the rider reads in third place.
        val shown = mutableMapOf<CallList, List<Contact>>()
        try {
            for (event in asked) when (event) {
                is PhoneScreenEvent.Show -> {
                    val people = calls.contacts(event.list)
                    shown[event.list] = people
                    DebugLog.i(TAG) { "Phone screen: ${event.list}, ${people.size} people" }
                    session.showPeople(event.list.code, List(CallList.SIZE) { i ->
                        people.getOrNull(i)?.let { DashText.readable(it.name, it.number) }.orEmpty()
                    })
                    if (event.list == CallList.MISSED) session.showMissed(calls.newMissed())
                }
                is PhoneScreenEvent.Call -> shown[event.list]?.getOrNull(event.entry)?.let { calls.dial(it.number) }
            }
        } finally {
            session.onPhoneScreen = null
        }
    }

    fun stopCallForwarding() {
        callsJob?.cancel(); callsJob = null
    }

    fun startNavigation(route: Route, destinationName: String) {
        currentRoute = route
        session.updateRouteCard(destinationName)
        DebugLog.i(TAG) { "Nav started — $destinationName (${route.totalMeters.toInt()}m)" }
    }

    /**
     * Push the shared [NavProgress] snapshot to the dash's nav bubble. The progress is computed
     * once in [NavSessionManager]; the dash no longer runs its own NavEngine (kept both surfaces
     * consistent and fixed the duplicate-computation drift).
     */
    fun updateProgress(progress: NavProgress) {
        // Use the maneuver's own verified dash glyph code (see Maneuver.dashCode +
        // captures/2026-08-05-bench-ownapp/SPEC.md). It reads roundaboutExitCount so a
        // roundabout renders the correct exit-numbered glyph (0x32..0x3A = exits 1..9).
        val maneuverCode = progress.nextManeuver?.dashCode ?: 0x09
        // Small secondary "then" glyph (05 03): the maneuver AFTER next. Calibrated 2026-12-10:
        // the small slot uses the same code table as the big arrow. null → hidden (0xFF).
        val secondaryCode = progress.secondManeuver?.dashCode
        val (primaryDist, primaryUnit) = toDashDistUnit(progress.distanceToManeuverM)
        val (totalDist, totalUnit) = toDashDistUnit(progress.remainingMeters)

        val etaMinutes = (progress.etaSeconds / 60).toInt()
        val etaHHMM = "%02d%02d".format(etaMinutes / 60, etaMinutes % 60)

        session.updateNavInfo(
            maneuver = maneuverCode,
            primaryDist = primaryDist,
            primaryUnit = primaryUnit,
            totalDist = totalDist,
            totalUnit = totalUnit,
            etaHHMM = etaHHMM,
            secondaryManeuver = secondaryCode,
            currentStreet = progress.currentStreet,
        )
    }

    fun stopNavigation() {
        currentRoute = null
        session.updateRouteCard("")
    }

    fun updateRoute(route: Route) {
        currentRoute = route
    }

    private fun toDashDistUnit(meters: Double): Pair<Int, Int> {
        return if (meters >= 1000) {
            val kmTenths = (meters / 100.0).toInt()
            kmTenths to DashCommands.NAV_UNIT_KM_TENTHS
        } else {
            meters.toInt() to DashCommands.NAV_UNIT_METERS
        }
    }
}
