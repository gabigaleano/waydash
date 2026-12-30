package com.recon.dash.data

import android.content.Context
import com.recon.dash.BuildConfig
import com.recon.dash.dash.nav.Router
import com.recon.dash.search.OfflineSearch
import com.recon.dash.util.DebugLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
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
    /** What this version brings, by language ("es", "en"). Optional. */
    val notes: Map<String, String> = emptyMap(),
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

    /** The assets whose [installed] version is not the one offered. One that is not installed is not outdated. */
    fun outdated(installed: Map<RegionAsset, String>): List<RegionAsset> =
        RegionAsset.entries.filter { k -> asset(k)?.let { a -> installed[k]?.let { it != a.version } } == true }

    val totalDownloadMb: Int get() = routing.sizeMb + map.sizeMb + (search?.sizeMb ?: 0)
    val totalInstalledMb: Int get() = routing.installedMb + map.installedMb + (search?.installedMb ?: 0)
}

sealed class DownloadState {
    object Idle : DownloadState()
    /** [progress] is of everything asked for; [kind] is the part being fetched now, null until it is known. */
    data class Downloading(val progress: Float, val regionName: String, val kind: RegionAsset? = null) : DownloadState()
    /** Until there is a connection it may use; it starts, or goes on, by itself. */
    data class Waiting(val regionName: String) : DownloadState()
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
    private val network: DownloadNetwork,
) {
    companion object {
        private const val TAG = "RegionManager"
        private const val BUFFER_SIZE = 64 * 1024
        private const val PMTILES_DIR = "pmtiles"
        private const val PMTILES_FILE = "region.pmtiles"  // TileSource reads this exact name
        private const val KEY_MOBILE_DATA = "allow_mobile_data"
        private const val KEY_UNFINISHED = "update_unfinished"
        private const val NETWORK_SETTLES_MS = 2_000L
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
                notes = a.optJSONObject("notes")?.let { n -> n.keys().asSequence().associateWith { n.getString(it) } }.orEmpty(),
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
        fetchManifest() ?: runCatching {
            manifestCacheFile.takeIf { it.exists() }?.readText()
                ?.let { parseManifest(it, prefs.getString("manifest_base", null) ?: manifestUrl) }
                ?.also { cachedManifest = it }
        }.getOrNull()
    }

    /** Manifest from the network, or null when it can't be had: no older copy, unlike [manifest]. */
    suspend fun fetchManifest(): RegionManifest? = withContext(Dispatchers.IO) {
        val base = manifestUrl
        runCatching {
            if (base.isBlank()) error("no manifest url configured")
            val conn = (URL(base).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 30_000
            }
            val json = conn.inputStream.bufferedReader().use { it.readText() }.also { conn.disconnect() }
            parseManifest(json, base).also {
                cachedManifest = it
                manifestCacheFile.writeText(json)
                prefs.edit().putString("manifest_base", base).apply()
            }
        }.getOrElse { e -> DebugLog.w(TAG) { "Manifest fetch failed (${e.message})" }; null }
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

    /** What is installed and [manifest] offers in a different version. */
    fun outdated(manifest: RegionManifest): List<RegionAsset> = manifest.outdated(
        RegionAsset.entries.filter(::isInstalled).mapNotNull { k -> installedVersion(k)?.let { k to it } }.toMap())

    /** True when installed and the manifest offers a different version. */
    fun updateAvailable(kind: RegionAsset): Boolean = cachedManifest?.let { kind in outdated(it) } ?: false

    fun installedSizeMb(): Int =
        (RegionAsset.entries.sumOf { k -> fileFor(k).takeIf { it.exists() }?.length() ?: 0L } / (1024 * 1024)).toInt()

    /** Whether the connection is mobile data: the maps wait for WiFi unless [allowMobileData]. */
    val onMobileData: Flow<Boolean> get() = network.changes().map { it?.metered == true }

    private val _allowMobileData = MutableStateFlow(prefs.getBoolean(KEY_MOBILE_DATA, false))
    val allowMobileData = _allowMobileData.asStateFlow()

    /** It counts at once, also for a download under way. */
    fun setAllowMobileData(allow: Boolean) {
        prefs.edit().putBoolean(KEY_MOBILE_DATA, allow).apply()
        _allowMobileData.value = allow
    }

    private fun DownloadNetwork.Link?.usable() = this != null && (!metered || _allowMobileData.value)

    fun canDownloadNow(): Boolean = network.now().usable()

    // ── Downloads ───────────────────────────────────────────────────────────

    val isDownloading: Boolean get() = downloadJob?.isActive == true

    /** Download one asset in the background. */
    fun download(kind: RegionAsset) = start { listOf(kind) }

    /** Download what is not installed or has a newer version. */
    fun downloadMissing() = start { m -> outdated(m).let { old -> RegionAsset.entries.filter { it in old || !isInstalled(it) } } }

    /** Download the newer versions of what is installed. */
    fun updateInstalled() {
        prefs.edit().putBoolean(KEY_UNFINISHED, true).apply()
        start(::outdated)
    }

    /** An accepted update the app was closed on, for instance while it waited for WiFi. */
    val updateUnfinished: Boolean get() = prefs.getBoolean(KEY_UNFINISHED, false)

    /** Only the download under way speaks: a cancelled one may still be waiting for the network. */
    @Synchronized
    private fun report(job: Job?, state: DownloadState) {
        if (job !== downloadJob || job?.isActive != true) return
        if (state is DownloadState.Complete || state is DownloadState.Failed) prefs.edit().remove(KEY_UNFINISHED).apply()
        _downloadState.value = state
    }

    /** Runs [block] on a connection the rider allows, waiting for one, and again on the next if it is lost. */
    private suspend fun onUsableNetwork(waiting: () -> Unit, block: suspend (DownloadNetwork.Link) -> Unit) {
        while (true) {
            val link = network.now().takeIf { it.usable() } ?: run {
                waiting()
                combine(network.changes(), _allowMobileData) { link, _ -> link }.first { it.usable() }!!
            }
            try {
                return block(link)
            } catch (e: IOException) {
                // Android takes a moment to notice that the WiFi is gone.
                if (e !is NotAllowedException) delay(NETWORK_SETTLES_MS)
                val now = network.now()
                if (now == link && now.usable()) throw e
                DebugLog.i(TAG) { "connection lost (${e.message}), going on with the next one" }
            }
        }
    }

    /** Mobile data was switched off for the maps. */
    private class NotAllowedException : IOException("mobile data not allowed")

    @Synchronized
    private fun start(pick: (RegionManifest) -> List<RegionAsset>) {
        if (isDownloading) return
        val previous = downloadJob
        _downloadState.value = DownloadState.Downloading(0f, cachedManifest()?.name.orEmpty())
        downloadJob = scope.launch(start = CoroutineStart.LAZY) {
            val job = coroutineContext[Job]
            // A cancelled one still holds the partial file until its read returns.
            previous?.join()
            val manifest = manifest(forceRefresh = true) ?: run {
                report(job, DownloadState.Failed(context.getString(com.recon.dash.R.string.region_manifest_failed)))
                return@launch
            }
            val kinds = pick(manifest).filter { manifest.asset(it) != null }
            val total = kinds.sumOf { manifest.asset(it)!!.bytes.coerceAtLeast(1) }.toFloat()
            var done = 0L
            for (k in kinds) {
                val info = manifest.asset(k)!!
                val title = "${manifest.name} ${k.label}"
                try {
                    onUsableNetwork(waiting = { report(job, DownloadState.Waiting(title)) }) { link ->
                        install(k, info, title, link) { bytes ->
                            report(job, DownloadState.Downloading(((done + bytes) / total).coerceIn(0f, 1f), title, k))
                        }
                    }
                    done += info.bytes
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    DebugLog.e(TAG, { "$title download failed: ${e.message}" }, e)
                    report(job, DownloadState.Failed(context.getString(com.recon.dash.R.string.region_download_failed, title, e.message ?: "")))
                    return@launch
                }
            }
            report(job, DownloadState.Complete(kinds.singleOrNull()?.let { "${manifest.name} ${it.label}" } ?: manifest.name))
        }.also { it.start() }
    }

    @Synchronized
    fun cancelDownload() {
        downloadJob?.cancel()
        prefs.edit().remove(KEY_UNFINISHED).apply()
        _downloadState.value = DownloadState.Idle
    }

    private suspend fun install(kind: RegionAsset, info: AssetInfo, title: String, link: DownloadNetwork.Link, onProgress: (Long) -> Unit) {
        val dest = fileFor(kind)
        dest.parentFile?.mkdirs()
        // .part lives next to the destination so the final rename is atomic (same filesystem).
        // It carries the version: resumed onto another one's bytes, the checksum failed at the very end.
        val part = File(dest.parentFile, "${dest.name}.${info.version}.part")
        partsOf(dest).filter { it != part }.forEach { it.delete() }
        onProgress(0)

        if (info.gzip) {
            // Compressed asset: always a fresh download (no resume), inflated on the fly, the
            // checksum covers the compressed bytes as published.
            part.delete()
            val digest = MessageDigest.getInstance("SHA-256")
            val conn = open(link, info.url, 0)
            CountingInputStream(conn.inputStream, 0, onProgress).use { raw ->
                GZIPInputStream(DigestInputStream(raw, digest), BUFFER_SIZE).use { input ->
                    FileOutputStream(part).use { out -> copy(input, out, link) }
                }
            }
            conn.disconnect()
            verify(info, digest, part)
        } else {
            // Plain asset: resume a previous partial download with an HTTP Range request.
            val digest = MessageDigest.getInstance("SHA-256")
            var have = if (part.exists()) part.length() else 0L
            if (have > info.bytes && info.bytes > 0) { part.delete(); have = 0L }
            val conn = open(link, info.url, have)
            val resumed = have > 0 && conn.responseCode == HttpURLConnection.HTTP_PARTIAL
            if (resumed) {
                part.inputStream().use { copyToDigest(it, digest) }
                DebugLog.i(TAG) { "$title: resuming at ${have / 1024 / 1024} MB" }
            } else have = 0L
            CountingInputStream(conn.inputStream, have, onProgress).use { input ->
                FileOutputStream(part, resumed).use { out -> copy(DigestInputStream(input, digest), out, link) }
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

    private fun partsOf(dest: File): List<File> =
        dest.parentFile?.listFiles { f -> f.name.startsWith(dest.name) && f.name.endsWith(".part") }.orEmpty().toList()

    private fun open(link: DownloadNetwork.Link, url: String, from: Long): HttpURLConnection =
        network.open(link, URL(url)).apply {
            connectTimeout = 15_000; readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("Accept-Encoding", "identity")
            if (from > 0) setRequestProperty("Range", "bytes=$from-")
            if (responseCode !in 200..299) throw IOException("HTTP $responseCode for $url")
        }

    private suspend fun copy(input: InputStream, out: FileOutputStream, link: DownloadNetwork.Link) {
        val buf = ByteArray(BUFFER_SIZE)
        while (true) {
            coroutineContext.ensureActive()
            if (!link.usable()) throw NotAllowedException()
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
            throw IOException("checksum mismatch (got ${got.take(12)}…, expected ${expected.take(12)}…)")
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
        partsOf(fileFor(kind)).forEach { it.delete() }
        // Drop the loaded engine; with the file gone load() fails cleanly → online fallback.
        if (kind == RegionAsset.ROUTING) router.reload()
        prefs.edit().remove("installed_${kind.label}_version").apply()
        _downloadState.value = DownloadState.Idle
    }

    suspend fun clearAll() = RegionAsset.entries.forEach { clear(it) }
}
