package com.recon.dash.map

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Lookups in a real archive with leaf directories (the Argentina map). Skipped when the region
 * build output isn't on this machine.
 */
class PMTilesLocalProbeTest {
    @Test fun findsTilesThroughLeafDirectories() {
        val f = File("../../region-data/argentina/argentina.pmtiles").takeIf { it.exists() }
            ?: File("C:/Users/gabig/Desktop/RE-Dash/region-data/argentina/argentina.pmtiles")
        assumeTrue(f.exists())
        val r = PMTilesReader(f)
        assertTrue(r.open())
        // Around Lanús at every zoom, plus a tile in the far south.
        val tiles = listOf(Triple(0, 0, 0), Triple(12, 1383, 2469), Triple(13, 2766, 4939),
            Triple(14, 5533, 9878), Triple(14, 5534, 9879), Triple(14, 5130, 10990))
        for ((z, x, y) in tiles) assertNotNull("tile $z/$x/$y", r.getTile(z, x, y))
        r.close()
    }
}
