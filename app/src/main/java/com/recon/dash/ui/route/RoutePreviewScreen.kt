package com.recon.dash.ui.route

import com.recon.dash.R

import androidx.compose.ui.res.pluralStringResource

import androidx.compose.ui.res.stringResource

import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Radius
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.recon.dash.fuel.TripFuel
import com.recon.dash.ui.map.MapViewComposable
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.Error
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.TileBlue
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim

@Composable
fun RoutePreviewScreen(
    onStartNav: () -> Unit,
    onBack: () -> Unit,
    onDownloadRegion: () -> Unit = {},
    /** Choose the place of a stop: -1 adds one, otherwise replaces the stop at that index. */
    onChooseStop: (index: Int) -> Unit = {},
    /** A place just chosen for a stop ([encodeStopPick]), handed back by search / the map; null when none. */
    stopPick: String? = null,
    onStopPickHandled: () -> Unit = {},
    viewModel: RoutePreviewViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val geometry by viewModel.selectedGeometry.collectAsStateWithLifecycle()
    val stops by viewModel.stops.collectAsStateWithLifecycle()
    LaunchedEffect(stopPick) {
        stopPick ?: return@LaunchedEffect
        viewModel.applyStopPick(stopPick)
        onStopPickHandled()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Map preview with the selected route drawn + destination pin.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp),
        ) {
            MapViewComposable(
                modifier = Modifier.fillMaxSize(),
                centerLat = viewModel.destLat,
                centerLng = viewModel.destLng,
                zoom = 12.0,
                routeGeometry = geometry,
                destination = com.recon.dash.dash.nav.GeoPoint(viewModel.destLat, viewModel.destLng),
                // The fuel stops in the list once added, else the ones suggested.
                fuelStops = stops.mapNotNull { it.station }.ifEmpty {
                    (state as? RoutePreviewState.Ready)?.fuel?.stops.orEmpty().map { it.station }
                },
                stops = stops,
                underStatusBar = false, // the Column above already pads for the status bar
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = Space.l)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(Space.m))

            // First, and in every state: a stop that makes the route impossible must still be removable.
            StopsCard(
                stops = stops,
                canAdd = viewModel.canAddStop,
                onAdd = { onChooseStop(-1) },
                onChange = onChooseStop,
                onMove = { i, d -> viewModel.moveStop(i, d) },
                onRemove = { viewModel.removeStop(it) },
            )
            Spacer(Modifier.height(Space.sm))

            when (val s = state) {
                is RoutePreviewState.Loading -> LoadingCard()
                is RoutePreviewState.Ready -> ReadyContent(
                    state = s,
                    onToggleFuelStop = { viewModel.toggleFuelStop() },
                    onSelectAlternative = { viewModel.selectAlternative(it) },
                    onToggleAvoidTolls = { viewModel.toggleAvoidTolls() },
                    onSetMode = { viewModel.setMode(it) },
                    onDownloadRegion = onDownloadRegion,
                )
                is RoutePreviewState.Error -> ErrorCard(s.message, onRetry = { viewModel.retry() })
                is RoutePreviewState.NoGraph -> NoGraphCard(onDownload = onDownloadRegion)
                is RoutePreviewState.RegionMissing -> RegionMissingCard(
                    state = s,
                    onDownload = onDownloadRegion,
                    onRetry = { viewModel.retry() },
                )
            }
            Spacer(Modifier.height(Space.m))
        }

        // Outside the scroll: always in sight, whatever the cards above take.
        if (state is RoutePreviewState.Ready) {
            Button(
                onClick = { viewModel.commitStops(); onStartNav() },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Space.l, vertical = Space.m)
                    .height(52.dp),
                shape = RoundedCornerShape(Radius.m),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GoldAccent,
                    contentColor = DarkBackground,
                ),
            ) {
                Text(stringResource(R.string.route_start_navigation), fontSize = TextSize.button, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** The places to go through on the way, in order, with add / change / reorder / remove. */
@Composable
private fun StopsCard(
    stops: List<com.recon.dash.trip.TripStop>,
    canAdd: Boolean,
    onAdd: () -> Unit,
    onChange: (Int) -> Unit,
    onMove: (index: Int, delta: Int) -> Unit,
    onRemove: (Int) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        shape = RoundedCornerShape(Radius.l),
    ) {
        Column(modifier = Modifier.padding(vertical = Space.sm)) {
            if (stops.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.route_stops_title),
                    color = OnSurfaceDim,
                    fontSize = TextSize.small,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = Space.l, vertical = Space.xs),
                )
            }
            stops.forEachIndexed { i, stop ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onChange(i) }
                        .padding(start = Space.l, end = Space.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.size(24.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (stop.isFuel) GoldAccent else TileBlue),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (stop.isFuel) Icon(Icons.Rounded.LocalGasStation, contentDescription = stringResource(R.string.route_stop_fuel),
                            tint = DarkBackground, modifier = Modifier.size(16.dp))
                        else Text("${i + 1}", color = Color.White, fontSize = TextSize.micro, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(Space.sm))
                    Text(
                        text = stop.name.ifBlank { stringResource(R.string.nav_fuel_station) },
                        color = OnSurface,
                        fontSize = TextSize.body,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { onMove(i, -1) }, enabled = i > 0) {
                        Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = stringResource(R.string.route_stop_move_up),
                            tint = if (i > 0) OnSurface else OnSurfaceDim.copy(alpha = 0.3f))
                    }
                    IconButton(onClick = { onMove(i, 1) }, enabled = i < stops.lastIndex) {
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = stringResource(R.string.route_stop_move_down),
                            tint = if (i < stops.lastIndex) OnSurface else OnSurfaceDim.copy(alpha = 0.3f))
                    }
                    IconButton(onClick = { onRemove(i) }) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.route_stop_remove), tint = OnSurfaceDim)
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = canAdd, onClick = onAdd)
                    .padding(horizontal = Space.l, vertical = Space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.AddLocationAlt, contentDescription = null,
                    tint = if (canAdd) GoldAccent else OnSurfaceDim, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Space.sm))
                Text(
                    text = if (canAdd) stringResource(R.string.route_stop_add)
                           else stringResource(R.string.route_stop_limit, com.recon.dash.trip.TripStop.MAX_USER_STOPS),
                    color = if (canAdd) GoldAccent else OnSurfaceDim,
                    fontSize = TextSize.body,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun LoadingCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        shape = RoundedCornerShape(Radius.l),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Space.xxxl),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(
                    color = GoldAccent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(28.dp),
                )
                Spacer(Modifier.height(Space.m))
                Text(
                    text = stringResource(R.string.route_calculating),
                    color = OnSurface.copy(alpha = 0.6f),
                    fontSize = TextSize.body,
                )
            }
        }
    }
}

