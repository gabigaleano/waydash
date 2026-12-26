package com.recon.dash.update

import com.recon.dash.data.DownloadState
import com.recon.dash.data.RegionAsset
import com.recon.dash.data.RegionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapUpdateTest {
    private val manifest = RegionManager.parseManifest(
        """{"schema":4,"region":{"id":"argentina","name":"Argentina"},"version":"1",
        "routing":{"version":"3","url":"r.tar","sizeMb":725,"notes":{"es":"Peajes","en":"Tolls"}},
        "map":{"version":"1","url":"m.pmtiles","sizeMb":647},"search":{"version":"2","url":"s.gz","sizeMb":73}}""", "http://x/m.json")

    private fun outdated(vararg installed: Pair<RegionAsset, String>) = manifest.outdated(mapOf(*installed))

    @Test fun `only an installed part in another version is outdated`() {
        assertEquals(listOf(RegionAsset.ROUTING), outdated(RegionAsset.ROUTING to "2", RegionAsset.MAP to "1", RegionAsset.SEARCH to "2"))
        assertEquals(listOf(RegionAsset.SEARCH), outdated(RegionAsset.SEARCH to "1"))
        assertEquals(emptyList<RegionAsset>(), outdated())
        assertEquals(emptyList<RegionAsset>(), manifest.copy(search = null).outdated(mapOf(RegionAsset.SEARCH to "1")))
    }

    @Test fun `it adds up the sizes and keeps the notes there are`() {
        val u = MapUpdate.of(manifest, listOf(RegionAsset.ROUTING, RegionAsset.SEARCH))!!
        assertEquals(798, u.sizeMb)
        assertEquals(listOf(mapOf("es" to "Peajes", "en" to "Tolls")), u.notes)
        assertNull(MapUpdate.of(manifest, emptyList()))
    }

    @Test fun `how an earlier download ended is not told as this one`() {
        assertEquals(MapUpdateStep.Ready, MapUpdateStep.of(false, DownloadState.Failed("x")))
        assertEquals(MapUpdateStep.Ready, MapUpdateStep.of(false, DownloadState.Complete("x")))
        assertEquals(MapUpdateStep.Downloading(42), MapUpdateStep.of(true, DownloadState.Downloading(0.421f, "x")))
        assertEquals(MapUpdateStep.Waiting, MapUpdateStep.of(true, DownloadState.Waiting("x")))
        assertEquals(MapUpdateStep.Failed, MapUpdateStep.of(true, DownloadState.Failed("x")))
    }
}
