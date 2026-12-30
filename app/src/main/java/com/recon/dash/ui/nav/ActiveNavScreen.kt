package com.recon.dash.ui.nav

import com.recon.dash.R

import androidx.compose.ui.res.stringResource

import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Radius
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.dash.NavSessionManager.CameraAlert
import com.recon.dash.ui.map.MapCredit
import com.recon.dash.ui.map.MapViewComposable
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.WarningContainer
import com.recon.dash.ui.theme.Warning
import com.recon.dash.ui.theme.SuccessContainer
import com.recon.dash.ui.theme.Success
import com.recon.dash.ui.theme.SpeedSignRedEstimated
import com.recon.dash.ui.theme.SpeedSignRed
import com.recon.dash.ui.theme.ErrorContainer
import com.recon.dash.ui.theme.Error
import com.recon.dash.ui.theme.AlertContainer
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.DarkSurfaceElevated
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.Separator

@Composable
fun ActiveNavScreen(
    onStop: () -> Unit,
    onAutoCast: () -> Unit = {},
    wifiOff: Boolean = false,
    onTurnWifiOn: () -> Unit = {},
    viewModel: ActiveNavViewModel = hiltViewModel(),
) {
    // Auto-cast to the dash once when this screen appears (RE-app behavior: start nav = show
    // map on the dash). Idempotent on the dash side, so a no-op if already connected.
    androidx.compose.runtime.LaunchedEffect(Unit) { onAutoCast() }

    // This root reads no per-fix state: the map, the alert border and the cards each read their own,
    // so a GPS fix recomposes only what it changes (it used to recompose the whole screen).

    // Back no longer ends the trip by accident: ask first (once arrived there is nothing to lose).
    var confirmEnd by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    androidx.activity.compose.BackHandler {
        if (viewModel.navState.value.arrived) { viewModel.onEndTapped(); onStop() } else confirmEnd = true
    }
    if (confirmEnd) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text(stringResource(R.string.nav_end_confirm_title)) },
            text = { Text(stringResource(R.string.nav_end_confirm_body)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { confirmEnd = false; viewModel.onEndTapped(); onStop() }) {
                    Text(stringResource(R.string.nav_end_confirm_end), color = Error)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmEnd = false }) {
                    Text(stringResource(R.string.nav_end_confirm_keep), color = GoldAccent)
                }
            },
            containerColor = com.recon.dash.ui.theme.DarkSurface,
            titleContentColor = com.recon.dash.ui.theme.OnSurface,
            textContentColor = com.recon.dash.ui.theme.OnSurface.copy(alpha = 0.8f),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground),
    ) {
        NavMapLayer(viewModel)
        NavOverlays(viewModel, wifiOff, onTurnWifiOn, onStop)
    }
}

/** The map, recomposed by the rider's moves only. */
@Composable
private fun NavMapLayer(viewModel: ActiveNavViewModel) {
    val riderPosition by viewModel.riderPosition.collectAsStateWithLifecycle()
    val riderBearing by viewModel.riderBearing.collectAsStateWithLifecycle()
    val routeGeometry by viewModel.routeGeometry.collectAsStateWithLifecycle()
    val traveledFraction by viewModel.traveledFraction.collectAsStateWithLifecycle()
    val fuelPins by viewModel.fuelPins.collectAsStateWithLifecycle()
    val stopPins by viewModel.stops.collectAsStateWithLifecycle()
    val cameraPins by viewModel.cameraPins.collectAsStateWithLifecycle()
    // Only where the map opens: from then on it follows the rider.
    val opensAt = remember { riderPosition ?: viewModel.destination }
    MapViewComposable(
        modifier = Modifier.fillMaxSize(),
        centerLat = opensAt.lat,
        centerLng = opensAt.lng,
        zoom = 12.0,
        routeGeometry = routeGeometry,
        traveledFraction = traveledFraction,
        followRider = true,
        compassTop = 4.dp,   // beside the dash badge, above the turn card
        destination = viewModel.destination,
        fuelStops = fuelPins,
        stops = stopPins,
        cameras = cameraPins,
        riderLocation = riderPosition,
        riderBearing = riderBearing,
    )
}

