package com.recon.dash.data

import android.location.Location
import com.recon.dash.dash.TelemetryBus
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.PolylineCodec
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

data class RideStats(
    val distanceMeters: Double = 0.0,
    val durationSeconds: Long = 0,
    val avgSpeedKmh: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val pointCount: Int = 0,
    val fuelLitres: Double? = null,
)

@Singleton
class RideRecorder @Inject constructor(
    private val dao: RideRecordDao,
    private val fillups: FuelFillupDao,
    private val bikes: BikeArtStore,
    private val odometer: OdometerStore,
) {
    companion object {
        private const val TAG = "RideRecorder"
        private const val MIN_RECORD_DISTANCE_M = 5.0
        private const val MIN_RIDE_DISTANCE_M = 100.0
    }

    private val _isRecording = MutableStateFlow(false)
    val isRecording = _isRecording.asStateFlow()

    private val _stats = MutableStateFlow(RideStats())
    val stats = _stats.asStateFlow()

    private var startTime: Long = 0
    private var destinationName: String = ""
    private var destination: GeoPoint? = null
    @Volatile private var totalDistance: Double = 0.0
    /** Part of [totalDistance] already added to the odometer (a reading was entered mid-ride). */
    @Volatile private var countedDistance: Double = 0.0
    private var maxSpeed: Float = 0f
    private var lastLocation: Location? = null
    private val trackPoints = ArrayList<GeoPoint>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var fuelJob: Job? = null
    private var fuel = FuelMeter()

    /** Null without a chosen bike too: the dash only sends percentages, so litres need its tank. */
    private fun fuelUse(): FuelUse? = bikes.chosen.value?.let { fuel.use(totalDistance, it.model.tankLitres) }

    private fun followFuel() {
        val meter = FuelMeter().also { fuel = it }
        fuelJob?.cancel()
        fuelJob = scope.launch {
            TelemetryBus.packets.collect { p ->
                if (p.type != 0x0C) return@collect
                val bytes = p.raw.map { it.toInt() and 0xFF }
                when {
                    p.sub == 0x07 && bytes.size == 2 -> meter.onRange(bytes[0] * 256 + bytes[1], p.timestampMs, totalDistance)
                    p.sub == 0x25 && bytes.size == 1 -> meter.onBarPercent(bytes[0], p.timestampMs, totalDistance)
                }
            }
        }
    }

    /**
     * Begin tracking a ride in memory. The record is NOT written to the database
     * here — it's only persisted in [stop] and only if the ride covered at least
     * [MIN_RIDE_DISTANCE_M]. This prevents zero-distance / accidental rides (e.g.
     * starting nav without moving, or without the dash connected) from cluttering
     * ride history.
     */
    fun start(startLat: Double, startLng: Double) {
        if (_isRecording.value) return

        startTime = System.currentTimeMillis()
        destinationName = ""
        destination = null
        totalDistance = 0.0
        countedDistance = 0.0
        maxSpeed = 0f
        lastLocation = null
        trackPoints.clear()
        trackPoints.add(GeoPoint(startLat, startLng))

        followFuel()
        _isRecording.value = true
        _stats.value = RideStats()
        DebugLog.i(TAG) { "Recording started" }
    }

    /** The place the rider is navigating to; a ride that began without one can get it later. */
    fun setDestination(name: String, lat: Double, lng: Double) {
        destinationName = name
        destination = GeoPoint(lat, lng)
    }

    fun addPoint(location: Location) {
        if (!_isRecording.value) return

        val point = GeoPoint(location.latitude, location.longitude)
        val last = lastLocation

        if (last != null) {
            val dist = last.distanceTo(location).toDouble()
            if (dist < MIN_RECORD_DISTANCE_M) return
            totalDistance += dist
        }

        trackPoints.add(point)
        lastLocation = location

        val speedKmh = location.speed * 3.6f
        if (speedKmh > maxSpeed) maxSpeed = speedKmh

        val elapsed = (System.currentTimeMillis() - startTime) / 1000L
        val avgSpeed = if (elapsed > 0) (totalDistance / 1000.0) / (elapsed / 3600.0) else 0.0

        _stats.value = RideStats(
            distanceMeters = totalDistance,
            durationSeconds = elapsed,
            avgSpeedKmh = avgSpeed,
            maxSpeedKmh = maxSpeed.toDouble(),
            pointCount = trackPoints.size,
            fuelLitres = fuelUse()?.litres,
        )
    }

    /** Distance of the ride in progress that the odometer does not have yet. */
    fun uncountedMeters(): Double = if (_isRecording.value) totalDistance - countedDistance else 0.0

    /** Hands the ride so far to the odometer, before a reading: only what follows is added at the end. */
    fun countIntoOdometer() {
        if (!_isRecording.value) return
        val total = totalDistance
        odometer.addMeters(total - countedDistance)
        countedDistance = total
    }

    /** [endTime] is earlier than now when the ride was found to be over only after a while. */
    suspend fun stop(endTime: Long = System.currentTimeMillis()): RideRecord? {
        if (!_isRecording.value) return null
        _isRecording.value = false
        _stats.value = RideStats()
        fuelJob?.cancel()

        // Discard trivial rides — don't pollute history with zero/short tracks.
        if (totalDistance < MIN_RIDE_DISTANCE_M) {
            DebugLog.i(TAG) { "Ride discarded — only ${totalDistance.toInt()}m (< ${MIN_RIDE_DISTANCE_M.toInt()}m)" }
            trackPoints.clear()
            return null
        }

        val duration = (endTime - startTime) / 1000L
        val avgSpeed = if (duration > 0) (totalDistance / 1000.0) / (duration / 3600.0) else 0.0
        val endPoint = trackPoints.lastOrNull()
        val encodedTrack = PolylineCodec.encode(trackPoints)
        val burnt = fuelUse()
        val record = RideRecord(
            startTime = startTime,
            endTime = endTime,
            distanceMeters = totalDistance,
            durationSeconds = duration,
            avgSpeedKmh = avgSpeed,
            maxSpeedKmh = maxSpeed.toDouble(),
            destinationName = destinationName,
            destLat = destination?.lat,
            destLng = destination?.lng,
            startLat = trackPoints.firstOrNull()?.lat ?: 0.0,
            startLng = trackPoints.firstOrNull()?.lng ?: 0.0,
            endLat = endPoint?.lat ?: 0.0,
            endLng = endPoint?.lng ?: 0.0,
            encodedPolyline = encodedTrack,
            fuelLitres = burnt?.litres,
            fuelDistanceMeters = burnt?.distanceMeters,
        )
        odometer.addMeters(totalDistance - countedDistance)
        // Everything is in [record] now; a new ride may start while the database calls below wait.
        val points = trackPoints.size
        trackPoints.clear()

        val pricePerLitre = burnt?.let {
            fillups.lastTwo().firstOrNull { f -> f.costInr > 0 && f.litres > 0 }?.let { f -> f.costInr / f.litres }
        }
        val saved = record.copy(fuelCost = pricePerLitre?.let { burnt.litres * it })
        val id = dao.insert(saved)

        DebugLog.i(TAG) { "Ride saved — ${record.distanceMeters.toInt()}m, $points points, ${duration}s, fuel=${burnt?.litres ?: "unknown"}" }
        return saved.copy(id = id)
    }

    fun discard() {
        if (!_isRecording.value) return
        _isRecording.value = false
        fuelJob?.cancel()
        trackPoints.clear()
        DebugLog.i(TAG) { "Recording discarded (in-memory, nothing persisted)" }
    }
}
