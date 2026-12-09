package com.recon.dash.dash.nav

import com.recon.dash.dash.DashConfig
import com.recon.dash.util.DebugLog
import java.util.Calendar
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Live-traffic ETA correction. While navigating with mobile data, asks Google Routes for the
 * traffic-aware travel time from the rider to the destination and turns it into a factor on the
 * offline (Valhalla + [EtaModel]) ETA. The route itself never changes. Without data, a key or
 * budget, nothing happens and the offline ETA stands.
 *
 * Budget: Google's TRAFFIC_AWARE requests bill as "Compute Routes Pro" with 5,000 free per
 * month (checked Dec 2026). We stop at [MONTHLY_CAP] to stay well inside it.
 */
@Singleton
class TrafficEta @Inject constructor(private val dashConfig: DashConfig) {

    companion object {
        private const val TAG = "TrafficEta"
        const val MONTHLY_CAP = 4_000
        const val INTERVAL_MS = 5 * 60_000L
        /** Clamp: a wildly different Google route shouldn't produce a silly ETA. */
        const val MIN_FACTOR = 0.7
        const val MAX_FACTOR = 3.0

        internal fun monthKey(ms: Long): String {
            val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = ms }
            return "%04d-%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
        }

        /** Traffic factor = Google's live time / our offline estimate for the same remaining trip. */
        internal fun factor(googleSeconds: Double, offlineSeconds: Double): Double? =
            if (googleSeconds <= 0 || offlineSeconds <= 0) null
            else (googleSeconds / offlineSeconds).coerceIn(MIN_FACTOR, MAX_FACTOR)
    }

    val enabled: Boolean get() = GoogleRoutesClient.isConfigured

    /** Google's live-traffic seconds [from]→[to], or null (no key / over budget / no data / error). */
    suspend fun query(from: GeoPoint, to: GeoPoint, nowMs: Long = System.currentTimeMillis()): Double? {
        if (!enabled) return null
        val mk = monthKey(nowMs)
        val used = dashConfig.googleTrafficCallsThisMonth(mk)
        if (used >= MONTHLY_CAP) {
            DebugLog.w(TAG) { "Monthly traffic cap reached ($used/$MONTHLY_CAP) — offline ETA only" }
            return null
        }
        // Count before calling: a failed request may still be billed.
        dashConfig.recordGoogleTrafficCall(mk)
        DebugLog.d(TAG) { "traffic query ${used + 1}/$MONTHLY_CAP" }
        return GoogleRoutesClient.trafficDurationSeconds(from, to)
    }
}