/** Cards and controls over the map; they change with the nav state (about once a second). */
@Composable
private fun BoxScope.NavOverlays(
    viewModel: ActiveNavViewModel,
    wifiOff: Boolean,
    onTurnWifiOn: () -> Unit,
    onStop: () -> Unit,
) {
    val navState by viewModel.navState.collectAsStateWithLifecycle()
    val dashState by viewModel.dashStatus.collectAsStateWithLifecycle()
    val fuelCard by viewModel.fuelCard.collectAsStateWithLifecycle()
    run {
        // Top overlay: maneuver / ETA
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(Space.l),
        ) {
            DashStatusBadge(dashState)
            Spacer(Modifier.height(Space.s))

            // Battery Saver throttles screen-off GPS to ~20s gaps on Samsung — nav becomes useless
            // with the screen locked. Warn the rider prominently to turn it off.
            if (navState.batterySaverOn) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.s))
                        .background(WarningContainer)
                        .padding(horizontal = Space.m, vertical = Space.s),
                ) {
                    Text(
                        stringResource(R.string.nav_battery_saver_warning),
                        color = Warning, fontSize = TextSize.caption, fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.height(Space.s))
            }

            if (wifiOff) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.s))
                        .background(WarningContainer)
                        .clickable(onClick = onTurnWifiOn)
                        .padding(horizontal = Space.m, vertical = Space.s),
                ) {
                    Text(
                        stringResource(R.string.nav_wifi_off_warning),
                        color = Warning, fontSize = TextSize.caption, fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.height(Space.s))
            }

            val notAnswering by com.recon.dash.dash.DashConnectionState.notAnswering.collectAsStateWithLifecycle()
            if (notAnswering && !wifiOff) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.s))
                        .background(WarningContainer)
                        .padding(horizontal = Space.m, vertical = Space.s),
                ) {
                    Text(
                        stringResource(R.string.dash_not_answering),
                        color = Warning, fontSize = TextSize.caption, fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.height(Space.s))
            }

            if (navState.arrived) ArrivedCard(navState) else TurnCard(navState) { CameraLine(viewModel) }

            fuelCard?.takeIf { !navState.arrived }?.let { card ->
                Spacer(Modifier.height(Space.s))
                FuelRow(card, onAdd = viewModel::addFuelStop, onRemove = viewModel::removeFuelStop)
            }
        }

        // Bottom: speed, then the trip bar.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(Space.l),
        ) {
            Box(Modifier.fillMaxWidth().padding(bottom = Space.sm)) {
                if (!navState.arrived) SpeedRow(viewModel, navState.currentSpeedKmh, Modifier.align(Alignment.BottomStart))
                MapCredit(Modifier.align(Alignment.BottomEnd), link = false)
            }
            val end = { viewModel.onEndTapped(); onStop() }
            if (navState.arrived) {
                Button(
                    onClick = end,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(Radius.m),
                    colors = ButtonDefaults.buttonColors(containerColor = SuccessContainer, contentColor = Success),
                ) {
                    Text(stringResource(R.string.common_done), fontSize = TextSize.bodyLarge, fontWeight = FontWeight.SemiBold)
                }
            } else {
                TripBar(navState, onEnd = end)
            }
        }
    }
}

/** The limit and the speed, red over the limit. Reads the sign on its own, so only this row is redrawn with it. */
@Composable
private fun SpeedRow(viewModel: ActiveNavViewModel, speedKmh: Int?, modifier: Modifier) {
    val sign by viewModel.speedSign.collectAsStateWithLifecycle()
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        sign?.let { SpeedLimitSign(it.limit) }
        speedKmh?.let { CurrentSpeed(it, sign?.over == true) }
    }
}

/** Reads its own state, so the camera's distance counting down redraws only this line. */
@Composable
private fun CameraLine(viewModel: ActiveNavViewModel) {
    val camera by viewModel.cameraAlert.collectAsStateWithLifecycle()
    val near by viewModel.cameraNear.collectAsStateWithLifecycle()
    val sign by viewModel.speedSign.collectAsStateWithLifecycle()
    camera?.let { CameraLine(it, near, over = sign?.over == true) }
}

