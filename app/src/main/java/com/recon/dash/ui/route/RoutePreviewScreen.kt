package com.recon.dash.ui.route

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.R
import com.recon.dash.ui.map.MapCredit
import com.recon.dash.ui.map.MapViewComposable
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.DarkSurfaceElevated
import com.recon.dash.ui.theme.Error
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import com.recon.dash.ui.theme.Radius
import com.recon.dash.ui.theme.Separator
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.TileBlue
import com.recon.dash.ui.theme.Warning

@Composable
fun RoutePreviewScreen(
    onStartNav: (com.recon.dash.dash.nav.RouteOptions) -> Unit,
    onBack: () -> Unit,
    onDownloadRegion: () -> Unit = {},
    /** Choose the place of a stop: -1 adds one, otherwise replaces the stop at that index. */
    onChooseStop: (index: Int) -> Unit = {},
    onChooseBike: () -> Unit = {},
    /** A place just chosen for a stop ([encodeStopPick]), handed back by search / the map; null when none. */
    stopPick: String? = null,
    onStopPickHandled: () -> Unit = {},
    viewModel: RoutePreviewViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val geometry by viewModel.selectedGeometry.collectAsStateWithLifecycle()
    val stops by viewModel.stops.collectAsStateWithLifecycle()
    val weather by viewModel.weather.collectAsStateWithLifecycle()
    val departure by viewModel.departure.collectAsStateWithLifecycle()
    LaunchedEffect(stopPick) {
        stopPick ?: return@LaunchedEffect
        viewModel.applyStopPick(stopPick)
        onStopPickHandled()
    }

    PreviewPage(
        onStart = { onStartNav(viewModel.commitTrip()) }.takeIf { state is RoutePreviewState.Ready },
        map = {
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
                weatherStretches = (weather as? WeatherState.Ready)?.stretches.orEmpty(),
                underStatusBar = false, // the Column above already pads for the status bar
            )
        },
    ) {
        // First, and in every state: a stop that makes the route impossible must still be removable.
        if (stops.isNotEmpty() || state !is RoutePreviewState.Ready) {
            StopsCard(
                stops = stops,
                places = (state as? RoutePreviewState.Ready)?.stopPlaces.orEmpty(),
                // With a route on screen, the trip panel has the button.
                showAdd = state !is RoutePreviewState.Ready,
                canAdd = viewModel.canAddStop,
                onAdd = { onChooseStop(-1) },
                onChange = onChooseStop,
                onMove = { i, d -> viewModel.moveStop(i, d) },
                onRemove = { viewModel.removeStop(it) },
            )
            Spacer(Modifier.height(Space.s))
        }

        when (val s = state) {
            is RoutePreviewState.Locating -> LoadingCard(stringResource(R.string.route_locating))
            is RoutePreviewState.Loading -> LoadingCard(stringResource(R.string.route_calculating))
            is RoutePreviewState.Ready -> ReadyContent(
                state = s,
                onToggleFuelStop = { viewModel.toggleFuelStop() },
                onSelectAlternative = { viewModel.selectAlternative(it) },
                onToggleAvoidTolls = { viewModel.toggleAvoidTolls() },
                onToggleAllowGravel = { viewModel.toggleAllowGravel() },
                onSetMode = { viewModel.setMode(it) },
                onDownloadRegion = onDownloadRegion,
                onAddStop = { onChooseStop(-1) }.takeIf { viewModel.canAddStop },
                onRetryFuel = { viewModel.retryFuel() },
                onChangeFuelStop = { i, choice -> viewModel.changeFuelStop(i, choice) },
                onChooseBike = onChooseBike,
                departure = departure,
                showFuel = viewModel.showFuel,
                weather = if (!viewModel.showWeather) null else {
                    {
                        TripWeather(
                            weather = weather,
                            totalMeters = s.totalMeters,
                            departure = departure,
                            onDeparture = { viewModel.setDeparture(it) },
                            onRetry = { viewModel.retryWeather() },
                        )
                    }
                },
            )
            is RoutePreviewState.Error -> ErrorCard(s.message, onRetry = { viewModel.retry() })
            is RoutePreviewState.NoGraph -> NoGraphCard(onDownload = onDownloadRegion)
            is RoutePreviewState.RegionMissing -> RegionMissingCard(
                state = s,
                onDownload = onDownloadRegion,
                onRetry = { viewModel.retry() },
            )
        }
    }
}

