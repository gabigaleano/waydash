package com.recon.dash.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.recon.dash.BuildConfig
import com.recon.dash.dash.NavSessionManager
import com.recon.dash.di.ApplicationScope
import com.recon.dash.search.OfflineSearch
import com.recon.dash.util.DebugLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data object CheckFailed : UpdateState

    /** There is a newer version; the rest say how far its installation got. */
    sealed interface Found : UpdateState { val release: AppRelease }
    data class Available(override val release: AppRelease) : Found
    data class Downloading(override val release: AppRelease, val percent: Int) : Found
    /** Handed to Android, which asks the rider. */
    data class Installing(override val release: AppRelease) : Found
    data class Failed(override val release: AppRelease, val reason: Reason) : Found

    enum class Reason { DOWNLOAD, INSTALL }
}

/**
 * Newer versions of the app, from its GitHub releases: looked for at most once a day when the app is
 * opened, never while navigating. Android itself checks that the update is signed with the same key.
 */
@Singleton
class AppUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
    private val nav: NavSessionManager,
) {
    private val prefs = context.getSharedPreferences("app_update", Context.MODE_PRIVATE)
    private val folder = File(context.cacheDir, "update")

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = _state.asStateFlow()

    /** Whether the update dialog is up. */
    private val _offered = MutableStateFlow(false)
    val offered = _offered.asStateFlow()

    private var job: Job? = null

    init {
        // Found on an earlier day and still not installed: Settings goes on showing it.
        prefs.getString(KEY_FOUND, null)?.let { newer(it) }?.let { _state.value = UpdateState.Available(it) }
            ?: scope.launch(Dispatchers.IO) { folder.deleteRecursively() }
    }

    private fun newer(json: String): AppRelease? =
        AppRelease.parse(json, BuildConfig.DEBUG)?.takeIf { it.isNewerThan(BuildConfig.VERSION_NAME) }

    fun onAppOpened() {
        val since = System.currentTimeMillis() - prefs.getLong(KEY_CHECKED_AT, 0)
        // Negative: the clock was set back.
        if (since in 0 until CHECK_EVERY_MS || nav.isNavigating.value || !OfflineSearch.hasInternet()) return
        check(byRider = false)
    }

    /** From Settings: opens the dialog when there is one, else looks for it. */
    fun onVersionTap() {
        if (_state.value is UpdateState.Found) _offered.value = true else check(byRider = true)
    }

    fun later() { _offered.value = false }

    @Synchronized
    private fun check(byRider: Boolean) {
        if (job?.isActive == true) return
        val before = _state.value
        if (byRider) _state.value = UpdateState.Checking
        job = scope.launch(Dispatchers.IO) {
            try {
                val found = lookUp()
                _state.value = if (found != null) UpdateState.Available(found) else UpdateState.UpToDate
                _offered.value = found != null
            } catch (e: IOException) {
                DebugLog.w(TAG) { "check failed: ${e.javaClass.simpleName}" }
                _state.value = if (byRider) UpdateState.CheckFailed else before
            }
        }
    }

    private fun lookUp(): AppRelease? {
        val json = fetchLatest()
        val found = json?.let { newer(it) }
        prefs.edit().putLong(KEY_CHECKED_AT, System.currentTimeMillis())
            .putString(KEY_FOUND, json.takeIf { found != null }).apply()
        return found
    }

    /** Null when nothing is published (or the repository is not public). */
    private fun fetchLatest(): String? {
        val conn = open(BuildConfig.UPDATE_URL)
        try {
            return when (val status = conn.responseCode) {
                200 -> conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                404 -> null
                else -> {
                    DebugLog.w(TAG) { "HTTP $status, asking the releases page" }
                    latestFromPage()
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * GitHub answers 60 anonymous requests an hour per address, and many riders can share one with
     * their provider's other clients. Its releases page has no such limit: it sends to the latest
     * version, and the installer's name follows from that.
     */
    private fun latestFromPage(): String? {
        val page = BuildConfig.RELEASES_PAGE
        val tag = open("$page/latest").run {
            instanceFollowRedirects = false
            try {
                if (responseCode !in 300..399) throw IOException("releases page: HTTP $responseCode")
                AppRelease.tagIn(getHeaderField("Location"))
            } finally {
                disconnect()
            }
        } ?: return null
        val name = AppRelease.apkName(tag, BuildConfig.DEBUG)
        val url = "$page/download/$tag/$name"
        return open(url).run {
            requestMethod = "HEAD"
            // Compressed, it would come without its size.
            setRequestProperty("Accept-Encoding", "identity")
            try {
                when (responseCode) {
                    200 -> if (contentLengthLong > 0) AppRelease.json(tag, name, url, contentLengthLong) else throw IOException("no size")
                    404 -> null
                    else -> throw IOException("installer: HTTP $responseCode")
                }
            } finally {
                disconnect()
            }
        }
    }

    @Synchronized
    fun install() {
        val known = (_state.value as? UpdateState.Found)?.release ?: return
        // Installing closes the app: never in the middle of a ride.
        if (job?.isActive == true || nav.isNavigating.value) return
        _state.value = UpdateState.Downloading(known, 0)
        job = scope.launch(Dispatchers.IO) {
            var release = known
            var reason = UpdateState.Reason.DOWNLOAD
            try {
                // What was found may be days old: the release could be corrected, replaced or withdrawn since.
                release = lookUp() ?: run {
                    _state.value = UpdateState.UpToDate
                    _offered.value = false
                    return@launch
                }
                val apk = download(release)
                reason = UpdateState.Reason.INSTALL
                requireOurs(apk)
                _state.value = UpdateState.Installing(release)
                handOver(apk)
            } catch (e: CancellationException) {
                _state.value = UpdateState.Available(release)
                throw e
            } catch (e: Exception) {
                DebugLog.w(TAG) { "$reason failed: ${e.javaClass.simpleName} ${e.message}" }
                _state.value = UpdateState.Failed(release, reason)
            }
        }
    }

    fun cancel() { job?.cancel() }

    private suspend fun download(release: AppRelease): File {
        val apk = File(folder, "${release.version}.apk")
        // Only a verified file has this name: Android's question was left unanswered last time.
        if (apk.length() == release.sizeBytes) return apk
        folder.deleteRecursively()
        folder.mkdirs()
        val part = File(folder, "part")
        val digest = MessageDigest.getInstance("SHA-256")
        val conn = open(release.apkUrl)
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        done += n
                        // Equal values are not emitted again, so this is at most 100 changes.
                        _state.value = UpdateState.Downloading(release, (done * 100 / release.sizeBytes).toInt().coerceAtMost(100))
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        if (part.length() != release.sizeBytes) throw IOException("size ${part.length()}")
        val sum = digest.digest().joinToString("") { "%02x".format(it) }
        if (release.sha256 != null && sum != release.sha256) throw IOException("checksum")
        if (!part.renameTo(apk)) throw IOException("rename")
        return apk
    }

    /** The same app, and one Android will take over this one. */
    private fun requireOurs(apk: File) {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(apk.path, 0)
        val installed = pm.getPackageInfo(context.packageName, 0)
        if (info == null || info.packageName != context.packageName || code(info) <= code(installed)) {
            apk.delete()
            throw IOException("not an update: ${info?.packageName} ${info?.let { code(it) }}")
        }
    }

    @Suppress("DEPRECATION")
    private fun code(info: android.content.pm.PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    private fun handOver(apk: File) {
        val installer = context.packageManager.packageInstaller
        // Sessions the rider never answered.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(apk.length())
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("app", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out, 64 * 1024) }
                session.fsync(out)
            }
            // Mutable: Android adds its answer to the intent.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val answer = Intent(context, UpdateInstallReceiver::class.java)
            session.commit(PendingIntent.getBroadcast(context, id, answer, flags).intentSender)
        }
    }

    internal fun onInstallAnswer(status: Int, message: String?) {
        val release = (_state.value as? UpdateState.Found)?.release ?: return
        DebugLog.i(TAG) { "install answer $status $message" }
        _state.value = when (status) {
            // The rider said no.
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateState.Available(release)
            else -> UpdateState.Failed(release, UpdateState.Reason.INSTALL)
        }
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        setRequestProperty("User-Agent", "Waydash/1.0 (Android; motorcycle-nav)")
        connectTimeout = 10_000
        readTimeout = 20_000
    }

    private companion object {
        const val TAG = "AppUpdater"
        const val KEY_CHECKED_AT = "checked_at"
        const val KEY_FOUND = "found"
        const val CHECK_EVERY_MS = 24 * 3_600_000L
    }
}
