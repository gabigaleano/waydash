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
import com.recon.dash.fuel.FuelBrands
import com.recon.dash.fuel.FuelQuery
import com.recon.dash.fuel.FuelStations
import com.recon.dash.fuel.NumberedStation
import com.recon.dash.fuel.StationSearch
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** The petrol stations on the map and in the list under it, both from [list]. */
data class StationsShown(
    /** Where the rider is: what the distances are from. */
    val here: GeoPoint,
    val list: List<NumberedStation>,
    /** To choose from; [brand] is the one the list is limited to. */
    val brands: List<String>,
    val brand: String?,
    val loading: Boolean = false,
)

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

    // ── Petrol stations, on a map ──

    /** Null while the search is about anything else. */
    private val _stations = MutableStateFlow<StationsShown?>(null)
    val stations = _stations.asStateFlow()

    /** The one the rider picked, by its place: its number may change with the brand. */
    private val _chosen = MutableStateFlow<GeoPoint?>(null)
    val chosen = _chosen.asStateFlow()

    /** The rider wanted the usual list for a search that looks like one for stations. */
    private val _asPlaces = MutableStateFlow(false)
    val asPlaces = _asPlaces.asStateFlow()

    /** There are stations on this phone to look for, and it knows where it is. */
    private val _hasStations = MutableStateFlow(false)
    val hasStations = _hasStations.asStateFlow()

    /** Picked from the brands, not typed. */
    private var onlyBrand: String? = null
    /** The stations whose distance is wanted, before they are listed. */
    private val measured = MutableStateFlow<List<GeoPoint>>(emptyList())
    private var from: GeoPoint? = null

    init {
        viewModelScope.launch {
            val here = LocationHelper.await(context) ?: return@launch
            from = here
            // Typed before the phone knew where it was.
            if (_stations.value == null && FuelQuery.of(_query.value) != null) start(_query.value, 0)
            launch { _hasStations.value = FuelStations.known().isNotEmpty() }
            // The same roads the preview starts with.
            val options = RouteOptions(avoidTolls = plan.avoidTolls)
            val byRoad = RoadDistances(
                onPhone = { if (router.graphExists() && router.load().isSuccess) router.distances(here, it, options) else it.map { null } },
                online = { if (OfflineSearch.hasInternet()) OsrmClient.distances(here, it) else it.map { null } },
            )
            combine(query, results, recents, measured) { q, found, past, stations ->
                stations.ifEmpty { (if (q.isBlank()) past else found).map { it.location } }
            }
                .distinctUntilChanged()
                .collectLatest { places -> byRoad.find(places) { _distances.value = it } }
        }
    }

    fun updateQuery(value: String) {
        onlyBrand = null
        start(value, DEBOUNCE_MS)
    }

    /** The petrol stations around, without typing. */
    fun nearbyStations() {
        onlyBrand = null
        start(context.getString(R.string.search_fuel_word), 0)
    }

    /** Null for all of them. The search says so too, and keeps the street or town typed. */
    fun selectBrand(brand: String?) {
        val rest = FuelQuery.of(_query.value)?.rest.orEmpty()
        val word = brand?.takeIf { FuelBrands.asked(it) != null } ?: context.getString(R.string.search_fuel_word)
        onlyBrand = brand
        start("$word $rest".trim(), 0)
    }

    fun choose(station: NumberedStation) { _chosen.value = station.info.station.location }

    /** The usual list for what is typed, or the map of stations again. */
    fun showAsPlaces(places: Boolean) {
        _asPlaces.value = places
        start(_query.value, 0)
    }

    private fun start(value: String, waitMs: Long) {
        _query.value = value
        _error.value = null
        searchJob?.cancel()
        if (FuelQuery.of(value) == null) _asPlaces.value = false

        if (value.trim().length < 2) {
            leaveStations()
            _results.value = emptyList()
            _isLoading.value = false
            return
        }

        // Already while waiting: until there is an answer, an empty list doesn't mean "no results".
        _isLoading.value = true
        searchJob = viewModelScope.launch {
            delay(waitMs)
            if (showStations(value)) {
                _isLoading.value = false
                return@launch
            }
            leaveStations()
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

    private fun leaveStations() {
        _stations.value = null
        _chosen.value = null
        measured.value = emptyList()
    }

    /** False when [value] doesn't ask for stations, or there are none on this phone to show. */
    private suspend fun showStations(value: String): Boolean {
        val here = from ?: return false
        val asked = (if (_asPlaces.value) null else FuelQuery.of(value)) ?: return false
        val all = FuelStations.known()
        val found = withContext(Dispatchers.Default) { StationSearch.find(all, asked, onlyBrand, here) }
        if (found.stations.isEmpty()) return false
        _results.value = emptyList()
        // The list there was stays until the new one is in order; the map is there from the start.
        val before = _stations.value
        _stations.value = StationsShown(here, before?.list.orEmpty(), found.brands, found.brand, loading = before == null || before.loading)
        val places = found.stations.map { it.station.location }
        measured.value = places
        // A moment for the distances: numbered once, the list doesn't move when the rest of them come.
        val road = withTimeoutOrNull(ORDER_WAIT_MS) { distances.first { known -> places.all { it in known } } }
        _stations.value = StationsShown(here, StationSearch.number(found.stations, road.orEmpty()), found.brands, found.brand)
        return true
    }

    private companion object {
        const val DEBOUNCE_MS = 300L
        const val ORDER_WAIT_MS = 1_000L
    }
}
