package com.recon.dash.update

import android.content.Context
import com.recon.dash.dash.NavSessionManager
import com.recon.dash.data.DownloadState
import com.recon.dash.data.RegionAsset
import com.recon.dash.data.RegionManager
import com.recon.dash.data.RegionManifest
import com.recon.dash.di.ApplicationScope
import com.recon.dash.search.OfflineSearch
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Newer versions of the installed maps. */
data class MapUpdate(
    val regionName: String,
    val parts: List<RegionAsset>,
    val sizeMb: Int,
    /** What each part brings, by language. */
    val notes: List<Map<String, String>>,
) {
    companion object {
        /** Null when everything in [outdated] is up to date. */
        fun of(manifest: RegionManifest, outdated: List<RegionAsset>): MapUpdate? {
            val assets = outdated.mapNotNull { manifest.asset(it) }
            if (assets.isEmpty()) return null
            return MapUpdate(manifest.name, outdated, assets.sumOf { it.sizeMb }, assets.map { it.notes }.filter { it.isNotEmpty() })
        }
    }
}

sealed interface MapUpdateStep {
    data object Ready : MapUpdateStep
    data class Downloading(val percent: Int) : MapUpdateStep
    /** For a WiFi, or for any connection. */
    data object Waiting : MapUpdateStep
    data object Done : MapUpdateStep
    data object Failed : MapUpdateStep

    companion object {
        /** [started] from the dialog: [state] also keeps how a download from the maps screen ended. */
        fun of(started: Boolean, state: DownloadState): MapUpdateStep = when {
            !started -> Ready
            state is DownloadState.Downloading -> Downloading((state.progress * 100).toInt())
            state is DownloadState.Waiting -> Waiting
            state is DownloadState.Complete -> Done
            state is DownloadState.Failed -> Failed
            else -> Ready
        }
    }
}

/**
 * Tells the rider there are newer maps, as [AppUpdater] does for the app: looked for at most once a
 * day when the app is opened, never while navigating, and only for what is installed. An accepted
 * update the app was closed on goes on when it is opened again.
 */
@Singleton
class MapUpdater @Inject constructor(
    @ApplicationContext context: Context,
    @ApplicationScope private val scope: CoroutineScope,
    private val regions: RegionManager,
    private val nav: NavSessionManager,
) {
    private val prefs = context.getSharedPreferences("map_update", Context.MODE_PRIVATE)
    private var job: Job? = null
    private val started = MutableStateFlow(false)

    /** What the dialog offers; null while there is none to show. */
    private val _offer = MutableStateFlow<MapUpdate?>(null)
    val offer = _offer.asStateFlow()

    val step = combine(started, regions.downloadState, MapUpdateStep::of)

    val onMobileData get() = regions.onMobileData
    val allowMobileData get() = regions.allowMobileData
    fun setAllowMobileData(allow: Boolean) = regions.setAllowMobileData(allow)

    fun onAppOpened() {
        if (regions.updateUnfinished) return goOn()
        val since = System.currentTimeMillis() - prefs.getLong(KEY_CHECKED_AT, 0)
        // Negative: the clock was set back.
        if (since in 0 until CHECK_EVERY_MS || nav.isNavigating.value || !OfflineSearch.hasInternet()) return
        if (job?.isActive == true || _offer.value != null || regions.isDownloading || RegionAsset.entries.none(regions::isInstalled)) return
        job = scope.launch {
            val manifest = regions.fetchManifest() ?: return@launch
            prefs.edit().putLong(KEY_CHECKED_AT, System.currentTimeMillis()).apply()
            _offer.value = MapUpdate.of(manifest, regions.outdated(manifest))
        }
    }

    /** The dialog comes back only if it is downloading: waiting for WiFi, it would be there on every opening. */
    private fun goOn() {
        if (nav.isNavigating.value || regions.isDownloading || job?.isActive == true) return
        val offered = regions.cachedManifest()?.let { MapUpdate.of(it, regions.outdated(it)) }
        val show = regions.canDownloadNow()
        install()
        if (show) _offer.value = offered
    }

    fun install() {
        if (nav.isNavigating.value) return
        regions.updateInstalled()
        started.value = true
    }

    /** What was downloaded is kept: the next try goes on from there. */
    fun cancel() {
        started.value = false
        regions.cancelDownload()
    }

    /** Closes the dialog; a download under way goes on. */
    fun close() {
        _offer.value = null
        started.value = false
    }

    private companion object {
        const val KEY_CHECKED_AT = "checked_at"
        const val CHECK_EVERY_MS = 24 * 3_600_000L
    }
}
