package com.recon.dash.dash.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.LruCache
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.map.TileSource
import com.recon.dash.map.VectorTileRasterizer
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

/**
 * OSM raster tile provider with memory + disk cache.
 *
 * Tiles are darkened ONCE at load (invert + desaturate + dim) and the dark bitmap
 * is cached, so the render loop never re-runs the colour matrix per frame — a key
 * power win at 4 fps.
 *
 * While riding, the process is bound to the Tripper's WiFi (no internet), so tiles
 * must come from cache — [prefetch]/[prefetchRoute] populate it while internet is
 * still reachable. Cache misses fetch through whichever network has connectivity
 * (cellular when bound to the dash WiFi), rate-limited to avoid hot loops.
 */
class TileProvider(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext

    /** Text for the dash map, in the app's language. */
    fun text(id: Int): String = appContext.getString(id)

    companion object {
        private const val TAG = "TileProvider"
        private const val MEMORY_CACHE_BYTES = 16 * 1024 * 1024
        /** Map tiles have no transparency: half the memory of full colour, same look on the dash. */
        private val OPAQUE = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        // OSM raster tile server — Play Store compliant, attribution required.
        // Used only as fallback when PMTiles file is not available.
        private const val URL_TEMPLATE =
            "https://tile.openstreetmap.org/%d/%d/%d.png"
        private const val USER_AGENT =
            "ReconDash/1.0 (motorcycle-nav; single-user; contact: github.com/MinotaurG)"
        private const val MAX_PREFETCH_TILES = 600
        private const val MIN_FETCH_GAP_MS = 250L // OSM rate limit: max 2 req/s
        private const val LOG_EVERY = 50L         // emit a TILESTAT line every N tile lookups
        // Online vector tiles (OpenMapTiles schema, like the offline map) for places the offline
        // map doesn't cover: drawn by the same rasterizer, so the dash looks the same everywhere.
        private const val VECTOR_TILEJSON = "https://tiles.openfreemap.org/planet"
        private const val VECTOR_MAX_ZOOM = 14
    }

    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val diskDir = File(context.cacheDir, "tiles_osm").apply { mkdirs() }
    // Sized by bytes, not count: the 526x300 view needs ~6-12 tiles (more while rotating), and 300
    // full-colour tiles could reach ~77 MB. 16 MB holds ~128 tiles at 256x256 RGB_565.
    private val memory = object : LruCache<String, Bitmap>(MEMORY_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    init {
        // Give the tiles back when Android runs short of memory (the disk cache keeps them).
        context.applicationContext.registerComponentCallbacks(object : android.content.ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) memory.trimToSize(MEMORY_CACHE_BYTES / 4)
            }
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}
            @Deprecated("Deprecated in Java")
            override fun onLowMemory() { memory.evictAll() }
        })
    }
    private val inflight = ConcurrentHashMap.newKeySet<String>()
    private val pmtiles = TileSource(context)
    private val vectorDir = File(context.cacheDir, "tiles_vector").apply { mkdirs() }
    @Volatile private var vectorUrl: String? = null
    @Volatile private var vectorDown = false   // TileJSON unreachable: stop trying for this session
    // The rasterizer only reads the disk cache; downloads happen before it is called, outside
    // its lock, so one slow download doesn't hold up every other tile.
    private val onlineVector = VectorTileRasterizer({ z, x, y -> cachedVector(z, x, y) }, VECTOR_MAX_ZOOM)
    private val vectorLocks = ConcurrentHashMap<String, Any>()
    private val waterTile: Bitmap by lazy {
        Bitmap.createBitmap(256, 256, Bitmap.Config.RGB_565).apply { eraseColor(VectorTileRasterizer.WATER) }
    }
    private val names = LruCache<String, List<VectorTileRasterizer.NamedRoad>>(48)
    private val namesInflight = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var lastFetchAt = 0L

    /**
     * Re-open the offline pmtiles + drop cached tiles. Call after a region download so a
     * long-lived provider serves the newly-installed region instead of stale online tiles.
     */
    fun reloadOfflineTiles() {
        pmtiles.reload()
        memory.evictAll()
        DebugLog.i(TAG) { "TileProvider reloaded offline tiles (hasPMTiles=${pmtiles.hasPMTiles})" }
    }

    // Tile-source telemetry: how many tiles came from the offline PMTiles bundle vs. had to be
    // fetched online. Logged every LOG_EVERY tiles so a ride's offline-vs-online map coverage is
    // visible in the log (previously we could only INFER online fallback).
    private val pmtilesHits = java.util.concurrent.atomic.AtomicLong(0)
    private val onlineMisses = java.util.concurrent.atomic.AtomicLong(0)
    private fun logTileStatsMaybe() {
        val h = pmtilesHits.get(); val m = onlineMisses.get()
        if ((h + m) % LOG_EVERY == 0L && (h + m) > 0) {
            DebugLog.i(TAG) { "TILESTAT pmtilesHit=$h onlineMiss=$m (${if (h + m > 0) (h * 100 / (h + m)) else 0}% offline)" }
        }
    }

    /** Non-blocking: returns the cached tile, else kicks off async load. */
    fun get(z: Int, x: Int, y: Int): Bitmap? {
        val max = 1 shl z
        if (y < 0 || y >= max) return null
        val xw = ((x % max) + max) % max
        val key = "$z/$xw/$y"

        memory.get(key)?.let { return it }

        // Vector offline map (the all-India MVT pmtiles): rasterizing takes tens of ms, so it runs
        // off the render thread like a network fetch; the tile appears on a following frame.
        val vector = pmtiles.hasPMTiles && pmtiles.isVector

        // Synchronous PMTiles lookup for RASTER archives (fast — local file seek + PNG decode)
        if (pmtiles.hasPMTiles && !vector) {
            val bmp = pmtiles.getTile(z, xw, y)
            if (bmp != null) {
                pmtilesHits.incrementAndGet(); logTileStatsMaybe()
                memory.put(key, bmp)
                return bmp
            }
        }

        if (inflight.add(key)) {
            scope.launch(Dispatchers.IO) {
                try {
                    val offline = if (vector) pmtiles.getTile(z, xw, y) else null
                    // Not served from the offline bundle -> disk cache / online fetch.
                    if (offline != null) pmtilesHits.incrementAndGet() else onlineMisses.incrementAndGet()
                    logTileStatsMaybe()
                    val raw = offline ?: onlineVectorTile(z, xw, y) ?: loadDisk(key) ?: fetch(z, xw, y, key)
                    if (raw != null) memory.put(key, raw)
                } finally {
                    inflight.remove(key)
                }
            }
        }
        return null
    }

    /** Prefetch tiles around a point (and optionally a straight corridor) into disk. */
    fun prefetch(lat: Double, lng: Double, fromLat: Double? = null, fromLng: Double? = null) {
        scope.launch(Dispatchers.IO) {
            val corridor = buildList {
                add(lat to lng)
                if (fromLat != null && fromLng != null) for (i in 0..8) {
                    val f = i / 8.0
                    add(fromLat + (lat - fromLat) * f to fromLng + (lng - fromLng) * f)
                }
            }
            if (prefetchVector(corridor)) return@launch
            var count = 0
            // 11..20 so the rider's vicinity has tiles at every zoom level offline
            // (default nav zoom is now 19, max 20).
            for (z in 11..20) {
                val radius = if (z in 15..16) 2 else 1
                count += prefetchAround(lat, lng, z, radius)
                if (fromLat != null && fromLng != null) {
                    count += prefetchAround(fromLat, fromLng, z, radius)
                    if (z in 12..13) for (i in 1..8) {
                        val f = i / 9.0
                        count += prefetchAround(fromLat + (lat - fromLat) * f, fromLng + (lng - fromLng) * f, z, 1)
                    }
                }
                if (count > MAX_PREFETCH_TILES) break
            }
            DebugLog.i(TAG) { "Prefetch (point) done — ~$count tiles ensured" }
        }
    }

    /** Prefetch tiles along the actual route polyline so offline riding has coverage. */
    fun prefetchRoute(route: List<GeoPoint>) {
        if (route.size < 2) return
        scope.launch(Dispatchers.IO) {
            if (prefetchVector(route.map { it.lat to it.lng })) return@launch
            var count = 0
            // Sample the polyline so we don't fetch a tile for every vertex.
            for (z in 12..16) {
                val seen = HashSet<String>()
                val step = if (z >= 15) 1 else 3
                var i = 0
                while (i < route.size) {
                    val p = route[i]
                    val cx = Mercator.lngToTileX(p.lng, z).toInt()
                    val cy = Mercator.latToTileY(p.lat, z).toInt()
                    val r = if (z >= 15) 1 else 0
                    for (dx in -r..r) for (dy in -r..r) {
                        val key = "$z/${cx + dx}/${cy + dy}"
                        if (seen.add(key) && !diskFile(key).exists()) {
                            fetchKey(z, cx + dx, cy + dy, key, decode = false); count++
                        }
                    }
                    i += step
                    if (count > MAX_PREFETCH_TILES) break
                }
                if (count > MAX_PREFETCH_TILES) break
            }
            DebugLog.i(TAG) { "Prefetch (route) done — ~$count tiles ensured" }
        }
    }

    private fun prefetchAround(lat: Double, lng: Double, z: Int, radius: Int): Int {
        val cx = Mercator.lngToTileX(lng, z).toInt()
        val cy = Mercator.latToTileY(lat, z).toInt()
        var n = 0
        for (dx in -radius..radius) for (dy in -radius..radius) {
            val x = cx + dx; val y = cy + dy
            if (y < 0 || y >= (1 shl z)) continue
            val key = "$z/$x/$y"
            if (!diskFile(key).exists()) { fetchKey(z, x, y, key, decode = false); n++ }
        }
        return n
    }

    /**
     * Downloads the online vector tiles (zoom 14, one ring around each point) a ride will need,
     * so the simple map works on the dash's WiFi, which has no internet. Tiles the offline map
     * already has are skipped. False when the vector source can't be reached, so the caller
     * falls back to the OSM pictures.
     */
    private fun prefetchVector(points: List<Pair<Double, Double>>): Boolean {
        val z = VECTOR_MAX_ZOOM
        val seen = HashSet<String>()
        var n = 0
        for ((lat, lng) in points) {
            val cx = Mercator.lngToTileX(lng, z).toInt()
            val cy = Mercator.latToTileY(lat, z).toInt()
            for (dx in -1..1) for (dy in -1..1) {
                val x = cx + dx; val y = cy + dy
                if (!seen.add("$x/$y") || vectorFile(z, x, y).exists()) continue
                if (pmtiles.hasPMTiles && pmtiles.getTile(z, x, y) != null) continue
                if (vectorBytes(z, x, y) == null && vectorDown) return false
                n++
                if (n > MAX_PREFETCH_TILES) break
            }
        }
        DebugLog.i(TAG) { "Prefetch (vector) done — $n tiles downloaded" }
        return true
    }

    /**
     * Named roads around a point (world fractions, see [VectorTileRasterizer.NamedRoad]) for the
     * street labels. Never blocks: tiles not loaded yet are fetched in the background and show up
     * on a later frame. Empty where the map comes from OSM pictures, which carry their own names.
     */
    fun roadNames(lat: Double, lng: Double, radiusTiles: Int = 1): List<VectorTileRasterizer.NamedRoad> {
        val z = VECTOR_MAX_ZOOM
        val cx = Mercator.lngToTileX(lng, z).toInt()
        val cy = Mercator.latToTileY(lat, z).toInt()
        val out = ArrayList<VectorTileRasterizer.NamedRoad>()
        for (dx in -radiusTiles..radiusTiles) for (dy in -radiusTiles..radiusTiles) {
            val x = cx + dx; val y = cy + dy
            val key = "$z/$x/$y"
            val got = names.get(key)
            if (got != null) { out.addAll(got); continue }
            if (namesInflight.add(key)) scope.launch(Dispatchers.IO) {
                try {
                    val list = (if (pmtiles.hasPMTiles && pmtiles.isVector) pmtiles.roadNames(z, x, y) else null)
                        ?: if (ensureVector(z, x, y) != null) onlineVector.roadNames(z, x, y) else null
                    names.put(key, list ?: emptyList())
                } finally {
                    namesInflight.remove(key)
                }
            }
        }
        return out
    }

    /** Online vector tile drawn like the offline map; plain water where the source has no data. */
    private fun onlineVectorTile(z: Int, x: Int, y: Int): Bitmap? {
        val dz = (z - VECTOR_MAX_ZOOM).coerceAtLeast(0)
        val bytes = ensureVector(z - dz, x shr dz, y shr dz) ?: return null
        return if (bytes.isEmpty()) waterTile else onlineVector.render(z, x, y)
    }

    private fun vectorFile(z: Int, x: Int, y: Int) = File(vectorDir, "${z}_${x}_$y.pbf")

    private fun cachedVector(z: Int, x: Int, y: Int): ByteArray? =
        vectorFile(z, x, y).takeIf { it.exists() }?.readBytes()?.takeIf { it.isNotEmpty() }

    /** Raw vector tile from the disk cache, else downloaded (and cached); null when unavailable. */
    private fun vectorBytes(z: Int, x: Int, y: Int): ByteArray? = ensureVector(z, x, y)?.takeIf { it.isNotEmpty() }

    /** Tile bytes (empty = the source has nothing there, e.g. open sea), downloading once if needed. */
    private fun ensureVector(z: Int, x: Int, y: Int): ByteArray? {
        val f = vectorFile(z, x, y)
        if (f.exists()) return f.readBytes()
        if (vectorDown) return null
        synchronized(vectorLocks.getOrPut("$z/$x/$y") { Any() }) {
            if (f.exists()) return f.readBytes()
            val template = vectorUrl ?: resolveVectorUrl() ?: return null
            val bytes = download(template.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")) ?: return null
            val raw = if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte())
                GZIPInputStream(bytes.inputStream()).use { it.readBytes() } else bytes
            f.writeBytes(raw)
            return raw
        }
    }

    /** The tile URL template comes from the TileJSON (it carries the data version). */
    @Synchronized
    private fun resolveVectorUrl(): String? {
        vectorUrl?.let { return it }
        val json = download(VECTOR_TILEJSON) ?: run { vectorDown = true; return null }
        val url = runCatching { org.json.JSONObject(String(json)).getJSONArray("tiles").getString(0) }.getOrNull()
        if (url == null) vectorDown = true
        vectorUrl = url
        return url
    }

    private fun download(address: String): ByteArray? = try {
        val url = URL(address)
        val conn = (internetNetwork()?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        conn.setRequestProperty("User-Agent", USER_AGENT)
        conn.connectTimeout = 8_000
        conn.readTimeout = 8_000
        val code = conn.responseCode
        val body = if (code == 200) conn.inputStream.use { it.readBytes() } else if (code == 204) ByteArray(0) else null
        conn.disconnect()
        body
    } catch (e: Exception) {
        DebugLog.w(TAG) { "Vector fetch $address failed: ${e.message}" }
        null
    }

    // ── Internals ─────────────────────────────────────────────────────────

    private fun diskFile(key: String) = File(diskDir, key.replace('/', '_') + ".png")

    private fun loadDisk(key: String): Bitmap? {
        val f = diskFile(key)
        if (!f.exists()) return null
        return BitmapFactory.decodeFile(f.absolutePath, OPAQUE)
    }

    private fun fetch(z: Int, x: Int, y: Int, key: String): Bitmap? = fetchKey(z, x, y, key)

    /** Downloads a tile to the disk cache; [decode] false (prefetch) skips building a bitmap nobody shows. */
    private fun fetchKey(z: Int, x: Int, y: Int, key: String, decode: Boolean = true): Bitmap? {
        val max = 1 shl z
        if (y < 0 || y >= max) return null
        // Rate-limit network fetches to avoid hot loops on the radio.
        val now = System.currentTimeMillis()
        val wait = MIN_FETCH_GAP_MS - (now - lastFetchAt)
        if (wait > 0) try { Thread.sleep(wait) } catch (_: InterruptedException) {}
        lastFetchAt = System.currentTimeMillis()

        val net = internetNetwork()
        return try {
            val url = URL(URL_TEMPLATE.format(z, x, ((y % max) + max) % max))
            val conn = (net?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            val bytes = conn.inputStream.use { it.readBytes() }
            conn.disconnect()
            diskFile(key).writeBytes(bytes)
            if (decode) BitmapFactory.decodeByteArray(bytes, 0, bytes.size, OPAQUE) else null
        } catch (e: Exception) {
            DebugLog.w(TAG) { "Tile $key fetch failed: ${e.message}" }
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun internetNetwork(): Network? =
        cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } == true
        }
}
