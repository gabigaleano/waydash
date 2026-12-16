package com.recon.dash.ui.nav

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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

    val navState by viewModel.navState.collectAsStateWithLifecycle()
    val dashState by viewModel.dashStatus.collectAsStateWithLifecycle()
    val riderPosition by viewModel.riderPosition.collectAsStateWithLifecycle()
    val riderBearing by viewModel.riderBearing.collectAsStateWithLifecycle()
    val travelledGeometry by viewModel.travelledGeometry.collectAsStateWithLifecycle()
    val fuelCard by viewModel.fuelCard.collectAsStateWithLifecycle()
    val fuelPins by viewModel.fuelPins.collectAsStateWithLifecycle()
    val aheadGeometry by viewModel.aheadGeometry.collectAsStateWithLifecycle()

    val alertBorderColor by animateColorAsState(
        targetValue = if (navState.speedAlertActive) Error else Color.Transparent,
        animationSpec = if (navState.speedAlertActive) {
            repeatable(Int.MAX_VALUE, tween(500), RepeatMode.Reverse)
        } else tween(300),
        label = "speedAlert",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .border(
                width = if (navState.speedAlertActive) 3.dp else 0.dp,
                color = alertBorderColor,
            ),
    ) {
        // Map fills the screen with the route drawn
        MapViewComposable(
            modifier = Modifier.fillMaxSize(),
            centerLat = viewModel.destination.lat,
            centerLng = viewModel.destination.lng,
            zoom = 12.0,
            travelledGeometry = travelledGeometry,
            aheadGeometry = aheadGeometry,
            followRider = true,
            compassTop = 4.dp,   // beside the dash badge, above the turn card
            destination = viewModel.destination,
            fuelStops = fuelPins,
            riderLocation = riderPosition,
            riderBearing = riderBearing,
        )

        // Top overlay: maneuver / ETA
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(16.dp),
        ) {
            DashStatusBadge(dashState)
            Spacer(Modifier.height(8.dp))

            // Battery Saver throttles screen-off GPS to ~20s gaps on Samsung — nav becomes useless
            // with the screen locked. Warn the rider prominently to turn it off.
            if (navState.batterySaverOn) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(WarningContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        "Battery Saver is ON — turn it OFF for reliable GPS with the screen locked.",
                        color = Warning, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            if (wifiOff) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(WarningContainer)
                        .clickable(onClick = onTurnWifiOn)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        "WiFi is OFF — tap to turn it on and reach the dash.",
                        color = Warning, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            if (navState.speedAlertActive) {
                Text("SLOW DOWN", color = Error, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (navState.arrived) SuccessContainer.copy(alpha = 0.96f)
                                     else DarkSurface.copy(alpha = 0.95f),
                ),
                shape = RoundedCornerShape(16.dp),
            ) {
                if (navState.arrived) {
                    // Arrival summary — destination reached. We LINGER here (map stays on the
                    // destination) instead of blanking out; rider taps End Navigation to leave.
                    Column(
                        modifier = Modifier.padding(20.dp).fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("Navigation Ended", color = Success, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = navState.destinationName,
                            color = OnSurface,
                            fontSize = 14.sp,
                        )
                        navState.summary?.let { s ->
                            Spacer(Modifier.height(16.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                SummaryStat("Distance", formatSummaryDistance(s.distanceMeters))
                                SummaryStat("Time", formatSummaryDuration(s.durationSeconds))
                                SummaryStat("Avg speed", "${s.avgSpeedKmh.toInt()} km/h")
                                s.fuelLitres?.let { SummaryStat("Fuel", com.recon.dash.data.formatLitres(it)) }
                            }
                        }
                    }
                } else
                Row(
                    modifier = Modifier.padding(16.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (navState.rerouting) {
                            Text(
                                text = "Rerouting…",
                                color = GoldAccent,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "Finding a new route from here",
                                color = OnSurface.copy(alpha = 0.7f),
                                fontSize = 14.sp,
                            )
                        } else if (navState.nextInstruction != null) {
                            Text(
                                text = navState.distToTurnText,
                                color = GoldAccent,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = navState.nextInstruction ?: "",
                                color = OnSurface,
                                fontSize = 14.sp,
                            )
                            if (navState.currentStreet.isNotBlank()) {
                                Text(
                                    text = "On ${navState.currentStreet}",
                                    color = OnSurface.copy(alpha = 0.55f),
                                    fontSize = 12.sp,
                                )
                            }
                        } else {
                            Text(
                                text = navState.destinationName,
                                color = OnSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = navState.etaText,
                            color = Success,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = navState.remainingText,
                            color = OnSurface.copy(alpha = 0.6f),
                            fontSize = 13.sp,
                        )
                    }
                }
            }

            fuelCard?.takeIf { !navState.arrived }?.let { card ->
                Spacer(Modifier.height(8.dp))
                FuelRow(card, onAdd = viewModel::addFuelStop, onRemove = viewModel::removeFuelStop)
            }
        }

        // Bottom-left, above End Navigation: posted speed limit + current speed.
        if (!navState.arrived && (navState.speedLimit != null || navState.currentSpeedKmh != null)) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(start = 20.dp, bottom = 92.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                .padding(20.dp)
                .height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (navState.arrived) SuccessContainer else ErrorContainer,
                contentColor = if (navState.arrived) Success else Error,
            ),
        ) {
            Text(
                if (navState.arrived) "Done" else "End Navigation",
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun FuelRow(card: FuelCard, onAdd: (com.recon.dash.fuel.FuelStation) -> Unit, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(DarkSurface.copy(alpha = 0.95f))
            .heightIn(min = 44.dp)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            card.text, color = OnSurface, fontSize = 14.sp, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        card.station?.let { station ->
            TextButton(onClick = { if (card.isStop) onRemove() else onAdd(station) }) {
                Text(if (card.isStop) "Remove" else "Add stop", color = GoldAccent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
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
                .padding(6.dp)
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
            Text("est.", color = OnSurface.copy(alpha = 0.7f), fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(DarkSurface.copy(alpha = 0.85f))
                    .padding(horizontal = 4.dp))
        }
    }
}

@Composable
private fun CurrentSpeed(kmh: Int, over: Boolean) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (over) AlertContainer.copy(alpha = 0.95f) else DarkSurface.copy(alpha = 0.92f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(kmh.toString(), color = if (over) Error else OnSurface, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("km/h", color = OnSurface.copy(alpha = 0.6f), fontSize = 11.sp)
    }
}

@Composable
private fun SummaryStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = GoldAccent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(label, color = OnSurface.copy(alpha = 0.6f), fontSize = 12.sp)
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
            .clip(RoundedCornerShape(6.dp))
            .background(DarkSurface.copy(alpha = 0.9f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = when {
                isConnected -> "Dash connected"
                heldByOtherApp -> "Close the Royal Enfield app"
                else -> "Dash not connected"
            },
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
