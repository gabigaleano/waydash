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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.dash.NavSessionManager.CameraAlert
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.ui.common.AppButton
import com.recon.dash.ui.common.ButtonKind
import com.recon.dash.ui.map.MapCredit
import com.recon.dash.ui.map.MapViewComposable
import com.recon.dash.ui.map.NumberedPlace
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.Warning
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
import com.recon.dash.ui.theme.RouteBlue
import com.recon.dash.ui.theme.Separator
import kotlinx.coroutines.delay

/** The question in the trip bar goes away by itself after this: the rider may have tapped it by accident. */
private const val ASK_END_MS = 8_000L
/** The turn card and what is above it, left clear when the map is fitted under them. */
private val CARDS_HEIGHT = 130.dp

@Composable
fun ActiveNavScreen(
    onStop: () -> Unit,
    /** Arrived and finished with: away from the trip and its preview. */
    onDone: () -> Unit = onStop,
    onOpenRide: (rideId: String) -> Unit = {},
    /** A stop chosen in search or on the map (see decodeStopPick), until [onStopPickHandled]. */
    stopPick: String? = null,
    onStopPickHandled: () -> Unit = {},
    onSearchStop: () -> Unit = {},
    onPickStopOnMap: () -> Unit = {},
    onAutoCast: () -> Unit = {},
    wifiOff: Boolean = false,
    onTurnWifiOn: () -> Unit = {},
    viewModel: ActiveNavViewModel = hiltViewModel(),
) {
    // Auto-cast to the dash once when the trip starts (RE-app behavior: start nav = show map on the
    // dash). Not again each time the rider comes back from search: they may have disconnected it.
    LaunchedEffect(Unit) { if (viewModel.takeAutoCast()) onAutoCast() }
    LaunchedEffect(stopPick) {
        stopPick ?: return@LaunchedEffect
        viewModel.onStopPicked(stopPick)
        onStopPickHandled()
    }

    // This root reads no per-fix state: the map, the cards and the trip bar each read their own,
    // so a GPS fix recomposes only what it changes (it used to recompose the whole screen).
    val arrival by viewModel.arrival.collectAsStateWithLifecycle()
    val panel by viewModel.stopPanel.collectAsStateWithLifecycle()

    // The way out is taken once: a second tap would close the screen underneath too.
    var left by remember { mutableStateOf(false) }
    val leave = { to: () -> Unit ->
        if (!left) {
            left = true
            viewModel.onEndTapped()
            to()
        }
    }
    // Neither the button nor back ends the trip by accident: the trip bar asks first.
    var asking by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(asking) {
        if (asking) {
            delay(ASK_END_MS)
            asking = false
        }
    }
    androidx.activity.compose.BackHandler {
        when {
            // Nothing to lose any more.
            viewModel.navState.value.arrived -> leave(onDone)
            viewModel.panelBack() -> {}
            else -> asking = !asking
        }
    }

    /** What the panel at the bottom takes from the map. */
    var covered by remember { mutableStateOf(0.dp) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground),
    ) {
        NavMapLayer(viewModel, arrival, panel, covered)
        val reached = arrival
        val open = panel
        if (reached == null) {
            NavCards(viewModel, wifiOff, onTurnWifiOn, onReconnect = onAutoCast, room = if (open == null) 2 else 1)
        }
        when {
            reached != null -> OverMap({ covered = it }) {
                val saved by viewModel.rideSaved.collectAsStateWithLifecycle()
                ArrivalPanel(
                    viewModel.destinationName, reached.summary, saved,
                    onOpenRide = { id -> leave { onOpenRide(id.toString()) } },
                    onDone = { leave(onDone) },
                )
            }
            open != null -> OverMap({ covered = it }) { StopPanelLayer(viewModel, open, onSearchStop, onPickStopOnMap) }
            else -> TripLayer(viewModel, asking, onAsk = { asking = it }, onEnd = { leave(onStop) })
        }
    }
}

