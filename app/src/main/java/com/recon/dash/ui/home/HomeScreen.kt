package com.recon.dash.ui.home

import com.recon.dash.ui.common.AppMessages
import com.recon.dash.ui.common.AppMessage
import android.content.Intent
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.recon.dash.ui.places.displayLabel
import com.recon.dash.ui.places.displayName
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.R
import com.recon.dash.dash.DashState
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.ui.map.MapCredit
import com.recon.dash.ui.map.MapViewComposable
import com.recon.dash.ui.theme.*
import com.recon.dash.util.LocationHelper

/**
 * Home: header (Waydash + dash link pill) → bike with its range → search → Casa / Oficina cards with offline ETA →
 * live mini-map that opens the full map → 4 compact secondary buttons → music mini-player.
 * Fits one screen; flat surfaces (no glow/colored shadows).
 */
@Composable
fun HomeScreen(
    onSearchTap: () -> Unit,
    onFavoriteTap: (FavoritePlace) -> Unit,
    onFavoriteSlotTap: (FavoriteSlot) -> Unit,
    onNavMapTap: () -> Unit = {},
    onSettingsTap: () -> Unit = {},
    onRidesTap: () -> Unit = {},
    onGarageTap: () -> Unit = {},
    onPlacesTap: () -> Unit = {},
    /** Continue a trip left under way when the app was closed. */
    onResumeTrip: (com.recon.dash.trip.SavedTrip) -> Unit = {},
    wifiOff: Boolean = false,
    onTurnWifiOn: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val nowPlaying by viewModel.nowPlaying.collectAsStateWithLifecycle()
    val musicApp by viewModel.musicAppPackage.collectAsStateWithLifecycle()
    val dashState by viewModel.dashState.collectAsStateWithLifecycle()
    val range by viewModel.range.collectAsStateWithLifecycle()
    val bikeImages by viewModel.bikeImages.collectAsStateWithLifecycle()
    val etas by viewModel.etaMinutes.collectAsStateWithLifecycle()
    val savedTrip by viewModel.savedTrip.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val here = remember { LocationHelper.getLastKnown(context) }

    LaunchedEffect(favorites, here) { viewModel.refreshEtas(here) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Space.l),
        ) {
            Spacer(Modifier.height(Space.m))
            HomeHeader(dashState, wifiOff, onTurnWifiOn)
            BikeHero(
                images = bikeImages,
                connected = dashState == DashState.READY || dashState == DashState.STREAMING,
                rangeKm = range?.km,
            )
            val discardedText = stringResource(R.string.home_trip_discarded)
            val undoText = stringResource(R.string.home_undo)
            savedTrip?.let { trip ->
                ResumeTripCard(
                    trip = trip,
                    onResume = { viewModel.resumeTrip()?.let(onResumeTrip) },
                    onDiscard = {
                        viewModel.discardTrip()?.let { gone ->
                            AppMessages.show(AppMessage(discardedText, undoText) { viewModel.restoreTrip(gone) })
                        }
                    },
                )
                Spacer(Modifier.height(Space.m))
            }
            SearchPill(onClick = onSearchTap)
            Spacer(Modifier.height(Space.l))

            Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                for ((slot, icon, color) in listOf(
                    Triple(FavoriteSlot.HOME, Icons.Rounded.Home, TileBlue),
                    Triple(FavoriteSlot.OFFICE, Icons.Rounded.Work, TileGreen),
                )) {
                    val place = favorites[slot]
                    val subtitle = when {
                        place == null -> stringResource(R.string.home_tap_to_choose)
                        etas[slot] == 0 -> stringResource(R.string.home_you_are_here)
                        etas[slot] != null -> stringResource(R.string.home_eta_away, formatMinutes(etas[slot]!!))
                        place.address.isNotBlank() -> place.address
                        else -> slot.displayLabel(place.name)
                    }
                    DestinationCard(
                        label = slot.displayName(),
                        subtitle = subtitle,
                        icon = icon,
                        color = color,
                        modifier = Modifier.weight(1f),
                        onClick = { place?.let(onFavoriteTap) ?: onFavoriteSlotTap(slot) },
                    )
                }
            }

            Spacer(Modifier.height(Space.m))
            MapCard(
                here = here,
                onClick = onNavMapTap,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            Spacer(Modifier.height(Space.l))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SecondaryButton(stringResource(R.string.home_rides), Icons.Rounded.Route, TileOrange, onRidesTap)
                SecondaryButton(stringResource(R.string.home_garage), Icons.Rounded.Build, OnSurfaceDim, onGarageTap)
                SecondaryButton(stringResource(R.string.home_places), Icons.Rounded.Bookmarks, TileTeal, onPlacesTap)
                SecondaryButton(stringResource(R.string.home_settings), Icons.Rounded.Settings, OnSurfaceDim, onSettingsTap)
            }
            Spacer(Modifier.height(Space.l))
        }

        // Persistent mini-player
        val np = nowPlaying
        if (np != null && np.isPlaying) {
            MiniPlayer(
                title = np.title,
                artist = np.artist,
                onTap = { launchMusicApp(context, musicApp) },
            )
        }
    }
}

