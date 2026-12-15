package com.recon.dash.ui.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/** The phone map draws online tiles under the downloaded region, so other countries aren't blank. */
class OnlineLayersTest {

    private val template = File("src/main/assets/map/style_dark.json").readText()

    private fun ids(style: String): List<String> = JSONObject(style).getJSONArray("layers").let { a ->
        (0 until a.length()).map { a.getJSONObject(it).getString("id") }
    }

    @Test fun `online copies sit between the background and the local layers`() {
        val ids = ids(withOnlineLayers(template, keepLocal = true))
        val local = ids(template).drop(1)
        assertEquals(listOf("background") + local.map { "online-$it" } + local, ids)
    }

    @Test fun `without a region only the online layers remain`() {
        val style = JSONObject(withOnlineLayers(template, keepLocal = false))
        assertFalse(style.getJSONObject("sources").has("omt"))
        val layers = style.getJSONArray("layers")
        for (i in 1 until layers.length()) assertEquals("omt-online", layers.getJSONObject(i).getString("source"))
    }
}
