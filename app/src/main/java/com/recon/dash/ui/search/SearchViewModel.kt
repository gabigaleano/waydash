package com.recon.dash.ui.search

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.R
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.FavoriteRepository
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.search.OfflineSearch
import com.recon.dash.search.PhotonClient
import com.recon.dash.search.RecentSearchStore
import com.recon.dash.search.SearchError
import com.recon.dash.search.SearchOutcome
import com.recon.dash.search.SearchResult
import com.recon.dash.util.LocationHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SearchViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val favoriteRepo: FavoriteRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    val saveToSlot: FavoriteSlot? = savedStateHandle.get<String>("saveSlot")
        ?.let { runCatching { FavoriteSlot.valueOf(it) }.getOrNull() }

    private val recentStore = RecentSearchStore(context)

    private val _recents = MutableStateFlow(recentStore.get())
    val recents = _recents.asStateFlow()

    /** Record a selected destination so it appears in recent searches next time. */
    fun recordSelection(result: SearchResult) {
        recentStore.add(result)
        _recents.value = recentStore.get()
    }

    /** "Change location" of an existing place: keep its name and icon, only move it. */
    val relocate: Boolean = savedStateHandle.get<Boolean>("relocate") ?: false

    /** Choosing the place of a stop on the trip (-1: a new one, else the stop at that index); null otherwise. */
    val stopIndex: Int? = savedStateHandle.get<Int>("stopIndex")?.takeIf { it >= -1 }

    fun saveAsFavorite(result: SearchResult, slot: FavoriteSlot) {
        viewModelScope.launch { favoriteRepo.saveLocation(slot, result, relocate) }
    }

    private val _query = MutableStateFlow("")
    val query = _query.asStateFlow()

    private val _results = MutableStateFlow<List<SearchResult>>(emptyList())
    val results = _results.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    private var searchJob: Job? = null

    fun updateQuery(value: String) {
        _query.value = value
        _error.value = null
        searchJob?.cancel()

        if (value.trim().length < 2) {
            _results.value = emptyList()
            _isLoading.value = false
            return
        }

        searchJob = viewModelScope.launch {
            delay(300) // debounce
            _isLoading.value = true
            val loc = LocationHelper.getLastKnown(context)

            // Phase 1 — offline index: ~20 ms, shown right away. Before, search waited on Photon
            // (often an 8 s timeout) and every keystroke cancelled the job before the offline
            // fallback ran, so places like "Unicenter" never showed up.
            val offline = if (OfflineSearch.isAvailable) {
                OfflineSearch.search(value, loc?.lat, loc?.lng, limit = 10)
            } else emptyList()
            if (_query.value != value) return@launch
            _results.value = offline

            // Phase 2 — online (Photon / Google), merged in below the offline hits.
            if (!OfflineSearch.isAvailable || OfflineSearch.hasInternet()) {
                val outcome = PhotonClient.searchOnline(value, loc?.lat, loc?.lng)
                if (_query.value != value) return@launch
                when (outcome) {
                    is SearchOutcome.Success -> _results.value = merge(offline, outcome.results)
                    is SearchOutcome.Failure -> if (offline.isEmpty()) {
                        _error.value = when (outcome.error) {
                            is SearchError.NetworkFailed ->
                                if (OfflineSearch.isAvailable) null else context.getString(R.string.search_error_network)
                            is SearchError.ParseFailed -> context.getString(R.string.search_error_unexpected)
                            SearchError.EmptyQuery -> null
                        }
                    }
                }
            }
            _isLoading.value = false
        }
    }

    /** Offline first; an online hit is added only if it isn't the same place (same name within
     *  ~300 m, or anything within ~30 m). */
    private fun merge(offline: List<SearchResult>, online: List<SearchResult>): List<SearchResult> {
        val out = offline.toMutableList()
        for (r in online) {
            val dup = out.any { o ->
                val m = GeoPoint.distMeters(o.location, r.location)
                m < 30 || (m < 300 && OfflineSearch.normalize(o.name) == OfflineSearch.normalize(r.name))
            }
            if (!dup) out += r
        }
        return out.take(14)
    }
}
