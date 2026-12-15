package com.recon.dash.ui

import androidx.compose.animation.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.recon.dash.ui.theme.*
import com.recon.dash.ui.garage.GarageScreen
import com.recon.dash.ui.places.SavedPlacesScreen
import com.recon.dash.ui.places.ManagePlacesScreen
import com.recon.dash.ui.history.RideDetailScreen
import com.recon.dash.ui.history.RideHistoryScreen
import com.recon.dash.ui.home.HomeScreen
import com.recon.dash.ui.nav.ActiveNavScreen
import com.recon.dash.ui.permissions.PermissionsScreen
import com.recon.dash.ui.route.RoutePreviewScreen
import com.recon.dash.ui.search.SearchScreen
import com.recon.dash.ui.settings.RegionDownloadScreen
import com.recon.dash.ui.settings.SettingsScreen
import com.recon.dash.ui.settings.WallpaperPickerScreen
import com.recon.dash.util.LocationHelper

object Routes {
    const val PERMISSIONS = "permissions"
    const val HOME = "home"
    const val SEARCH = "search"
    const val NAV_MAP = "nav_map"
    const val ROUTE_PREVIEW = "route_preview"
    const val ACTIVE_NAV = "active_nav"
    const val SETTINGS = "settings"
    const val WALLPAPER_PICKER = "wallpaper_picker"
    const val BIKE_PICKER = "bike_picker"
    const val REGION_DOWNLOAD = "region_download"
    const val RIDE_HISTORY = "ride_history"
    const val RIDE_DETAIL = "ride_detail"
    const val GARAGE = "garage"
    const val SAVED_PLACES = "saved_places"
    const val MANAGE_PLACES = "manage_places"
    const val PICK_ON_MAP = "pick_on_map"
}

