package com.recon.dash.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.data.DownloadState
import com.recon.dash.data.RegionAsset
import com.recon.dash.data.RegionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Install status of one region asset, for the UI. */
data class AssetStatus(val installed: Boolean, val updateAvailable: Boolean, val version: String? = null)

@HiltViewModel
class RegionDownloadViewModel @Inject constructor(
    private val regionManager: RegionManager,
) : ViewModel() {

    val downloadState = regionManager.downloadState

    private val _manifest = MutableStateFlow(regionManager.cachedManifest())
    val manifest = _manifest.asStateFlow()

    private val _manifestError = MutableStateFlow(false)
    val manifestError = _manifestError.asStateFlow()

    private val _installedSizeMb = MutableStateFlow(regionManager.installedSizeMb())
    val installedSizeMb = _installedSizeMb.asStateFlow()

    private val _status = MutableStateFlow(statusMap())
    val status = _status.asStateFlow()

    val metered = regionManager.onMobileData.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val allowMobileData = regionManager.allowMobileData
    fun setAllowMobileData(allow: Boolean) = regionManager.setAllowMobileData(allow)

    init {
        loadManifest()
        // Refresh install state whenever a download finishes / fails.
        viewModelScope.launch {
            regionManager.downloadState.collect { if (it !is DownloadState.Downloading) refresh() }
        }
    }

    fun loadManifest() = viewModelScope.launch {
        val m = regionManager.manifest(forceRefresh = true)
        _manifest.value = m ?: _manifest.value
        _manifestError.value = m == null
        refresh()
    }

    fun downloadMissing() = regionManager.downloadMissing()
    fun download(kind: RegionAsset) = regionManager.download(kind)
    fun cancel() = regionManager.cancelDownload()
    fun delete(kind: RegionAsset) = viewModelScope.launch { regionManager.clear(kind); refresh() }

    private fun statusMap() = RegionAsset.entries.associateWith {
        AssetStatus(regionManager.isInstalled(it), regionManager.updateAvailable(it), regionManager.installedVersion(it))
    }

    private fun refresh() {
        _installedSizeMb.value = regionManager.installedSizeMb()
        _status.value = statusMap()
    }
}
