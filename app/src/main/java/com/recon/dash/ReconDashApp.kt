package com.recon.dash

import android.app.Application
import com.recon.dash.dash.DashConfig
import com.recon.dash.dash.nav.GoogleRoutesClient
import com.recon.dash.search.PhotonClient
import com.recon.dash.ui.theme.ThemeMode
import com.recon.dash.ui.theme.ThemeState
import com.recon.dash.util.DebugLog
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class ReconDashApp : Application() {
    @javax.inject.Inject lateinit var rideTracker: com.recon.dash.data.RideTracker

    override fun onCreate() {
        super.onCreate()
        DebugLog.init(this) // persistent ride logs survive the logcat buffer
        com.recon.dash.util.GoogleApiHeaders.init(this)
        com.recon.dash.search.OfflineSearch.init(this)
        com.recon.dash.fuel.FuelRange.init(this)
        rideTracker.start()
        val config = DashConfig.get(this)
        ThemeState.mode = runCatching { ThemeMode.valueOf(config.themeMode) }
            .getOrDefault(ThemeMode.AUTO)

        val placesKey = config.googlePlacesApiKey.ifBlank { BuildConfig.GOOGLE_PLACES_KEY }
        PhotonClient.googleApiKey = placesKey
        // Routes API (live-traffic ETA + debug divergence capture) may use its own key, so each
        // key can be restricted to a single API; falls back to the Places key.
        val routesKey = BuildConfig.GOOGLE_ROUTES_KEY.ifBlank { placesKey }
        GoogleRoutesClient.apiKey = routesKey
        DebugLog.i("ReconDashApp") {
            "Google Places key ${if (placesKey.isNotBlank()) "present" else "MISSING"}; " +
                "Routes key ${if (routesKey.isNotBlank()) "present" else "MISSING"}; " +
                "divergence capture ${if (BuildConfig.DEBUG && routesKey.isNotBlank()) "ARMED" else "off"}"
        }
    }
}
