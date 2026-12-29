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
 * Budget: two-wheeler requests bill as "Compute Routes Enterprise", with only 1,000 free per
 * month (checked Dec 2026; plain traffic-aware car requests are "Pro", 5,000). [DivergenceCapture]
 * asks for two-wheeler routes too, so both share [MONTHLY_CAP].
 */
@Singleton
class TrafficEta @Inject constructor(private val dashConfig: DashConfig) {

    companion object {
        private const val TAG = "TrafficEta"
        /** Google's free requests a month; this phone's traffic and divergence capture count together. */
        const val MONTHLY_CAP = 1_000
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
        return GoogleRoutesClient.trafficDurationSeconds(from, to) { spend(mk) }
    }

    /** Counts one request, before it is made: a failed one may still be billed. False = over budget. */
    internal fun spend(monthKey: String): Boolean {
        val used = dashConfig.googleTwoWheelerCallsThisMonth(monthKey)
        if (used >= MONTHLY_CAP) {
            DebugLog.w(TAG) { "Monthly Google cap reached ($used/$MONTHLY_CAP) — offline ETA only" }
            return false
        }
        dashConfig.recordGoogleTrafficCall(monthKey)
        DebugLog.d(TAG) { "Google request ${used + 1}/$MONTHLY_CAP this month" }
        return true
    }
}