@Composable
fun AppNavigation(navController: NavHostController = rememberNavController()) {
    val context = LocalContext.current

    // Dash session lives at the Activity scope (like OpenDash's DashViewModel), NOT scoped to
    // the Dash nav entry. Obtaining it here — under AppNavigation, hosted by the Activity —
    // means it survives Back navigation and screen changes, so pressing Back from the Dash
    // screen no longer tears down the session and drops the bike connection.
    val dashViewModel: DashViewModel = androidx.hilt.navigation.compose.hiltViewModel()

    val wifiOff by dashViewModel.wifiOff.collectAsState()
    val turnWifiOn: () -> Unit = {
        runCatching { context.startActivity(com.recon.dash.dash.WifiRadio.settingsIntent()) }
    }

    fun routePreviewPath(name: String, lat: Double, lng: Double): String {
        val origin = LocationHelper.getLastKnown(context)
        val oLat = origin?.lat ?: 0.0
        val oLng = origin?.lng ?: 0.0
        // Encode: place names can contain "/", "?" or "%" ("YPF Full / Shop"), which break the route.
        return "${Routes.ROUTE_PREVIEW}/${android.net.Uri.encode(name)}/$lat/$lng/$oLat/$oLng"
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                // Not ON_RESUME: Android's own WiFi dialog pauses and resumes the app.
                Lifecycle.Event.ON_START -> dashViewModel.onAppOpened()
                Lifecycle.Event.ON_RESUME -> dashViewModel.onAppOnScreen()
                Lifecycle.Event.ON_PAUSE -> dashViewModel.onAppLeaving()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Location shared from Google Maps / Waze → resolve → route preview (Recon Dash routes it).
    val sharedPayload by com.recon.dash.share.ShareInbox.pending.collectAsState()
    var resolvingShare by remember { mutableStateOf(false) }
    LaunchedEffect(sharedPayload) {
        val payload = sharedPayload ?: return@LaunchedEffect
        resolvingShare = true
        val here = LocationHelper.getLastKnown(context)
        val dest = com.recon.dash.share.SharedLocation.resolve(payload, here?.lat, here?.lng)
        resolvingShare = false
        com.recon.dash.share.ShareInbox.consume()
        if (dest != null) {
            navController.navigate(routePreviewPath(dest.name, dest.location.lat, dest.location.lng)) {
                launchSingleTop = true
            }
        } else {
            android.widget.Toast.makeText(
                context, "Couldn't find a location in what was shared", android.widget.Toast.LENGTH_LONG,
            ).show()
        }
    }
    if (resolvingShare) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { androidx.compose.material3.Text("Opening shared location…") },
            text = { androidx.compose.material3.LinearProgressIndicator() },
        )
    }

    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        enterTransition = { slideInFromRight() },
        exitTransition = { fadeOutSmooth() },
        popEnterTransition = { fadeInSmooth() },
        popExitTransition = { slideOutToRight() },
    ) {
        composable(Routes.PERMISSIONS) {
            PermissionsScreen(
                onAllGranted = {
                    navController.navigate(Routes.HOME) {
                        popUpTo(Routes.PERMISSIONS) { inclusive = true }
                    }
                },
            )
        }
        composable(Routes.HOME) {
            HomeScreen(
                wifiOff = wifiOff,
                onTurnWifiOn = turnWifiOn,
                onSearchTap = { navController.navigate("${Routes.SEARCH}?saveSlot=") },
                onFavoriteTap = { place ->
                    navController.navigate(routePreviewPath(place.name, place.lat, place.lng))
                },
                onFavoriteSlotTap = { slot ->
                    navController.navigate("${Routes.SEARCH}?saveSlot=${slot.name}")
                },
                onNavMapTap = { navController.navigate(Routes.NAV_MAP) },
                onSettingsTap = { navController.navigate(Routes.SETTINGS) },
                onRidesTap = { navController.navigate(Routes.RIDE_HISTORY) },
                onGarageTap = { navController.navigate(Routes.GARAGE) },
                onPlacesTap = { navController.navigate(Routes.SAVED_PLACES) },
            )
        }
        composable(
            route = "${Routes.SEARCH}?saveSlot={saveSlot}&relocate={relocate}",
            arguments = listOf(
                navArgument("saveSlot") { type = NavType.StringType; defaultValue = "" },
                navArgument("relocate") { type = NavType.BoolType; defaultValue = false },
            ),
        ) {
            SearchScreen(
                onResultTap = { result ->
                    navController.navigate(
                        routePreviewPath(result.name, result.location.lat, result.location.lng)
                    ) {
                        popUpTo(Routes.HOME)
                    }
                },
                onBack = { navController.popBackStack() },
                onPickOnMap = { slot, relocate ->
                    navController.navigate("${Routes.PICK_ON_MAP}?saveSlot=${slot?.name ?: ""}&relocate=$relocate")
                },
            )
        }
        composable(
            route = "${Routes.PICK_ON_MAP}?saveSlot={saveSlot}&relocate={relocate}",
            arguments = listOf(
                navArgument("saveSlot") { type = NavType.StringType; defaultValue = "" },
                navArgument("relocate") { type = NavType.BoolType; defaultValue = false },
            ),
        ) {
            com.recon.dash.ui.map.PickOnMapScreen(
                onPicked = { place, saved ->
                    if (saved) {
                        // Favorite saved: close the map AND the search screen that opened it.
                        navController.popBackStack("${Routes.SEARCH}?saveSlot={saveSlot}&relocate={relocate}", inclusive = true)
                    } else {
                        navController.navigate(routePreviewPath(place.name, place.location.lat, place.location.lng)) {
                            popUpTo(Routes.HOME)
                        }
                    }
                },
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.NAV_MAP) {
            com.recon.dash.ui.map.NavMapScreen(
                onSearchTap = { navController.navigate("${Routes.SEARCH}?saveSlot=") },
                onBack = { navController.popBackStack() },
                onGoTo = { place ->
                    navController.navigate(routePreviewPath(place.name, place.location.lat, place.location.lng))
                },
            )
        }
        composable(
            route = "${Routes.ROUTE_PREVIEW}/{destName}/{destLat}/{destLng}/{originLat}/{originLng}",
            arguments = listOf(
                navArgument("destName") { type = NavType.StringType },
                navArgument("destLat") { type = NavType.StringType },
                navArgument("destLng") { type = NavType.StringType },
                navArgument("originLat") { type = NavType.StringType },
                navArgument("originLng") { type = NavType.StringType },
            ),
        ) { entry ->
            val destName = entry.arguments?.getString("destName") ?: ""
            val destLat = entry.arguments?.getString("destLat") ?: "0.0"
            val destLng = entry.arguments?.getString("destLng") ?: "0.0"
            RoutePreviewScreen(
                onStartNav = {
                    navController.navigate(
                        "${Routes.ACTIVE_NAV}/${android.net.Uri.encode(destName)}/$destLat/$destLng"
                    )
                },
                onBack = { navController.popBackStack() },
                onDownloadRegion = {
                    navController.navigate(Routes.REGION_DOWNLOAD)
                },
            )
        }
        composable(
            route = "${Routes.ACTIVE_NAV}/{destName}/{destLat}/{destLng}",
            arguments = listOf(
                navArgument("destName") { type = NavType.StringType },
                navArgument("destLat") { type = NavType.StringType },
                navArgument("destLng") { type = NavType.StringType },
            ),
        ) {
            ActiveNavScreen(
                onStop = { navController.popBackStack() },
                // Auto-cast to the dash when nav starts (like the RE app): connect the
                // activity-scoped session if it isn't already up. connect() is idempotent —
                // a no-op when already connecting/streaming — so this is safe to call on entry.
                onAutoCast = { dashViewModel.connectIfPaired() },
                wifiOff = wifiOff,
                onTurnWifiOn = turnWifiOn,
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onWallpaperTap = { navController.navigate(Routes.WALLPAPER_PICKER) },
                onBikeTap = { navController.navigate(Routes.BIKE_PICKER) },
                onRegionTap = { navController.navigate(Routes.REGION_DOWNLOAD) },
                onManagePlacesTap = { navController.navigate(Routes.MANAGE_PLACES) },
                dashViewModel = dashViewModel,
            )
        }
        composable(Routes.MANAGE_PLACES) {
            ManagePlacesScreen(
                onBack = { navController.popBackStack() },
                onSetPlace = { slot, relocate ->
                    navController.navigate("${Routes.SEARCH}?saveSlot=${slot.name}&relocate=$relocate")
                },
            )
        }
        composable(Routes.REGION_DOWNLOAD) {
            RegionDownloadScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.BIKE_PICKER) {
            com.recon.dash.ui.settings.BikePickerScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.WALLPAPER_PICKER) {
            WallpaperPickerScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.SAVED_PLACES) {
            SavedPlacesScreen(
                onBack = { navController.popBackStack() },
                onPlaceTap = { place ->
                    navController.navigate(routePreviewPath(place.name, place.lat, place.lng))
                },
                onSetPlace = { slot, relocate ->
                    navController.navigate("${Routes.SEARCH}?saveSlot=${slot.name}&relocate=$relocate")
                },
            )
        }
        composable(Routes.GARAGE) {
            GarageScreen(
                onBack = { navController.popBackStack() },
                onFuelStationTap = { station ->
                    navController.navigate(
                        routePreviewPath(station.name, station.location.lat, station.location.lng)
                    ) {
                        popUpTo(Routes.HOME)
                    }
                },
            )
        }
        composable(Routes.RIDE_HISTORY) {
            RideHistoryScreen(
                onBack = { navController.popBackStack() },
                onRideTap = { rideId -> navController.navigate("${Routes.RIDE_DETAIL}/$rideId") },
            )
        }
        composable(
            route = "${Routes.RIDE_DETAIL}/{rideId}",
            arguments = listOf(navArgument("rideId") { type = NavType.StringType }),
        ) {
            RideDetailScreen(
                onBack = { navController.popBackStack() },
                onNavigateAgain = { lat, lng, name ->
                    navController.navigate(routePreviewPath(name, lat, lng)) {
                        popUpTo(Routes.HOME)
                    }
                },
            )
        }
    }
}