@Composable
private fun ReadyContent(
    state: RoutePreviewState.Ready,
    onToggleFuelStop: () -> Unit,
    onSelectAlternative: (Int) -> Unit,
    onToggleAvoidTolls: () -> Unit,
    onSetMode: (com.recon.dash.dash.nav.RideMode) -> Unit,
    onDownloadRegion: () -> Unit = {},
) {
    Column {
        // Offline download suggestion: shown whenever this origin's bundle isn't installed
        // (you're navigating a region you don't have offline), regardless of whether the route
        // itself came from online fallback or a neighbouring installed bundle.
        if (state.downloadableRegionName != null) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onDownloadRegion),
                colors = CardDefaults.cardColors(containerColor = GoldAccent.copy(alpha = 0.1f)),
                shape = RoundedCornerShape(Radius.m),
            ) {
                Row(
                    modifier = Modifier.padding(Space.ml),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudDownload,
                        contentDescription = null,
                        tint = GoldAccent,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.route_download_named, state.downloadableRegionName),
                            color = GoldAccent,
                            fontSize = TextSize.small,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (state.isOnlineRoute)
                                stringResource(R.string.route_calculated_online)
                            else
                                stringResource(R.string.route_not_offline_yet),
                            color = OnSurface.copy(alpha = 0.5f),
                            fontSize = TextSize.micro,
                        )
                    }
                }
            }
            Spacer(Modifier.height(Space.m))
        }

        // Route info card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = DarkSurface),
            shape = RoundedCornerShape(Radius.l),
        ) {
            Column(modifier = Modifier.padding(horizontal = Space.l, vertical = Space.m)) {
                Text(
                    text = state.destinationName,
                    color = OnSurface,
                    fontSize = TextSize.button,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(Space.tiny))
                Text(
                    text = pluralStringResource(R.plurals.route_summary, state.turnCount, state.etaText, state.distanceText, state.turnCount),
                    color = OnSurface.copy(alpha = 0.7f),
                    fontSize = TextSize.body,
                )
                state.fuel?.let { FuelLine(it, state.fuelStopAdded, state.fuelSearching, onToggleFuelStop) }
            }
        }

        // Alternative routes (only show if more than one)
        if (state.alternatives.size > 1) {
            Spacer(Modifier.height(Space.sm))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                state.alternatives.forEachIndexed { index, alt ->
                    ToggleChip(
                        label = "${alt.etaText} · ${alt.distanceText}",
                        selected = alt.isSelected,
                        onClick = { onSelectAlternative(index) },
                    )
                }
            }
        }

        // Ride mode presets (Valhalla motorcycle costing bundles). Horizontally scrollable so all
        // presets fit on the narrow screen; the picked one recomputes the route.
        Spacer(Modifier.height(Space.s))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            com.recon.dash.dash.nav.RideMode.entries.forEach { m ->
                ToggleChip(
                    label = m.displayName(),
                    selected = state.mode == m,
                    onClick = { onSetMode(m) },
                )
            }
            // Independent of the mode: applies on top of any.
            ToggleChip(
                label = stringResource(R.string.route_avoid_tolls),
                selected = state.avoidTolls,
                onClick = onToggleAvoidTolls,
            )
        }

        if (state.maneuvers.isNotEmpty()) {
            Spacer(Modifier.height(Space.l))
            Text(
                text = stringResource(R.string.route_directions),
                color = OnSurface.copy(alpha = 0.5f),
                fontSize = TextSize.small,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(Space.s))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(DarkSurface)
                    .padding(Space.l),
                verticalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                state.maneuvers.take(10).forEach { step ->
                    Text(
                        text = step,
                        color = OnSurface.copy(alpha = 0.75f),
                        fontSize = TextSize.small,
                    )
                }
                if (state.maneuvers.size > 10) {
                    Text(
                        text = stringResource(R.string.route_more, state.maneuvers.size - 10),
                        color = OnSurface.copy(alpha = 0.35f),
                        fontSize = TextSize.caption,
                    )
                }
            }
        }

        Spacer(Modifier.height(Space.xxxl))
    }
}

