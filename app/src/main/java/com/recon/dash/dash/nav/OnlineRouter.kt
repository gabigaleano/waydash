package com.recon.dash.dash.nav

import android.content.Context
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Routes from the internet, for when the offline graph can't. OSRM's public server can't avoid
 * tolls ("Exclude flag combination is not supported"), so a rider who avoids them is routed by the
 * public Valhalla of FOSSGIS, with the very request the offline engine gets. If that one doesn't
 * answer, OSRM: a route that may have tolls, and says so ([ChosenRoute.mayHaveUnwantedToll]).
 * The same when it only gets rid of the tolls by ferry: Buenos Aires to Montevideo came out as
 * 213 km straight across the river, every bridge into Uruguay having a toll.
 */
object OnlineRouter {
    private const val TAG = "OnlineRouter"
    private const val VALHALLA = "https://valhalla1.openstreetmap.de/route"
    private const val UA = "Waydash/1.0 (Android; motorcycle-nav)"
    private const val TIMEOUT_MS = 10_000
    /** The server's terms: one request a second at most, and an app that says its name. */
    private const val MIN_INTERVAL_MS = 1_000L

    private val mutex = Mutex()
    private var lastRequestAtMs = 0L

    /** Parameters as in [Router.route]. */
    suspend fun route(
        context: Context, from: GeoPoint, to: GeoPoint, options: RouteOptions,
        fromHeading: Float? = null, via: List<Via> = emptyList(),
    ): RouterResult {
        val request = Router.buildRequest(from, to, options, fromHeading, via, Router.appLanguage(context))
        return choose(options, valhalla = { valhalla(request) }, osrm = { OsrmClient.route(from, to, fromHeading, via) })
    }

    /** Another request right after one: the public servers take one a second. */
    suspend fun again(
        context: Context, from: GeoPoint, to: GeoPoint, options: RouteOptions, fromHeading: Float? = null, via: List<Via>,
    ): RouterResult {
        kotlinx.coroutines.delay(MIN_INTERVAL_MS)
        return route(context, from, to, options, fromHeading, via)
    }

    internal suspend fun choose(
        options: RouteOptions, valhalla: suspend () -> List<Route>, osrm: suspend () -> RouterResult,
    ): RouterResult {
        val routes = if (options.avoidTolls) ChosenRoute.withoutTolls(valhalla(), options) else emptyList()
        val byRoad = routes.filterNot { it.hasFerry }
        if (byRoad.isNotEmpty()) return RouterResult.Success(byRoad.first(), byRoad.drop(1))
        val other = osrm()
        // By ferry is still better than no route.
        return if (other is RouterResult.Failure && routes.isNotEmpty()) RouterResult.Success(routes.first(), routes.drop(1)) else other
    }

    /** Empty when it fails, for whatever reason. */
    private suspend fun valhalla(request: String): List<Route> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val wait = lastRequestAtMs + MIN_INTERVAL_MS - System.currentTimeMillis()
            if (wait > 0) kotlinx.coroutines.delay(wait.coerceAtMost(MIN_INTERVAL_MS))
            lastRequestAtMs = System.currentTimeMillis()
        }
        try {
            val conn = URL(VALHALLA).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("User-Agent", UA)
                conn.setRequestProperty("X-Client-Id", "Waydash")
                conn.setRequestProperty("Content-Type", "application/json")
                conn.connectTimeout = TIMEOUT_MS
                conn.readTimeout = TIMEOUT_MS
                conn.outputStream.use { it.write(request.toByteArray()) }
                // Its speeds are slower than our graph's: city trips already come out near the corrected
                // offline time (56 min against 56 to La Plata). Corrected again they doubled.
                ValhallaTripParser.parse(conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }, freeFlow = false)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            DebugLog.w(TAG) { "Online Valhalla failed: ${e.message}" }
            emptyList()
        }
    }
}
