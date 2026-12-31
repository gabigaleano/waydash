package com.recon.dash.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.shade
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.expressions.Expression
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val ROUTE_SOURCE = "route-source"
private const val ROUTE_LAYER = "route-layer"
/** Live nav: the whole route, uploaded once; grey/blue split moved by a gradient (no re-upload per fix). */
private const val PROGRESS_SOURCE = "progress-source"
private const val PROGRESS_LAYER = "progress-layer"
private const val TRAVELLED_COLOR = "#9AA0A6"
private const val AHEAD_COLOR = "#4285F4"
/** The rider marker moves at most this often while gliding between fixes (~30 fps is smooth enough). */
private const val GLIDE_FRAME_MS = 33L
private const val GLIDE_MS = 950L
private const val TRAVELLED_SOURCE = "travelled-source"
private const val TRAVELLED_LAYER = "travelled-layer"
private const val DEST_SOURCE = "dest-source"
private const val DEST_LAYER = "dest-layer"
private const val DEST_ICON = "dest-pin"
private const val ORIGIN_SOURCE = "origin-source"
private const val ORIGIN_LAYER = "origin-layer"
private const val ORIGIN_ICON = "origin-dot"
private const val RIDER_SOURCE = "rider-source"
private const val RIDER_LAYER = "rider-layer"
private const val RIDER_ICON = "rider-arrow"
private const val PICK_SOURCE = "pick-source"
private const val PICK_LAYER = "pick-layer"
private const val FUEL_SOURCE = "fuel-source"
private const val FUEL_LAYER = "fuel-layer"
private const val FUEL_ICON = "fuel-pump"
private const val CAMERA_SOURCE = "camera-source"
private const val CAMERA_LAYER = "camera-layer"
private const val CAMERA_ICON = "traffic-camera"
private const val STOP_SOURCE = "stop-source"
private const val STOP_LAYER = "stop-layer"
private const val STOP_ICON = "trip-stop"
private const val PLACE_SOURCE = "place-source"
private const val PLACE_LAYER = "place-layer"
private const val PLACE_ICON = "found-place"
private const val WEATHER_SOURCE = "weather-source"
private const val WEATHER_LAYER = "weather-layer"
private const val TRACK_SOURCE = "track-source"
private const val TRACK_LAYER = "track-layer"
private const val TRACK_EDGE_LAYER = "track-edge-layer"

/** A place of a list, on the map with the [number] it has there. */
data class NumberedPlace(val number: Int, val location: GeoPoint)

/**
 * MapLibre map wrapper. The MapView + style are created ONCE and reused; the
 * route line and destination pin are updated in place via [LaunchedEffect]
 * instead of recreating the map (which would refetch all tiles — very slow).
 */