private fun formatMinutes(min: Int): String =
    if (min < 60) "$min min" else "${min / 60} h ${"%02d".format(min % 60)}"

@Composable
private fun HomeHeader(dashState: DashState, wifiOff: Boolean, onTurnWifiOn: () -> Unit) {
    val heldByOtherApp by com.recon.dash.dash.DashConnectionState.heldByOtherApp.collectAsStateWithLifecycle()
    val notAnswering by com.recon.dash.dash.DashConnectionState.notAnswering.collectAsStateWithLifecycle()
    val connected = dashState == DashState.READY || dashState == DashState.STREAMING
    val connecting = dashState == DashState.CONNECTING || dashState == DashState.AUTHENTICATING
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_brand_arrow),
            contentDescription = null,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(Space.s))
        Text(
            text = stringResource(R.string.app_name),
            color = OnSurface,
            fontSize = TextSize.headline,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(DarkSurface)
                .clickable(enabled = wifiOff, onClick = onTurnWifiOn)
                .padding(horizontal = Space.m, vertical = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (connected || connecting) GoldAccent else OnSurfaceDim),
            )
            Text(
                text = when {
                    wifiOff -> stringResource(R.string.home_wifi_off)
                    connected -> stringResource(R.string.home_dash_connected)
                    notAnswering -> stringResource(R.string.home_dash_not_answering)
                    connecting -> stringResource(R.string.home_connecting)
                    heldByOtherApp -> stringResource(R.string.home_close_official_app)
                    else -> stringResource(R.string.home_dash_disconnected)
                },
                color = if (connected) OnSurface else OnSurfaceDim,
                fontSize = TextSize.small,
            )
        }
    }
}

/** The bike on black: grey with its light off until the dash connects, then in colour with the light on. */
@Composable
private fun BikeHero(
    images: Pair<android.graphics.Bitmap, android.graphics.Bitmap?>?,
    connected: Boolean,
    rangeKm: Int?,
) {
    val on by animateFloatAsState(if (connected) 1f else 0f, tween(900), label = "bikeLight")
    // Range on the left, the bike beside it: on a narrow phone the bike shrinks instead of overlapping.
    Row(Modifier.fillMaxWidth().height(158.dp)) {
        if (rangeKm != null) {
            Column(Modifier.padding(top = Space.ml, end = Space.s)) {
                Text("$rangeKm km", color = OnSurface, fontSize = TextSize.hero, fontWeight = FontWeight.SemiBold)
                // With the bike off this is the last value the dash sent.
                Text(
                    stringResource(if (connected) R.string.home_range else R.string.home_last_range),
                    color = OnSurfaceDim,
                    fontSize = TextSize.small,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
            val bikeModifier = Modifier.fillMaxSize()
            val (bike, light) = images ?: (null to null)
            val bikeBitmap = remember(bike) { bike?.asImageBitmap() }
            val lightBitmap = remember(light) { light?.asImageBitmap() }
            if (bikeBitmap != null) {
                Image(
                    bitmap = bikeBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterEnd,
                    alpha = 0.6f + 0.4f * on,
                    colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(on) }),
                    modifier = bikeModifier,
                )
            }
            if (lightBitmap != null) {
                Image(
                    bitmap = lightBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterEnd,
                    alpha = on,
                    modifier = bikeModifier,
                )
            }
        }
    }
}

@Composable
private fun pressScale(source: MutableInteractionSource, pressed: Float): Float {
    val isPressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (isPressed) pressed else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessHigh),
        label = "pressScale",
    )
    return scale
}

@Composable
private fun SearchPill(onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .scale(pressScale(source, 0.97f))
            .clip(RoundedCornerShape(Radius.l))
            .background(Color.White.copy(alpha = 0.08f))
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = Space.l),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Icon(Icons.Outlined.Search, null, tint = OnSurfaceDim, modifier = Modifier.size(20.dp))
        Text(stringResource(R.string.home_search_destination), color = OnSurfaceDim, fontSize = TextSize.button)
    }
}

