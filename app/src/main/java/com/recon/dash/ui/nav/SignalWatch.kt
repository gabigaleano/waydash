package com.recon.dash.ui.nav

enum class GpsSignal { OK, WEAK, LOST }

/**
 * Tells when the position on the map can no longer be trusted. Pure (times are passed in, from a
 * clock that only goes forward) so it can be unit-tested.
 *
 * Someone standing still is not warned: indoors or under a roof the signal goes, and the position
 * is still right.
 */
class GpsWatch(startedAtMs: Long = 0L) {
    private var lastAnyMs = startedAtMs
    private var lastGoodMs = startedAtMs
    private var goodInARow = 0
    // Unknown until the first good fix, and then the position is unknown too: worth telling.
    private var moving = true

    var signal = GpsSignal.OK
        private set

    fun start(nowMs: Long) {
        lastAnyMs = nowMs
        lastGoodMs = nowMs
    }

    fun onFix(nowMs: Long, accuracyM: Float, speedMps: Float) {
        lastAnyMs = nowMs
        if (accuracyM <= GOOD_M) {
            lastGoodMs = nowMs
            goodInARow++
            moving = speedMps >= MOVING_MPS
        } else {
            goodInARow = 0
        }
    }

    fun check(nowMs: Long): GpsSignal {
        val level = when {
            nowMs - lastAnyMs >= SILENT_MS -> GpsSignal.LOST
            nowMs - lastGoodMs >= SILENT_MS -> GpsSignal.WEAK
            else -> GpsSignal.OK
        }
        if (signal == GpsSignal.OK) {
            if (level != GpsSignal.OK && moving) {
                signal = level
                goodInARow = 0
            }
        } else if (level != GpsSignal.OK) {
            signal = level
        } else if (goodInARow >= BACK_FIXES) {
            // One good fix between tunnels is not the signal being back.
            signal = GpsSignal.OK
        }
        return signal
    }

    companion object {
        /** With Android's battery saver, fixes come 20 s apart: that is slow, not lost. */
        const val SILENT_MS = 30_000L
        const val BACK_FIXES = 3
        private const val GOOD_M = 50f
        private const val MOVING_MPS = 1.5f
    }
}

/** The dash went away in the middle of the trip. Not said when it was never there. Pure, as above. */
class DashWatch {
    private var wasUp = false
    private var downSinceMs: Long? = null

    fun onState(connected: Boolean, nowMs: Long) {
        if (connected) {
            wasUp = true
            downSinceMs = null
        } else if (wasUp && downSinceMs == null) {
            downSinceMs = nowMs
        }
    }

    fun lost(nowMs: Long): Boolean = downSinceMs?.let { nowMs - it >= DROP_MS } == true

    companion object {
        /** A shorter cut mends by itself. */
        const val DROP_MS = 6_000L
    }
}
