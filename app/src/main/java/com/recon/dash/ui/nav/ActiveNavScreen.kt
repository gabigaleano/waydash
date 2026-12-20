package com.recon.dash.ui.nav

import com.recon.dash.R

import androidx.compose.ui.res.stringResource

import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Radius
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface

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
        SpeedAlertBorder(viewModel)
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
    MapViewComposable(
        modifier = Modifier.fillMaxSize(),
        centerLat = viewModel.destination.lat,
        centerLng = viewModel.destination.lng,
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

/**
 * Pulsing red frame while over the speed alert. The colour is read in the draw phase, so the pulse
 * redraws this frame only (it used to recompose the whole screen every animation frame).
 */
@Composable
private fun SpeedAlertBorder(viewModel: ActiveNavViewModel) {
    val active by remember(viewModel) {
        viewModel.navState.map { it.speedAlertActive }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    if (!active) return
    val pulse = rememberInfiniteTransition(label = "speedAlert")
    val alpha = pulse.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(500), RepeatMode.Reverse),
        label = "speedAlertAlpha",
    )
    val width = with(LocalDensity.current) { 3.dp.toPx() }
    Box(
        Modifier.fillMaxSize().drawBehind {
            drawRect(Error.copy(alpha = alpha.value), style = Stroke(width * 2))
        }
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

            if (navState.speedAlertActive) {
                Text(stringResource(R.string.nav_slow_down), color = Error, fontSize = TextSize.body, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(Space.s))
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (navState.arrived) SuccessContainer.copy(alpha = 0.96f)
                                     else DarkSurface.copy(alpha = 0.95f),
                ),
                shape = RoundedCornerShape(Radius.l),
            ) {
                if (navState.arrived) {
                    // Arrival summary — destination reached. We LINGER here (map stays on the
                    // destination) instead of blanking out; rider taps End Navigation to leave.
                    Column(
                        modifier = Modifier.padding(Space.xl).fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(stringResource(R.string.nav_ended), color = Success, fontSize = TextSize.display, fontWeight = FontWeight.Bold)
                        Text(
                            text = navState.destinationName,
                            color = OnSurface,
                            fontSize = TextSize.body,
                        )
                        navState.summary?.let { s ->
                            Spacer(Modifier.height(Space.l))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                SummaryStat(stringResource(R.string.nav_stat_distance), formatSummaryDistance(s.distanceMeters))
                                SummaryStat(stringResource(R.string.nav_stat_time), formatSummaryDuration(s.durationSeconds))
                                SummaryStat(stringResource(R.string.nav_stat_avg_speed), "${s.avgSpeedKmh.toInt()} km/h")
                                s.fuelLitres?.let { SummaryStat(stringResource(R.string.nav_stat_fuel), com.recon.dash.data.formatLitres(it)) }
                            }
                        }
                    }
                } else
                Row(
                    modifier = Modifier.padding(Space.l).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (navState.rerouting) {
                            Text(
                                text = stringResource(R.string.nav_rerouting),
                                color = GoldAccent,
                                fontSize = TextSize.headline,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = stringResource(R.string.nav_rerouting_detail),
                                color = OnSurface.copy(alpha = 0.7f),
                                fontSize = TextSize.body,
                            )
                        } else if (navState.nextInstruction != null) {
                            Text(
                                text = navState.distToTurnText,
                                color = GoldAccent,
                                fontSize = TextSize.headline,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = navState.nextInstruction ?: "",
                                color = OnSurface,
                                fontSize = TextSize.body,
                            )
                            if (navState.currentStreet.isNotBlank()) {
                                Text(
                                    text = stringResource(R.string.nav_on_street, navState.currentStreet),
                                    color = OnSurface.copy(alpha = 0.55f),
                                    fontSize = TextSize.caption,
                                )
                            }
                        } else {
                            Text(
                                text = navState.destinationName,
                                color = OnSurface,
                                fontSize = TextSize.bodyLarge,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        navState.nextStopName?.let {
                            Text(
                                text = stringResource(R.string.nav_next_stop, it),
                                color = com.recon.dash.ui.theme.TileBlue,
                                fontSize = TextSize.caption,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = navState.etaText,
                            color = Success,
                            fontSize = TextSize.display,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = navState.remainingText,
                            color = OnSurface.copy(alpha = 0.6f),
                            fontSize = TextSize.small,
                        )
                    }
                }
            }

            CameraAlertRow(viewModel)

            fuelCard?.takeIf { !navState.arrived }?.let { card ->
                Spacer(Modifier.height(Space.s))
                FuelRow(card, onAdd = viewModel::addFuelStop, onRemove = viewModel::removeFuelStop)
            }
        }

        // Bottom-left, above End Navigation: posted speed limit + current speed.
        if (!navState.arrived && (navState.speedLimit != null || navState.currentSpeedKmh != null)) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(start = Space.xl, bottom = 92.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                navState.speedLimit?.let { SpeedLimitSign(it) }
                navState.currentSpeedKmh?.let { CurrentSpeed(it, navState.overSpeedLimit) }
            }
        }

        // Bottom: on arrival this dismisses the summary; while navigating it ends the trip.
        // Green "Done" on arrival (positive completion), red "End Navigation" mid-trip.
        Button(
            onClick = { viewModel.onEndTapped(); onStop() },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(Space.xl)
                .height(52.dp),
            shape = RoundedCornerShape(Radius.m),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (navState.arrived) SuccessContainer else ErrorContainer,
                contentColor = if (navState.arrived) Success else Error,
            ),
        ) {
            Text(
                if (navState.arrived) stringResource(R.string.common_done) else stringResource(R.string.nav_end),
                fontSize = TextSize.bodyLarge, fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** The camera coming up; reads its own state, so the distance counting down redraws only this row. */
@Composable
private fun CameraAlertRow(viewModel: ActiveNavViewModel) {
    val text = viewModel.cameraAlert.collectAsStateWithLifecycle().value ?: return
    Spacer(Modifier.height(Space.s))
    Text(
        text, color = Warning, fontSize = TextSize.title, fontWeight = FontWeight.Bold,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.m))
            .background(WarningContainer)
            .padding(horizontal = Space.l, vertical = Space.m),
    )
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
                .size(64.dp)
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
