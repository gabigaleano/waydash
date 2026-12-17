package com.recon.dash.dash

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.recon.dash.util.DebugLog

/**
 * Tells whether the paired dash's WiFi is on the air. Asking Android for a network that is not there
 * puts its "searching for device" dialog on screen, so this is checked before connecting unasked.
 *
 * An app may ask for four scans every two minutes, which can mean half a minute of waiting. While a
 * precise location is requested, Play Services scans every ~6 s, and everyone sees the results: in
 * [fast] mode that is used too. It keeps the GPS on, so it is only for the first minutes.
 */
class DashFinder(context: Context) {
    companion object {
        private const val TAG = "DashFinder"
        private const val SCAN_EVERY_MS = 31_000L
        private const val FRESH_US = 15_000_000L
        private const val SETTLE_MS = 5_000L
    }

    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val fused = LocationServices.getFusedLocationProviderClient(context.applicationContext)
    private val ignoreFixes = object : LocationCallback() {}
    private var lastScanAt: Long? = null
    private var fastOn = false

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    /** @param seenAfter elapsedRealtime; older sightings don't count (the dash just went away). */
    fun isInRange(ssid: String, fast: Boolean, seenAfter: Long = 0L): Boolean {
        setFast(fast)
        val now = SystemClock.elapsedRealtime()
        if (lastScanAt.let { it == null || now - it >= SCAN_EVERY_MS }) {
            lastScanAt = now
            runCatching { wifi.startScan() }
        }
        return runCatching {
            // Just after losing it, the phone may still name a network it is leaving.
            (now - seenAfter > SETTLE_MS && wifi.connectionInfo?.ssid?.trim('"') == ssid) || wifi.scanResults.any {
                it.SSID?.trim('"') == ssid && now * 1_000 - it.timestamp < FRESH_US &&
                    it.timestamp > seenAfter * 1_000
            }
        }.getOrDefault(false)
    }

    fun stop() = setFast(false)

    private fun setFast(on: Boolean) {
        if (on == fastOn) return
        try {
            if (on) {
                fused.requestLocationUpdates(
                    // Balanced, not high accuracy: the fixes are ignored (any active request lifts the WiFi scan
                    // throttle), so GPS at full power only cost battery.
                    LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 1_000L).build(),
                    ignoreFixes, Looper.getMainLooper(),
                )
            } else {
                fused.removeLocationUpdates(ignoreFixes)
            }
            fastOn = on
        } catch (e: SecurityException) {
            DebugLog.w(TAG) { "No location permission: ${e.message}" }
        }
    }
}