/** A panel at the bottom edge with the map's credit on top of it. [onHeight]: how much of the map it covers. */
@Composable
private fun BoxScope.OverMap(onHeight: (Dp) -> Unit, panel: @Composable () -> Unit) {
    val density = LocalDensity.current
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
        MapCredit(Modifier.align(Alignment.End).padding(horizontal = Space.l, vertical = Space.s), link = false)
        Box(Modifier.onSizeChanged { onHeight(with(density) { it.height.toDp() }) }) { panel() }
    }
}

@Composable
private fun StopPanelLayer(viewModel: ActiveNavViewModel, panel: StopPanel, onSearch: () -> Unit, onMap: () -> Unit) {
    val fuel by viewModel.fuelAhead.collectAsStateWithLifecycle()
    val stops by viewModel.stopsAhead.collectAsStateWithLifecycle()
    val places by viewModel.savedPlaces.collectAsStateWithLifecycle()
    val busy by viewModel.changingStops.collectAsStateWithLifecycle()
    val navState by viewModel.navState.collectAsStateWithLifecycle()
    StopPanelView(
        panel, fuel, stops, places, navState.destinationName, navState.arrivalText, busy,
        StopPanelActions(
            onClose = viewModel::closePanel,
            onBack = { viewModel.panelBack() },
            onOpen = viewModel::openPanel,
            onFuel = viewModel::chooseFuel,
            onSearch = onSearch,
            onMap = onMap,
            onPlace = { viewModel.chooseStop(it) },
            onAccept = viewModel::acceptStop,
            onRemove = viewModel::removeStop,
        ),
    )
}

/** The line and split last given to the map while it followed the rider. */
private class FollowedLine(var points: List<GeoPoint> = emptyList(), var fraction: Float = 0f)

/** The map, recomposed by the rider's moves only. */
@Composable
private fun NavMapLayer(viewModel: ActiveNavViewModel, arrival: Arrival?, panel: StopPanel?, covered: Dp) {
    val riderPosition by viewModel.riderPosition.collectAsStateWithLifecycle()
    val riderBearing by viewModel.riderBearing.collectAsStateWithLifecycle()
    val routeGeometry by viewModel.routeGeometry.collectAsStateWithLifecycle()
    val traveledFraction by viewModel.traveledFraction.collectAsStateWithLifecycle()
    val fuelPins by viewModel.fuelPins.collectAsStateWithLifecycle()
    val stopPins by viewModel.stops.collectAsStateWithLifecycle()
    val cameraPins by viewModel.cameraPins.collectAsStateWithLifecycle()
    val fuelAhead by viewModel.fuelAhead.collectAsStateWithLifecycle()
    // Only where the map opens: from then on it follows the rider.
    val opensAt = remember { riderPosition ?: viewModel.destination }

    // The camera follows the rider until there is something to see whole: the places in the panel, or
    // the way ridden. Not before the map is ready, as it decides then how the route is drawn.
    var ready by remember { mutableStateOf(false) }
    val following = !ready || (arrival == null && panel == null)
    // Without following, a new route would be drawn as another line that stays there for good: it
    // waits until the panel is closed.
    val line = remember { FollowedLine() }
    if (following) {
        line.points = routeGeometry
        line.fraction = traveledFraction
    }

    val places = when (panel) {
        StopPanel.Pick -> fuelAhead.orEmpty().mapIndexed { i, f -> NumberedPlace(i + 1, f.station.location) }
        is StopPanel.Confirm -> listOf(NumberedPlace(panel.number, panel.stop.location))
        else -> emptyList()
    }.takeIf { arrival == null }.orEmpty()
    val ridden = arrival?.track?.takeIf { ready && it.size >= 2 }.orEmpty()
    // Fitted when what is to be seen changes, and not at each move of the rider.
    val toSee = remember(following, arrival, places, stopPins.takeIf { panel == StopPanel.Trip }) {
        when {
            following -> emptyList()
            arrival != null -> arrival.track + listOfNotNull(riderPosition, viewModel.destination)
            panel == StopPanel.Trip -> listOfNotNull(riderPosition) + stopPins.map { it.location }
            else -> listOfNotNull(riderPosition) + places.map { it.location }
        }
    }
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    MapViewComposable(
        modifier = Modifier.fillMaxSize(),
        centerLat = opensAt.lat,
        centerLng = opensAt.lng,
        zoom = 12.0,
        routeGeometry = if (ridden.isEmpty()) line.points else emptyList(),
        traveledFraction = line.fraction,
        followRider = following,
        compassTop = 4.dp,   // beside the dash badge, above the turn card
        destination = viewModel.destination,
        fuelStops = fuelPins,
        stops = stopPins,
        cameras = if (arrival == null) cameraPins else emptyList(),
        riderLocation = riderPosition,
        riderBearing = riderBearing,
        onMapReady = { ready = true },
        rideTrack = ridden,
        rideTrackColor = RouteBlue,
        places = places,
        selectedPlace = (panel as? StopPanel.Confirm)?.number,
        onPlaceTap = { number -> if (viewModel.stopPanel.value == StopPanel.Pick) viewModel.chooseFuel(number) },
        fitPoints = toSee,
        fitTop = if (arrival == null) statusBar + CARDS_HEIGHT else statusBar,
        fitBottom = covered,
    )
}

