package com.recon.dash.dash

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.recon.dash.util.DebugLog

/**
 * Per-rider dash WiFi configuration, persisted on-device.
 *
 * OpenDash is meant to work on any compatible Tripper dash, not just the author's.
 * Every dash advertises a different SSID (e.g. `RE_P0RP_260525`, `RE_XXXX_yymmdd`) but
 * they all share the `RE_` prefix and the factory passphrase `12345678`. So out of the
 * box we connect by PREFIX (see [DashWifiManager]) — the rider just picks their dash from
 * the system dialog once — and then we remember that exact SSID here for direct reconnects.
 *
 * Everything is overridable in Settings for dashes that don't fit the defaults.
 */
class DashConfig private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val legacyPrefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val prefs = encryptedPrefsOrFallback()

    /** Broadest match across Tripper variants; rider-overridable. */
    var ssidPrefix: String
        get() = prefs.getString(KEY_PREFIX, DEFAULT_PREFIX) ?: DEFAULT_PREFIX
        set(v) = prefs.edit().putString(KEY_PREFIX, v).apply()

    /** The exact SSID once learned/entered. Empty = not yet known → discover by prefix. */
    var ssid: String
        get() = prefs.getString(KEY_SSID, "") ?: ""
        set(v) = prefs.edit().putString(KEY_SSID, v).apply()

    var password: String
        get() = prefs.getString(KEY_PASSWORD, DEFAULT_PASSWORD) ?: DEFAULT_PASSWORD
        set(v) = prefs.edit().putString(KEY_PASSWORD, v).apply()

    var musicApp: String
        get() = prefs.getString(KEY_MUSIC_APP, "") ?: ""
        set(v) = prefs.edit().putString(KEY_MUSIC_APP, v).apply()

    var visibleCustomSlots: Set<String>
        get() = prefs.getStringSet(KEY_VISIBLE_SLOTS, null) ?: emptySet()
        set(v) = prefs.edit().putStringSet(KEY_VISIBLE_SLOTS, v).apply()


    /** Warn about red-light cameras on the route. */
    var redCameraAlerts: Boolean
        get() = prefs.getBoolean(KEY_RED_CAMERA_ALERTS, true)
        set(v) = prefs.edit().putBoolean(KEY_RED_CAMERA_ALERTS, v).apply()

    /** Warn about speed cameras on the route. */
    var speedCameraAlerts: Boolean
        get() = prefs.getBoolean(KEY_SPEED_CAMERA_ALERTS, true)
        set(v) = prefs.edit().putBoolean(KEY_SPEED_CAMERA_ALERTS, v).apply()

    /** Connect to the paired dash by itself when the app is opened near the bike. */
    var autoConnect: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CONNECT, true)
        set(v) = prefs.edit().putBoolean(KEY_AUTO_CONNECT, v).apply()

    /** Show the phone's calls on the dash and call from it. Off until the rider asks for it. */
    var dashCalls: Boolean
        get() = prefs.getBoolean(KEY_DASH_CALLS, false)
        set(v) = prefs.edit().putBoolean(KEY_DASH_CALLS, v).apply()

    /**
     * Google Routes API monthly call counter for debug divergence capture. Stored as
     * "YYYY-MM:count"; reading in a new month resets to 0 so the free-tier budget rolls over
     * automatically. [googleRoutesCallsThisMonth] returns the current count for [monthKey], and
     * [recordGoogleRoutesCall] increments it. Caller supplies the month key (from a passed-in
     * timestamp) so the logic stays testable and clock-free where it matters.
     */
    fun googleRoutesCallsThisMonth(monthKey: String): Int {
        val raw = prefs.getString(KEY_GROUTES_MONTH, "") ?: ""
        val parts = raw.split(":", limit = 2)
        return if (parts.size == 2 && parts[0] == monthKey) parts[1].toIntOrNull() ?: 0 else 0
    }

    fun recordGoogleRoutesCall(monthKey: String) {
        val current = googleRoutesCallsThisMonth(monthKey)
        prefs.edit().putString(KEY_GROUTES_MONTH, "$monthKey:${current + 1}").apply()
    }

    /** Same scheme as above, for live-traffic ETA calls. Both bill as the same Google SKU: see [googleTwoWheelerCallsThisMonth]. */
    fun googleTrafficCallsThisMonth(monthKey: String): Int {
        val raw = prefs.getString(KEY_GTRAFFIC_MONTH, "") ?: ""
        val parts = raw.split(":", limit = 2)
        return if (parts.size == 2 && parts[0] == monthKey) parts[1].toIntOrNull() ?: 0 else 0
    }

    fun recordGoogleTrafficCall(monthKey: String) {
        val current = googleTrafficCallsThisMonth(monthKey)
        prefs.edit().putString(KEY_GTRAFFIC_MONTH, "$monthKey:${current + 1}").apply()
    }

    /** Every call this phone made against the free tier the two counters above share. */
    fun googleTwoWheelerCallsThisMonth(monthKey: String): Int =
        googleRoutesCallsThisMonth(monthKey) + googleTrafficCallsThisMonth(monthKey)

    /** True until a specific dash has been identified — connect by prefix discovery. */
    val needsDiscovery: Boolean get() = ssid.isBlank()

    /** Forget the learned dash so the next connect re-runs prefix discovery. */
    fun forgetDash() { ssid = "" }

    private fun encryptedPrefsOrFallback(): SharedPreferences {
        return runCatching {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            ).also { migrateLegacyValues(it) }
        }.getOrElse { error ->
            DebugLog.w(TAG) { "Encrypted dash_config unavailable; using fallback prefs (${error.javaClass.simpleName})" }
            showEncryptionWarning()
            legacyPrefs
        }
    }

    private fun migrateLegacyValues(encryptedPrefs: SharedPreferences) {
        val legacyValues = listOf(KEY_PREFIX, KEY_SSID, KEY_PASSWORD)
            .mapNotNull { key -> legacyPrefs.getString(key, null)?.let { key to it } }
        if (legacyValues.isEmpty()) return

        encryptedPrefs.edit().apply {
            legacyValues.forEach { (key, value) -> putString(key, value) }
        }.apply()
        legacyPrefs.edit().apply {
            legacyValues.forEach { (key, _) -> remove(key) }
        }.apply()
    }

    private fun showEncryptionWarning() {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(
                appContext,
                "Dash WiFi settings are using fallback storage.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    companion object {
        private const val TAG = "DashConfig"
        private const val PREFS_NAME = "dash_config"
        private const val KEY_PREFIX   = "ssid_prefix"
        private const val KEY_SSID     = "ssid"
        private const val KEY_PASSWORD = "password"
        private const val KEY_MUSIC_APP = "music_app"
        private const val KEY_VISIBLE_SLOTS = "visible_custom_slots"
        private const val KEY_RED_CAMERA_ALERTS = "red_camera_alerts"
        private const val KEY_SPEED_CAMERA_ALERTS = "speed_camera_alerts"
        private const val KEY_AUTO_CONNECT = "auto_connect"
        private const val KEY_DASH_CALLS = "dash_calls"
        private const val KEY_GROUTES_MONTH = "groutes_month_count"
        private const val KEY_GTRAFFIC_MONTH = "gtraffic_month_count"
        const val DEFAULT_PREFIX   = "RE_"
        const val DEFAULT_PASSWORD = "12345678"

        @Volatile private var instance: DashConfig? = null
        fun get(context: Context): DashConfig =
            instance ?: synchronized(this) {
                instance ?: DashConfig(context).also { instance = it }
            }
    }
}
