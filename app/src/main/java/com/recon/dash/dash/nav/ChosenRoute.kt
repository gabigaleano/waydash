package com.recon.dash.dash.nav

/** Which of the router's routes to start with, and staying on it in a reroute. Pure, JVM-testable. */
object ChosenRoute {
    /** Below this, no candidate is the chosen route any more. */
    private const val MIN_SHARE = 0.5
    /** The router's first choice stays unless another follows the chosen route clearly better. */
    private const val MARGIN = 0.05
    /** An alternative replaces the router's first choice only when it saves this much; less is noise. */
    private const val MIN_SAVING_S = 120.0
    private const val MIN_SAVING_SHARE = 0.05

    /**
     * Index of the route to offer first, of [routes] (the router's best first). The router orders
     * them by its cost: free-flow time plus penalties and preferences, not the times shown to the
     * rider ([EtaModel]). By those another can be clearly quicker. Only when the rider asked for nothing but a quick
     * route: with any other choice the quickest alternative is the one that follows it least.
     */
    fun suggested(routes: List<Route>, options: RouteOptions): Int {
        if (!options.isPlain || routes.size < 2) return 0
        val quickest = routes.indices.minBy { routes[it].totalSeconds }
        val first = routes[0].totalSeconds
        val saving = first - routes[quickest].totalSeconds
        return if (saving >= maxOf(MIN_SAVING_S, first * MIN_SAVING_SHARE)) quickest else 0
    }

    /** [routes] without the ones through a toll, when the rider avoids them and any other is left. */
    fun withoutTolls(routes: List<Route>, options: RouteOptions): List<Route> =
        if (!options.avoidTolls) routes else routes.filter { it.hasToll == false }.ifEmpty { routes }

    /** The rider avoids tolls, but [route] has one or nobody knows. */
    fun mayHaveUnwantedToll(route: Route, options: RouteOptions): Boolean = options.avoidTolls && route.hasToll != false

    /** The one of [candidates] (the router's best first) that runs along [chosen]'s line, else the first. */
    fun pick(chosen: List<GeoPoint>, candidates: List<Route>): Route {
        val points = chosen.toHashSet()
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