/** One line under the route's figures, only when the rider has to do something about fuel. */
@Composable
private fun FuelLine(fuel: TripFuel, stopAdded: Boolean, searching: Boolean, onToggleStop: () -> Unit) {
    val at = fuel.refuelAt
    val name = at?.station?.name?.ifBlank { null } ?: stringResource(R.string.route_fuel_station)
    val km = at?.let { (it.alongMeters / 1000).toInt() }
    val stops = fuel.stops.size
    val text = when {
        searching && fuel.status != TripFuel.Status.ENOUGH -> stringResource(R.string.route_fuel_searching)
        else -> when (fuel.status) {
        TripFuel.Status.REFUEL -> when {
            !fuel.reachesDestination -> stringResource(R.string.route_fuel_not_enough_stations)
            stops > 1 -> stringResource(R.string.route_fuel_stops_list, stops, fuel.stops.joinToString(", ") { "${(it.alongMeters / 1000).toInt()}" })
            else -> stringResource(R.string.route_fuel_refuel_by, km ?: 0, name)
        }
        TripFuel.Status.OUT_OF_REACH -> stringResource(R.string.route_fuel_before_leaving)
        TripFuel.Status.NO_STATIONS -> stringResource(R.string.route_fuel_no_stations)
        TripFuel.Status.ENOUGH -> null
        TripFuel.Status.RANGE_UNKNOWN -> fuel.gap?.let { stringResource(R.string.route_fuel_gap, it.lengthKm, it.fromKm) }
        }
    } ?: return

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        Icon(Icons.Rounded.LocalGasStation, contentDescription = null, tint = GoldAccent, modifier = Modifier.size(16.dp))
        Text(
            text = text,
            color = OnSurface.copy(alpha = 0.75f),
            fontSize = TextSize.small,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (fuel.status == TripFuel.Status.REFUEL && !searching) {
            Text(
                text = if (stopAdded) stringResource(R.string.route_added) else if (stops > 1) stringResource(R.string.route_add_stops) else stringResource(R.string.route_add_stop),
                color = GoldAccent,
                fontSize = TextSize.small,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(Radius.s))
                    .clickable(onClick = onToggleStop)
                    .padding(horizontal = Space.s, vertical = Space.s),
            )
        }
    }
}