@Composable
private fun DestinationCard(
    label: String,
    subtitle: String,
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .heightIn(min = 104.dp)
            .scale(pressScale(source, 0.95f))
            .clip(RoundedCornerShape(Radius.tile))
            .background(Brush.verticalGradient(listOf(color, color.copy(alpha = 0.78f))))
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(Space.l),
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
        Spacer(Modifier.height(Space.sm))
        Text(label, color = Color.White, fontSize = TextSize.button, fontWeight = FontWeight.SemiBold)
        Text(
            subtitle,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = TextSize.small,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MapCard(
    here: com.recon.dash.dash.nav.GeoPoint?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(Radius.tile))
            .background(DarkSurface),
    ) {
        if (here != null) {
            // Live offline map (PMTiles) centred on the rider; a preview only — no gestures.
            MapViewComposable(
                modifier = Modifier.fillMaxSize(),
                centerLat = here.lat,
                centerLng = here.lng,
                zoom = 14.0,
                riderLocation = here,
                onMapReady = { map ->
                    map.uiSettings.setAllGesturesEnabled(false)
                    map.uiSettings.isCompassEnabled = false
                },
            )
        }
        // Transparent layer on top so the whole card opens the full map.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.55f to Color.Transparent,
                        1f to DarkBackground.copy(alpha = 0.75f),
                    )
                )
                .clickable(onClick = onClick),
        )
        // Not at the bottom, which the "open map" label takes.
        if (here != null) {
            MapCredit(Modifier.align(Alignment.TopEnd).padding(Space.m), link = false)
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(Space.ml),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(GoldAccent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Navigation, null, tint = GoldAccent, modifier = Modifier.size(22.dp))
            }
            Text(stringResource(R.string.home_open_map), color = OnSurface, fontSize = TextSize.button, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SecondaryButton(label: String, icon: ImageVector, tint: Color, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .scale(pressScale(source, 0.92f))
            .clickable(interactionSource = source, indication = null, onClick = onClick),
    ) {
        Box(
            Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(Radius.tile))
                .background(DarkSurface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(Space.xs))
        Text(label, color = OnSurface, fontSize = TextSize.caption)
    }
}

private fun launchMusicApp(context: android.content.Context, preferredPackage: String) {
    if (preferredPackage.isNotBlank()) {
        val intent = context.packageManager.getLaunchIntentForPackage(preferredPackage)
        if (intent != null) {
            context.startActivity(intent)
            return
        }
    }
    val fallbackApps = listOf(
        "com.spotify.music",
        "com.google.android.apps.youtube.music",
        "com.amazon.mp3",
    )
    for (pkg in fallbackApps) {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            context.startActivity(intent)
            return
        }
    }
    val fallback = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_APP_MUSIC)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK
    }
    runCatching { context.startActivity(fallback) }
}

@Composable
private fun MiniPlayer(
    title: String,
    artist: String,
    onTap: () -> Unit,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "miniPlayer")
    val barPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "bar",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(DarkSurfaceElevated)
            .clickable(onClick = onTap)
            .padding(horizontal = Space.xl, vertical = Space.ml),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.ml),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.tiny),
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.height(20.dp),
        ) {
            val heights = listOf(barPhase, 1f - barPhase * 0.5f, barPhase * 0.7f)
            heights.forEach { h ->
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight(h.coerceIn(0.2f, 1f))
                        .clip(RoundedCornerShape(Radius.hairline))
                        .background(GoldAccent),
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = OnSurface,
                fontSize = TextSize.body,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = artist,
                color = OnSurfaceDim,
                fontSize = TextSize.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = OnSurface,
            modifier = Modifier.size(28.dp),
        )
    }
}

/** "Continue trip to …": the trip the app was closed in the middle of, with its stops still ahead. */
@Composable
private fun ResumeTripCard(trip: com.recon.dash.trip.SavedTrip, onResume: () -> Unit, onDiscard: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.l))
            .background(GoldAccent.copy(alpha = 0.12f))
            .clickable(onClick = onResume)
            .padding(start = Space.l, top = Space.sm, bottom = Space.sm, end = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Navigation, contentDescription = null, tint = GoldAccent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(Space.m))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.home_resume_trip, trip.destName),
                color = GoldAccent,
                fontSize = TextSize.body,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (trip.stops.isEmpty()) stringResource(R.string.home_resume_no_stops)
                       else pluralStringResource(R.plurals.home_resume_stops, trip.stops.size, trip.stops.size),
                color = OnSurfaceDim,
                fontSize = TextSize.small,
            )
        }
        IconButton(onClick = onDiscard) {
            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.home_resume_discard), tint = OnSurfaceDim)
        }
    }
}
