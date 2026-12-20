package com.recon.dash.data

import android.content.Context
import android.net.ConnectivityManager
import com.recon.dash.BuildConfig
import com.recon.dash.dash.nav.Router
import com.recon.dash.search.OfflineSearch
import com.recon.dash.util.DebugLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/** The three downloadable pieces of a region. */
enum class RegionAsset(val label: String) { ROUTING("routing"), MAP("map"), SEARCH("search") }

/** One downloadable file of the region, as described by the manifest. [url] is already absolute. */
data class AssetInfo(
    val version: String,
    val url: String,
    val bytes: Long,
    val sizeMb: Int,
    val sha256: String?,
    val gzip: Boolean = false,
    /** Size on disk after install (differs from [sizeMb] for gzip assets). */
    val installedMb: Int = sizeMb,
)

/** Bounding box of the region: [minLon, minLat, maxLon, maxLat]. */
data class RegionBounds(val minLon: Double, val minLat: Double, val maxLon: Double, val maxLat: Double) {
    fun contains(lat: Double, lng: Double) = lat in minLat..maxLat && lng in minLon..maxLon
}

/**
 * Parsed region manifest (schema 4) — written by tools/region-build/make_manifest.py:
 *   { schema, region: {id, name, bounds}, version, routing: {...}, map: {...}, search: {...}, attribution }
 * Asset urls may be relative to the manifest url.
 */
data class RegionManifest(
    val id: String,
    val name: String,
    val bounds: RegionBounds?,
    val version: String,
    val routing: AssetInfo,
    val map: AssetInfo,
    val search: AssetInfo?,
    val attribution: String,
) {
    fun asset(kind: RegionAsset): AssetInfo? = when (kind) {
        RegionAsset.ROUTING -> routing
        RegionAsset.MAP -> map
        RegionAsset.SEARCH -> search
    }
    val totalDownloadMb: Int get() = routing.sizeMb + map.sizeMb + (search?.sizeMb ?: 0)
    val totalInstalledMb: Int get() = routing.installedMb + map.installedMb + (search?.installedMb ?: 0)
}

sealed class DownloadState {
    object Idle : DownloadState()
    data class Downloading(val progress: Float, val regionName: String) : DownloadState()
    data class Complete(val regionName: String) : DownloadState()
    data class Failed(val message: String) : DownloadState()
}

/**
 * Offline data for ONE region (e.g. Argentina): Valhalla routing extract, PMTiles display map and
 * the offline search index. What to download comes from a manifest (BuildConfig.REGION_MANIFEST_URL,
 * overridable at runtime via [setManifestUrl]); bumping data is a manifest edit, no app update.
 *
 * Downloads run in a process-lifetime scope (leaving the screen doesn't cancel them), go to a
 * `.part` file next to the target (resumable with HTTP Range), are SHA-256 verified, then renamed
 * into place so a failed download never corrupts an installed asset.
 */
