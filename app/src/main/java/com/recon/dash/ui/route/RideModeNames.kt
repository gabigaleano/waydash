package com.recon.dash.ui.route

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.recon.dash.R
import com.recon.dash.dash.nav.RideMode

/** Ride mode name in the app language. */
@Composable
fun RideMode.displayName(): String = stringResource(
    when (this) {
        RideMode.FASTEST -> R.string.route_mode_fastest
        RideMode.BALANCED -> R.string.route_mode_balanced
        RideMode.AVOID_HIGHWAYS -> R.string.route_mode_avoid_highways
        RideMode.EXPLORE -> R.string.route_mode_explore
        RideMode.SHORTEST -> R.string.route_mode_shortest
    }
)
