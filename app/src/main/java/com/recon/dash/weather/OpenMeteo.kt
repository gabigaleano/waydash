package com.recon.dash.weather

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Hourly forecasts from Open-Meteo.com (no key; CC BY 4.0, so the screens credit it). */
object OpenMeteo {
    private const val TAG = "OpenMeteo"
    private const val BASE = "https://api.open-meteo.com/v1/forecast"
    private const val UA = "RutaLink/1.0 (Android; motorcycle-nav)"
    private const val DAYS = 7
    private const val HOURLY =
        "temperature_2m,precipitation,precipitation_probability,snowfall,weather_code,wind_gusts_10m,visibility"

    /** One forecast per point, in order, or null when the request failed. */
    suspend fun forecast(points: List<GeoPoint>): List<HourlyForecast>? = withContext(Dispatchers.IO) {
        if (points.isEmpty()) return@withContext null
        var conn: HttpURLConnection? = null
        // Only codes and exception types are logged: the messages carry the URL, and so the route.
        try {
            conn = (URL(url(points)).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", UA)
                connectTimeout = 10_000
                readTimeout = 15_000
            }
            val status = conn.responseCode
            if (status != 200) {
                DebugLog.w(TAG) { "HTTP $status" }
                return@withContext null
            }
            val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            parse(body, points.size).also { if (it == null) DebugLog.w(TAG) { "unexpected answer" } }
        } catch (e: Exception) {
            DebugLog.w(TAG) { "request failed: ${e.javaClass.simpleName}" }
            null
        } finally {
            conn?.disconnect()
        }
    }

    /** Two decimals (about 1 km) is all the forecast needs, and all the server learns. */
    internal fun url(points: List<GeoPoint>): String {
        fun list(of: (GeoPoint) -> Double) = points.joinToString(",") { String.format(Locale.US, "%.2f", of(it)) }
        return "$BASE?latitude=${list { it.lat }}&longitude=${list { it.lng }}" +
            "&hourly=$HOURLY&forecast_days=$DAYS&timeformat=unixtime&timezone=GMT"
    }

    /** Several points answer with an array, one point with an object. Null if not [expected] forecasts. */
    internal fun parse(body: String, expected: Int): List<HourlyForecast>? = runCatching {
        val places = if (body.trimStart().startsWith("[")) {
            val array = JSONArray(body)
            List(array.length()) { array.getJSONObject(it) }
        } else listOf(JSONObject(body))
        if (places.size != expected) return null
        places.map { place ->
            val hourly = place.getJSONObject("hourly")
            val time = hourly.getJSONArray("time")
            // optDouble turns a null into NaN and optInt into 0, which is "clear sky": ask first.
            fun numbers(name: String): List<Double?> {
                val values = hourly.optJSONArray(name)
                return List(time.length()) { i ->
                    if (values == null || values.isNull(i)) null else values.optDouble(i).takeUnless { it.isNaN() }
                }
            }
            HourlyForecast(
                times = List(time.length()) { time.getLong(it) },
                temperature = numbers("temperature_2m"),
                precipitation = numbers("precipitation"),
                probability = numbers("precipitation_probability").map { it?.toInt() },
                snowfall = numbers("snowfall"),
                code = numbers("weather_code").map { it?.toInt() },
                gusts = numbers("wind_gusts_10m"),
                visibility = numbers("visibility"),
            )
        }
    }.getOrNull()
}