@Composable
fun MapViewComposable(
    modifier: Modifier = Modifier,
    centerLat: Double = 20.5937,
    centerLng: Double = 78.9629,
    zoom: Double = 4.0,
    routeGeometry: List<GeoPoint> = emptyList(),
    // When set (live nav), the route is drawn as two layers — traveled (grey) + ahead (blue) —
    // and the camera FOLLOWS the rider (travel-up) instead of re-fitting the whole route.
    travelledGeometry: List<GeoPoint> = emptyList(),
    aheadGeometry: List<GeoPoint> = emptyList(),
    followRider: Boolean = false,
    /**
     * Live nav: how much of [routeGeometry] is behind the rider, 0..1. When set, the route is drawn
     * once and only the grey/blue split moves, instead of re-uploading two lines on every fix.
     */
    traveledFraction: Float? = null,
    destination: GeoPoint? = null,
    /** Fuel stops, drawn as pumps with the station's name. */
    fuelStops: List<com.recon.dash.fuel.FuelStation> = emptyList(),
    /** Stops on the way, in order: the rider's own drawn as numbered pins (fuel ones go in [fuelStops]). */
    stops: List<com.recon.dash.trip.TripStop> = emptyList(),
    /** Red-light and speed cameras on the route. */
    cameras: List<com.recon.dash.camera.RoadCamera> = emptyList(),
    /** Route preview: stretches coloured by the weather expected, drawn in list order. */
    weatherStretches: List<com.recon.dash.weather.WeatherStretch> = emptyList(),
    riderLocation: GeoPoint? = null,
    riderBearing: Float = 0f,
    onMapReady: ((MapLibreMap) -> Unit)? = null,
    // Map-pick support. The picked pin has its own layer (NOT [destination], which re-centres the
    // camera), long-press reports a point, and camera-idle reports the centre after a pan/zoom.
    pickedPoint: GeoPoint? = null,
    onLongPress: ((GeoPoint) -> Unit)? = null,
    onCameraIdle: ((GeoPoint) -> Unit)? = null,
    // Gap between the status bar and the compass; screens with a top bar push it below that.
    compassTop: Dp = 12.dp,
    // True when the map is full-bleed and its top sits under the status bar; false when the
    // caller already placed it below the status bar (e.g. via statusBarsPadding()).
    underStatusBar: Boolean = true,
    /** A finished ride: drawn in gold with its ends marked, and kept whole in view when the map is resized. */
    rideTrack: List<GeoPoint> = emptyList(),
    /** False for a still picture of the map: it can't be panned or zoomed. */
    interactive: Boolean = true,
    rideTrackColor: androidx.compose.ui.graphics.Color = GoldAccent,
    /** Places of a list, as numbered pins the rider can tap. [selectedPlace] is the number standing out. */
    places: List<NumberedPlace> = emptyList(),
    selectedPlace: Int? = null,
    onPlaceTap: ((Int) -> Unit)? = null,
    /** Kept in view, north up, clear of [fitTop] and [fitBottom] (what covers the map). A new list or cover fits again. */
    fitPoints: List<GeoPoint> = emptyList(),
    fitTop: Dp = 0.dp,
    fitBottom: Dp = 0.dp,
) {
    val context = LocalContext.current
    // Texture mode: the default SurfaceView is a separate window layer that ignores fades, clips and
    // draw order, so during screen transitions the two screens' maps were drawn over each other.
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true))
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapRef = remember { arrayOfNulls<MapLibreMap>(1) }
    val styleRef = remember { arrayOfNulls<Style>(1) }
    val longPress = rememberUpdatedState(onLongPress)
    val cameraIdle = rememberUpdatedState(onCameraIdle)
    val picked = rememberUpdatedState(pickedPoint)
    val fuel = rememberUpdatedState(fuelStops)
    val tripStops = rememberUpdatedState(stops)
    val routeCameras = rememberUpdatedState(cameras)
    val weather = rememberUpdatedState(weatherStretches)
    val track = rememberUpdatedState(rideTrack)
    val gestures = rememberUpdatedState(interactive)
    val placesShown = rememberUpdatedState(places)
    val placeTap = rememberUpdatedState(onPlaceTap)
    var styleReady by remember { mutableStateOf(false) }
    // Size of the map once laid out: fitting before that has nothing to fit into.
    var mapSize by remember { mutableStateOf(0 to 0) }
    // MapLibre's default compass margin ignores the status bar, so the compass sat on top of the
    // clock/battery icons (edge-to-edge app). Push it below the status bar — but only when the
    // map actually reaches under it (a caller that already pads for the status bar would get
    // the compass pushed down twice).
    val density = LocalDensity.current
    val statusBarPx = if (underStatusBar) WindowInsets.statusBars.getTop(density) else 0
    val compassMarginPx = with(density) { 12.dp.roundToPx() }
    // The status bar height can still be 0 on the first composition, so it is read when the map is
    // ready and applied again whenever it changes.
    val compassTopPx = rememberUpdatedState(statusBarPx + with(density) { compassTop.roundToPx() })
    val statusBar = rememberUpdatedState(statusBarPx)
    LaunchedEffect(compassTopPx.value) {
        mapRef[0]?.uiSettings?.setCompassMargins(0, compassTopPx.value, compassMarginPx, 0)
    }

    LaunchedEffect(interactive) { mapRef[0]?.uiSettings?.setAllGesturesEnabled(interactive) }

    DisposableEffect(mapView, lifecycle) {
        mapView.onCreate(null)
        // A texture keeps its surface in the background, so the map must be told to stop drawing
        // when the screen goes off. addObserver replays the events up to the current state.
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        // Let MapLibre drop its tile caches when Android is out of memory.
        val memoryCallbacks = object : android.content.ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {}
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}
            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = mapView.onLowMemory()
        }
        context.applicationContext.registerComponentCallbacks(memoryCallbacks)
        mapView.getMapAsync { map ->
            mapRef[0] = map
            map.setStyle(Style.Builder().fromJson(baseStyleJson(context))) { style ->
                styleRef[0] = style
                map.uiSettings.isLogoEnabled = false
                map.uiSettings.isAttributionEnabled = false
                map.uiSettings.setCompassMargins(0, compassTopPx.value, compassMarginPx, 0)
                mapSize = mapView.width to mapView.height
                mapView.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> mapSize = (r - l) to (b - t) }
                map.addOnMapClickListener { ll ->
                    val cb = placeTap.value ?: return@addOnMapClickListener false
                    val at = map.projection.toScreenLocation(ll)
                    val pins = placesShown.value.map { p ->
                        // The number is above the point it marks.
                        map.projection.toScreenLocation(LatLng(p.location.lat, p.location.lng)).let { Triple(p.number, it.x, it.y - PLACE_HEAD_DP * density.density) }
                    }
                    nearestPin(pins, at.x, at.y, 30 * density.density)?.let { cb(it); true } ?: false
                }
                style.addImage(DEST_ICON, buildPinBitmap())
                style.addImage(ORIGIN_ICON, buildOriginBitmap())
                style.addImage(RIDER_ICON, buildRiderArrowBitmap())

                map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(centerLat, centerLng)).zoom(zoom).build()

                applyRoute(map, style, routeGeometry, travelledGeometry, aheadGeometry,
                    followRider, destination, riderLocation, traveledFraction)
                applyRider(style, riderLocation, riderBearing, followRider)
                setPickedPin(style, picked.value)
                setFuelPins(context, style, fuel.value)
                setStopPins(style, tripStops.value)
                setCameraPins(style, routeCameras.value)
                setWeatherLines(style, weather.value)
                map.uiSettings.setAllGesturesEnabled(gestures.value)
                if (track.value.isNotEmpty()) {
                    setRideTrack(style, track.value, rideTrackColor.toArgb())
                    if (fitPoints.isEmpty()) fitTrack(map, track.value, density.density, statusBar.value)
                    mapView.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
                        if (fitPoints.isEmpty() && (r - l != oldR - oldL || b - t != oldB - oldT)) fitTrack(map, track.value, density.density, statusBar.value)
                    }
                }
                map.addOnMapLongClickListener { ll ->
                    val cb = longPress.value ?: return@addOnMapLongClickListener false
                    cb(GeoPoint(ll.latitude, ll.longitude)); true
                }
                map.addOnCameraIdleListener {
                    val t = map.cameraPosition.target ?: return@addOnCameraIdleListener
                    cameraIdle.value?.invoke(GeoPoint(t.latitude, t.longitude))
                }
                styleReady = true
                onMapReady?.invoke(map)
            }
        }
        onDispose {
            context.applicationContext.unregisterComponentCallbacks(memoryCallbacks)
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }

    // Update the route in place when IT changes (no map recreation). Deliberately not keyed on the
    // rider: a fix every second used to re-upload the whole route line twice.
    LaunchedEffect(routeGeometry, travelledGeometry, aheadGeometry, destination) {
        val map = mapRef[0]
        val style = styleRef[0]
        if (map != null && style != null && style.isFullyLoaded) {
            applyRoute(map, style, routeGeometry, travelledGeometry, aheadGeometry,
                followRider, destination, riderLocation, traveledFraction)
        }
    }

    // A track that comes after the map: the ride, once the rider has arrived.
    LaunchedEffect(rideTrack, styleReady) {
        val style = styleRef[0] ?: return@LaunchedEffect
        if (style.isFullyLoaded && rideTrack.isNotEmpty()) {
            // The line followed until now gives way to the one ridden.
            if (!followRider) {
                style.getSourceAs<GeoJsonSource>(PROGRESS_SOURCE)?.setGeoJson(LineString.fromLngLats(emptyList()))
                // Where the last reroute began, which is not where the ride did.
                style.getSourceAs<GeoJsonSource>(ORIGIN_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
            }
            setRideTrack(style, rideTrack, rideTrackColor.toArgb())
        }
    }

    LaunchedEffect(places, selectedPlace, styleReady) {
        val style = styleRef[0] ?: return@LaunchedEffect
        if (style.isFullyLoaded) setPlacePins(style, places, selectedPlace, density.density)
    }

    // Keyed on the size too: with a panel opening over it, what fitted no longer does.
    LaunchedEffect(fitPoints, fitTop, fitBottom, mapSize, styleReady) {
        val map = mapRef[0]
        if (map == null || !styleReady || fitPoints.isEmpty()) return@LaunchedEffect
        fitAll(map, fitPoints, density.density, with(density) { fitTop.roundToPx() }, with(density) { fitBottom.roundToPx() })
    }

    // The one chosen in the list may be out of view, or under the panel.
    LaunchedEffect(selectedPlace, styleReady) {
        val map = mapRef[0]
        val chosen = places.firstOrNull { it.number == selectedPlace }
        if (map == null || !styleReady || chosen == null) return@LaunchedEffect
        bringIntoView(map, chosen.location, mapSize, density.density, with(density) { fitTop.roundToPx() }, with(density) { fitBottom.roundToPx() })
    }

    // Live nav: moving the grey/blue split is a single property change.
    LaunchedEffect(traveledFraction) {
        val style = styleRef[0] ?: return@LaunchedEffect
        if (style.isFullyLoaded && traveledFraction != null) setProgressSplit(style, traveledFraction)
    }

    LaunchedEffect(riderLocation, riderBearing) {
        val style = styleRef[0]
        if (style != null && style.isFullyLoaded) applyRider(style, riderLocation, riderBearing, followRider)
    }

    LaunchedEffect(fuelStops) {
        val style = styleRef[0]
        if (style != null && style.isFullyLoaded) setFuelPins(context, style, fuelStops)
    }

    LaunchedEffect(stops) {
        val style = styleRef[0]
        if (style != null && style.isFullyLoaded) setStopPins(style, stops)
    }

    LaunchedEffect(cameras) {
        val style = styleRef[0]
        if (style != null && style.isFullyLoaded) setCameraPins(style, cameras)
    }

    // Its own effect: keyed with the route, every new forecast would re-fit the camera over the
    // rider's panning.
    LaunchedEffect(weatherStretches) {
        val style = styleRef[0]
        if (style != null && style.isFullyLoaded) setWeatherLines(style, weatherStretches)
    }

    LaunchedEffect(pickedPoint) {
        val style = styleRef[0]
        if (style != null && style.isFullyLoaded) setPickedPin(style, pickedPoint)
    }

    // Smoothing (live nav only): GPS arrives at 1 Hz, which makes the marker + camera step jerkily.
    // The marker, bearing and follow-camera glide from where they are SHOWN to the new fix over
    // ~950 ms, at ~30 fps. Starting from the shown position (not the previous target) means a fix
    // that arrives mid-glide continues from there instead of snapping back.
    val shownLat = remember { doubleArrayOf(Double.NaN) }
    val shownLng = remember { doubleArrayOf(Double.NaN) }
    val shownBearing = remember { floatArrayOf(Float.NaN) }
    LaunchedEffect(riderLocation, riderBearing, followRider) {
        val map = mapRef[0]
        val style = styleRef[0]
        val target = riderLocation
        if (!followRider || map == null || style == null || !style.isFullyLoaded || target == null) {
            if (target != null) { shownLat[0] = target.lat; shownLng[0] = target.lng; shownBearing[0] = riderBearing }
            return@LaunchedEffect
        }
        val fromLat = if (shownLat[0].isNaN()) target.lat else shownLat[0]
        val fromLng = if (shownLng[0].isNaN()) target.lng else shownLng[0]
        val fromBrg = if (shownBearing[0].isNaN()) riderBearing else shownBearing[0]
        // Shortest-arc bearing delta in [-180, 180].
        val dBrg = ((riderBearing - fromBrg + 540f) % 360f) - 180f
        val riderSrc = style.getSourceAs<GeoJsonSource>(RIDER_SOURCE)
        val riderLayer = style.getLayer(RIDER_LAYER)
        val start = withFrameMillis { it }
        var lastDrawn = Long.MIN_VALUE
        while (true) {
            val now = withFrameMillis { it }
            val t = ((now - start).toFloat() / GLIDE_MS).coerceIn(0f, 1f)
            if (t < 1f && now - lastDrawn < GLIDE_FRAME_MS) continue
            lastDrawn = now
            val e = t   // linear: with a fix every second, easing would pulse the speed
            val lat = fromLat + (target.lat - fromLat) * e
            val lng = fromLng + (target.lng - fromLng) * e
            val brg = (fromBrg + dBrg * e + 360f) % 360f
            riderSrc?.setGeoJson(Point.fromLngLat(lng, lat))
            riderLayer?.setProperties(PropertyFactory.iconRotate(brg))
            runCatching {
                map.moveCamera(CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder().target(LatLng(lat, lng)).zoom(16.5).bearing(brg.toDouble())
                        .padding(0.0, 0.0, 0.0, 0.0)   // those a panel left when it was open
                        .build()
                ))
            }
            shownLat[0] = lat; shownLng[0] = lng; shownBearing[0] = brg
            if (t >= 1f) break
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun applyRoute(
    map: MapLibreMap,
    style: Style,
    geometry: List<GeoPoint>,
    travelledGeometry: List<GeoPoint>,
    aheadGeometry: List<GeoPoint>,
    followRider: Boolean,
    destination: GeoPoint?,
    riderLocation: GeoPoint? = null,
    traveledFraction: Float? = null,
) {
    if (followRider && traveledFraction != null) {
        // Live nav: the full route once, split grey/blue by [setProgressSplit].
        setProgressLine(style, geometry, traveledFraction)
    } else {
        // In follow mode without a fraction the blue line is the trimmed remainder; otherwise
        // (preview) the blue line is the full route.
        val aheadLine = if (followRider) aheadGeometry else geometry
        // Travelled portion — grey, behind the rider (only in follow mode).
        setLine(style, TRAVELLED_SOURCE, TRAVELLED_LAYER, travelledGeometry, TRAVELLED_COLOR, 5f, below = ROUTE_LAYER)
        // Route line ahead — blue.
        setLine(style, ROUTE_SOURCE, ROUTE_LAYER, aheadLine, AHEAD_COLOR, 5.5f, below = null)
    }

    // Destination pin.
    if (destination != null) {
        val pt = Feature.fromGeometry(Point.fromLngLat(destination.lng, destination.lat))
        val existing = style.getSourceAs<GeoJsonSource>(DEST_SOURCE)
        if (existing != null) {
            existing.setGeoJson(pt)
        } else {
            style.addSource(GeoJsonSource(DEST_SOURCE, pt))
            style.addLayer(
                SymbolLayer(DEST_LAYER, DEST_SOURCE).withProperties(
                    PropertyFactory.iconImage(DEST_ICON),
                    PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                )
            )
        }
    }

    // Start-point indicator — a small dot at the route origin (first geometry point).
    val origin = geometry.firstOrNull()
    if (origin != null) {
        val pt = Feature.fromGeometry(Point.fromLngLat(origin.lng, origin.lat))
        val existing = style.getSourceAs<GeoJsonSource>(ORIGIN_SOURCE)
        if (existing != null) {
            existing.setGeoJson(pt)
        } else {
            style.addSource(GeoJsonSource(ORIGIN_SOURCE, pt))
            style.addLayer(
                SymbolLayer(ORIGIN_LAYER, ORIGIN_SOURCE).withProperties(
                    PropertyFactory.iconImage(ORIGIN_ICON),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                )
            )
        }
    }

    when {
        // Live nav: the follow-camera + marker are handled by the smoothing animator, NOT here,
        // so we don't double-drive them (which caused stutter). Nothing to do in this branch.
        followRider && riderLocation != null -> Unit
        // Preview: fit the whole route once.
        geometry.size >= 2 -> {
            val b = LatLngBounds.Builder()
            geometry.forEach { b.include(LatLng(it.lat, it.lng)) }
            runCatching { map.moveCamera(CameraUpdateFactory.newLatLngBounds(b.build(), 120)) }
        }
        destination != null -> {
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(destination.lat, destination.lng), 15.0))
        }
    }
}

