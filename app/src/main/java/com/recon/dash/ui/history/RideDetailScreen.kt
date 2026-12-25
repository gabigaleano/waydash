package com.recon.dash.ui.history

import com.recon.dash.R
import androidx.compose.ui.res.stringResource

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.data.RideRecord
import com.recon.dash.data.formatLitres
import com.recon.dash.data.kmPerLitre
import com.recon.dash.ui.map.MapViewComposable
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

    val r = ride
    RideDetailPage(
        ride = r,
        ends = ends,
        onBack = onBack,
        onNavigateAgain = onNavigateAgain,
        onDelete = { viewModel.delete(); onBack() },
        map = if (r == null || viewModel.track.isEmpty()) null else { expanded ->
            MapViewComposable(
                modifier = Modifier.fillMaxSize(),
                centerLat = r.startLat,
                centerLng = r.startLng,
                zoom = 12.0,
                rideTrack = viewModel.track,
                interactive = expanded,
                compassTop = 64.dp, // below the full-screen button
            )
        },
    )
}

/** The ride's data under its [map], which can take the whole screen; without one, under a plain title. */
@Composable
internal fun RideDetailPage(
    ride: RideRecord?,
    ends: RideEnds?,
    onBack: () -> Unit,
    onNavigateAgain: (Double, Double, String) -> Unit,
    onDelete: () -> Unit,
    map: (@Composable (expanded: Boolean) -> Unit)?,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = expanded) { expanded = false }
    BoxWithConstraints(Modifier.fillMaxSize().background(DarkBackground)) {
        val mapHeight = (maxHeight / 3).coerceAtLeast(200.dp)
        Column(Modifier.fillMaxSize()) {
            if (map != null) {
                // The same map in both sizes, so opening it doesn't load everything again.
                Box(if (expanded) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(mapHeight)) {
                    map(expanded)
                    Text(
                        "© OpenStreetMap",
                        color = OnSurfaceDim, fontSize = TextSize.micro,
                        modifier = Modifier.align(Alignment.BottomEnd)
                            .then(if (expanded) Modifier.navigationBarsPadding() else Modifier)
                            .padding(horizontal = Space.s, vertical = Space.xxs),
                    )
                    Row(
                        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = Space.m, vertical = Space.s),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        MapButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.history_back)) {
                            if (expanded) expanded = false else onBack()
                        }
                        MapButton(
                            if (expanded) Icons.Rounded.CloseFullscreen else Icons.Rounded.OpenInFull,
                            stringResource(if (expanded) R.string.history_map_shrink else R.string.history_map_expand),
                        ) { expanded = !expanded }
                    }
                }
            }
            if (!expanded) RideData(ride, ends, titled = map == null, onBack, onNavigateAgain, onDelete)
        }
    }
}

@Composable
private fun MapButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).padding(Space.xxs).clip(CircleShape).background(DarkSurface)) {
        Icon(icon, contentDescription = label, tint = GoldAccent, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun RideData(
    ride: RideRecord?,
    ends: RideEnds?,
    titled: Boolean,
    onBack: () -> Unit,
    onNavigateAgain: (Double, Double, String) -> Unit,
    onDelete: () -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize().then(if (titled) Modifier.statusBarsPadding() else Modifier).navigationBarsPadding()) {
    Column(
        // As tall as the screen allows, so the buttons sit at the bottom; taller data scrolls.
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .heightIn(min = maxHeight)
            .padding(horizontal = Space.xl),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            if (titled) {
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
                Spacer(Modifier.height(Space.s))
            }
            if (ride == null) {
                Spacer(Modifier.height(Space.huge))
                Text(
                    text = stringResource(R.string.history_loading),
                    color = OnSurfaceDim,
                    fontSize = TextSize.body,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            } else {
                Spacer(Modifier.height(Space.l))
                RideFigures(ride, ends)
            }
        }
        if (ride != null) RideActions(ends, onNavigateAgain, onDelete)
    }
}

@Composable
private fun RideFigures(r: RideRecord, ends: RideEnds?) {
    Column {
        // Date, then where from → where to
        val dateFormat = SimpleDateFormat("EEEE dd MMM yyyy · HH:mm", Locale.getDefault())
        Text(
            text = dateFormat.format(Date(r.startTime)).replaceFirstChar { it.uppercase() },
            color = OnSurfaceDim,
            fontSize = TextSize.small,
        )
        Spacer(Modifier.height(Space.s))
        RouteEnds(
            from = ends?.start?.name, fromDetail = ends?.start?.full,
            to = ends?.end?.name ?: r.destinationName.ifBlank { null }, toDetail = ends?.end?.full,
            missedDestination = ends?.missedDestination,
            fontSize = 17,
        )

        Spacer(Modifier.height(Space.m))

        // Stats grid
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.l))
                .background(DarkSurface)
                .padding(horizontal = Space.ml, vertical = Space.sm),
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

        Spacer(Modifier.height(Space.s))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.l))
                .background(DarkSurface)
                .padding(horizontal = Space.ml, vertical = Space.sm),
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
            Spacer(Modifier.height(Space.s))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.l))
                    .background(DarkSurface)
                    .padding(horizontal = Space.ml, vertical = Space.sm),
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

    }
}

@Composable
private fun RideActions(ends: RideEnds?, onNavigateAgain: (Double, Double, String) -> Unit, onDelete: () -> Unit) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.history_delete_title)) },
        text = { Text(stringResource(R.string.history_delete_body)) },
        confirmButton = { TextButton(onClick = { confirm = false; onDelete() }) { Text(stringResource(R.string.history_delete_confirm), color = Error) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.history_delete_cancel)) } },
    )
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(Space.m))
        // Navigate again button
        ends?.takeIf { it.again.lat != 0.0 && it.again.lng != 0.0 }?.let { e ->
            Button(
                onClick = { onNavigateAgain(e.again.lat, e.again.lng, e.againName) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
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
        }

        TextButton(
            onClick = { confirm = true },
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Text(stringResource(R.string.history_delete), color = Error, fontSize = TextSize.small)
        }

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
                lineHeight = 24.sp,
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
            lineHeight = 14.sp,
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