@Singleton
class RegionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val router: Router,
) {
    companion object {
        private const val TAG = "RegionManager"
        private const val BUFFER_SIZE = 64 * 1024
        private const val PMTILES_DIR = "pmtiles"
        private const val PMTILES_FILE = "region.pmtiles"  // TileSource reads this exact name
        private const val MANIFEST_CACHE = "region_manifest.json"

        /** Parses a schema-4 manifest; relative asset urls resolve against [baseUrl]. */
        internal fun parseManifest(json: String, baseUrl: String): RegionManifest {
            val o = JSONObject(json)
            require(o.optInt("schema", 0) >= 4) { "unsupported manifest schema ${o.optInt("schema")}" }
            fun asset(a: JSONObject) = AssetInfo(
                version = a.optString("version", o.optString("version", "?")),
                url = URL(URL(baseUrl), a.getString("url")).toString(),
                bytes = a.optLong("bytes", 0L),
                sizeMb = a.optInt("sizeMb", 0),
                sha256 = a.optString("sha256").takeIf { it.length == 64 },
                gzip = a.optBoolean("gzip", false),
                installedMb = a.optInt("installedMb", a.optInt("sizeMb", 0)),
            )
            val r = o.getJSONObject("region")
            val b = r.optJSONArray("bounds")
            return RegionManifest(
                id = r.getString("id"),
                name = r.optString("name", r.getString("id")),
                bounds = b?.takeIf { it.length() == 4 }?.let {
                    RegionBounds(it.getDouble(0), it.getDouble(1), it.getDouble(2), it.getDouble(3))
                },
                version = o.optString("version", "?"),
                routing = asset(o.getJSONObject("routing")),
                map = asset(o.getJSONObject("map")),
                search = o.optJSONObject("search")?.let(::asset),
                attribution = o.optString("attribution", "© OpenStreetMap contributors"),
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

    private val _downloadState = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val downloadState = _downloadState.asStateFlow()

    private val prefs = context.getSharedPreferences("region_manager", Context.MODE_PRIVATE)

    private fun fileFor(kind: RegionAsset): File = when (kind) {
        RegionAsset.ROUTING -> router.tileExtractFile
        RegionAsset.MAP -> File(File(context.filesDir, PMTILES_DIR), PMTILES_FILE)
        RegionAsset.SEARCH -> OfflineSearch.file(context)
    }

    // ── Manifest ────────────────────────────────────────────────────────────

    @Volatile private var cachedManifest: RegionManifest? = null
    private val manifestCacheFile: File get() = File(context.filesDir, MANIFEST_CACHE)

    val manifestUrl: String
        get() = prefs.getString("manifest_url", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.REGION_MANIFEST_URL

    /** Point the app at another region's manifest (e.g. a local test server). Blank = default. */
    fun setManifestUrl(url: String?) {
        prefs.edit().putString("manifest_url", url?.trim()).apply()
        cachedManifest = null
    }

    /** Manifest from the network (cached in memory + disk so prompts work offline). */
    suspend fun manifest(forceRefresh: Boolean = false): RegionManifest? = withContext(Dispatchers.IO) {
        if (!forceRefresh) cachedManifest?.let { return@withContext it }
        val base = manifestUrl
        val json = runCatching {
            if (base.isBlank()) error("no manifest url configured")
            val conn = (URL(base).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 30_000
            }
            conn.inputStream.bufferedReader().use { it.readText() }.also { conn.disconnect() }
        }.getOrElse { e ->
            DebugLog.w(TAG) { "Manifest fetch failed (${e.message}); using disk cache" }
            null
        }
        val text = json ?: manifestCacheFile.takeIf { it.exists() }?.readText() ?: return@withContext null
        runCatching {
            parseManifest(text, prefs.getString("manifest_base", null).takeIf { json == null } ?: base)
                .also {
                    cachedManifest = it
                    if (json != null) {
                        manifestCacheFile.writeText(json)
                        prefs.edit().putString("manifest_base", base).apply()
                    }
                }
        }.getOrElse { e -> DebugLog.e(TAG, { "Manifest parse failed: ${e.message}" }, e); null }
    }

    /** Last known manifest without touching the network (null if never fetched). */
    fun cachedManifest(): RegionManifest? = cachedManifest ?: runCatching {
        manifestCacheFile.takeIf { it.exists() }?.readText()?.let {
            parseManifest(it, prefs.getString("manifest_base", manifestUrl) ?: manifestUrl)
        }?.also { cachedManifest = it }
    }.getOrNull()

    // ── Coverage ────────────────────────────────────────────────────────────

    /** Name of the configured region (for prompts), from the cached manifest. */
    fun regionName(): String? = cachedManifest()?.name

    /** True when the coordinate is inside the configured region's bounding box. */
    fun isInRegion(lat: Double, lng: Double): Boolean = cachedManifest()?.bounds?.contains(lat, lng) ?: false

    // ── Install state ───────────────────────────────────────────────────────

    fun isInstalled(kind: RegionAsset): Boolean = fileFor(kind).let { it.exists() && it.length() > 0 }
    fun isRoutingInstalled(): Boolean = isInstalled(RegionAsset.ROUTING)

    fun installedVersion(kind: RegionAsset): String? = prefs.getString("installed_${kind.label}_version", null)

    /** True when installed and the manifest offers a different version. */
    fun updateAvailable(kind: RegionAsset): Boolean {
        val installed = installedVersion(kind) ?: return false
        val latest = cachedManifest?.asset(kind)?.version ?: return false
        return isInstalled(kind) && installed != latest
    }

    fun installedSizeMb(): Int =
        (RegionAsset.entries.sumOf { k -> fileFor(k).takeIf { it.exists() }?.length() ?: 0L } / (1024 * 1024)).toInt()

    /** True on a metered connection (mobile data) — the UI warns before a ~1.5 GB download. */
    fun isMetered(): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: false

    // ── Downloads ───────────────────────────────────────────────────────────

    val isDownloading: Boolean get() = downloadJob?.isActive == true

    /** Download one asset (or every asset when [kind] is null) in the background. */
    fun download(kind: RegionAsset? = null) {
        if (isDownloading) return
        downloadJob = scope.launch {
            val manifest = manifest(forceRefresh = true) ?: run {
                _downloadState.value = DownloadState.Failed(context.getString(com.recon.dash.R.string.region_manifest_failed))
                return@launch
            }
            val kinds = (kind?.let { listOf(it) } ?: RegionAsset.entries).filter { manifest.asset(it) != null }
            val total = kinds.sumOf { manifest.asset(it)!!.bytes.coerceAtLeast(1) }.toFloat()
            var done = 0L
            for (k in kinds) {
                val info = manifest.asset(k)!!
                val title = "${manifest.name} ${k.label}"
                try {
                    install(k, info, title) { bytes ->
                        _downloadState.value = DownloadState.Downloading(((done + bytes) / total).coerceIn(0f, 1f), title)
                    }
                    done += info.bytes
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    DebugLog.e(TAG, { "$title download failed: ${e.message}" }, e)
                    _downloadState.value = DownloadState.Failed(context.getString(com.recon.dash.R.string.region_download_failed, title, e.message ?: ""))
                    return@launch
                }
            }
            _downloadState.value = DownloadState.Complete(
                if (kind == null) manifest.name else "${manifest.name} ${kind.label}")
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        _downloadState.value = DownloadState.Idle
    }

    private suspend fun install(kind: RegionAsset, info: AssetInfo, title: String, onProgress: (Long) -> Unit) {
        val dest = fileFor(kind)
        dest.parentFile?.mkdirs()
        // .part lives next to the destination so the final rename is atomic (same filesystem).
        val part = File(dest.parentFile, dest.name + ".part")
        _downloadState.value = DownloadState.Downloading(0f, title)

        if (info.gzip) {
            // Compressed asset: always a fresh download (no resume), inflated on the fly, the
            // checksum covers the compressed bytes as published.
            part.delete()
            val digest = MessageDigest.getInstance("SHA-256")
            val conn = open(info.url, 0)
            CountingInputStream(conn.inputStream, 0, onProgress).use { raw ->
                GZIPInputStream(DigestInputStream(raw, digest), BUFFER_SIZE).use { input ->
                    FileOutputStream(part).use { out -> copy(input, out) }
                }
            }
            conn.disconnect()
            verify(info, digest, part)
        } else {
            // Plain asset: resume a previous partial download with an HTTP Range request.
            val digest = MessageDigest.getInstance("SHA-256")
            var have = if (part.exists()) part.length() else 0L
            if (have > info.bytes && info.bytes > 0) { part.delete(); have = 0L }
            val conn = open(info.url, have)
            val resumed = have > 0 && conn.responseCode == HttpURLConnection.HTTP_PARTIAL
            if (resumed) {
                part.inputStream().use { copyToDigest(it, digest) }
                DebugLog.i(TAG) { "$title: resuming at ${have / 1024 / 1024} MB" }
            } else have = 0L
            CountingInputStream(conn.inputStream, have, onProgress).use { input ->
                FileOutputStream(part, resumed).use { out -> copy(DigestInputStream(input, digest), out) }
            }
            conn.disconnect()
            verify(info, digest, part)
        }

        // Swap in the new file. Release whatever holds the old one first.
        if (kind == RegionAsset.SEARCH) { OfflineSearch.close(); com.recon.dash.speed.SpeedLimits.reset(); com.recon.dash.camera.Cameras.reset() }
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) { part.copyTo(dest, overwrite = true); part.delete() }
        prefs.edit().putString("installed_${kind.label}_version", info.version).apply()
        if (kind == RegionAsset.ROUTING) router.reload()
        DebugLog.i(TAG) { "$title installed (${dest.length() / 1024 / 1024} MB, v${info.version})" }
    }

    private fun open(url: String, from: Long): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("Accept-Encoding", "identity")
            if (from > 0) setRequestProperty("Range", "bytes=$from-")
            if (responseCode !in 200..299) throw java.io.IOException("HTTP $responseCode for $url")
        }

    private suspend fun copy(input: InputStream, out: FileOutputStream) {
        val buf = ByteArray(BUFFER_SIZE)
        while (true) {
            coroutineContext.ensureActive()
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
    }

    private fun copyToDigest(input: InputStream, digest: MessageDigest) {
        val buf = ByteArray(BUFFER_SIZE)
        while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
    }

    private fun verify(info: AssetInfo, digest: MessageDigest, part: File) {
        val expected = info.sha256 ?: return
        val got = digest.digest().joinToString("") { "%02x".format(it) }
        if (!got.equals(expected, ignoreCase = true)) {
            part.delete()
            throw java.io.IOException("checksum mismatch (got ${got.take(12)}…, expected ${expected.take(12)}…)")
        }
    }

    /** Reports total bytes read (starting at [start]) at most every 256 KB. */
    private class CountingInputStream(
        private val inner: InputStream, start: Long, private val onProgress: (Long) -> Unit,
    ) : InputStream() {
        private var count = start
        private var lastReport = start
        override fun read(): Int = inner.read().also { if (it >= 0) bump(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { if (it > 0) bump(it) }
        private fun bump(n: Int) {
            count += n
            if (count - lastReport >= 256 * 1024) { lastReport = count; onProgress(count) }
        }
        override fun close() = inner.close()
    }

    // ── Deleting ────────────────────────────────────────────────────────────

    suspend fun clear(kind: RegionAsset) = withContext(Dispatchers.IO) {
        if (kind == RegionAsset.SEARCH) { OfflineSearch.close(); com.recon.dash.speed.SpeedLimits.reset(); com.recon.dash.camera.Cameras.reset() }
        fileFor(kind).delete()
        File(fileFor(kind).parentFile, fileFor(kind).name + ".part").delete()
        // Drop the loaded engine; with the file gone load() fails cleanly → online fallback.
        if (kind == RegionAsset.ROUTING) router.reload()
        prefs.edit().remove("installed_${kind.label}_version").apply()
        _downloadState.value = DownloadState.Idle
    }

    suspend fun clearAll() = RegionAsset.entries.forEach { clear(it) }
}
