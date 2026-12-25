package com.recon.dash.ui.update

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.dash.NavSessionManager
import com.recon.dash.update.AppUpdater
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class AppUpdateViewModel @Inject constructor(private val updater: AppUpdater, nav: NavSessionManager) : ViewModel() {
    val state = updater.state

    /** Nothing covers the map on a ride. */
    val showDialog = combine(updater.offered, nav.isNavigating) { offered, riding -> offered && !riding }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun onAppOpened() = updater.onAppOpened()
    fun onVersionTap() = updater.onVersionTap()
    fun install() = updater.install()

    /** Straight to the download, which the dialog shows. */
    fun updateNow() {
        updater.onVersionTap()
        updater.install()
    }
    fun cancel() = updater.cancel()
    fun later() = updater.later()
}
