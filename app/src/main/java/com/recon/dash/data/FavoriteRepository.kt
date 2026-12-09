package com.recon.dash.data

import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FavoriteRepository @Inject constructor(
    private val dao: FavoritePlaceDao,
) {
    fun observeAll(): Flow<List<FavoritePlace>> = dao.observeAll()

    suspend fun getBySlot(slot: FavoriteSlot): Result<FavoritePlace?> = runCatching {
        dao.getBySlot(slot)
    }

    suspend fun save(place: FavoritePlace): Result<Unit> = runCatching {
        dao.upsert(place)
    }

    /**
     * Put a search / map result in [slot]. [keepIdentity] ("Change location") keeps the place's
     * name and icon and only moves it; otherwise the result's name is used.
     */
    suspend fun saveLocation(slot: FavoriteSlot, result: com.recon.dash.search.SearchResult,
                             keepIdentity: Boolean): Result<Unit> = runCatching {
        val existing = if (keepIdentity) dao.getBySlot(slot) else null
        dao.upsert(
            FavoritePlace(
                slot = slot,
                name = existing?.name ?: result.name,
                label = existing?.label ?: slot.presetName(),
                lat = result.location.lat,
                lng = result.location.lng,
                address = result.address,
                icon = existing?.icon ?: "",
                color = existing?.color ?: 0,
            )
        )
    }

    suspend fun delete(slot: FavoriteSlot): Result<Unit> = runCatching {
        dao.deleteBySlot(slot)
    }

    suspend fun count(): Result<Int> = runCatching {
        dao.count()
    }
}
