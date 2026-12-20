package com.recon.dash.dash

/**
 * Notices a dash that stopped talking while the WiFi link still looks up. On the 2026-12-14 ride the
 * phone stayed associated (-44 dBm) to a dash that no longer answered, and the app kept showing
 * "connected" for 95 s.
 *
 * Pure (time and packet count are passed in) so it can be unit-tested. It only arms after steady
 * traffic, so a dash that rarely sends anything is never taken for a dead one.
 */
class DashSilenceWatch {
    companion object {
        const val TICK_MS = 2_000L
        /** The longest gap on a healthy link was 9 s (2026-12-14 ride). */
        const val SILENT_MS = 15_000L
        private const val STEADY_TICKS = 10
        /** Ticks further apart than this: the phone was asleep, so the silence proves nothing. */
        private const val STALLED_MS = 10_000L
    }

    private var lastTickAt: Long? = null
    private var lastPackets = 0
    private var quietSince = 0L
    private var activeTicks = 0
    private var armed = false

    /** Call every [TICK_MS]. True once the dash has been silent for [SILENT_MS] with the link up. */
    fun tick(now: Long, packetsReceived: Int, linkUp: Boolean): Boolean {
        val stalled = lastTickAt.let { it == null || now - it > STALLED_MS }
        val heard = packetsReceived != lastPackets
        lastTickAt = now
        lastPackets = packetsReceived

        activeTicks = if (heard) activeTicks + 1 else 0
        if (activeTicks >= STEADY_TICKS) armed = true
        // Link down is DashWifiManager's business; start counting afresh when it is back.
        if (stalled || heard || !linkUp) quietSince = now
        return armed && now - quietSince >= SILENT_MS
    }
}

/**
 * Tells a hung dash from one that is simply gone. On the 2026-12-14 and 2026-12-19 rides it stopped
 * talking, kept its WiFi on the air and refused every join: only restarting the bike can help.
 * So it takes both, a silence and then a failed join with the dash in sight.
 */
class DashHangWatch {
    companion object {
        /** Failed tries are up to about a minute apart; not seen for longer, the bike is off. */
        const val GONE_MS = 120_000L
    }

    private var silent = false
    private var lastSeenAt = 0L
    var hung = false
        private set

    fun onSilent(now: Long) { silent = true; lastSeenAt = now }

    fun onSeen(now: Long) { lastSeenAt = now }

    fun onJoinFailed() { if (silent) hung = true }

    fun tick(now: Long) { if (now - lastSeenAt > GONE_MS) clear() }

    fun clear() { silent = false; hung = false }
}

/**
 * How often to try the dash again. Normally it gives up after a few failures, not to keep putting
 * Android's WiFi dialog in the rider's face; during a trip that needs the dash it goes on.
 */
class DashRetryPolicy {
    companion object {
        private val DELAYS_MS = longArrayOf(3_000, 8_000, 15_000, 30_000)
    }

    private var failures = 0

    fun reset() { failures = 0 }

    fun mayTry(tripNeedsDash: Boolean): Boolean = tripNeedsDash || failures < DELAYS_MS.size

    /** Records a failed try and returns how long to wait before the next one. */
    fun onFailed(): Long = DELAYS_MS[failures.coerceAtMost(DELAYS_MS.lastIndex)].also { failures++ }
}
