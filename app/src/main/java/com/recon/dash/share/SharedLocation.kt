package com.recon.dash.share

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.search.PhotonClient
import com.recon.dash.search.SearchOutcome
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/** A destination shared into the app (Google Maps "Share", Waze, any geo: link). */
data class SharedDestination(val name: String, val location: GeoPoint)

/**
 * Turns whatever another app shares — Google Maps' "Share" text (name, address, short link),
 * a full Maps URL, a Waze link, a geo: or google.navigation: URI — into a destination.
 *
 * Order: coordinates in the text/URL → follow short-link redirects (maps.app.goo.gl, waze.com/ul/h…)
 * and look again → geocode the shared name/address with the app's normal search (online, then the
 * offline index). The route is then computed by Recon Dash as usual.
 */
object SharedLocation {
    private const val TAG = "SharedLocation"
    private const val MAX_REDIRECTS = 6
    private const val TIMEOUT_MS = 8_000

    private val NUM = """(-?\d{1,3}\.\d+)"""
    private val SEP = """\s*(?:,|%2C)\s*"""
    // Ordered by reliability: Maps' place pin (!3d!4d) beats the viewport centre (@lat,lng).
    private val PATTERNS = listOf(
        Regex("""!3d$NUM!4d$NUM"""),
        Regex("""(?:geo:|google\.navigation:q=)$NUM$SEP$NUM"""),
        Regex("""[?&](?:q|query|ll|daddr|destination|center|to)=(?:loc:)?$NUM$SEP$NUM""", RegexOption.IGNORE_CASE),
        Regex("""@$NUM,$NUM"""),
    )
    // Directions links (/maps/dir/origin/destination/): the destination is the LAST waypoint.
    private val DIR_SEGMENT = Regex("""/$NUM$SEP$NUM(?=/|$|\?)""")
    private val URL_RE = Regex("""(?:https?://|geo:|google\.navigation:)\S+""", RegexOption.IGNORE_CASE)

    /** First link-like token in a shared text, or null. */
    internal fun extractUrl(text: String): String? =
        if (isLocationUri(text)) text.trim() else URL_RE.find(text)?.value?.trimEnd(')', '.', ',')

    /** All of [text] is one geo: / google.navigation: link. Some apps leave spaces in its label. */
    private fun isLocationUri(text: String) = Regex("""^\s*(?:geo|google\.navigation):[^\n]*$""", RegexOption.IGNORE_CASE).matches(text.trimEnd())

    /** Coordinates embedded in [s] (URL or text), or null. Rejects 0,0 and out-of-range values. */
    internal fun coordinatesIn(s: String): GeoPoint? {
        val dirIdx = s.indexOf("/dir/")
        if (dirIdx >= 0) {
            val path = s.substring(dirIdx).substringBefore('@').substringBefore("/data=")
            DIR_SEGMENT.findAll(path).lastOrNull()?.let { m ->
                val lat = m.groupValues[1].toDouble(); val lng = m.groupValues[2].toDouble()
                if (lat in -90.0..90.0 && lng in -180.0..180.0) return GeoPoint(lat, lng)
            }
        }
        for (re in PATTERNS) {
            for (m in re.findAll(s)) {
                val lat = m.groupValues[1].toDoubleOrNull() ?: continue
                val lng = m.groupValues[2].toDoubleOrNull() ?: continue
                if (lat in -90.0..90.0 && lng in -180.0..180.0 && !(lat == 0.0 && lng == 0.0)) {
                    return GeoPoint(lat, lng)
                }
            }
        }
        return null
    }

    /** Place name from a Maps URL path (/maps/place/Obelisco+de+Buenos+Aires/@…), or a geo: label (q=lat,lng(Obelisco)). */
    internal fun nameFromUrl(url: String): String? {
        val seg = Regex("""/place/([^/@?]+)""").find(url)?.groupValues?.get(1)
            ?: Regex("""[?&](?:q|query)=([^&]+)""").find(url)?.groupValues?.get(1)
            ?: return null
        val decoded = runCatching { URLDecoder.decode(seg, "UTF-8") }.getOrDefault(seg).trim()
        val name = if (coordinatesIn("geo:$decoded") == null) decoded else decoded.substringAfter('(', "").removeSuffix(")").trim()
        return name.ifBlank { null }
    }

    /** The human part of a shared text: every non-link line (Maps shares "Name\nAddress\nlink"). */
    internal fun textLines(text: String): List<String> =
        if (isLocationUri(text)) emptyList() else text.lines().map { line -> URL_RE.replace(line, "").trim() }.filter { it.isNotBlank() }

    /** Resolve a shared text/URI to a destination; null when nothing usable was found. */
    suspend fun resolve(shared: String, biasLat: Double?, biasLng: Double?): SharedDestination? =
        withContext(Dispatchers.IO) {
            val text = shared.trim()
            val lines = textLines(text)
            var url = extractUrl(text)
            DebugLog.i(TAG) { "resolve: lines=${lines.size} url=${url?.take(80)}" }

            fun nameFor(u: String?): String =
                lines.firstOrNull() ?: u?.let { nameFromUrl(it) } ?: if (java.util.Locale.getDefault().language == "es") "Ubicación compartida" else "Shared location"

            coordinatesIn(text)?.let { return@withContext SharedDestination(nameFor(url), it) }

            // Short links (maps.app.goo.gl, goo.gl/maps, waze.com/ul/h…) hide the coordinates
            // behind redirects — follow them by hand and look at every hop.
            if (url != null && url.startsWith("http", ignoreCase = true)) {
                for (hop in followRedirects(url)) {
                    url = hop
                    coordinatesIn(hop)?.let { return@withContext SharedDestination(nameFor(hop), it) }
                }
            }

            // No coordinates anywhere: geocode the name + address (or the name from the URL).
            val query = lines.take(2).joinToString(", ").ifBlank { url?.let { nameFromUrl(it) } ?: "" }
            if (query.length < 2) return@withContext null
            val outcome = runCatching { PhotonClient.search(query, biasLat, biasLng) }.getOrNull()
            val hit = (outcome as? SearchOutcome.Success)?.results?.firstOrNull()
                ?: return@withContext null
            DebugLog.i(TAG) { "geocoded shared text → ${hit.name}" }
            SharedDestination(lines.firstOrNull() ?: hit.name, hit.location)
        }

    /** Every URL visited while following redirects from [start] (excluding [start]). */
    private fun followRedirects(start: String): List<String> {
        val hops = ArrayList<String>()
        var current = start
        repeat(MAX_REDIRECTS) {
            val conn = runCatching {
                (URL(current).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) RutaLink")
                }
            }.getOrNull() ?: return hops
            try {
                val code = conn.responseCode
                val loc = conn.getHeaderField("Location")
                if (code !in 300..399 || loc.isNullOrBlank()) {
                    // Final page: Maps sometimes puts the place only in the HTML (og/meta tags).
                    if (code in 200..299) {
                        val head = conn.inputStream.use { s ->
                            val buf = ByteArray(64 * 1024); val n = s.read(buf); if (n > 0) String(buf, 0, n) else ""
                        }
                        coordinatesIn(head)?.let { hops.add("geo:${it.lat},${it.lng}") }
                    }
                    return hops
                }
                current = URL(URL(current), loc).toString()
                hops.add(current)
            } catch (e: Exception) {
                DebugLog.w(TAG) { "redirect failed: ${e.message}" }
                return hops
            } finally {
                conn.disconnect()
            }
        }
        return hops
    }
}
