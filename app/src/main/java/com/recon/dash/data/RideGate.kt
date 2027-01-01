package com.recon.dash.data

/**
 * Decides when a ride starts, pauses and ends. Pure (times are passed in) so it can be unit-tested.
 *
 * A ride is alive while the bike's dash is connected or a navigation is running. When both are gone
 * it waits [GRACE_MS] for the dash to come back (WiFi drop, short stop) before it is over.
 */
class RideGate {
    companion object {
        /** The dash sends telemetry every few seconds; the longest gap on real rides was under 8 s. */
        const val SILENT_MS = 10_000L
        const val GRACE_MS = 120_000L
        private const val START_SPEED_MPS = 3f       // ~11 km/h: riding, not walking
        private const val START_ACCURACY_M = 35f

        fun riding(speedMps: Float, accuracyM: Float): Boolean =
            speedMps >= START_SPEED_MPS && accuracyM <= START_ACCURACY_M
    }

    var navigating = false
        private set
    private var connected = false
    private var lastPacketAt: Long? = null
    private var lastDashAt: Long? = null

    /** Last moment the ride was known to be going on. */
    var lastAliveAt = 0L
        private set

    fun onDashPacket(now: Long) { lastPacketAt = now; update(now) }
    fun onDashConnected(value: Boolean, now: Long) { update(now); connected = value; update(now) }
    fun onNavigating(value: Boolean, now: Long) { update(now); navigating = value; update(now) }

    /**
     * Either signal will do: after a WiFi drop the connection state can stay behind while telemetry
     * is flowing again, and telemetry can stop while the connection is still up.
     */
    fun dashUp(now: Long): Boolean = connected || lastPacketAt?.let { now - it < SILENT_MS } == true

    fun alive(now: Long): Boolean = navigating || dashUp(now)

    fun update(now: Long) {
        if (dashUp(now)) lastDashAt = now
        if (alive(now)) lastAliveAt = now
    }

    fun begins(now: Long, speedMps: Float, accuracyM: Float): Boolean =
        alive(now) && riding(speedMps, accuracyM)

    fun over(now: Long): Boolean = !alive(now) && lastDashAt.let { it == null || now - it >= GRACE_MS }
}
