package com.recon.dash.util

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import androidx.core.location.LocationListenerCompat
import com.recon.dash.dash.nav.GeoPoint
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

object LocationHelper {
    /**
     * The most recent fix any provider has. GPS used to win whenever it had one, even hours old
     * (e.g. where the last ride ended), while the network / fused fix knew where the phone is now;
     * search ranked "nearest" from that stale point.
     */
    fun getLastKnown(context: Context): GeoPoint? = lastFix(context)?.let { GeoPoint(it.latitude, it.longitude) }

    /** [getLastKnown] with all Android keeps of it: how old it is, its accuracy. */
    fun lastFix(context: Context): Location? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return try {
            val providers = buildList {
                add(LocationManager.GPS_PROVIDER)
                add(LocationManager.NETWORK_PROVIDER)
                if (android.os.Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
                add(LocationManager.PASSIVE_PROVIDER)
            }
            @Suppress("MissingPermission")
            providers
                .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
                .maxByOrNull { it.time }
        } catch (e: SecurityException) {
            DebugLog.w("LocationHelper") { "Location permission denied: ${e.message}" }
            null
        }
    }

    /**
     * Where the phone is: [getLastKnown], or the first fix to arrive when no provider has one yet
     * (location just switched on). Null without permission, with location off, or after [timeoutMs].
     */
    suspend fun await(context: Context, timeoutMs: Long = 20_000L): GeoPoint? {
        getLastKnown(context)?.let { return it }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { waiting ->
                val listener = object : LocationListenerCompat {
                    override fun onLocationChanged(fix: Location) {
                        lm.removeUpdates(this) // the first one is enough
                        if (waiting.isActive) waiting.resume(GeoPoint(fix.latitude, fix.longitude))
                    }
                }
                waiting.invokeOnCancellation { lm.removeUpdates(listener) }
                // A provider that is missing or not permitted just doesn't count.
                val asked = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).count { p ->
                    runCatching {
                        @Suppress("MissingPermission")
                        lm.requestLocationUpdates(p, 0L, 0f, listener, Looper.getMainLooper())
                        lm.isProviderEnabled(p)
                    }.getOrDefault(false)
                }
                if (asked == 0) {
                    lm.removeUpdates(listener)
                    if (waiting.isActive) waiting.resume(null)
                }
            }
        }
    }
}