/**
 * Base map style: the bundled dark vector style, drawn from two copies of the same layers.
 *  - Online (OpenFreeMap, same OpenMapTiles schema) at the bottom: covers every country, so a trip
 *    into Chile or Uruguay doesn't show an empty map past the border.
 *  - The downloaded region's PMTiles on top, when installed: fully offline inside the region, and
 *    its labels win placement over the online duplicates.
 * Offline outside the region, the online tiles simply don't load.
 */
private fun baseStyleJson(context: android.content.Context): String {
    val template = runCatching {
        context.assets.open("map/style_dark.json").bufferedReader().use { it.readText() }
    }.getOrNull() ?: return OSM_RASTER_STYLE
    val pmtiles = java.io.File(java.io.File(context.filesDir, "pmtiles"), "region.pmtiles")
    val hasLocal = pmtiles.exists() && pmtiles.length() > 0
    return runCatching {
        withOnlineLayers(template.replace("__PMTILES_URL__", "file://${pmtiles.absolutePath}"), keepLocal = hasLocal)
    }.getOrElse { OSM_RASTER_STYLE }
}

private const val ONLINE_SOURCE = "omt-online"
private const val ONLINE_TILEJSON = "https://tiles.openfreemap.org/planet"

/**
 * Adds an online copy of every layer of [styleJson] (source `omt`) right above the background.
 * With [keepLocal] false the local source and its layers are dropped (no region installed).
 */