/** Map on top, what there is to know below, and the start button always in sight. */
@Composable
internal fun PreviewPage(
    /** Null while there is no route to start. */
    onStart: (() -> Unit)?,
    map: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp),
        ) {
            map()
            // The map melts into the black page instead of ending in a hard edge.
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(Space.xxxl)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, DarkBackground))),
            )
            MapCredit(Modifier.align(Alignment.BottomEnd).padding(horizontal = Space.l, vertical = Space.xs))
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = Space.l)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(Space.xxs))
            content()
            Spacer(Modifier.height(Space.m))
        }
        // Outside the scroll, whatever the cards above take.
        if (onStart != null) {
            Button(
                onClick = onStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Space.l, vertical = Space.s)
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
internal fun StopsCard(
    stops: List<com.recon.dash.trip.TripStop>,
    /** Where each stop is on the route; empty until there is one. */
    places: List<StopPlace>,
    canAdd: Boolean,
    showAdd: Boolean,
    onAdd: () -> Unit,
    onChange: (Int) -> Unit,
    onMove: (index: Int, delta: Int) -> Unit,
    onRemove: (Int) -> Unit,
) = ProvideTextStyle(PreviewText) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        if (stops.isNotEmpty()) {
            Foldout(
                title = stringResource(R.string.route_stops_title),
                summary = places.firstOrNull()?.let { stringResource(R.string.route_stops_summary, stops.size, it.km) } ?: "${stops.size}",
                icon = { Icon(Icons.Rounded.Place, contentDescription = null, tint = TileBlue, modifier = it) },
            ) {
                stops.forEachIndexed { i, stop ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onChange(i) },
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
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stop.name.ifBlank { stringResource(R.string.nav_fuel_station) },
                                color = OnSurface,
                                fontSize = TextSize.body,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            places.getOrNull(i)?.let {
                                Text(stringResource(R.string.route_stop_place, it.km, it.time), color = OnSurfaceDim, fontSize = TextSize.caption)
                            }
                        }
                        // The road decides the order of the fuel stops; only the rider's own can be moved.
                        if (!stop.isFuel && stops.size > 1) {
                            IconButton(onClick = { onMove(i, -1) }, enabled = i > 0) {
                                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = stringResource(R.string.route_stop_move_up),
                                    tint = if (i > 0) OnSurface else OnSurfaceDim.copy(alpha = 0.3f))
                            }
                            IconButton(onClick = { onMove(i, 1) }, enabled = i < stops.lastIndex) {
                                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = stringResource(R.string.route_stop_move_down),
                                    tint = if (i < stops.lastIndex) OnSurface else OnSurfaceDim.copy(alpha = 0.3f))
                            }
                        }
                        IconButton(onClick = { onRemove(i) }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.route_stop_remove), tint = OnSurfaceDim)
                        }
                    }
                }
                if (!canAdd) {
                    Text(
                        stringResource(R.string.route_stop_limit, com.recon.dash.trip.TripStop.MAX_USER_STOPS),
                        color = OnSurfaceDim,
                        fontSize = TextSize.caption,
                    )
                }
            }
        }
        if (showAdd && canAdd) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.m))
                    .background(DarkSurface)
                    .clickable(onClick = onAdd)
                    .heightIn(min = 44.dp)
                    .padding(horizontal = Space.l),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Icon(Icons.Rounded.AddLocationAlt, contentDescription = null, tint = OnSurfaceDim, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.route_stop_add), color = OnSurface, fontSize = TextSize.small, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun LoadingCard(text: String) {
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
                    text = text,
                    color = OnSurface.copy(alpha = 0.6f),
                    fontSize = TextSize.body,
                )
            }
        }
    }
}

