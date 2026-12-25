package com.recon.dash.dash.nav

/** Keeps a reroute on the alternative the rider picked, when the router still offers it. Pure, JVM-testable. */
object ChosenRoute {
    /** Below this, no candidate is the chosen route any more. */
    private const val MIN_SHARE = 0.5
    /** The router's first choice stays unless another follows the chosen route clearly better. */
    private const val MARGIN = 0.05

    /** The one of [candidates] (the router's best first) that runs along [chosen], else the first. */
    fun pick(chosen: Route, candidates: List<Route>): Route {
        val points = chosen.geometry.toHashSet()
        val shares = candidates.map { share(points, it) }
        val best = shares.indices.maxBy { shares[it] }
        return if (shares[best] >= MIN_SHARE && shares[best] > shares[0] + MARGIN) candidates[best] else candidates[0]
    }

    /** How much of [route]'s length is on [points]. The same road gives the same points in every route. */
    private fun share(points: Set<GeoPoint>, route: Route): Double {
        val g = route.geometry
        var on = 0.0
        for (i in 1 until g.size) {
            if (g[i - 1] in points && g[i] in points) on += route.cumulative[i] - route.cumulative[i - 1]
        }
        return on / (route.cumulative.lastOrNull()?.takeIf { it > 0 } ?: return 0.0)
    }
}