@Composable
private fun ToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bgColor = if (selected) GoldAccent.copy(alpha = 0.15f) else DarkSurface
    val borderColor = if (selected) GoldAccent.copy(alpha = 0.5f) else OnSurfaceDim.copy(alpha = 0.2f)
    val textColor = if (selected) GoldAccent else OnSurfaceDim

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(Radius.s))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(Radius.s))
            .clickable(onClick = onClick)
            .padding(horizontal = Space.m, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.xxs),
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = GoldAccent,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = label,
            color = textColor,
            fontSize = TextSize.small,
        )
    }
}

@Composable
private fun ErrorCard(message: String, onRetry: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        shape = RoundedCornerShape(Radius.l),
    ) {
        Column(
            modifier = Modifier.padding(Space.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.route_failed),
                color = Error,
                fontSize = TextSize.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(Space.s))
            Text(
                text = message,
                color = OnSurface.copy(alpha = 0.6f),
                fontSize = TextSize.small,
            )
            Spacer(Modifier.height(Space.l))
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.common_retry), color = GoldAccent)
            }
        }
    }
}

@Composable
private fun NoGraphCard(onDownload: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        shape = RoundedCornerShape(Radius.l),
    ) {
        Column(modifier = Modifier.padding(Space.xl)) {
            Text(
                text = stringResource(R.string.route_no_data),
                color = OnSurface,
                fontSize = TextSize.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(Space.s))
            Text(
                text = stringResource(R.string.route_no_data_hint),
                color = OnSurface.copy(alpha = 0.5f),
                fontSize = TextSize.small,
            )
            Spacer(Modifier.height(Space.l))
            TextButton(onClick = onDownload) {
                Text(stringResource(R.string.route_download_region), color = GoldAccent)
            }
        }
    }
}

@Composable
private fun RegionMissingCard(
    state: RoutePreviewState.RegionMissing,
    onDownload: () -> Unit,
    onRetry: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        shape = RoundedCornerShape(Radius.l),
    ) {
        Column(modifier = Modifier.padding(Space.xl)) {
            Text(
                text = stringResource(R.string.route_region_not_downloaded, state.regionName),
                color = OnSurface,
                fontSize = TextSize.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(Space.s))
            Text(
                text = if (state.available) {
                    stringResource(R.string.route_region_not_installed, state.regionName, state.sizeMb)
                } else {
                    stringResource(R.string.route_region_not_available, state.regionName)
                },
                color = OnSurface.copy(alpha = 0.6f),
                fontSize = TextSize.small,
            )
            Spacer(Modifier.height(Space.l))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                if (state.available) {
                    // Weighted, so a long region name wraps here instead of squeezing "Retry".
                    Button(
                        onClick = onDownload,
                        modifier = Modifier.weight(1f, fill = false),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GoldAccent, contentColor = Color.Black,
                        ),
                    ) {
                        Text(stringResource(R.string.route_download_named, state.regionName), fontWeight = FontWeight.SemiBold)
                    }
                }
                TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.common_retry), color = OnSurface.copy(alpha = 0.7f))
                }
            }
        }
    }
}