@Composable
internal fun ReadyContent(
    state: RoutePreviewState.Ready,
    onToggleFuelStop: () -> Unit,
    onSelectAlternative: (Int) -> Unit,
    onToggleAvoidTolls: () -> Unit,
    onSetMode: (com.recon.dash.dash.nav.RideMode) -> Unit,
    onToggleAllowGravel: () -> Unit = {},
    onDownloadRegion: () -> Unit = {},
    /** Null when no more stops fit. */
    onAddStop: (() -> Unit)? = null,
    onRetryFuel: () -> Unit = {},
    onChangeFuelStop: (index: Int, com.recon.dash.fuel.FuelChoice) -> Unit = { _, _ -> },
    onChooseBike: () -> Unit = {},
    /** Epoch ms; null, or a time already past, is now. */
    departure: Long? = null,
    showFuel: Boolean = true,
    /** Null when turned off in the settings. */
    weather: (@Composable () -> Unit)?,
) = ProvideTextStyle(PreviewText) {
    Column {
        // Where to and how long; the weather and the fuel fold out below.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.l))
                .background(DarkSurface)
                .padding(start = Space.l, end = Space.l, top = Space.ml),
        ) {
            Row {
                Text(
                    text = state.destinationName,
                    color = OnSurface,
                    fontSize = TextSize.title,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).alignByBaseline(),
                )
                Spacer(Modifier.width(Space.m))
                Text(
                    text = state.etaText,
                    color = OnSurface,
                    fontSize = TextSize.title,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.alignByBaseline(),
                )
            }
            Row {
                Text(state.distanceText, color = OnSurfaceDim, fontSize = TextSize.small, modifier = Modifier.weight(1f))
                Arrival(state.totalSeconds, departure)
            }
            if (state.tollWarning) {
                Text(stringResource(R.string.route_toll_warning), color = Warning, fontSize = TextSize.small, modifier = Modifier.padding(top = Space.xs))
            } else if (state.avoidTolls) {
                // Remembered from trip to trip, and its switch is out of sight at the end of the row.
                Text(stringResource(R.string.route_avoiding_tolls), color = OnSurfaceDim, fontSize = TextSize.small, modifier = Modifier.padding(top = Space.xs))
            }
            if (onAddStop != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onAddStop).heightIn(min = 44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                ) {
                    Icon(Icons.Rounded.AddLocationAlt, contentDescription = null, tint = OnSurfaceDim, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.route_stop_add), color = OnSurface, fontSize = TextSize.small, fontWeight = FontWeight.Medium)
                }
            } else {
                Spacer(Modifier.height(Space.ml))
            }
        }

        if (weather != null) {
            Spacer(Modifier.height(Space.s))
            weather()
        }
        if (showFuel) {
            Spacer(Modifier.height(Space.s))
            FuelFoldout(state, onToggleFuelStop, onRetryFuel, onChooseBike, onChangeFuelStop)
        }
        // Whenever this origin's region isn't installed, whether the route came from the online
        // fallback or a neighbouring region.
        if (state.downloadableRegionName != null) {
            Spacer(Modifier.height(Space.s))
            LinkRow(
                title = stringResource(R.string.route_offline_map),
                action = stringResource(R.string.route_offline_map_download),
                description = stringResource(R.string.route_download_named, state.downloadableRegionName),
                icon = { Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = GoldAccent, modifier = it) },
                onClick = onDownloadRegion,
            )
        }

        if (state.alternatives.size > 1) {
            Spacer(Modifier.height(Space.s))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Segments(state.alternatives, { it.isSelected }, { "${it.etaText}, ${it.distanceText}" }) {
                    onSelectAlternative(state.alternatives.indexOf(it))
                }
            }
        }

        // How to ride there; the picked one recomputes the route. Scrolls: they don't all fit.
        Spacer(Modifier.height(Space.s))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            // Tolls and gravel are independent of the mode, so outside its selector.
            Segments(com.recon.dash.dash.nav.RideMode.entries, { it == state.mode }, { it.displayName() }, onSetMode)
            Segments(listOf(Unit), { state.avoidTolls }, { stringResource(R.string.route_avoid_tolls) }) { onToggleAvoidTolls() }
            Segments(listOf(Unit), { state.allowGravel }, { stringResource(R.string.route_allow_gravel) }) { onToggleAllowGravel() }
        }

        if (state.maneuvers.isNotEmpty()) {
            var open by rememberSaveable { mutableStateOf(false) }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(Radius.s))
                    .clickable { open = !open }
                    .heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.route_directions), color = OnSurfaceDim, fontSize = TextSize.small, fontWeight = FontWeight.Medium)
                Icon(
                    if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null, tint = OnSurfaceDim, modifier = Modifier.size(18.dp),
                )
            }
            if (open) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    state.maneuvers.take(10).forEach { Text(it, color = OnSurface.copy(alpha = 0.75f), fontSize = TextSize.small) }
                    if (state.maneuvers.size > 10) {
                        Text(stringResource(R.string.route_more, state.maneuvers.size - 10), color = OnSurfaceDim, fontSize = TextSize.caption)
                    }
                }
            }
        }
    }
}

/** Tighter than Material's body text, which is spaced for reading paragraphs. */
private val PreviewText = TextStyle(letterSpacing = (-0.1).sp, lineHeight = 1.25.em)

/** One surface with the options inside it; the chosen one is raised. */
@Composable
private fun <T> Segments(options: List<T>, selected: (T) -> Boolean, label: @Composable (T) -> String, onPick: (T) -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(Radius.m))
            .background(DarkSurface)
            .padding(Space.xxs),
    ) {
        options.forEach { option ->
            val on = selected(option)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(Radius.s))
                    .background(if (on) Separator else Color.Transparent)
                    .selectable(on) { onPick(option) }
                    .height(32.dp)
                    .padding(horizontal = Space.m),
            ) {
                Text(
                    label(option),
                    color = if (on) OnSurface else OnSurfaceDim,
                    fontSize = TextSize.small,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
internal fun ToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bgColor = if (selected) GoldAccent.copy(alpha = 0.15f) else DarkSurfaceElevated
    val textColor = if (selected) GoldAccent else OnSurfaceDim

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(Radius.s))
            .background(bgColor)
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
