package com.recon.dash.dash.nav

/**
 * A navigation starts from the last place the phone knew, which can be far from where it is: indoors
 * with the GPS cold it was 800 m off (2026-12-29). The rider is standing still then, and [NavEngine]
 * never takes someone standing still for off the route, so the wrong route stayed. The first good fix
 * settles it, once: after that, leaving the route is the engine's to tell. Pure, JVM-testable.
 */
class StartCheck {
    private var settled = false

    /** True, only once, when the route has to be worked out again from this fix. */
    fun startsElsewhere(ageMs: Long, accuracyM: Float, metersToRoute: Double): Boolean {
        if (settled || ageMs > FRESH_MS || accuracyM > GOOD_M) return false
        settled = true
        return metersToRoute > maxOf(FAR_M, accuracyM * 2.0)
    }

    companion object {
        /** Older than this, a fix is Android's memory and not where the phone is now. */
        const val FRESH_MS = 10_000L
        private const val GOOD_M = 50f
        /** Further than any car park or service road from the street the route starts on. */
        private const val FAR_M = 100.0
    }
}
