package com.recon.dash.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.location.Location
import android.net.wifi.WifiManager
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.recon.dash.dash.DashConfig
import com.recon.dash.dash.NavSessionManager
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Maneuver
import com.recon.dash.dash.nav.ManeuverType
import com.recon.dash.dash.nav.Route
import com.recon.dash.dash.nav.Router
import com.recon.dash.dash.nav.VoiceManager
import com.recon.dash.dash.nav.VoiceMode
import com.recon.dash.data.AppDatabase
import com.recon.dash.data.BikeArtStore
import com.recon.dash.data.DownloadNetwork
import com.recon.dash.data.OdometerStore
import com.recon.dash.data.RegionManager
import com.recon.dash.data.RideRecorder
import com.recon.dash.data.RideTracker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech
import java.time.Duration

/** From the loss to the words: the rule itself is in DashLossNoticeTest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "es")
class DashLossVoiceTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
    private val nav = NavSessionManager()
    private val recorder = RideRecorder(db.rideRecordDao(), db.fuelFillupDao(), BikeArtStore(app), OdometerStore(app))
    private val tracker = RideTracker(app, recorder)
    private val voice = VoiceManager.get(app)
    private lateinit var dash: DashViewModel

    private val wifiOff = "El wifi del teléfono está apagado. Enciéndalo para usar el tablero"
    private val lost = "Se desconectó el tablero"

    @Before fun start() {
        voice.setMode(VoiceMode.OFF)
        voice.shutdown()
        ShadowTextToSpeech.reset()
        voice.setMode(VoiceMode.FULL)
        DashConfig.get(app).ssid = "RE_TEST_000000"
        wifi(true)
        dash = DashViewModel(app, DashConfig.get(app), nav, RegionManager(app, Router(app), DownloadNetwork(app)), recorder, tracker)
        pass(1)
    }

    @After fun end() {
        dash.disconnectByRider()
        nav.stopNavigation("test")
        pass(2)
        db.close()
    }

    private fun pass(seconds: Int) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds.toLong()))

    private fun wifi(on: Boolean) {
        @Suppress("DEPRECATION")
        (app.getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled = on
        app.sendBroadcast(Intent(WifiManager.WIFI_STATE_CHANGED_ACTION).putExtra(WifiManager.EXTRA_WIFI_STATE,
            if (on) WifiManager.WIFI_STATE_ENABLED else WifiManager.WIFI_STATE_DISABLED))
        pass(0)
    }

    private fun navigate() {
        val a = GeoPoint(-34.60, -58.40); val b = GeoPoint(-34.50, -58.40)
        val m = GeoPoint.distMeters(a, b)
        nav.startNavigation(Route(
            geometry = listOf(a, b),
            maneuvers = listOf(Maneuver(ManeuverType.DEPART, "", a, 0.0), Maneuver(ManeuverType.ARRIVE, "", b, m)),
            totalMeters = m, totalSeconds = 900.0, cumulative = doubleArrayOf(0.0, m),
        ), "x")
        tracker.navStarted(this, "x", b.lat, b.lng)
    }

    private fun move(seconds: Int, speed: Float) = repeat(seconds) {
        tracker.onNavFix(this, Location("gps").apply {
            latitude = -34.60; longitude = -58.40; this.speed = speed; accuracy = 5f
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos(); time = System.currentTimeMillis()
        })
        pass(1)
    }

    private fun loseDash() {
        DashViewModel::class.java.getDeclaredMethod("onLinkLost", Long::class.java).apply { isAccessible = true }.invoke(dash, 300_000L)
    }

    private fun engineReady() {
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(TextToSpeech.SUCCESS)
    }

    private fun said(): List<String> = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).spokenTextList

    @Test fun `opening a navigation with the WiFi off says so`() {
        engineReady()
        wifi(false)
        navigate()
        move(30, 0f)
        assertEquals(listOf(wifiOff), said())
    }

    @Test fun `said once the voice is ready, if it was not yet`() {
        wifi(false)
        navigate()
        move(6, 0f)
        assertEquals(emptyList<String>(), said())
        engineReady()
        assertEquals(listOf(wifiOff), said())
    }

    @Test fun `losing the dash on the way says so once`() {
        engineReady()
        navigate()
        move(5, 10f)
        loseDash()
        move(60, 10f)
        assertEquals(listOf(lost), said())
    }

    @Test fun `turning the bike off says nothing`() {
        engineReady()
        navigate()
        move(20, 10f)
        loseDash()
        move(120, 0f)
        wifi(false)
        move(120, 0.5f)
        assertEquals(emptyList<String>(), said())
    }

    @Test fun `nothing after the rider disconnects`() {
        engineReady()
        navigate()
        loseDash()
        dash.disconnectByRider()
        move(30, 10f)
        assertEquals(emptyList<String>(), said())
    }
}
