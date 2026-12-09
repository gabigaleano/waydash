package com.recon.dash

import com.recon.dash.data.RegionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parses the real manifest written by tools/region-build/make_manifest.py. */
class RegionManifestParseTest {
    private val json = javaClass.classLoader!!.getResource("region_manifest_argentina.json")!!.readText()

    @Test fun `relative urls resolve against the manifest url`() {
        val m = RegionManager.parseManifest(json, "https://github.com/x/y/releases/latest/download/manifest.json")
        assertEquals("argentina", m.id)
        assertEquals("Argentina", m.name)
        assertEquals("https://github.com/x/y/releases/latest/download/valhalla_tiles.tar", m.routing.url)
        assertEquals("https://github.com/x/y/releases/latest/download/argentina.pmtiles", m.map.url)
        val s = m.search
        assertNotNull(s)
        assertTrue(s!!.gzip)
        assertTrue(s.installedMb > s.sizeMb)
        assertEquals(64, m.routing.sha256!!.length)
    }

    @Test fun `local test server url`() {
        val m = RegionManager.parseManifest(json, "http://127.0.0.1:8765/manifest.json")
        assertEquals("http://127.0.0.1:8765/argentina-search.sqlite.gz", m.search!!.url)
    }

    @Test fun `bounds cover Buenos Aires and Ushuaia but not Madrid`() {
        val b = RegionManager.parseManifest(json, "http://x/manifest.json").bounds!!
        assertTrue(b.contains(-34.60, -58.38))
        assertTrue(b.contains(-54.80, -68.30))
        assertFalse(b.contains(40.42, -3.70))   // the box is coarse: it DOES include central Chile
    }
}
