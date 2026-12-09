package com.recon.dash.util

import android.content.Context
import android.location.Location
import android.location.LocationManager
import com.recon.dash.dash.nav.GeoPoint

object LocationHelper {
    /**
     * The most recent fix any provider has. GPS used to win whenever it had one, even hours old
     * (e.g. where the last ride ended), while the network / fused fix knew where the phone is now;
     * search ranked "nearest" from that stale point.
     */
    fun getLastKnown(context: Context): GeoPoint? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return try {
            val providers = buildList {
                add(LocationManager.GPS_PROVIDER)
                add(LocationManager.NETWORK_PROVIDER)
                if (android.os.Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
                add(LocationManager.PASSIVE_PROVIDER)
            }
            @Suppress("MissingPermission")
            val best: Location? = providers
                .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
                .maxByOrNull { it.time }
            best?.let { GeoPoint(it.latitude, it.longitude) }
        } catch (e: SecurityException) {
            DebugLog.w("LocationHelper") { "Location permission denied: ${e.message}" }
            null
        }
    }
}
