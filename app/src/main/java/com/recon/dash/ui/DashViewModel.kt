package com.recon.dash.ui

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.R
import com.recon.dash.calls.PhoneCalls
import com.recon.dash.dash.*
import com.recon.dash.dash.map.MapRenderer
import com.recon.dash.dash.protocol.DashCommands
import com.recon.dash.dash.map.TileProvider
import com.recon.dash.dash.nav.Route
import com.recon.dash.dash.nav.VoiceManager
import com.recon.dash.dash.video.DashEncoder
import com.recon.dash.dash.video.NalProcessor
import com.recon.dash.dash.video.RtpPacketizer
import com.recon.dash.media.DashMusicButtons
import com.recon.dash.media.MediaSessionListener
import com.recon.dash.util.DebugLog
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import java.io.File
import javax.inject.Inject

@HiltViewModel
class DashViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val config: DashConfig,
    private val navSessionManager: NavSessionManager,
    private val regionManager: com.recon.dash.data.RegionManager,
    private val rideRecorder: com.recon.dash.data.RideRecorder,
    private val rideTracker: com.recon.dash.data.RideTracker,
) : ViewModel() {

    init {
        // When a region download finishes, refresh the live tile provider so the newly-installed
        // pmtiles are served immediately — without this the map kept serving stale/online tiles
        // until an app restart (TileSource opens the file once at creation).
        viewModelScope.launch {
            regionManager.downloadState.collect { st ->
                if (st is com.recon.dash.data.DownloadState.Complete) {
                    tileProvider?.reloadOfflineTiles()
                }
            }
        }
    }

    companion object {
        private const val TAG = "DashViewModel"
        private const val LOG_MAX = 300
        private const val AUTO_CONNECT_POLL_MS = 2_000L
        private const val FAST_SEARCH_MS = 2 * 60_000L
        /** Dash frame rate while stopped or not navigating (moving: [DashEncoder.FPS]). */
        private const val IDLE_FPS = 2L
        /** Below ~4 km/h the rider counts as stopped for the dash frame rate. */
        private const val MOVING_SPEED_MPS = 1.0f
        private const val SEARCH_AFTER_LEAVING_MS = 5 * 60_000L
        private const val SEARCH_AFTER_SILENCE_MS = 10 * 60_000L
    }

    private val _connectionState = MutableStateFlow(DashState.IDLE)
    val connectionState = _connectionState.asStateFlow()

    private val _protocolLog = MutableStateFlow<List<String>>(emptyList())
    val protocolLog = _protocolLog.asStateFlow()

    // First-time discovery: when we find an RE_* dash we haven't paired with yet, we surface
    // its exact SSID here and wait for the rider to confirm it's their bike (mirrors OpenDash's
    // pairing step) before storing + connecting. Null = no pending prompt.
    private val _pendingPairingSsid = MutableStateFlow<String?>(null)
    val pendingPairingSsid = _pendingPairingSsid.asStateFlow()

    /** The bike's dash WiFi this phone is paired with; blank = not paired yet (pair in Settings). */
    private val _pairedSsid = MutableStateFlow(config.ssid)
    val pairedSsid = _pairedSsid.asStateFlow()

    private var wifiManager: DashWifiManager? = null
    private var session: DashSession? = null
    private var wifiCollectJob: Job? = null
    private var stateCollectJob: Job? = null
    private var renderJob: Job? = null
    private var dashModeJob: Job? = null
    private var silenceJob: Job? = null

    // Digital-only pipeline
    private var encoder: DashEncoder? = null
    private var nalProcessor: NalProcessor? = null
    private var rtpPacketizer: RtpPacketizer? = null
    private var mapRenderer: MapRenderer? = null
    private var tileProvider: TileProvider? = null

    // Nav-dash bridge
    private var bridge: NavDashBridge? = null
    private var navObserveJob: Job? = null

    // True once we've successfully streamed this connection. Used to tell a benign bike-off
    // (WiFi vanishes AFTER we were connected → return to Idle quietly) from a real failure
    // (never connected → show the error). Reset on each fresh connect()/disconnect().
    @Volatile private var wasEverStreaming = false

    fun connect() {
        if (_connectionState.value != DashState.IDLE && _connectionState.value != DashState.ERROR) return
        com.recon.dash.dash.DashConnectionState.setHeldByOtherApp(false)
        wasEverStreaming = false
        disconnectedByRider = false
        appendLog("Connecting to dash")

        _connectionState.value = DashState.CONNECTING

        val wifi = DashWifiManager(context, viewModelScope)
        wifiManager = wifi

        wifi.onSsidResolved = { ssid ->
            config.ssid = ssid
            _pairedSsid.value = ssid
            appendLog("SSID resolved -- ${ssid.take(6)}...")
        }

        wifiCollectJob = viewModelScope.launch {
            wifi.state.collect { ws ->
                // Gate the dash socket's sends on link state: when WiFi drops (onLost ->
                // REQUESTING), pause RTP/heartbeat sending so we don't hammer a dead socket ~48x/s
                // (that produced 40k ENETUNREACH failed-sends + a logcat flood in one ride).
                val linkUp = ws.status == WifiConnStatus.CONNECTED
                session?.setLinkUp(linkUp)
                // The link of a running session is gone (bike off, or out of reach). The session is
                // bound to that very network, so it can't go on even if the WiFi comes straight back.
                if (!linkUp && wasEverStreaming) {
                    appendLog("Dash WiFi gone -- looking for it again")
                    onLinkLost(SEARCH_AFTER_LEAVING_MS)
                    return@collect
                }
                when (ws.status) {
                    WifiConnStatus.CONNECTED -> {
                        // WiFi CONNECTED can fire more than once (Android 13+ resolves the
                        // redacted SSID via a later capabilities change; reconnects re-emit).
                        // Start the dash session ONLY once — a second session opens a second
                        // RX socket on :2002, and the two RX loops steal each other's packets,
                        // so the RSA auth reply lands on the wrong loop and auth never completes.
                        val existing = session
                        val busy = existing != null &&
                            existing.state.value != DashState.IDLE &&
                            existing.state.value != DashState.ERROR
                        // The dash validates the SSID inside the encrypted handshake, so we must
                        // have the EXACT resolved SSID — never the bare "RE_" prefix or blank.
                        val ssid = ws.ssid.trim()
                        val ssidReady = ssid.isNotBlank() && ssid != config.ssidPrefix
                        when {
                            busy -> {}
                            !ssidReady -> appendLog("WiFi connected -- waiting for exact SSID")
                            else -> {
                                appendLog("WiFi connected -- settling network")
                                // The WiFi CONNECTED signal arrives BEFORE the network is
                                // actually routable — opening sockets immediately gives
                                // ENETUNREACH on the auth burst, auth times out, and we churn
                                // in a reconnect loop. Wait for the link to settle (OpenDash
                                // does the same 1.2s wait), then re-check we still want it and
                                // aren't already running before starting the session.
                                delay(1_200)
                                val stillWanted = _connectionState.value == DashState.CONNECTING &&
                                    wifi.state.value.status == WifiConnStatus.CONNECTED
                                val stillIdle = session.let {
                                    it == null || it.state.value == DashState.IDLE ||
                                        it.state.value == DashState.ERROR
                                }
                                if (stillWanted && stillIdle) {
                                    appendLog("Network settled -- starting session")
                                    startSession(ssid, wifi.network)
                                }
                            }
                        }
                    }
                    WifiConnStatus.ERROR -> {
                        appendLog("WiFi error -- ${ws.error}")
                        _connectionState.value = DashState.ERROR
                    }
                    else -> {}
                }
            }
        }

        // We must connect with the EXACT SSID: the dash validates it inside the encrypted
        // auth handshake, and Android 13+ (strict on 15/16) REDACTS the SSID of a network
        // joined by prefix. So a prefix connect leaves us unable to read the real name and
        // we hang forever in CONNECTING.
        val prefix = config.ssidPrefix
        val stored = config.ssid.takeIf { it.isNotBlank() }

        when {
            // Already paired with this rider's bike before → connect exact immediately.
            stored != null -> connectWifiExact(wifi, stored)
            // First time: discover the exact SSID. Prefer the network the phone is already
            // joined to (connectionInfo — reliable on Android 16), else a WiFi scan.
            else -> {
                val discovered = wifi.activeDashSsid(prefix) ?: wifi.findDashSsid(prefix)
                if (discovered != null) {
                    // Ask the rider to confirm it's their bike before storing (OpenDash's
                    // pairing step) — avoids silently pairing to a neighbour's RE_* dash.
                    appendLog("Found dash -- confirm pairing: ${discovered.take(6)}...")
                    _pendingPairingSsid.value = discovered
                    // Stay in CONNECTING visually; confirmPairing()/rejectPairing() resolve it.
                } else {
                    // Nothing found. The prefix path can't reliably auth on Android 13+;
                    // guide the rider to join the dash WiFi once so connectionInfo can read it.
                    appendLog("No dash found -- join the RE_ WiFi in Settings once, then retry")
                    wifi.connect(prefix, config.password, prefixMatch = true)
                }
            }
        }
    }

    /** Persist the exact SSID and start the WiFi association with it. */
    private fun connectWifiExact(wifi: DashWifiManager, ssid: String) {
        config.ssid = ssid
        _pairedSsid.value = ssid
        appendLog("Connecting to exact SSID -- ${ssid.take(6)}...")
        wifi.connect(ssid, config.password)
    }

    /**
     * Navigation start: connect only to the dash already paired with. Pairing asks the rider to
     * confirm the bike, and that prompt lives in Settings — not something to answer mid-ride.
     */
    fun connectIfPaired() {
        if (config.ssid.isBlank()) {
            appendLog("Not paired with a dash -- pair it in Settings")
            return
        }
        connect()
    }

    /** The rider wants the dash free (e.g. for the official app): don't grab it back by ourselves. */
    private var disconnectedByRider = false

    fun disconnectByRider() {
        appendLog("Disconnected by the rider")
        disconnectedByRider = true
        updateHang { clear() }
        linkLost = false
        disconnect()
    }

    // ── Connecting by itself ──────────────────────────────────────────────
    // Looks for the paired dash while the app is on screen and for a while after it is left, so the
    // rider can open the app, pocket the phone and then turn the bike on.
    private var searchJob: Job? = null
    private var appOnScreen = false
    private var fastUntil = 0L
    private var searchUntil = 0L
    private val retry = DashRetryPolicy()
    private var searchHeld = false

    // The connection dropped without the rider asking for it, and hasn't come back yet.
    private var linkLost = false
    private var recoverUntil = 0L
    private var lostAt = 0L
    private var navStartedAt: Long? = null
    private var lossNoticeJob: Job? = null
    private val hangWatch = com.recon.dash.dash.DashHangWatch()

    private fun updateHang(change: com.recon.dash.dash.DashHangWatch.() -> Unit) {
        hangWatch.change()
        com.recon.dash.dash.DashConnectionState.setNotAnswering(hangWatch.hung)
    }

    private val wifiOn = MutableStateFlow(true)

    /** The phone's WiFi is off, so the paired dash can't be reached: worth telling the rider. */
    val wifiOff = combine(wifiOn, _pairedSsid) { on, ssid -> !on && ssid.isNotBlank() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // Down here and not in the first init: it uses the properties above.
    init {
        viewModelScope.launch {
            WifiRadio.enabled(context).collect { on ->
                appendLog("Phone WiFi is ${if (on) "on" else "OFF"}")
                wifiOn.value = on
                if (on) {
                    retry.reset()
                    if (searchWanted()) startSearch()
                } else if (wasEverStreaming) {
                    // Android reports no loss for a network the phone had joined by itself.
                    onLinkLost(SEARCH_AFTER_LEAVING_MS)
                }
                updateWifiNotice()
            }
        }
        viewModelScope.launch {
            navSessionManager.isNavigating.collect { navigating ->
                navStartedAt = if (navigating) SystemClock.elapsedRealtime() else null
                updateWifiNotice()
            }
        }
    }

    /** A navigation is running, or the dash was lost in the middle of a ride. */
    private fun tripNeedsDash(): Boolean = navSessionManager.isNavigating.value ||
        (linkLost && (rideRecorder.isRecording.value || SystemClock.elapsedRealtime() < recoverUntil))

    private fun mayAutoConnect() = !disconnectedByRider && _pairedSsid.value.isNotBlank() &&
        (config.autoConnect || tripNeedsDash())

    private fun searchWanted() = appOnScreen || SystemClock.elapsedRealtime() < searchUntil ||
        (mayAutoConnect() && tripNeedsDash())

    private fun updateWifiNotice() {
        if (!wifiOn.value && mayAutoConnect() && tripNeedsDash()) WifiRadio.showOffNotice(context)
        else WifiRadio.hideOffNotice(context)
        sayWhenDashIsMissed()
    }

    private fun dashMissed() = mayAutoConnect() && tripNeedsDash() && (linkLost || !wifiOn.value)

    /** Tells the rider aloud, as the phone is in a pocket: see [DashLossNotice]. */
    private fun sayWhenDashIsMissed() {
        if (lossNoticeJob?.isActive == true || !dashMissed()) return
        lossNoticeJob = viewModelScope.launch {
            val notice = DashLossNotice()
            while (dashMissed()) {
                val say = notice.tick(
                    SystemClock.elapsedRealtime(), lostAt.takeIf { linkLost }, !wifiOn.value, navStartedAt, rideTracker.ridingNow(),
                )
                if (say != null) {
                    appendLog("Said aloud: $say")
                    VoiceManager.get(context).announceDash(
                        context.getString(if (say == DashLossNotice.Notice.WIFI_OFF) R.string.voice_wifi_off else R.string.voice_dash_lost),
                    )
                }
                delay(DashLossNotice.TICK_MS)
            }
        }
    }

    /**
     * The dash went away by itself: clean up and look for it again for as long as the trip lasts,
     * and at least [searchForMs].
     */
    private fun onLinkLost(searchForMs: Long) {
        linkLost = true
        lostAt = SystemClock.elapsedRealtime()
        recoverUntil = lostAt + searchForMs
        retry.reset()
        // Before disconnect() lets go of the service: Android won't start it again from behind.
        if (!appOnScreen && searchWanted()) holdSearch()
        disconnect()
        if (searchWanted()) startSearch()
        updateWifiNotice()
    }

    private fun watchForSilence(sess: DashSession) {
        silenceJob?.cancel()
        silenceJob = viewModelScope.launch {
            val watch = DashSilenceWatch()
            while (isActive) {
                delay(DashSilenceWatch.TICK_MS)
                val linkUp = wifiManager?.state?.value?.status == WifiConnStatus.CONNECTED
                if (watch.tick(SystemClock.elapsedRealtime(), sess.packetsReceived, linkUp)) {
                    appendLog("Dash silent for ${DashSilenceWatch.SILENT_MS / 1000}s with WiFi up -- reconnecting")
                    updateHang { onSilent(SystemClock.elapsedRealtime()) }
                    onLinkLost(SEARCH_AFTER_SILENCE_MS)
                    break
                }
            }
        }
    }

    fun onAppOpened() {
        retry.reset()
        fastUntil = SystemClock.elapsedRealtime() + FAST_SEARCH_MS
    }

    fun onAppOnScreen() {
        appOnScreen = true
        releaseSearch()
        startSearch()
    }

    private fun startSearch() {
        if (searchJob?.isActive != true) searchJob = viewModelScope.launch { searchForDash() }
    }

    /** Called while the app is still on screen: Android won't start the service any later. */
    fun onAppLeaving() {
        appOnScreen = false
        val state = _connectionState.value
        val connected = state == DashState.READY || state == DashState.STREAMING
        if (connected || !mayAutoConnect() || !retry.mayTry(tripNeedsDash())) {
            searchUntil = 0L
            return
        }
        searchUntil = SystemClock.elapsedRealtime() + SEARCH_AFTER_LEAVING_MS
        holdSearch()
    }

    private fun holdSearch() {
        if (searchHeld) return
        searchHeld = runCatching {
            DashKeepAliveService.startFor(context, DashKeepAliveService.REASON_SEARCH)
        }.isSuccess
    }

    private fun releaseSearch() {
        if (!searchHeld) return
        searchHeld = false
        DashKeepAliveService.stopFor(context, DashKeepAliveService.REASON_SEARCH)
    }

    private suspend fun searchForDash() {
        val finder = DashFinder(context)
        try {
            while (searchWanted()) {
                updateHang { tick(SystemClock.elapsedRealtime()) }
                val state = _connectionState.value
                val idle = state == DashState.IDLE || state == DashState.ERROR
                val trip = tripNeedsDash()
                // WiFi off: scans may still see the dash, but every try would fail.
                if (!idle || !wifiOn.value || !mayAutoConnect() || !retry.mayTry(trip)) {
                    finder.stop()
                } else if (finder.isInRange(_pairedSsid.value, fast = trip || SystemClock.elapsedRealtime() < fastUntil, seenAfter = lostAt)) {
                    finder.stop()
                    appendLog("Dash nearby -- connecting by itself")
                    updateHang { onSeen(SystemClock.elapsedRealtime()) }
                    if (state == DashState.ERROR) disconnect()   // drop what the failed try left open
                    connect()
                    val result = _connectionState.first {
                        it == DashState.STREAMING || it == DashState.ERROR || it == DashState.IDLE
                    }
                    if (result == DashState.STREAMING) {
                        searchUntil = 0L
                        delay(AUTO_CONNECT_POLL_MS)   // by now the connection holds the service itself
                        if (!appOnScreen) releaseSearch()
                    } else {
                        if (result == DashState.ERROR && !com.recon.dash.dash.DashConnectionState.heldByOtherApp.value) {
                            updateHang { onJoinFailed() }
                        }
                        // The dash's WiFi comes up before the rest of it: give it a few more chances.
                        delay(retry.onFailed())
                    }
                }
                delay(AUTO_CONNECT_POLL_MS)
            }
        } finally {
            finder.stop()
            updateHang { clear() }
            releaseSearch()
            updateWifiNotice()
        }
    }

    /** Forget the paired dash; the next "Pair dash" in Settings discovers it again. */
    fun forgetDash() {
        updateHang { clear() }
        disconnect()
        config.forgetDash()
        _pairedSsid.value = ""
    }

    /** Rider confirmed the discovered dash is theirs: store it and connect. */
    fun confirmPairing() {
        val ssid = _pendingPairingSsid.value ?: return
        _pendingPairingSsid.value = null
        val wifi = wifiManager ?: return
        connectWifiExact(wifi, ssid)
    }

    /** Rider declined the discovered dash: cancel the pending connection. */
    fun rejectPairing() {
        _pendingPairingSsid.value = null
        appendLog("Pairing cancelled")
        disconnect()
    }

    fun disconnect() {
        appendLog("Disconnecting")
        wasEverStreaming = false
        silenceJob?.cancel(); silenceJob = null
        navObserveJob?.cancel(); navObserveJob = null
        dashModeJob?.cancel(); dashModeJob = null
        bridge?.stopMediaForwarding()
        bridge?.stopCallForwarding()
        bridge?.stopNavigation()
        bridge = null
        // Before the foreground service stops: after that Android may refuse it the sound.
        musicButtons.end()
        MediaSessionListener.stop()
        renderJob?.cancel(); renderJob = null
        stateCollectJob?.cancel(); stateCollectJob = null
        wifiCollectJob?.cancel(); wifiCollectJob = null
        session?.disconnect(); session = null
        wifiManager?.disconnect(); wifiManager = null
        releaseDigitalPipeline()
        DashKeepAliveService.stop(context)
        _connectionState.value = DashState.IDLE
        com.recon.dash.dash.DashConnectionState.update(DashState.IDLE)
    }

    override fun onCleared() {
        updateHang { clear() }
        linkLost = false
        disconnect()
        WifiRadio.hideOffNotice(context)
        super.onCleared()
    }

    private fun startSession(ssid: String, network: android.net.Network?) {
        // Never run two sessions at once (see the caller): a duplicate RX socket breaks auth.
        session?.let { existing ->
            if (existing.state.value != DashState.IDLE && existing.state.value != DashState.ERROR) return
        }
        val sess = DashSession(viewModelScope)
        session = sess

        sess.onError = { msg ->
            appendLog("ERROR -- $msg")
            if ("in use" in msg) com.recon.dash.dash.DashConnectionState.setHeldByOtherApp(true)
        }
        sess.onProtocolEvent = { msg ->
            appendLog(msg)
        }
        sess.onButton = { btn ->
            appendLog("Button 0x${(btn.toInt() and 0xFF).toString(16).uppercase()}")
            handleDashMediaButton(btn.toInt() and 0xFF)
        }

        stateCollectJob = viewModelScope.launch {
            sess.state.collect { state ->
                _connectionState.value = state
                com.recon.dash.dash.DashConnectionState.update(state)
                when (state) {
                    DashState.AUTHENTICATING -> appendLog("Authenticating with dash")
                    DashState.READY -> {
                        appendLog("Session ready")
                        onSessionReady(sess)
                    }
                    DashState.STREAMING -> {
                        appendLog("Streaming active (${sess.dashMode.value.name})")
                        wasEverStreaming = true
                        updateHang { clear() }
                        linkLost = false
                        retry.reset()
                        watchForSilence(sess)
                        DashKeepAliveService.start(context)
                    }
                    DashState.ERROR -> {
                        appendLog("Session error")
                        dashModeJob?.cancel(); dashModeJob = null
                        releaseDigitalPipeline()
                        // The pairing is kept: a busy port or a dash slow to answer also end up
                        // here. For another bike there is "Forget dash" in Settings.
                    }
                    else -> {}
                }
            }
        }

        sess.connect(ssid, network)
    }

    private fun onSessionReady(sess: DashSession) {
        followDashMode(sess)
        // After losing the link the one before is still there.
        bridge?.stopCallForwarding()
        val b = NavDashBridge(sess, viewModelScope)
        bridge = b
        MediaSessionListener.start(context)
        b.startMediaForwarding()
        b.startCallForwarding(PhoneCalls.get(context), context.getString(R.string.calls_unknown))
        observeNavSession(b)
        sess.startStreaming()
    }

    /** Runs the map video only while the dash is in digital style; analogue gets arrows alone. */
    private fun followDashMode(sess: DashSession) {
        dashModeJob?.cancel()
        dashModeJob = viewModelScope.launch {
            sess.dashMode.collect { mode ->
                appendLog("Dash style: ${mode.name}")
                if (mode == DashMode.DIGITAL) {
                    if (encoder == null) {
                        prepareDigitalPipeline(sess)
                        startRenderLoop(sess)
                    }
                } else {
                    // Let the frame in progress finish: releasing the codec under it would throw.
                    renderJob?.cancelAndJoin()
                    releaseDigitalPipeline()
                }
            }
        }
    }

    private fun observeNavSession(bridge: NavDashBridge) {
        navObserveJob?.cancel()
        navObserveJob = viewModelScope.launch {
            launch {
                navSessionManager.isNavigating.collect { navigating ->
                    if (navigating) {
                        val route = navSessionManager.activeRoute.value
                        val dest = navSessionManager.destinationName.value
                        if (route != null) bridge.startNavigation(route, dest)
                    } else {
                        bridge.stopNavigation()
                    }
                }
            }
            launch {
                // Single shared progress snapshot drives the dash nav bubble.
                navSessionManager.progress.collect { progress ->
                    if (progress != null && navSessionManager.isNavigating.value) {
                        bridge.updateProgress(progress)
                    }
                }
            }
            launch {
                navSessionManager.activeRoute.collect { route ->
                    if (route != null) bridge.updateRoute(route)
                }
            }
        }
    }

    private fun prepareDigitalPipeline(sess: DashSession) {
        val rtp = RtpPacketizer { packet -> sess.sendRtp(packet) }
        rtpPacketizer = rtp

        val nal = NalProcessor { nalBytes, isIdr ->
            rtp.packetize(nalBytes, endOfAU = true, wallClockMs = SystemClock.elapsedRealtime())
        }
        nalProcessor = nal

        val enc = DashEncoder { annexB, _ -> nal.process(annexB) }
        encoder = enc
        enc.prepare()

        val tiles = TileProvider(context, viewModelScope)
        tileProvider = tiles

        val renderer = MapRenderer(tiles)
        mapRenderer = renderer

        appendLog("Digital pipeline ready -- encoder: ${DashEncoder.WIDTH}x${DashEncoder.HEIGHT}@${DashEncoder.FPS}fps")
    }

    private fun startRenderLoop(sess: DashSession) {
        val enc = encoder ?: return
        val renderer = mapRenderer ?: return
        val intervalMs = 1000L / DashEncoder.FPS
        // Stopped or not navigating, nothing on the dash moves: 2 fps (the stable RE projection
        // envelope DashEncoder documents) halves the drawing, encoding and WiFi sending.
        val idleIntervalMs = 1000L / IDLE_FPS

        appendLog("Render loop starting")
        renderJob = viewModelScope.launch(Dispatchers.Default) {
            var frames = 0
            var lastLog = SystemClock.elapsedRealtime()
            while (isActive && (sess.state.value == DashState.STREAMING ||
                   sess.state.value == DashState.READY)) {
                val start = SystemClock.elapsedRealtime()
                val navigating = navSessionManager.isNavigating.value
                val progress = navSessionManager.progress.value
                val route = navSessionManager.activeRoute.value
                val destName = navSessionManager.destinationName.value

                // On disconnect the pipeline is released from another thread while this frame may
                // still be drawing; the encoder then throws. Stop the loop instead of crashing the
                // app, which lost the ride being recorded.
                try {
                enc.renderFrame { canvas ->
                    if (navigating && progress != null) {
                        val dest = route?.destination
                        // Use the SHARED progress: the marker rides the line while on it and shows
                        // the real GPS position once off it (same as the phone); bearing is
                        // travel-up; the route is split into traveled (grey) + ahead (blue).
                        val marker = progress.markerPosition
                        val eta = if (progress.arrived) null else dashEta(context, progress.etaSeconds)
                        renderer.draw(canvas, MapRenderer.Frame(
                            centerLat = marker.lat,
                            centerLng = marker.lng,
                            zoom = sess.zoom.level,
                            headingUp = true,
                            heading = progress.markerBearing.toFloat(),
                            riderLat = marker.lat,
                            riderLng = marker.lng,
                            destLat = dest?.lat,
                            destLng = dest?.lng,
                            destName = destName.ifBlank { null },
                            route = progress.aheadGeometry,
                            travelledRoute = progress.traveledGeometry,
                            etaPrimary = eta?.first,
                            etaSecondary = eta?.second,
                            rerouting = progress.offRoute,
                            fuelPill = navSessionManager.fuelPill.value,
                            speedSign = navSessionManager.speedSign.value,
                            cameras = navSessionManager.cameraPins.value,
                            cameraAlert = navSessionManager.cameraAlert.value,
                            weather = navSessionManager.weatherBadge.value,
                        ))
                    } else {
                        renderer.draw(canvas, MapRenderer.Frame(
                            centerLat = 0.0,
                            centerLng = 0.0,
                            zoom = 15,
                        ))
                    }
                }
                enc.drain()
                } catch (e: IllegalStateException) {
                    DebugLog.w(TAG) { "Render loop stopped: encoder released (${e.message})" }
                    break
                }
                frames++
                // Heartbeat log once a second so we can see the loop is alive and whether
                // it has a position/nav state (diagnosing the "map not streaming" issue).
                if (start - lastLog >= 1000) {
                    DebugLog.i(TAG) { "Render: ${frames}f/s navigating=$navigating progress=${progress != null}" }
                    frames = 0; lastLog = start
                }
                val moving = navigating && (navSessionManager.latestPosition.value?.speedMps ?: 0f) >= MOVING_SPEED_MPS
                val elapsed = SystemClock.elapsedRealtime() - start
                delay(((if (moving) intervalMs else idleIntervalMs) - elapsed).coerceAtLeast(0))
            }
            DebugLog.w(TAG) { "Render loop ENDED (state=${sess.state.value})" }
        }
    }

    private fun releaseDigitalPipeline() {
        renderJob?.cancel(); renderJob = null
        encoder?.release(); encoder = null
        nalProcessor = null
        rtpPacketizer = null
        mapRenderer = null
        tileProvider = null
    }


    private val musicButtons by lazy { DashMusicButtons.create(context) }

    /**
     * Dash joystick → phone media control. Codes mapped from the official RE app's own log
     * (2026-12-10): it reacts to 05 with play/pause (then sends 05 19 AA/55), 09 next track,
     * 0A previous track, 06/07 (Music screen) and 03/04 (call) volume up/down. Media keys go to whichever app owns the
     * active media session (YouTube Music, Spotify…); the resulting state change flows back to
     * the dash through MediaSessionListener → 05 0D / 05 19.
     */
    private fun handleDashMediaButton(code: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        when (code) {
            0x05 -> viewModelScope.launch { musicButtons.playPause() }
            0x09 -> viewModelScope.launch { musicButtons.next() }
            0x0A -> viewModelScope.launch { musicButtons.previous() }
            // Volume: the Music screen sends 06 (up) / 07 (down) — seen on the 22:58 ride, where
            // 03/04 never arrived; 03/04 come from the Phone screen during a call. "Suggested
            // stream" lets Android pick the active one (call volume in a call, music otherwise).
            0x06, 0x03 -> am.adjustSuggestedStreamVolume(android.media.AudioManager.ADJUST_RAISE,
                android.media.AudioManager.USE_DEFAULT_STREAM_TYPE, 0)
            0x07, 0x04 -> am.adjustSuggestedStreamVolume(android.media.AudioManager.ADJUST_LOWER,
                android.media.AudioManager.USE_DEFAULT_STREAM_TYPE, 0)
            else -> return
        }
        DebugLog.i(TAG) { "DASH BUTTON 0x%02X → media action".format(code) }
    }

    private fun appendLog(message: String) {
        val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
            .format(java.util.Date())
        val entry = "$ts  $message"
        DebugLog.i(TAG) { message }
        val current = _protocolLog.value.toMutableList()
        current.add(0, entry)
        if (current.size > LOG_MAX) current.removeAt(current.lastIndex)
        _protocolLog.value = current
    }
}