internal fun withOnlineLayers(styleJson: String, keepLocal: Boolean): String {
    val style = org.json.JSONObject(styleJson)
    val sources = style.getJSONObject("sources")
    sources.put(ONLINE_SOURCE, org.json.JSONObject()
        .put("type", "vector")
        .put("url", ONLINE_TILEJSON)
        .put("attribution", "OpenFreeMap © OpenMapTiles Data from OpenStreetMap"))
    if (!keepLocal) sources.remove("omt")
    val layers = style.getJSONArray("layers")
    val background = ArrayList<org.json.JSONObject>()
    val online = ArrayList<org.json.JSONObject>()
    val local = ArrayList<org.json.JSONObject>()
    for (i in 0 until layers.length()) {
        val l = layers.getJSONObject(i)
        if (l.optString("source") != "omt") { background.add(l); continue }
        online.add(org.json.JSONObject(l.toString()).put("id", "online-" + l.getString("id")).put("source", ONLINE_SOURCE))
        if (keepLocal) local.add(l)
    }
    style.put("layers", org.json.JSONArray(background + online + local))
    return style.toString()
}

/** Last resort if the bundled style can't be read. */
private val OSM_RASTER_STYLE = """
    {
      "version": 8,
      "sources": {
        "osm": {
          "type": "raster",
          "tiles": ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
          "tileSize": 256,
          "attribution": "© OpenStreetMap contributors"
        }
      },
      "layers": [ { "id": "osm", "type": "raster", "source": "osm" } ]
    }
""".trimIndent()

/**
 * Pump icons with the station's name under them, above the route and below the rider. The name is
 * drawn into each icon: a runtime text layer crashed the map's texture renderer when the screen closed.
 */