/** The turn and what the rider should know, at the top; they change with the nav state (about once a second). */
@Composable
private fun BoxScope.NavCards(
    viewModel: ActiveNavViewModel,
    wifiOff: Boolean,
    onTurnWifiOn: () -> Unit,
    onReconnect: () -> Unit,
    /** How many notices fit. */
    room: Int,
) {
    val navState by viewModel.navState.collectAsStateWithLifecycle()
    val dashState by viewModel.dashStatus.collectAsStateWithLifecycle()
    val fuelCard by viewModel.fuelCard.collectAsStateWithLifecycle()
    val stops by viewModel.stops.collectAsStateWithLifecycle()
    val trouble by viewModel.routeTrouble.collectAsStateWithLifecycle()
    val gps by viewModel.gps.collectAsStateWithLifecycle()
    val dashLost by viewModel.dashLost.collectAsStateWithLifecycle()
    val notAnswering by com.recon.dash.dash.DashConnectionState.notAnswering.collectAsStateWithLifecycle()
    val heldByOtherApp by com.recon.dash.dash.DashConnectionState.heldByOtherApp.collectAsStateWithLifecycle()
    val dashUp = dashState == "Streaming"
    val notices = noticesToShow(
        trouble, gps, wifiOff, dashBusy = heldByOtherApp && !dashUp, dashSilent = notAnswering,
        dashLost = dashLost, batterySaver = navState.batterySaverOn, room = room,
    )
    Column(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(Space.l),
        verticalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        // Its place is kept when a notice already tells about the dash: the turn card must not jump.
        Box(Modifier.alpha(if (notices.any { it.isDash }) 0f else 1f)) { DashStatusBadge(dashUp) }

        TurnCard(navState, onStops = { viewModel.openPanel(StopPanel.Trip) }) { CameraLine(viewModel) }

        notices.forEach { NavNoticeBar(it, stops.isNotEmpty(), viewModel::retryRoute, onTurnWifiOn, onReconnect) }

        // The stop already added is on the turn card.
        fuelCard?.takeIf { room > 1 && !it.isStop }?.let { FuelRow(it, onAdd = viewModel::addFuelStop) }
    }
}