/** The camera ahead, at the foot of the turn card: a bar fills up to it ([near] 0 to 1); red over the limit. */
@Composable
internal fun CameraLine(camera: CameraAlert, near: Float, over: Boolean) {
    val color = if (over) Error else Warning
    val name = stringResource(
        when {
            camera.red && camera.speed -> R.string.nav_camera_line_both
            camera.red -> R.string.nav_camera_line_red
            else -> R.string.nav_camera_line_speed
        },
    )
    Column(Modifier.fillMaxWidth().background(if (over) AlertContainer else DarkSurface)) {
        if (!over) HorizontalDivider(thickness = 1.dp, color = Separator)
        Row(
            modifier = Modifier.padding(horizontal = Space.l, vertical = Space.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            Icon(if (camera.red) Icons.Rounded.Traffic else Icons.Rounded.PhotoCamera, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            Text(
                if (over && camera.maxKmh != null) stringResource(R.string.nav_camera_line_max, name, camera.maxKmh) else name,
                color = color, fontSize = TextSize.bodyLarge, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Text(camera.text, color = color, fontSize = TextSize.title, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth().height(4.dp).background(Separator)) {
            Box(Modifier.fillMaxWidth(near.coerceIn(0f, 1f)).fillMaxHeight().background(color))
        }
    }
}

/** Time and distance left, the hour of arrival, and the way out. */
@Composable
internal fun TripBar(navState: NavDisplayState, onEnd: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.l))
            .background(DarkSurface.copy(alpha = 0.95f))
            .padding(start = Space.l, end = Space.s, top = Space.s, bottom = Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        Column(Modifier.weight(1f)) {
            Text(navState.etaText, color = Success, fontSize = TextSize.headline, fontWeight = FontWeight.Bold)
            Text(
                if (navState.arrivalText.isBlank()) navState.remainingText
                else stringResource(R.string.nav_left_and_arrival, navState.remainingText, navState.arrivalText),
                color = OnSurface.copy(alpha = 0.7f), fontSize = TextSize.small,
            )
        }
        Button(
            onClick = onEnd,
            modifier = Modifier.heightIn(min = 48.dp),
            shape = RoundedCornerShape(Radius.m),
            colors = ButtonDefaults.buttonColors(containerColor = ErrorContainer, contentColor = Error),
        ) {
            Text(stringResource(R.string.nav_end), fontSize = TextSize.bodyLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** The next turn at a glance: arrow, distance, and the street or exit. The full sentence is left to the voice. */
@Composable
internal fun TurnCard(navState: NavDisplayState, camera: @Composable () -> Unit = {}) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.l))
            .background(DarkSurface.copy(alpha = 0.95f)),
    ) {
        val turn = navState.turn
        Row(
            modifier = Modifier.padding(horizontal = Space.l, vertical = Space.m),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            if (navState.rerouting) {
                Column {
                    Text(stringResource(R.string.nav_rerouting), color = GoldAccent, fontSize = TextSize.headline, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.nav_rerouting_detail), color = OnSurface.copy(alpha = 0.7f), fontSize = TextSize.body)
                }
            } else if (turn != null) {
                Icon(turn.arrow, contentDescription = turn.action, tint = GoldAccent, modifier = Modifier.size(56.dp))
                Column(Modifier.weight(1f)) {
                    Text(turn.distance, color = OnSurface, fontSize = TextSize.hero, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
                    Text(turn.label, color = OnSurface, fontSize = TextSize.title, lineHeight = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Text(navState.destinationName, color = OnSurface, fontSize = TextSize.bodyLarge, fontWeight = FontWeight.Medium)
            }
        }
        navState.thenTurn?.takeIf { !navState.rerouting }?.let { then ->
            Row(
                modifier = Modifier.fillMaxWidth().background(DarkSurfaceElevated).padding(horizontal = Space.l, vertical = Space.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                Text(stringResource(R.string.nav_turn_then), color = OnSurface.copy(alpha = 0.7f), fontSize = TextSize.body)
                Icon(then.arrow, contentDescription = then.action, tint = GoldAccent, modifier = Modifier.size(22.dp))
                Text(then.label, color = OnSurface, fontSize = TextSize.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
        }
        navState.nextStopName?.let {
            Text(
                text = stringResource(R.string.nav_next_stop, it),
                color = com.recon.dash.ui.theme.TileBlue, fontSize = TextSize.small, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = Space.l, vertical = Space.xs),
            )
        }
        camera()
    }
}

/** Destination reached. We linger here (the map stays on it) until the rider taps Done. */
@Composable
private fun ArrivedCard(navState: NavDisplayState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.l))
            .background(SuccessContainer.copy(alpha = 0.96f))
            .padding(Space.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.nav_ended), color = Success, fontSize = TextSize.display, fontWeight = FontWeight.Bold)
        Text(navState.destinationName, color = OnSurface, fontSize = TextSize.body)
        navState.summary?.let { s ->
            Spacer(Modifier.height(Space.l))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                SummaryStat(stringResource(R.string.nav_stat_distance), formatSummaryDistance(s.distanceMeters))
                SummaryStat(stringResource(R.string.nav_stat_time), formatSummaryDuration(s.durationSeconds))
                SummaryStat(stringResource(R.string.nav_stat_avg_speed), "${s.avgSpeedKmh.toInt()} km/h")
                s.fuelLitres?.let { SummaryStat(stringResource(R.string.nav_stat_fuel), com.recon.dash.data.formatLitres(it)) }
            }
        }
    }
}

@Composable
private fun FuelRow(card: FuelCard, onAdd: (com.recon.dash.fuel.FuelStation) -> Unit, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.m))
            .background(DarkSurface.copy(alpha = 0.95f))
            .heightIn(min = 44.dp)
            .padding(start = Space.l, end = Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        Text(
            card.text, color = OnSurface, fontSize = TextSize.body, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        card.station?.let { station ->
            TextButton(onClick = { if (card.isStop) onRemove() else onAdd(station) }) {
                Text(if (card.isStop) stringResource(R.string.common_remove) else stringResource(R.string.nav_fuel_add_stop), color = GoldAccent, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Round "maximum speed" sign (white, red ring). Estimated limits (no OSM tag, legal default for
 *  the road class) get a lighter ring and an "est." caption. */
@Composable
private fun SpeedLimitSign(limit: com.recon.dash.speed.SpeedLimit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(if (limit.estimated) SpeedSignRedEstimated else SpeedSignRed)
                .padding(Space.xs)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = limit.kmh.toString(),
                color = Color.Black,
                fontSize = if (limit.kmh >= 100) 21.sp else 24.sp,
                fontWeight = FontWeight.Black,
            )
        }
        if (limit.estimated) {
            Text(stringResource(R.string.nav_speed_estimated), color = OnSurface.copy(alpha = 0.7f), fontSize = TextSize.micro,
                modifier = Modifier.clip(RoundedCornerShape(Radius.xs)).background(DarkSurface.copy(alpha = 0.85f))
                    .padding(horizontal = Space.xxs))
        }
    }
}

@Composable
private fun CurrentSpeed(kmh: Int, over: Boolean) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(Radius.m))
            .background(if (over) AlertContainer.copy(alpha = 0.95f) else DarkSurface.copy(alpha = 0.92f))
            .padding(horizontal = Space.m, vertical = Space.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(kmh.toString(), color = if (over) Error else OnSurface, fontSize = TextSize.display, fontWeight = FontWeight.Bold)
        Text("km/h", color = OnSurface.copy(alpha = 0.6f), fontSize = TextSize.micro)
    }
}