private fun setFuelPins(context: android.content.Context, style: Style, stops: List<com.recon.dash.fuel.FuelStation>) {
    val features = stops.mapIndexed { i, s ->
        val icon = "$FUEL_ICON-${s.name.hashCode()}"
        if (style.getImage(icon) == null) style.addImage(icon, buildFuelBitmap(s.name.ifBlank { context.getString(com.recon.dash.R.string.map_fuel_fallback) }))
        Feature.fromGeometry(Point.fromLngLat(s.location.lng, s.location.lat)).also { it.addStringProperty("icon", icon) }
    }
    dropUnusedImages(style, FUEL_ICON, features.map { it.getStringProperty("icon") }.toSet())
    val geo = FeatureCollection.fromFeatures(features)
    val existing = style.getSourceAs<GeoJsonSource>(FUEL_SOURCE)
    if (existing != null) { existing.setGeoJson(geo); return }
    if (stops.isEmpty()) return
    style.addSource(GeoJsonSource(FUEL_SOURCE, geo))
    val layer = SymbolLayer(FUEL_LAYER, FUEL_SOURCE).withProperties(
        PropertyFactory.iconImage(org.maplibre.android.style.expressions.Expression.get("icon")),
        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_TOP),
        PropertyFactory.iconOffset(arrayOf(0f, -PUMP_PX / 2f)),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
    )
    if (style.getLayer(RIDER_LAYER) != null) style.addLayerBelow(layer, RIDER_LAYER) else style.addLayer(layer)
}

private const val PUMP_PX = 56

/** Pin pictures each style has been given, by kind, so the ones no longer shown can be removed. */
private val addedImages = java.util.WeakHashMap<Style, MutableMap<String, MutableSet<String>>>()

/**
 * Removes the [kind] pin pictures that are not in [keep]: they used to pile up over a ride as fuel
 * stations and stops changed (each a bitmap held by the map).
 */
private fun dropUnusedImages(style: Style, kind: String, keep: Set<String>) {
    val added = addedImages.getOrPut(style) { HashMap() }.getOrPut(kind) { HashSet() }
    val gone = added - keep
    // The source still points at them until it gets the new features; drop them after that frame.
    if (gone.isNotEmpty()) android.os.Handler(android.os.Looper.getMainLooper()).post {
        // The map may have been closed meanwhile: a destroyed style must not be touched.
        if (style.isFullyLoaded) gone.forEach { runCatching { style.removeImage(it) } }
    }
    added.clear(); added.addAll(keep)
}

/** Cameras on the route: a traffic light, or a lens for those that only check speed. Two pictures in all. */
private fun setCameraPins(style: Style, cameras: List<com.recon.dash.camera.RoadCamera>) {
    val features = cameras.map { c ->
        val icon = "$CAMERA_ICON-${if (c.red) "light" else "lens"}"
        if (style.getImage(icon) == null) style.addImage(icon, com.recon.dash.camera.cameraIcon(light = c.red))
        Feature.fromGeometry(Point.fromLngLat(c.location.lng, c.location.lat)).also { it.addStringProperty("icon", icon) }
    }
    val geo = FeatureCollection.fromFeatures(features)
    val existing = style.getSourceAs<GeoJsonSource>(CAMERA_SOURCE)
    if (existing != null) { existing.setGeoJson(geo); return }
    if (features.isEmpty()) return
    style.addSource(GeoJsonSource(CAMERA_SOURCE, geo))
    val layer = SymbolLayer(CAMERA_LAYER, CAMERA_SOURCE).withProperties(
        PropertyFactory.iconImage(org.maplibre.android.style.expressions.Expression.get("icon")),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
    )
    // Under the fuel and stop pins: those are the rider's own choices.
    val above = style.layers.map { it.id }.firstOrNull { it == FUEL_LAYER || it == STOP_LAYER || it == RIDER_LAYER }
    if (above != null) style.addLayerBelow(layer, above) else style.addLayer(layer)
}

/** Numbered pins for the rider's own stops (number = place in the trip's stop list). */
private fun setStopPins(style: Style, stops: List<com.recon.dash.trip.TripStop>) {
    val features = stops.mapIndexedNotNull { i, s ->
        if (s.isFuel) return@mapIndexedNotNull null
        val icon = "$STOP_ICON-${i + 1}-${s.name.hashCode()}"
        if (style.getImage(icon) == null) style.addImage(icon, buildStopBitmap(i + 1, s.name))
        Feature.fromGeometry(Point.fromLngLat(s.location.lng, s.location.lat)).also { it.addStringProperty("icon", icon) }
    }
    dropUnusedImages(style, STOP_ICON, features.map { it.getStringProperty("icon") }.toSet())
    val geo = FeatureCollection.fromFeatures(features)
    val existing = style.getSourceAs<GeoJsonSource>(STOP_SOURCE)
    if (existing != null) { existing.setGeoJson(geo); return }
    if (features.isEmpty()) return
    style.addSource(GeoJsonSource(STOP_SOURCE, geo))
    val layer = SymbolLayer(STOP_LAYER, STOP_SOURCE).withProperties(
        PropertyFactory.iconImage(org.maplibre.android.style.expressions.Expression.get("icon")),
        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_TOP),
        PropertyFactory.iconOffset(arrayOf(0f, -PUMP_PX / 2f)),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
    )
    if (style.getLayer(RIDER_LAYER) != null) style.addLayerBelow(layer, RIDER_LAYER) else style.addLayer(layer)
}

/** Blue disc with the stop's number, and its name under it with a dark halo (like the fuel pins). */
private fun buildStopBitmap(number: Int, name: String): Bitmap {
    val s = PUMP_PX
    val label = if (name.length > 22) name.take(21) + "…" else name
    val blue = Color.rgb(0x0A, 0x84, 0xFF)
    val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x16, 0x18, 0x1C) }
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 30f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    val halo = Paint(text).apply { color = Color.rgb(0x16, 0x18, 0x1C); style = Paint.Style.STROKE; strokeWidth = 7f }
    val w = maxOf(s, text.measureText(label).toInt() + 12)
    val bmp = Bitmap.createBitmap(w, s + 40, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = w / 2f
    c.drawCircle(cx, s / 2f, s / 2f, dark)
    c.drawCircle(cx, s / 2f, s / 2f - 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = blue })
    val digit = Paint(text).apply { textSize = 28f }
    c.drawText(number.toString(), cx, s / 2f - (digit.descent() + digit.ascent()) / 2f, digit)
    c.drawText(label, cx, s + 30f, halo)
    c.drawText(label, cx, s + 30f, text)
    return bmp
}

