package com.recon.dash.ui.history

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.data.RideRecord
import com.recon.dash.data.RideRecordDao
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RideDetailViewModel @Inject constructor(
    private val dao: RideRecordDao,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val rideId: Long = savedStateHandle.get<String>("rideId")?.toLongOrNull() ?: 0

    private val _ride = MutableStateFlow<RideRecord?>(null)
    val ride = _ride.asStateFlow()

    private val _ends = MutableStateFlow<Pair<RidePlace?, RidePlace?>>(null to null)
    val ends = _ends.asStateFlow()

    init {
        viewModelScope.launch {
            val r = dao.getById(rideId)
            _ride.value = r
            if (r != null) _ends.value = RidePlaces.forRide(r.startLat, r.startLng, r.endLat, r.endLng, r.destinationName)
        }
    }

    fun delete() {
        viewModelScope.launch {
            dao.deleteById(rideId)
        }
    }
}