/** At the bottom while riding: the speed, the way to add a stop, and the trip bar. */
@Composable
private fun BoxScope.TripLayer(viewModel: ActiveNavViewModel, asking: Boolean, onAsk: (Boolean) -> Unit, onEnd: () -> Unit) {
    val navState by viewModel.navState.collectAsStateWithLifecycle()
    val routeGeometry by viewModel.routeGeometry.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(Space.l),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
            SpeedRow(viewModel, navState.currentSpeedKmh, Modifier)
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Space.s)) {
                MapCredit(link = false)
                // Without a route there is nothing to add it to.
                if (routeGeometry.isNotEmpty()) AddStopPill { viewModel.openPanel(StopPanel.Pick) }
            }
        }
        TripBar(navState, asking, onKeep = { onAsk(false) }, onConfirmEnd = onEnd) { onAsk(true) }
    }
}

@Composable
internal fun AddStopPill(onClick: () -> Unit) {
    val shape = RoundedCornerShape(Radius.pill)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(DarkSurface.copy(alpha = 0.95f))
            .border(1.dp, Separator, shape)
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(start = Space.l, end = Space.xl),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        Icon(Icons.Rounded.Add, contentDescription = null, tint = GoldAccent, modifier = Modifier.size(22.dp))
        Text(stringResource(R.string.nav_stop_pill), color = GoldAccent, fontSize = TextSize.button, fontWeight = FontWeight.SemiBold)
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

/**
 * Time and distance left, the hour of arrival, and the way out. [asking]: that way was taken, and the
 * bar asks whether it is meant, so the next turn stays in sight.
 */
@Composable
internal fun TripBar(
    navState: NavDisplayState, asking: Boolean = false, onKeep: () -> Unit = {}, onConfirmEnd: () -> Unit = {}, onEnd: () -> Unit,
) {
    if (asking) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.l))
                .background(DarkSurface.copy(alpha = 0.95f))
                .padding(Space.l),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            Text(stringResource(R.string.nav_end_ask), color = OnSurface, fontSize = TextSize.button, fontWeight = FontWeight.SemiBold)
            // "Keep going" where the button was: tapping twice does no harm.
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                AppButton(stringResource(R.string.nav_end_yes), onConfirmEnd, Modifier.weight(1f), ButtonKind.DANGER)
                AppButton(stringResource(R.string.nav_end_keep), onKeep, Modifier.weight(1f))
            }
        }
        return
    }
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
internal fun TurnCard(
    navState: NavDisplayState,
    /** The line with the next stop opens the list of them. */
    onStops: (() -> Unit)? = null,
    camera: @Composable () -> Unit = {},
) {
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
            Row(
                modifier = Modifier.fillMaxWidth().background(DarkSurfaceElevated)
                    .then(if (onStops != null) Modifier.clickable(onClick = onStops).heightIn(min = 48.dp) else Modifier)
                    .padding(horizontal = Space.l, vertical = Space.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.nav_next_stop, it),
                    color = com.recon.dash.ui.theme.TileTeal, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (onStops != null) Icon(
                    Icons.Rounded.ChevronRight, contentDescription = stringResource(R.string.nav_trip_see),
                    tint = com.recon.dash.ui.theme.TileTeal, modifier = Modifier.size(22.dp),
                )
            }
        }
        camera()
    }
}

@Composable
private fun FuelRow(card: FuelCard, onAdd: (com.recon.dash.fuel.FuelStation) -> Unit) {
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
            TextButton(onClick = { onAdd(station) }) {
                Text(stringResource(R.string.nav_fuel_add_stop), color = GoldAccent, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold)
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
private fun DashStatusBadge(isConnected: Boolean) {
    val color = if (isConnected) Success else OnSurface.copy(alpha = 0.4f)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(Radius.xs))
            .background(DarkSurface.copy(alpha = 0.9f))
            .padding(horizontal = Space.sm, vertical = Space.xxs),
    ) {
        Text(
            text = stringResource(if (isConnected) R.string.nav_dash_connected else R.string.nav_dash_not_connected),
            color = color,
            fontSize = TextSize.caption,
            fontWeight = FontWeight.Medium,
        )
    }
}
