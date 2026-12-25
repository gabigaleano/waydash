package com.recon.dash.ui.history

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.PolylineCodec
import com.recon.dash.data.RideRecord
import com.recon.dash.data.RideRecordDao
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class RideDetailViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: RideRecordDao,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val rideId: Long = savedStateHandle.get<String>("rideId")?.toLongOrNull() ?: 0

    private val _ride = MutableStateFlow<RideRecord?>(null)
    val ride = _ride.asStateFlow()

    private val _ends = MutableStateFlow<RideEnds?>(null)
    val ends = _ends.asStateFlow()

    /** Where the ride went; empty when it was not kept. Set before [ride]. */
    var track: List<GeoPoint> = emptyList()
        private set

    init {
        viewModelScope.launch {
            val r = dao.getById(rideId)
            if (r != null) track = withContext(Dispatchers.Default) {
                runCatching { PolylineCodec.decode(r.encodedPolyline) }.getOrDefault(emptyList()).takeIf { it.size >= 2 }.orEmpty()
            }
            _ride.value = r
            if (r != null) _ends.value = RidePlaces.forRide(r, context)
        }
    }

    fun delete() {
        viewModelScope.launch {
            dao.deleteById(rideId)
        }
    }
}
