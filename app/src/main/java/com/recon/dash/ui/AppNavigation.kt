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
import com.recon.dash.util.LocationHelper

object Routes {
    const val PERMISSIONS = "permissions"
    const val HOME = "home"
    const val SEARCH = "search"
    const val NAV_MAP = "nav_map"
    const val ROUTE_PREVIEW = "route_preview"
    const val ACTIVE_NAV = "active_nav"
    const val SETTINGS = "settings"
    const val BIKE_PICKER = "bike_picker"
    const val REGION_DOWNLOAD = "region_download"
    const val RIDE_HISTORY = "ride_history"
    const val RIDE_DETAIL = "ride_detail"
    const val GARAGE = "garage"
    const val SAVED_PLACES = "saved_places"
    const val MANAGE_PLACES = "manage_places"
    const val ABOUT = "about"
    const val LICENSES = "licenses"
    const val PICK_ON_MAP = "pick_on_map"

    /** Route patterns, as registered (also what popBackStack / getBackStackEntry match). */
    const val SEARCH_PATTERN = "$SEARCH?saveSlot={saveSlot}&relocate={relocate}&stopIndex={stopIndex}"
    const val PICK_ON_MAP_PATTERN = "$PICK_ON_MAP?saveSlot={saveSlot}&relocate={relocate}&stopIndex={stopIndex}"
    const val ROUTE_PREVIEW_PATTERN = "$ROUTE_PREVIEW/{destName}/{destLat}/{destLng}"

    const val ACTIVE_NAV_PATTERN = "$ACTIVE_NAV/{destName}/{destLat}/{destLng}?options={options}"

    /** Not choosing a stop's place. */
    const val NO_STOP = -2
}

