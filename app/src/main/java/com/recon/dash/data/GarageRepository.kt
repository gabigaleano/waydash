package com.recon.dash.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository for garage data: fuel fillups, service tracker, and odometer.
 * The odometer is an estimate kept by [OdometerStore]: last reading plus the rides since.
 */
@Singleton
class GarageRepository @Inject constructor(
    private val fuelDao: FuelFillupDao,
    private val serviceDao: ServiceItemDao,
    private val odometerStore: OdometerStore,
    private val recorder: RideRecorder,
) {
    // ── Fuel ────────────────────────────────────────────────────────────────────

    fun observeFillups(): Flow<List<FuelFillup>> = fuelDao.observeAll()

    fun observeRecentFillups(limit: Int = 5): Flow<List<FuelFillup>> =
        fuelDao.observeRecent(limit)

    suspend fun logFillup(litres: Double, costInr: Double, odometerKm: Int, location: String = "") {
        // Calculate km/l from the previous fill
        val previous = fuelDao.lastTwo().firstOrNull()
        val kml = if (previous != null && odometerKm > previous.odometerKm) {
            val kmDriven = odometerKm - previous.odometerKm
            kmDriven.toDouble() / litres
        } else {
            null
        }

        val fillup = FuelFillup(
            date = System.currentTimeMillis(),
            litres = litres,
            costInr = costInr,
            odometerKm = odometerKm,
            location = location,
            kml = kml,
        )
        fuelDao.insert(fillup)

        setOdometerReading(odometerKm)
    }

    suspend fun fillupsSince(epochMillis: Long): List<FuelFillup> =
        fuelDao.since(epochMillis)

    // ── Service ─────────────────────────────────────────────────────────────────

    fun observeServices(): Flow<List<ServiceItem>> = serviceDao.observeAll()

    suspend fun markServiceDone(itemId: Long, costInr: Double = 0.0) {
        val item = serviceDao.getById(itemId) ?: return
        serviceDao.update(
            item.copy(
                lastDoneOdoKm = odometerStore.state.value.estimateKm(recorder.uncountedMeters()),
                lastDoneDate = System.currentTimeMillis(),
                lastCostInr = costInr,
            )
        )
    }

    suspend fun ensureDefaults() {
        if (serviceDao.count() > 0) return
        serviceDao.insertAll(HIMALAYAN_450_DEFAULTS)
    }

    // ── Odometer ────────────────────────────────────────────────────────────────

    /** Last reading plus every ride since, the one in progress included. */
    val odometer: Flow<OdometerState> = combine(odometerStore.state, recorder.stats) { s, _ ->
        s.plusMeters(recorder.uncountedMeters())
    }

    /** A number the rider read on the dash. */
    fun setOdometerReading(km: Int) {
        recorder.countIntoOdometer()
        odometerStore.setReading(km)
    }

    companion object {
        val HIMALAYAN_450_DEFAULTS = listOf(
            ServiceItem(name = "Engine oil", intervalKm = 10000, lastDoneOdoKm = 0, lastDoneDate = 0),
            ServiceItem(name = "Oil filter", intervalKm = 10000, lastDoneOdoKm = 0, lastDoneDate = 0),
            ServiceItem(name = "Air filter", intervalKm = 10000, lastDoneOdoKm = 0, lastDoneDate = 0),
            ServiceItem(name = "Chain lube", intervalKm = 500, lastDoneOdoKm = 0, lastDoneDate = 0),
            ServiceItem(name = "Brake pads inspect", intervalKm = 10000, lastDoneOdoKm = 0, lastDoneDate = 0),
            ServiceItem(name = "Tyre inspect", intervalKm = 10000, lastDoneOdoKm = 0, lastDoneDate = 0),
        )
    }
}
