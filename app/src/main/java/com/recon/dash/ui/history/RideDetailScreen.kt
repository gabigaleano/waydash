package com.recon.dash.ui.history

import com.recon.dash.R
import androidx.compose.ui.res.stringResource

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.data.formatLitres
import com.recon.dash.data.kmPerLitre
import com.recon.dash.ui.theme.*
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun RideDetailScreen(
    onBack: () -> Unit,
    onNavigateAgain: (Double, Double, String) -> Unit,
    viewModel: RideDetailViewModel = hiltViewModel(),
) {
    val ride by viewModel.ride.collectAsStateWithLifecycle()
    val ends by viewModel.ends.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = Space.xl),
    ) {
        Spacer(Modifier.height(Space.l))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.history_back),
                color = GoldAccent,
                fontSize = TextSize.body,
                modifier = Modifier
                    .clickable(onClick = onBack)
                    .padding(end = Space.l, top = Space.s, bottom = Space.s),
            )
            Text(
                text = stringResource(R.string.history_detail_title),
                color = OnSurface,
                fontSize = TextSize.title,
                fontWeight = FontWeight.Bold,
            )
        }

        val r = ride
        if (r == null) {
            Spacer(Modifier.height(Space.huge))
            Text(
                text = stringResource(R.string.history_loading),
                color = OnSurfaceDim,
                fontSize = TextSize.body,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            return
        }

        Spacer(Modifier.height(Space.xxl))

        // Date, then where from → where to
        val dateFormat = SimpleDateFormat("EEEE dd MMM yyyy · HH:mm", Locale.getDefault())
        Text(
            text = dateFormat.format(Date(r.startTime)).replaceFirstChar { it.uppercase() },
            color = OnSurfaceDim,
            fontSize = TextSize.small,
        )
        Spacer(Modifier.height(Space.m))
        RouteEnds(
            from = ends?.start?.name, fromDetail = ends?.start?.full,
            to = ends?.end?.name ?: r.destinationName.ifBlank { null }, toDetail = ends?.end?.full,
            missedDestination = ends?.missedDestination,
            fontSize = 17,
        )

        Spacer(Modifier.height(Space.xxl))

        // Stats grid
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.l))
                .background(DarkSurface)
                .padding(Space.xl),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            StatBlock(
                value = "%.1f".format(r.distanceMeters / 1000.0),
                unit = "km",
                label = stringResource(R.string.history_distance),
            )
            StatBlock(
                value = formatDuration(r.durationSeconds),
                unit = "",
                label = stringResource(R.string.history_duration),
            )
            StatBlock(
                value = "%.0f".format(r.avgSpeedKmh),
                unit = "km/h",
                label = stringResource(R.string.history_avg_speed),
            )
        }

        Spacer(Modifier.height(Space.m))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.l))
                .background(DarkSurface)
                .padding(Space.xl),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            StatBlock(
                value = "%.0f".format(r.maxSpeedKmh),
                unit = "km/h",
                label = stringResource(R.string.history_max_speed),
            )
            StatBlock(
                value = formatTime(r.startTime),
                unit = "",
                label = stringResource(R.string.history_started),
            )
            StatBlock(
                value = if (r.endTime > 0) formatTime(r.endTime) else "--",
                unit = "",
                label = stringResource(R.string.history_ended),
            )
        }

        r.fuelLitres?.let { litres ->
            Spacer(Modifier.height(Space.m))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.l))
                    .background(DarkSurface)
                    .padding(Space.xl),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                val kml = listOf(r).kmPerLitre()
                StatBlock(value = formatLitres(litres), unit = "", label = stringResource(R.string.history_fuel))
                StatBlock(
                    value = kml?.let { "%.0f".format(it) } ?: "--",
                    unit = if (kml != null) "km/l" else "",
                    label = stringResource(R.string.history_consumption),
                )
                StatBlock(value = r.fuelCost?.let { "$%.0f".format(it) } ?: "--", unit = "", label = stringResource(R.string.history_fuel_cost))
            }
        }

        Spacer(Modifier.weight(1f))

        // Navigate again button
        ends?.takeIf { it.again.lat != 0.0 && it.again.lng != 0.0 }?.let { e ->
            Button(
                onClick = { onNavigateAgain(e.again.lat, e.again.lng, e.againName) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(Radius.m),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GoldAccent,
                    contentColor = DarkBackground,
                ),
            ) {
                Text(
                    text = stringResource(R.string.history_navigate_again),
                    fontSize = TextSize.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(Space.m))
        }

        TextButton(
            onClick = { viewModel.delete(); onBack() },
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Text(stringResource(R.string.history_delete), color = Error, fontSize = TextSize.small)
        }

        Spacer(Modifier.height(Space.xl))
    }
}

@Composable
private fun StatBlock(value: String, unit: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                color = OnSurface,
                fontSize = TextSize.headline,
                fontWeight = FontWeight.Bold,
            )
            if (unit.isNotBlank()) {
                Spacer(Modifier.width(Space.tiny))
                Text(
                    text = unit,
                    color = OnSurfaceDim,
                    fontSize = TextSize.caption,
                )
            }
        }
        Spacer(Modifier.height(Space.tiny))
        Text(
            text = label,
            color = OnSurfaceDim,
            fontSize = TextSize.micro,
        )
    }
}

private fun formatDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

private fun formatTime(millis: Long): String {
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    return fmt.format(Date(millis))
}