@Composable
fun AppNavigation(navController: NavHostController = rememberNavController()) {
    val context = LocalContext.current

    // Dash session lives at the Activity scope (like OpenDash's DashViewModel), NOT scoped to
    // the Dash nav entry. Obtaining it here — under AppNavigation, hosted by the Activity —
    // means it survives Back navigation and screen changes, so pressing Back from the Dash
    // screen no longer tears down the session and drops the bike connection.
    val dashViewModel: DashViewModel = androidx.hilt.navigation.compose.hiltViewModel()

    val updates: com.recon.dash.ui.update.AppUpdateViewModel = androidx.hilt.navigation.compose.hiltViewModel()
    val mapUpdates: com.recon.dash.ui.update.MapUpdateViewModel = androidx.hilt.navigation.compose.hiltViewModel()

    val wifiOff by dashViewModel.wifiOff.collectAsState()
    val turnWifiOn: () -> Unit = {
        runCatching { context.startActivity(com.recon.dash.dash.WifiRadio.settingsIntent()) }
    }

    fun routePreviewPath(name: String, lat: Double, lng: Double): String {
        // Encode: place names can contain "/", "?" or "%" ("YPF Full / Shop"), which break the route.
        return "${Routes.ROUTE_PREVIEW}/${android.net.Uri.encode(name)}/$lat/$lng"
    }

    /** [options] travel in the address, so they outlive the app being killed and restored. */
    fun activeNavPath(name: String, lat: Any, lng: Any, options: com.recon.dash.dash.nav.RouteOptions): String =
        "${Routes.ACTIVE_NAV}/${android.net.Uri.encode(name)}/$lat/$lng?options=${options.encode()}"

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                // Not ON_RESUME: Android's own WiFi dialog pauses and resumes the app.
                Lifecycle.Event.ON_START -> {
                    dashViewModel.onAppOpened()
                    updates.onAppOpened()
                    mapUpdates.onAppOpened()
                }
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
                context, context.getString(com.recon.dash.R.string.share_not_found), android.widget.Toast.LENGTH_LONG,
            ).show()
        }
    }
    if (resolvingShare) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(com.recon.dash.R.string.share_opening)) },
            text = { androidx.compose.material3.LinearProgressIndicator() },
        )
    }

    val updateShown by updates.showDialog.collectAsState()
    val update by updates.state.collectAsState()
    (update as? com.recon.dash.update.UpdateState.Found)?.takeIf { updateShown }?.let {
        com.recon.dash.ui.update.AppUpdateDialog(it, onInstall = updates::install, onCancel = updates::cancel, onLater = updates::later)
    }
    // One at a time: the app's comes first.
    val mapUpdate by mapUpdates.offer.collectAsState()
    val mapStep by mapUpdates.step.collectAsState()
    mapUpdate?.takeIf { !updateShown }?.let {
        val mobileData by mapUpdates.mobileData.collectAsState()
        com.recon.dash.ui.update.MapUpdateDialog(it, mapStep, mobileData, mapUpdates::setMobileData, onInstall = mapUpdates::install, onCancel = mapUpdates::cancel, onClose = mapUpdates::close)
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
                onResumeTrip = { trip ->
                    navController.navigate(activeNavPath(trip.destName, trip.destination.lat, trip.destination.lng, trip.options))
                },
            )
        }
        composable(
            route = Routes.SEARCH_PATTERN,
            arguments = listOf(
                navArgument("saveSlot") { type = NavType.StringType; defaultValue = "" },
                navArgument("relocate") { type = NavType.BoolType; defaultValue = false },
                navArgument("stopIndex") { type = NavType.IntType; defaultValue = Routes.NO_STOP },
            ),
        ) { entry ->
            val stopIndex = entry.arguments?.getInt("stopIndex") ?: Routes.NO_STOP
            SearchScreen(
                onResultTap = { result ->
                    if (stopIndex != Routes.NO_STOP) {
                        deliverStop(navController, stopIndex, result.name, result.location)
                        return@SearchScreen
                    }
                    navController.navigate(
                        routePreviewPath(result.name, result.location.lat, result.location.lng)
                    ) {
                        popUpTo(Routes.HOME)
                    }
                },
                onBack = { navController.popBackStack() },
                onPickOnMap = { slot, relocate ->
                    navController.navigate("${Routes.PICK_ON_MAP}?saveSlot=${slot?.name ?: ""}&relocate=$relocate&stopIndex=$stopIndex")
                },
            )
        }
        composable(
            route = Routes.PICK_ON_MAP_PATTERN,
            arguments = listOf(
                navArgument("saveSlot") { type = NavType.StringType; defaultValue = "" },
                navArgument("relocate") { type = NavType.BoolType; defaultValue = false },
                navArgument("stopIndex") { type = NavType.IntType; defaultValue = Routes.NO_STOP },
            ),
        ) { entry ->
            val stopIndex = entry.arguments?.getInt("stopIndex") ?: Routes.NO_STOP
            com.recon.dash.ui.map.PickOnMapScreen(
                onPicked = { place, saved ->
                    if (stopIndex != Routes.NO_STOP) {
                        deliverStop(navController, stopIndex, place.name, place.location)
                    } else if (saved) {
                        // Favorite saved: close the map AND the search screen that opened it.
                        navController.popBackStack(Routes.SEARCH_PATTERN, inclusive = true)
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
            route = Routes.ROUTE_PREVIEW_PATTERN,
            arguments = listOf(
                navArgument("destName") { type = NavType.StringType },
                navArgument("destLat") { type = NavType.StringType },
                navArgument("destLng") { type = NavType.StringType },
            ),
        ) { entry ->
            val destName = entry.arguments?.getString("destName") ?: ""
            val destLat = entry.arguments?.getString("destLat") ?: "0.0"
            val destLng = entry.arguments?.getString("destLng") ?: "0.0"
            // The entry's own handle (not the ViewModel's): where deliverStop() leaves a chosen stop.
            val stopPick by entry.savedStateHandle
                .getStateFlow<String?>(com.recon.dash.ui.route.STOP_PICK_KEY, null).collectAsState()
            RoutePreviewScreen(
                stopPick = stopPick,
                onStopPickHandled = { entry.savedStateHandle[com.recon.dash.ui.route.STOP_PICK_KEY] = null },
                onStartNav = { options -> navController.navigate(activeNavPath(destName, destLat, destLng, options)) },
                onBack = { navController.popBackStack() },
                onDownloadRegion = {
                    navController.navigate(Routes.REGION_DOWNLOAD)
                },
                onChooseBike = { navController.navigate(Routes.BIKE_PICKER) },
                onChooseStop = { index ->
                    navController.navigate("${Routes.SEARCH}?stopIndex=$index")
                },
            )
        }
        composable(
            route = Routes.ACTIVE_NAV_PATTERN,
            arguments = listOf(
                navArgument("destName") { type = NavType.StringType },
                navArgument("destLat") { type = NavType.StringType },
                navArgument("destLng") { type = NavType.StringType },
                navArgument("options") { type = NavType.StringType; defaultValue = "" },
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
                onBikeTap = { navController.navigate(Routes.BIKE_PICKER) },
                onRegionTap = { navController.navigate(Routes.REGION_DOWNLOAD) },
                onManagePlacesTap = { navController.navigate(Routes.MANAGE_PLACES) },
                onAboutTap = { navController.navigate(Routes.ABOUT) },
                dashViewModel = dashViewModel,
                updates = updates,
            )
        }
        composable(Routes.ABOUT) {
            com.recon.dash.ui.settings.AboutScreen(
                onLicensesTap = { navController.navigate(Routes.LICENSES) },
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.LICENSES) {
            com.recon.dash.ui.settings.LicensesScreen(onBack = { navController.popBackStack() })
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

/**
 * Leaves the place chosen for a stop on the route preview's entry (read by RoutePreviewViewModel)
 * and goes back to it, closing search and the map on top. The preview, and its stops, stay.
 */
private fun deliverStop(navController: NavHostController, index: Int, name: String, location: com.recon.dash.dash.nav.GeoPoint) {
    val preview = runCatching { navController.getBackStackEntry(Routes.ROUTE_PREVIEW_PATTERN) }.getOrNull() ?: return
    preview.savedStateHandle[com.recon.dash.ui.route.STOP_PICK_KEY] =
        com.recon.dash.ui.route.encodeStopPick(index, name, location)
    navController.popBackStack(Routes.ROUTE_PREVIEW_PATTERN, inclusive = false)
}
