package com.recon.dash.ui.update

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.dash.NavSessionManager
import com.recon.dash.update.MapUpdateStep
import com.recon.dash.update.MapUpdater
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class MapUpdateViewModel @Inject constructor(private val updater: MapUpdater, nav: NavSessionManager) : ViewModel() {
    /** Nothing covers the map on a ride. */
    val offer = combine(updater.offer, nav.isNavigating) { offer, riding -> offer.takeIf { !riding } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val step = updater.step.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MapUpdateStep.Ready)

    /** Whether the maps may use mobile data; null on WiFi, where it is not asked. */
    val mobileData = combine(updater.onMobileData, updater.allowMobileData, updater.step) { mobile, allowed, step ->
        allowed.takeIf { mobile || step == MapUpdateStep.Waiting }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setMobileData(allow: Boolean) = updater.setAllowMobileData(allow)
    fun onAppOpened() = updater.onAppOpened()
    fun install() = updater.install()
    fun cancel() = updater.cancel()
    fun close() = updater.close()
}