/** Gold disc with a dark petrol pump, and the station's name under it with a dark halo. */
private fun buildFuelBitmap(name: String): Bitmap {
    val s = PUMP_PX
    val label = if (name.length > 22) name.take(21) + "…" else name
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0xF5, 0xC5, 0x42); textSize = 30f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    val halo = Paint(text).apply { color = Color.rgb(0x16, 0x18, 0x1C); style = Paint.Style.STROKE; strokeWidth = 7f }
    val w = maxOf(s, text.measureText(label).toInt() + 12)
    val h = s + 40
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = w / 2f
    val gold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xF5, 0xC5, 0x42) }
    val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x16, 0x18, 0x1C) }
    c.drawCircle(cx, s / 2f, s / 2f, dark)
    c.drawCircle(cx, s / 2f, s / 2f - 3f, gold)
    // Pump body, its window, and the hose.
    val x = cx - s / 2f
    c.drawRoundRect(x + 17f, 15f, x + 33f, 42f, 3f, 3f, dark)
    c.drawRect(x + 20f, 18f, x + 30f, 25f, gold)
    val hose = Paint(dark).apply { style = Paint.Style.STROKE; strokeWidth = 3f; strokeCap = Paint.Cap.ROUND }
    c.drawLine(x + 33f, 20f, x + 39f, 25f, hose)
    c.drawLine(x + 39f, 25f, x + 39f, 36f, hose)
    c.drawLine(x + 39f, 36f, x + 36f, 38f, hose)
    c.drawText(label, cx, s + 30f, halo)
    c.drawText(label, cx, s + 30f, text)
    return bmp
}

/** Show/move/hide the map-pick pin (same red pin as the destination, separate source). */
private fun setPickedPin(style: Style, point: GeoPoint?) {
    val geo = if (point != null) FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(point.lng, point.lat)))
              else FeatureCollection.fromFeatures(emptyList<Feature>())
    val existing = style.getSourceAs<GeoJsonSource>(PICK_SOURCE)
    if (existing != null) { existing.setGeoJson(geo); return }
    if (point == null) return
    style.addSource(GeoJsonSource(PICK_SOURCE, geo))
    style.addLayer(
        SymbolLayer(PICK_LAYER, PICK_SOURCE).withProperties(
            PropertyFactory.iconImage(DEST_ICON),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        )
    )
}

/**
 * Current-location marker — a Google-Maps-style blue arrow that rotates to the rider's travel
 * bearing, above the route line. In follow (live-nav) mode the smoothing glide moves it; here we
 * only make sure the layer exists (and, in preview, place it directly).
 */
private fun applyRider(style: Style, riderLocation: GeoPoint?, riderBearing: Float, followRider: Boolean) {
    riderLocation ?: return
    val pt = Point.fromLngLat(riderLocation.lng, riderLocation.lat)
    val existing = style.getSourceAs<GeoJsonSource>(RIDER_SOURCE)
    if (existing == null) {
        style.addSource(GeoJsonSource(RIDER_SOURCE, Feature.fromGeometry(pt)))
        style.addLayer(
            SymbolLayer(RIDER_LAYER, RIDER_SOURCE).withProperties(
                PropertyFactory.iconImage(RIDER_ICON),
                PropertyFactory.iconRotate(riderBearing),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            )
        )
    } else if (!followRider) {
        existing.setGeoJson(pt)
        style.getLayer(RIDER_LAYER)?.setProperties(PropertyFactory.iconRotate(riderBearing))
    }
}

