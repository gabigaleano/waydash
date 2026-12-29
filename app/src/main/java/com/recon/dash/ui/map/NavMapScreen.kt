package com.recon.dash.ui.map

import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Radius
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.search.SearchResult
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.recon.dash.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.util.LocationHelper

/**
 * Full-screen interactive map with a floating search bar (Google-Maps-style). The map is free-pan
 * (no rider-follow); tapping the search bar opens the existing search flow, which routes into
 * route-preview → active nav. Long-press anywhere drops a pin; its card offers "Go".
 */
@Composable
fun NavMapScreen(
    onSearchTap: () -> Unit,
    onBack: () -> Unit,
    onGoTo: (SearchResult) -> Unit = {},
) {
    val context = LocalContext.current
    // Center on the rider's last-known location if we have one, else Buenos Aires.
    val here = remember { LocationHelper.getLastKnown(context) }
    val centerLat = here?.lat ?: -34.6037
    val centerLng = here?.lng ?: -58.3816
    val myLocation = here?.let { GeoPoint(it.lat, it.lng) }
    val scope = rememberCoroutineScope()
    val lookup = remember { PlaceLookup(scope) }
    val place by lookup.place.collectAsStateWithLifecycle()
    val loading by lookup.loading.collectAsStateWithLifecycle()
    var pin by remember { mutableStateOf<GeoPoint?>(null) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }

    Box(modifier = Modifier.fillMaxSize()) {
        MapViewComposable(
            modifier = Modifier.fillMaxSize(),
            centerLat = centerLat,
            centerLng = centerLng,
            zoom = if (here != null) 15.0 else 11.0,
            followRider = false,
            compassTop = 80.dp,   // below the search bar
            riderLocation = myLocation,   // show a marker at the rider, but don't follow
            onMapReady = { map = it },
            pickedPoint = pin,
            onLongPress = { p ->
                pin = p
                lookup.lookup(p)
            },
        )

        // Floating search bar at the top — tap to open search.
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = Space.l, vertical = Space.m)
                .clip(RoundedCornerShape(Radius.pill))
                .background(DarkSurface)
                .clickable { onSearchTap() }
                .padding(horizontal = Space.l, vertical = Space.ml),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Rounded.ArrowBack, stringResource(R.string.common_back), tint = OnSurface.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(Space.m))
            Icon(Icons.Rounded.Search, null, tint = GoldAccent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Space.sm))
            Text(stringResource(R.string.map_where_to), color = OnSurface.copy(alpha = 0.6f), fontSize = TextSize.bodyLarge, fontWeight = FontWeight.Medium)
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
                    RecenterButton {
                        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(myLocation.lat, myLocation.lng), 15.0))
                    }
                }
            }
            if (pin != null) {
                Spacer(Modifier.height(Space.m))
                PickedPlaceCard(
                    place = place,
                    loading = loading,
                    actionLabel = stringResource(R.string.map_go),
                    onAction = { place?.let(onGoTo) },
                    onClose = { pin = null; lookup.clear() },
                )
            } else {
                Spacer(Modifier.height(Space.m))
                Text(
                    stringResource(R.string.map_long_press_hint),
                    color = OnSurface.copy(alpha = 0.75f), fontSize = TextSize.caption,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                        .clip(RoundedCornerShape(Radius.m)).background(DarkSurface.copy(alpha = 0.85f))
                        .padding(horizontal = Space.m, vertical = Space.xs),
                )
            }
        }
    }
}