@Composable
private fun SummaryStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = GoldAccent, fontSize = TextSize.title, fontWeight = FontWeight.Bold)
        Text(label, color = OnSurface.copy(alpha = 0.6f), fontSize = TextSize.caption)
    }
}

private fun formatSummaryDistance(meters: Double): String =
    if (meters >= 1000) "%.1f km".format(meters / 1000.0) else "${meters.toInt()} m"

private fun formatSummaryDuration(seconds: Long): String {
    val m = seconds / 60
    val s = seconds % 60
    return when {
        m >= 60 -> "${m / 60}h ${m % 60}m"
        m > 0 -> "${m}m ${s}s"
        else -> "${s}s"
    }
}

@Composable
private fun DashStatusBadge(status: String) {
    val isConnected = status == "Streaming"
    val heldByOtherApp by com.recon.dash.dash.DashConnectionState.heldByOtherApp.collectAsStateWithLifecycle()
    val color = if (isConnected) Success else OnSurface.copy(alpha = 0.4f)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(Radius.xs))
            .background(DarkSurface.copy(alpha = 0.9f))
            .padding(horizontal = Space.sm, vertical = Space.xxs),
    ) {
        Text(
            text = when {
                isConnected -> stringResource(R.string.nav_dash_connected)
                heldByOtherApp -> stringResource(R.string.nav_close_re_app)
                else -> stringResource(R.string.nav_dash_not_connected)
            },
            color = color,
            fontSize = TextSize.caption,
            fontWeight = FontWeight.Medium,
        )
    }
}