/** Live nav: uploads the whole route (with line metrics, for the gradient) — once per route. */
private fun setProgressLine(style: Style, points: List<GeoPoint>, traveledFraction: Float) {
    val line = LineString.fromLngLats(if (points.size < 2) emptyList() else points.map { Point.fromLngLat(it.lng, it.lat) })
    val existing = style.getSourceAs<GeoJsonSource>(PROGRESS_SOURCE)
    if (existing != null) {
        existing.setGeoJson(line)
    } else {
        style.addSource(GeoJsonSource(PROGRESS_SOURCE, line, GeoJsonOptions().withLineMetrics(true)))
        val layer = LineLayer(PROGRESS_LAYER, PROGRESS_SOURCE).withProperties(
            PropertyFactory.lineWidth(5.5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        // Below the pins and the rider arrow.
        val below = listOf(DEST_LAYER, ORIGIN_LAYER, RIDER_LAYER).firstOrNull { style.getLayer(it) != null }
        if (below != null) style.addLayerBelow(layer, below) else style.addLayer(layer)
    }
    setProgressSplit(style, traveledFraction)
}

/** Grey up to [fraction] of the route's length, blue after: one property, no geometry upload. */
private fun setProgressSplit(style: Style, fraction: Float) {
    val f = fraction.coerceIn(0f, 1f)
    style.getLayer(PROGRESS_LAYER)?.setProperties(
        PropertyFactory.lineGradient(
            Expression.step(
                Expression.lineProgress(),
                Expression.color(android.graphics.Color.parseColor(TRAVELLED_COLOR)),
                Expression.stop(f, Expression.color(android.graphics.Color.parseColor(AHEAD_COLOR))),
            )
        )
    )
}

/** Create/update a line layer's geometry in place; optionally insert below another layer. */
private fun setLine(
    style: Style, sourceId: String, layerId: String,
    points: List<GeoPoint>, color: String, width: Float, below: String?,
) {
    if (points.size < 2) {
        // Clear stale geometry (e.g. travelled line before the first fix).
        style.getSourceAs<GeoJsonSource>(sourceId)?.setGeoJson(
            LineString.fromLngLats(emptyList())
        )
        return
    }
    val line = LineString.fromLngLats(points.map { Point.fromLngLat(it.lng, it.lat) })
    val existing = style.getSourceAs<GeoJsonSource>(sourceId)
    if (existing != null) {
        existing.setGeoJson(line)
    } else {
        style.addSource(GeoJsonSource(sourceId, line))
        val layer = LineLayer(layerId, sourceId).withProperties(
            PropertyFactory.lineColor(color),
            PropertyFactory.lineWidth(width),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        if (below != null && style.getLayer(below) != null) style.addLayerBelow(layer, below)
        else style.addLayer(layer)
    }
}

/** A ridden track in gold over a dark edge, with the ride list's own marks: a ring where it began, a dot where it ended. */
private fun setRideTrack(style: Style, points: List<GeoPoint>, color: Int) {
    if (points.size < 2) return
    val drawn = style.getSourceAs<GeoJsonSource>(TRACK_SOURCE)
    if (drawn != null) {
        drawn.setGeoJson(LineString.fromLngLats(points.map { Point.fromLngLat(it.lng, it.lat) }))
        style.getSourceAs<GeoJsonSource>("track-start")?.setGeoJson(points.first().let { Point.fromLngLat(it.lng, it.lat) })
        style.getSourceAs<GeoJsonSource>("track-end")?.setGeoJson(points.last().let { Point.fromLngLat(it.lng, it.lat) })
        return
    }
    style.addSource(GeoJsonSource(TRACK_SOURCE, LineString.fromLngLats(points.map { Point.fromLngLat(it.lng, it.lat) })))
    for ((id, color, width) in listOf(Triple(TRACK_EDGE_LAYER, Color.BLACK, 7.5f), Triple(TRACK_LAYER, color, 4.5f))) {
        style.addLayer(
            LineLayer(id, TRACK_SOURCE).withProperties(
                PropertyFactory.lineColor(color),
                PropertyFactory.lineWidth(width),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
        )
    }
    // Circles rather than pictures: nothing to load. The dark edge keeps both apart from the line.
    val edge = Color.BLACK
    val marks = listOf(
        Triple("track-start", points.first(), arrayOf(
            PropertyFactory.circleColor(DarkSurface.toArgb()), PropertyFactory.circleRadius(4.5f),
            PropertyFactory.circleStrokeColor(OnSurface.toArgb()), PropertyFactory.circleStrokeWidth(3f))),
        Triple("track-end", points.last(), arrayOf(
            PropertyFactory.circleColor(color), PropertyFactory.circleRadius(7f))),
    )
    for ((id, p, look) in marks) {
        style.addSource(GeoJsonSource(id, Point.fromLngLat(p.lng, p.lat)))
        style.addLayer(CircleLayer("$id-edge", id).withProperties(PropertyFactory.circleColor(edge), PropertyFactory.circleRadius(10f)))
        style.addLayer(CircleLayer(id, id).withProperties(*look))
    }
}

/** The whole track in view, north up, clear of the status bar and the buttons over the map's top. */
private fun fitTrack(map: MapLibreMap, points: List<GeoPoint>, density: Float, statusBarPx: Int) {
    if (points.size < 2) return
    val b = LatLngBounds.Builder()
    points.forEach { b.include(LatLng(it.lat, it.lng)) }
    val side = (28 * density).toInt()
    runCatching {
        map.moveCamera(CameraUpdateFactory.newLatLngBounds(b.build(), 0.0, 0.0, side, statusBarPx + (48 * density).toInt(), side, side))
        if (map.cameraPosition.zoom > 16.0) map.moveCamera(CameraUpdateFactory.zoomTo(16.0))
    }
}

/** Every one of [points] in view, north up, between what covers the map above and below. */
private fun fitAll(map: MapLibreMap, points: List<GeoPoint>, density: Float, topPx: Int, bottomPx: Int) {
    val side = (36 * density).toInt()
    val north = topPx + (52 * density).toInt()   // a pin stands above its point
    runCatching {
        if (points.distinct().size < 2) {
            map.moveCamera(CameraUpdateFactory.newLatLngBounds(around(points.first()), 0.0, 0.0, side, north, side, bottomPx + side))
        } else {
            val b = LatLngBounds.Builder()
            points.forEach { b.include(LatLng(it.lat, it.lng)) }
            map.moveCamera(CameraUpdateFactory.newLatLngBounds(b.build(), 0.0, 0.0, side, north, side, bottomPx + side))
        }
        if (map.cameraPosition.zoom > 16.0) map.moveCamera(CameraUpdateFactory.zoomTo(16.0))
    }
}

/** Some 500 m to each side: bounds of a single point have no size to fit. */
private fun around(p: GeoPoint): LatLngBounds = LatLngBounds.Builder()
    .include(LatLng(p.lat - 0.0045, p.lng - 0.0045)).include(LatLng(p.lat + 0.0045, p.lng + 0.0045)).build()

private fun bringIntoView(map: MapLibreMap, p: GeoPoint, size: Pair<Int, Int>, density: Float, topPx: Int, bottomPx: Int) {
    val (w, h) = size
    if (w == 0 || h == 0) return
    val at = map.projection.toScreenLocation(LatLng(p.lat, p.lng))
    val edge = 40 * density
    if (at.x in edge..(w - edge) && at.y in (topPx + edge * 1.5f)..(h - bottomPx - edge / 2)) return
    // From where the camera points now, which is not the middle of the screen once [fitAll] has left its margins.
    val now = map.projection.toScreenLocation(map.cameraPosition.target ?: return)
    // The centre that leaves the place in the middle of what can be seen.
    val centre = android.graphics.PointF(now.x + at.x - w / 2f, now.y + at.y - (topPx + h - bottomPx) / 2f)
    map.animateCamera(CameraUpdateFactory.newLatLng(map.projection.fromScreenLocation(centre)), 350)
}

/** The number of the pin nearest to a tap, or null if none is within [reach]. Each is number, x, y. */
internal fun nearestPin(pins: List<Triple<Int, Float, Float>>, x: Float, y: Float, reach: Float): Int? =
    pins.map { (n, px, py) -> n to kotlin.math.hypot(px - x, py - y) }.filter { it.second <= reach }.minByOrNull { it.second }?.first

/** How far above its point the middle of a numbered pin is. */
private const val PLACE_HEAD_DP = 24f

/** Numbered pins: a gold ring, or a full gold pin for the one [selected], which goes on top. */
private fun setPlacePins(style: Style, places: List<NumberedPlace>, selected: Int?, density: Float) {
    val features = places.sortedBy { it.number == selected }.map { p ->
        val on = p.number == selected
        val icon = "$PLACE_ICON-${p.number}-$on"
        if (style.getImage(icon) == null) style.addImage(icon, buildPlaceBitmap(p.number, on, density))
        Feature.fromGeometry(Point.fromLngLat(p.location.lng, p.location.lat)).also { it.addStringProperty("icon", icon) }
    }
    val geo = FeatureCollection.fromFeatures(features)
    val existing = style.getSourceAs<GeoJsonSource>(PLACE_SOURCE)
    if (existing != null) { existing.setGeoJson(geo); return }
    if (features.isEmpty()) return
    style.addSource(GeoJsonSource(PLACE_SOURCE, geo))
    style.addLayer(
        SymbolLayer(PLACE_LAYER, PLACE_SOURCE).withProperties(
            PropertyFactory.iconImage(Expression.get("icon")),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        ),
    )
}

private fun buildPlaceBitmap(number: Int, selected: Boolean, density: Float): Bitmap {
    val r = (if (selected) 18 else 15) * density
    val tail = 8 * density
    val edge = 2.5f * density
    val w = (r * 2 + 4 * density).toInt()
    val bmp = Bitmap.createBitmap(w, (r * 2 + tail + 2 * density).toInt(), Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = w / 2f
    val cy = r + density
    fun paint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    val gold = paint(GoldAccent.toArgb())
    c.drawPath(android.graphics.Path().apply {
        moveTo(cx - r * 0.45f, cy + r * 0.8f); lineTo(cx, cy + r + tail); lineTo(cx + r * 0.45f, cy + r * 0.8f); close()
    }, gold)
    c.drawCircle(cx, cy, r, if (selected) paint(Color.WHITE) else gold)
    c.drawCircle(cx, cy, r - edge, if (selected) gold else paint(DarkSurface.toArgb()))
    val text = paint(if (selected) Color.BLACK else GoldAccent.toArgb()).apply {
        textSize = (if (number > 9) 13 else 15) * density; typeface = android.graphics.Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
    }
    c.drawText(number.toString(), cx, cy - (text.descent() + text.ascent()) / 2f, text)
    return bmp
}

/** The weather over the route line and under the pins: one source, the colour on each feature. */
private fun setWeatherLines(style: Style, stretches: List<com.recon.dash.weather.WeatherStretch>) {
    val geo = FeatureCollection.fromFeatures(
        stretches.map { s ->
            val line = LineString.fromLngLats(s.geometry.map { Point.fromLngLat(it.lng, it.lat) })
            Feature.fromGeometry(line).also {
                it.addStringProperty("color", "#%06X".format(s.hazard.shade(s.likely).toArgb() and 0xFFFFFF))
            }
        },
    )
    val existing = style.getSourceAs<GeoJsonSource>(WEATHER_SOURCE)
    if (existing != null) { existing.setGeoJson(geo); return }
    if (stretches.isEmpty()) return
    style.addSource(GeoJsonSource(WEATHER_SOURCE, geo))
    val layer = LineLayer(WEATHER_LAYER, WEATHER_SOURCE).withProperties(
        PropertyFactory.lineColor(Expression.toColor(Expression.get("color"))),
        PropertyFactory.lineWidth(7.5f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    )
    val pin = style.layers.map { it.id }.firstOrNull { it == DEST_LAYER || it == ORIGIN_LAYER || it == FUEL_LAYER || it == STOP_LAYER }
    when {
        style.getLayer(ROUTE_LAYER) != null -> style.addLayerAbove(layer, ROUTE_LAYER)
        pin != null -> style.addLayerBelow(layer, pin)
        else -> style.addLayer(layer)
    }
}

/** Draw a Google-Maps-style red teardrop pin as a bitmap for the SymbolLayer. */
private fun buildPinBitmap(): Bitmap {
    val w = 72
    val h = 96
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xEA, 0x43, 0x35) }
    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    val cx = w / 2f
    val cy = w / 2f
    val r = w / 2f - 4f
    // Circle head
    canvas.drawCircle(cx, cy, r, red)
    // Tail (triangle to bottom point)
    val path = android.graphics.Path().apply {
        moveTo(cx - r * 0.6f, cy + r * 0.5f)
        lineTo(cx, h.toFloat() - 2f)
        lineTo(cx + r * 0.6f, cy + r * 0.5f)
        close()
    }
    canvas.drawPath(path, red)
    // Inner white dot
    canvas.drawCircle(cx, cy, r * 0.42f, white)
    return bmp
}

/** Start-point indicator: a green dot with a white ring (route origin). */
private fun buildOriginBitmap(): Bitmap {
    val s = 48
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val c = s / 2f
    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    val green = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x34, 0xA8, 0x53) }
    canvas.drawCircle(c, c, c - 2f, white)      // white ring
    canvas.drawCircle(c, c, c - 8f, green)      // green core
    return bmp
}

/** Current location: a Google-Maps-style blue arrow (points "up"; rotated via iconRotate). */
private fun buildRiderArrowBitmap(): Bitmap {
    val s = 64
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val c = s / 2f
    val blue = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x42, 0x85, 0xF4) }
    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    // White circle backing so the arrow reads on any map color.
    canvas.drawCircle(c, c, c - 4f, white)
    // Blue chevron/arrow pointing up.
    val arrow = android.graphics.Path().apply {
        moveTo(c, 10f)                    // tip (top)
        lineTo(s - 14f, s - 14f)          // bottom-right
        lineTo(c, s - 22f)                // notch (center)
        lineTo(14f, s - 14f)              // bottom-left
        close()
    }
    canvas.drawPath(arrow, blue)
    return bmp
}
