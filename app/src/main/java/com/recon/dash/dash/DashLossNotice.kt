package com.recon.dash.dash

/**
 * When to say aloud that the dash was lost or that the phone's WiFi is off. Pure (times are passed
 * in) so it can be unit-tested.
 *
 * Nearly every loss on real rides is the rider turning the bike off, and some phones then turn their
 * WiFi off two minutes later. So it waits until the rider is moving: a dash missing then is a fault.
 * Each thing is said once; a new instance is made for the next loss.
 */
class DashLossNotice {
    enum class Notice { DASH_LOST, WIFI_OFF }

    companion object {
        const val TICK_MS = 1_000L
        /** Time for a short cut to mend, and for the WiFi switch to be told from a plain loss. */
        const val GRACE_MS = 8_000L
        /** One odd GPS speed while parked isn't riding. */
        private const val RIDING_TICKS = 3
        /** A navigation opened with the WiFi off: said while the phone is still at hand, after the first direction. */
        private val JUST_STARTED_MS = 4_000L..15_000L
    }

    private var ridingTicks = 0
    private var lostSaid = false
    private var wifiSaid = false

    /**
     * Call every [TICK_MS] while the trip misses the dash. [lostAt]: when it went away, null if it
     * was never there. [navStartedAt]: null without navigation.
     */
    fun tick(now: Long, lostAt: Long?, wifiOff: Boolean, navStartedAt: Long?, riding: Boolean): Notice? {
        ridingTicks = if (riding) ridingTicks + 1 else 0
        val onTheMove = ridingTicks >= RIDING_TICKS
        if (!wifiOff) wifiSaid = false
        return when {
            wifiOff -> {
                val justStarted = navStartedAt != null && now - navStartedAt in JUST_STARTED_MS
                if (wifiSaid || !(onTheMove || justStarted)) return null
                wifiSaid = true
                lostSaid = true   // it says why: no need for the other one
                Notice.WIFI_OFF
            }
            lostAt != null && !lostSaid && onTheMove && now - lostAt >= GRACE_MS -> {
                lostSaid = true
                Notice.DASH_LOST
            }
            else -> null
        }
    }
}
