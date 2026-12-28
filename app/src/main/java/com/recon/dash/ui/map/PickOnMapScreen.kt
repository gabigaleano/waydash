package com.recon.dash.ui.map

import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Radius
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.recon.dash.R
import com.recon.dash.ui.places.displayName
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.FavoriteRepository
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.search.PhotonClient
import com.recon.dash.search.RecentSearchStore
import com.recon.dash.search.SearchResult
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.PinRed
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import com.recon.dash.util.LocationHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import javax.inject.Inject

/** Looks up a name for a picked point; the latest request wins. Shared by both map-pick screens. */
class PlaceLookup(private val scope: kotlinx.coroutines.CoroutineScope) {
    private val _place = MutableStateFlow<SearchResult?>(null)
    val place = _place.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading = _loading.asStateFlow()
    private var job: Job? = null

    fun lookup(p: GeoPoint, debounceMs: Long = 0) {
        job?.cancel()
        _place.value = PhotonClient.droppedPin(p.lat, p.lng)
        _loading.value = true
        job = scope.launch {
            if (debounceMs > 0) delay(debounceMs)
            _place.value = PhotonClient.reverseGeocode(p.lat, p.lng)
            _loading.value = false
        }
    }

    fun clear() {
        job?.cancel()
        _place.value = null
        _loading.value = false
    }
}

@HiltViewModel
class PickOnMapViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val favoriteRepo: FavoriteRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    val saveToSlot: FavoriteSlot? = savedStateHandle.get<String>("saveSlot")
        ?.let { runCatching { FavoriteSlot.valueOf(it) }.getOrNull() }

    private val relocate: Boolean = savedStateHandle.get<Boolean>("relocate") ?: false

    /** Marking the place of a stop on the trip; null otherwise. */
    val stopIndex: Int? = savedStateHandle.get<Int>("stopIndex")?.takeIf { it >= -1 }

    val lookup = PlaceLookup(viewModelScope)

    /** Save to the favorite slot (save mode) or record as a recent search; returns the place. */
    fun confirm(onDone: (SearchResult) -> Unit) {
        val place = lookup.place.value ?: return
        val slot = saveToSlot
        if (slot == null) {
            RecentSearchStore(context).add(place)
            onDone(place)
            return
        }
        viewModelScope.launch {
            favoriteRepo.saveLocation(slot, place, relocate)
            onDone(place)
        }
    }
}

/**
 * "Choose on map": a fixed pin in the centre of the screen; pan/zoom the map under it and confirm.
 * For when the address isn't known. In save mode (Home / Office …) it saves the favorite instead.
 */
@Composable
fun PickOnMapScreen(
    onPicked: (SearchResult, saved: Boolean) -> Unit,
    onBack: () -> Unit,
    viewModel: PickOnMapViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val here = remember { LocationHelper.getLastKnown(context) }
    val myLocation = here?.let { GeoPoint(it.lat, it.lng) }
    val place by viewModel.lookup.place.collectAsStateWithLifecycle()
    val loading by viewModel.lookup.loading.collectAsStateWithLifecycle()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    val saveSlot = viewModel.saveToSlot

    Box(Modifier.fillMaxSize().background(DarkBackground)) {
        MapViewComposable(
            modifier = Modifier.fillMaxSize(),
            centerLat = here?.lat ?: -34.6037,
            centerLng = here?.lng ?: -58.3816,
            zoom = if (here != null) 16.0 else 11.0,
            riderLocation = myLocation,
            onMapReady = { m ->
                map = m
                m.cameraPosition.target?.let { viewModel.lookup.lookup(GeoPoint(it.latitude, it.longitude)) }
            },
            onCameraIdle = { viewModel.lookup.lookup(it, debounceMs = 150) },
        )

        // Fixed centre pin: the icon's tip sits on the exact centre of the map.
        Icon(
            imageVector = Icons.Rounded.Place,
            contentDescription = null,
            tint = PinRed,
            modifier = Modifier.align(Alignment.Center).offset(y = (-22).dp).size(48.dp),
        )
        Box(
            Modifier.align(Alignment.Center).size(6.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f))
        )

        // Top bar: back + hint.
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = Space.l, vertical = Space.m)
                .clip(RoundedCornerShape(Radius.pill))
                .background(DarkSurface)
                .padding(horizontal = Space.m, vertical = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.ArrowBack, stringResource(R.string.common_back), tint = OnSurface.copy(alpha = 0.8f), modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(Space.s))
            Text(
                text = when {
                    saveSlot != null -> stringResource(R.string.map_move_to_set, saveSlot.displayName())
                    viewModel.stopIndex != null -> stringResource(R.string.map_move_to_place_stop)
                    else -> stringResource(R.string.map_move_to_place_pin)
                },
                color = OnSurface.copy(alpha = 0.75f), fontSize = TextSize.body, fontWeight = FontWeight.Medium,
            )
        }

        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(Space.l),
            horizontalAlignment = Alignment.End,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                MapCredit()
                if (myLocation != null) {
                    RecenterButton { map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(myLocation.lat, myLocation.lng), 16.0)) }
                }
            }
            Spacer(Modifier.height(Space.m))
            PickedPlaceCard(
                place = place,
                loading = loading,
                actionLabel = stringResource(when {
                    saveSlot != null -> R.string.common_save
                    viewModel.stopIndex != null -> R.string.map_use_as_stop
                    else -> R.string.map_go
                }),
                onAction = { viewModel.confirm { onPicked(it, saveSlot != null) } },
                onClose = null,
            )
        }
    }
}

@Composable
internal fun RecenterButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(48.dp).clip(CircleShape).background(DarkSurface).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.MyLocation, stringResource(R.string.map_my_location), tint = GoldAccent, modifier = Modifier.size(24.dp))
    }
}

/** Bottom card for a picked point: name + area (or coordinates) and one action button. */
@Composable
internal fun PickedPlaceCard(
    place: SearchResult?,
    loading: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    onClose: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.tile))
            .background(DarkSurface)
            .padding(start = Space.l, end = Space.m, top = Space.ml, bottom = Space.ml),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = when {
                    place == null -> "…"
                    loading && place.type == "pin" -> stringResource(R.string.map_looking_up)
                    else -> place.name
                },
                color = OnSurface, fontSize = TextSize.button, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val sub = place?.address?.let { com.recon.dash.search.AreaFormat.forList(it) }.orEmpty()
            if (sub.isNotBlank()) {
                Text(sub, color = OnSurfaceDim, fontSize = TextSize.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(Space.m))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(Radius.m))
                .background(if (place != null) GoldAccent else GoldAccent.copy(alpha = 0.4f))
                .clickable(enabled = place != null, onClick = onAction)
                .padding(horizontal = Space.xl, vertical = Space.sm),
        ) {
            Text(actionLabel, color = DarkBackground, fontSize = TextSize.bodyLarge, fontWeight = FontWeight.Bold)
        }
        if (onClose != null) {
            IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Close, stringResource(R.string.map_clear_pin), tint = OnSurfaceDim, modifier = Modifier.size(20.dp))
            }
        }
    }
}
