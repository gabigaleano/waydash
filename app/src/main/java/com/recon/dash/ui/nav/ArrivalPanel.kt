package com.recon.dash.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.recon.dash.R
import com.recon.dash.data.formatLitres
import com.recon.dash.ui.common.AppButton
import com.recon.dash.ui.common.BottomPanel
import com.recon.dash.ui.common.ButtonKind
import com.recon.dash.ui.theme.DarkSurfaceElevated
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import com.recon.dash.ui.theme.Radius
import com.recon.dash.ui.theme.Separator
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Success
import com.recon.dash.ui.theme.TextSize

/** At the destination: the trip in figures, under the map with the way ridden. [saved] is null while there is nothing certain to say. */
@Composable
internal fun ArrivalPanel(
    destinationName: String, summary: RideSummary?, saved: RideSaved?, onOpenRide: (id: Long) -> Unit, onDone: () -> Unit,
) = BottomPanel {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(Radius.m)).background(DarkSurfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Flag, contentDescription = null, tint = GoldAccent, modifier = Modifier.size(24.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.nav_arrived_title), color = OnSurface, fontSize = TextSize.headline, fontWeight = FontWeight.Bold)
            Text(destinationName, color = OnSurfaceDim, fontSize = TextSize.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    HorizontalDivider(thickness = 1.dp, color = Separator)
    // Without them, better no figures than zeros.
    val figures = if (summary == null) emptyList() else listOfNotNull(
        formatTripDistance(summary.distanceMeters) to R.string.nav_stat_distance,
        formatTripTime(summary.durationSeconds) to R.string.nav_stat_time,
        "${Math.round(summary.avgSpeedKmh)} km/h" to R.string.nav_stat_avg_speed,
        "${Math.round(summary.maxSpeedKmh)} km/h" to R.string.nav_stat_max_speed,
        summary.fuelLitres?.let { formatLitres(it) to R.string.nav_stat_fuel },
    )
    figures.chunked(2).forEach { pair ->
        Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            pair.forEach { (value, label) ->
                Column(Modifier.weight(1f)) {
                    Text(value, color = OnSurface, fontSize = TextSize.title, fontWeight = FontWeight.Bold)
                    Text(stringResource(label), color = OnSurfaceDim, fontSize = TextSize.small)
                }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    if (saved != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            if (saved is RideSaved.Yes) Icon(Icons.Rounded.Check, contentDescription = null, tint = Success, modifier = Modifier.size(18.dp))
            Text(stringResource(saved.words), color = OnSurfaceDim, fontSize = TextSize.small)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (saved is RideSaved.Yes) {
            AppButton(stringResource(R.string.nav_open_ride), { onOpenRide(saved.id) }, Modifier.weight(1f), ButtonKind.SOFT)
        }
        AppButton(stringResource(R.string.common_done), onDone, Modifier.weight(1f))
    }
}

internal val RideSaved.words: Int
    get() = when (this) {
        is RideSaved.Yes -> R.string.nav_ride_saved
        RideSaved.WhenOff -> R.string.nav_ride_saved_when_off
        RideSaved.Soon -> R.string.nav_ride_saved_soon
        RideSaved.TooShort -> R.string.nav_ride_too_short
    }

internal fun formatTripDistance(meters: Double): String =
    if (meters >= 1000) "%.1f km".format(meters / 1000.0) else "${meters.toInt()} m"

internal fun formatTripTime(seconds: Long): String {
    val m = seconds / 60
    return when {
        m >= 60 -> "${m / 60}h ${m % 60}m"
        m > 0 -> "$m min"
        else -> "$seconds s"
    }
}
