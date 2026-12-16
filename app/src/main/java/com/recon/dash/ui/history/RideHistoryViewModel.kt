package com.recon.dash.ui.history

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.data.RideRecord
import com.recon.dash.data.RideRecordDao
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RideHistoryViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: RideRecordDao,
    bikes: com.recon.dash.data.BikeArtStore,
) : ViewModel() {

    /** For the rated consumption until rides give a measured one. */
    val bike = bikes.chosen

    /** Start and end names by ride id, filled in as they are reverse-geocoded. */
    private val _ends = MutableStateFlow<Map<Long, RideEnds>>(emptyMap())
    val ends = _ends.asStateFlow()

    val rides = dao.observeAll()
        .onEach { list -> resolveEnds(list) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _totalKm = MutableStateFlow(0.0)
    val totalKm = _totalKm.asStateFlow()

    init {
        viewModelScope.launch {
            _totalKm.value = (dao.totalDistance() ?: 0.0) / 1000.0
        }
    }

    private fun resolveEnds(list: List<RideRecord>) {
        viewModelScope.launch {
            for (ride in list) {
                if (_ends.value.containsKey(ride.id)) continue
                val ends = RidePlaces.forRide(ride, context)
                _ends.value = _ends.value + (ride.id to ends)
            }
        }
    }
}
