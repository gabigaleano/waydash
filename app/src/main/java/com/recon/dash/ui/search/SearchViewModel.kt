package com.recon.dash.ui.search

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.R
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.OsrmClient
import com.recon.dash.dash.nav.RouteOptions
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.FavoriteRepository
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.search.OfflineSearch
import com.recon.dash.search.PhotonClient
import com.recon.dash.search.RecentSearchStore
import com.recon.dash.search.RoadDistances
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SearchViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val favoriteRepo: FavoriteRepository,
    private val savedStateHandle: SavedStateHandle,
    private val router: com.recon.dash.dash.nav.Router,
    private val plan: com.recon.dash.data.TripPlanPrefs,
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

    /** Metres by road from here to the places listed, as they become known. */
    private val _distances = MutableStateFlow<Map<GeoPoint, Double>>(emptyMap())
    val distances = _distances.asStateFlow()

    init {
        viewModelScope.launch {
            val here = LocationHelper.getLastKnown(context) ?: return@launch
            // The same roads the preview starts with.
            val options = RouteOptions(avoidTolls = plan.avoidTolls)
            val byRoad = RoadDistances(
                onPhone = { if (router.graphExists() && router.load().isSuccess) router.distances(here, it, options) else it.map { null } },
                online = { if (OfflineSearch.hasInternet()) OsrmClient.distances(here, it) else it.map { null } },
            )
            combine(query, results, recents) { q, found, past -> (if (q.isBlank()) past else found).map { it.location } }
                .distinctUntilChanged()
                .collectLatest { places -> byRoad.find(places) { _distances.value = it } }
        }
    }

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
            // Places missing from OpenStreetMap, always last and marked as unverified.
            val extra = if (OfflineSearch.isAvailable) {
                OfflineSearch.searchExtra(value, loc?.lat, loc?.lng)
            } else emptyList()
            if (_query.value != value) return@launch
            _results.value = OfflineSearch.mergeResults(offline, emptyList(), extra)

            // Phase 2 — online (Photon / Google), merged in below the offline hits and above the unverified ones.
            if (!OfflineSearch.isAvailable || OfflineSearch.hasInternet()) {
                val outcome = PhotonClient.searchOnline(value, loc?.lat, loc?.lng)
                if (_query.value != value) return@launch
                when (outcome) {
                    is SearchOutcome.Success -> _results.value = OfflineSearch.mergeResults(offline, outcome.results, extra)
                    is SearchOutcome.Failure -> if (offline.isEmpty() && extra.isEmpty()) {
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
}
