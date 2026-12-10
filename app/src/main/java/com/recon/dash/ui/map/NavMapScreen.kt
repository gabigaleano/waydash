package com.recon.dash.ui.map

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
    dashViewModel: com.recon.dash.ui.DashViewModel? = null,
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
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(DarkSurface)
                .clickable { onSearchTap() }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Rounded.ArrowBack, "Back", tint = OnSurface.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Icon(Icons.Rounded.Search, null, tint = GoldAccent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text("Where to?", color = OnSurface.copy(alpha = 0.6f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }

        // What the dash shows when navigating: the moving map, or just the turn arrows.
        dashViewModel?.let { dvm ->
            val dashMode by dvm.mode.collectAsStateWithLifecycle()
            val dashState by dvm.connectionState.collectAsStateWithLifecycle()
            val locked = dashState != com.recon.dash.dash.DashState.IDLE && dashState != com.recon.dash.dash.DashState.ERROR
            com.recon.dash.ui.DashModeSwitch(
                mode = dashMode,
                locked = locked,
                onSelect = { dvm.setMode(it) },
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 16.dp, top = 80.dp),
            )
        }

        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(16.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (myLocation != null) {
                RecenterButton {
                    map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(myLocation.lat, myLocation.lng), 15.0))
                }
            }
            if (pin != null) {
                Spacer(Modifier.height(12.dp))
                PickedPlaceCard(
                    place = place,
                    loading = loading,
                    actionLabel = "Go",
                    onAction = { place?.let(onGoTo) },
                    onClose = { pin = null; lookup.clear() },
                )
            } else {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Long-press the map to drop a pin",
                    color = OnSurface.copy(alpha = 0.75f), fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                        .clip(RoundedCornerShape(12.dp)).background(DarkSurface.copy(alpha = 0.85f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}
