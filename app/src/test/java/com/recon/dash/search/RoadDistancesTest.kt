package com.recon.dash.search

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.OsrmClient
import com.recon.dash.dash.nav.RouteOptions
import com.recon.dash.dash.nav.Router
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadDistancesTest {
    private val near = List(6) { GeoPoint(-34.0 - it, -58.0) }
    private val abroad = GeoPoint(-34.9, -56.16)
    private val phoneAsked = mutableListOf<List<GeoPoint>>()
    private val onlineAsked = mutableListOf<List<GeoPoint>>()
    private val distances = RoadDistances(
        onPhone = { phoneAsked += it; it.map { p -> if (p == abroad) null else -p.lat * 1000 } },
        online = { onlineAsked += it; it.map { 580_000.0 } },
    )

    private fun find(places: List<GeoPoint>) = runBlocking {
        val shown = mutableListOf<Map<GeoPoint, Double>>()
        distances.find(places) { shown += it }
        shown
    }

    @Test fun `the phone goes a few at a time and shows them as they come`() {
        val shown = find(near)
        assertEquals(listOf(4, 2), phoneAsked.map { it.size })
        assertEquals(listOf(0, 4, 6), shown.map { it.size })
        assertTrue(onlineAsked.isEmpty())
    }

    @Test fun `only what its map does not reach is asked online`() {
        assertEquals(580_000.0, find(near + abroad).last().getValue(abroad), 0.0)
        assertEquals(listOf(listOf(abroad)), onlineAsked)
    }

    @Test fun `what is known is not asked again`() {
        find(near + abroad)
        phoneAsked.clear(); onlineAsked.clear()
        assertEquals(7, find(near + abroad).last().size)
        assertTrue(phoneAsked.isEmpty() && onlineAsked.isEmpty())
    }

    @Test fun `the engine's answer, in metres, and its refusals`() {
        val json = """{"sources_to_targets":[[{"distance":58.8,"time":9,"to_index":0,"from_index":0},{"distance":null,"time":null,"to_index":1,"from_index":0}]]}"""
        assertEquals(listOf(58_800.0, null), Router.parseMatrix(json, 2))
        assertNull(Router.parseMatrix("""{"code":171,"message":"No suitable edges near location"}""", 2))
    }

    @Test fun `asked with the costing of a route`() {
        val options = RouteOptions(avoidTolls = true)
        val route = JSONObject(Router.buildRequest(near[0], near[1], options, null))
        val matrix = JSONObject(Router.buildMatrixRequest(near[0], near.drop(1), options))
        assertEquals(route.getJSONObject("costing_options").toString(), matrix.getJSONObject("costing_options").toString())
        assertEquals(5, matrix.getJSONArray("targets").length())
    }

    @Test fun `OSRM's table, without the places it had to move far`() {
        val json = """{"code":"Ok","distances":[[0,581000.5,null,59000]],"destinations":[{"distance":5},{"distance":12},{"distance":3},{"distance":9000}]}"""
        assertEquals(listOf(581_000.5, null, null), OsrmClient.parseDistances(json, 3))
    }
}
