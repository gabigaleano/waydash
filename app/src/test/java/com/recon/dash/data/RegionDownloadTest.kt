package com.recon.dash.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.recon.dash.dash.nav.Router
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Downloads from a local server. Only the map: the routing would load Valhalla, which is for phones. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RegionDownloadTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val asked = CopyOnWriteArrayList<String>()
    private val pool = Executors.newCachedThreadPool()
    private lateinit var server: HttpServer
    private lateinit var regions: RegionManager

    private val wifi = DownloadNetwork.Link(null, metered = false)
    private val mobile = DownloadNetwork.Link(null, metered = true)
    private val link = MutableStateFlow<DownloadNetwork.Link?>(wifi)
    private val network = object : DownloadNetwork(app) {
        override fun now() = link.value
        override fun changes() = link
    }

    @Volatile private var version = "1"
    @Volatile private var content = bytes(1)
    /** Ends the connection there instead of sending the rest. */
    @Volatile private var cut = false
    /** Holds the map halfway until released. */
    @Volatile private var hold: CountDownLatch? = null

    private val map = File(app.filesDir, "pmtiles/region.pmtiles")
    private fun bytes(seed: Int) = ByteArray(2_000_000) { (it * 31 + seed * 7).toByte() }

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = pool
        server.createContext("/") { x ->
            val name = x.requestURI.path.removePrefix("/")
            val range = x.requestHeaders.getFirst("Range")
            asked += name + (range?.let { " $it" } ?: "")
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            val body = if (name == "manifest.json") manifest().toByteArray() else content.copyOfRange(from, content.size)
            runCatching {
                x.sendResponseHeaders(if (from > 0) 206 else 200, body.size.toLong())
                val wait = hold.takeIf { name != "manifest.json" }
                val first = if (wait != null) body.size / 2 else body.size
                x.responseBody.write(body, 0, first)
                x.responseBody.flush()
                wait?.await(20, TimeUnit.SECONDS)
                if (!(cut && wait != null)) x.responseBody.write(body, first, body.size - first)
            }
            x.close()
        }
        server.start()
        regions = RegionManager(app, Router(app), network)
        regions.setManifestUrl("http://127.0.0.1:${server.address.port}/manifest.json")
    }

    @After fun stop() {
        hold?.countDown()
        server.stop(0)
        pool.shutdownNow()
    }

    private fun manifest(): String {
        val sum = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
        return """{"schema":4,"region":{"id":"x","name":"Equis"},"version":"$version",
            "routing":{"version":"$version","url":"routing.tar","bytes":9,"sizeMb":700},
            "map":{"version":"$version","url":"map.pmtiles","bytes":${content.size},"sizeMb":2,"sha256":"$sum","notes":{"es":"Más caminos"}}}"""
    }

    private inline fun <reified T : DownloadState> await(crossinline ok: (T) -> Boolean = { true }): DownloadState =
        runBlocking { withTimeout(15_000) { regions.downloadState.first { it is T && ok(it) } } }

    private fun install() { regions.download(RegionAsset.MAP); await<DownloadState.Complete>() }

    @Test fun `an update brings only what is installed and changed`() {
        install()
        asked.clear()
        assertEquals(emptyList<RegionAsset>(), runBlocking { regions.outdated(regions.fetchManifest()!!) })
        version = "2"; content = bytes(2)
        val m = runBlocking { regions.fetchManifest()!! }
        assertEquals(listOf(RegionAsset.MAP), regions.outdated(m))
        assertEquals("Más caminos", m.map.notes["es"])

        regions.updateInstalled()
        await<DownloadState.Complete>()
        assertArrayEquals(content, map.readBytes())
        // The old one does not stay taking up room.
        assertEquals(listOf(map.name), map.parentFile!!.list()!!.toList())
        assertEquals("2", regions.installedVersion(RegionAsset.MAP))
        assertFalse(regions.updateAvailable(RegionAsset.MAP))
        assertFalse(asked.any { it.startsWith("routing") })
    }

    @Test fun `a cancelled download stays cancelled and goes on from where it was`() {
        hold = CountDownLatch(1)
        regions.download(RegionAsset.MAP)
        await<DownloadState.Downloading> { it.progress > 0.3f }
        regions.cancelDownload()
        assertEquals(DownloadState.Idle, regions.downloadState.value)
        hold!!.countDown(); hold = null
        Thread.sleep(500)
        assertEquals(DownloadState.Idle, regions.downloadState.value)
        assertFalse(map.exists())

        install()
        assertTrue(asked.last(), asked.last().startsWith("map.pmtiles bytes="))
        assertArrayEquals(content, map.readBytes())
    }

    @Test fun `half of one version is not completed with another`() {
        hold = CountDownLatch(1)
        regions.download(RegionAsset.MAP)
        await<DownloadState.Downloading> { it.progress > 0.3f }
        regions.cancelDownload()
        hold!!.countDown(); hold = null
        version = "2"; content = bytes(2)
        install()
        assertEquals("map.pmtiles", asked.last())
        assertArrayEquals(content, map.readBytes())
        assertEquals(listOf(map.name), map.parentFile!!.list()!!.toList())
    }

    private fun mapsAsked() = asked.filter { it.startsWith("map") }

    @Test fun `on mobile data it waits, keeping the map there is, until WiFi comes`() {
        install()
        val old = content
        version = "2"; content = bytes(2); asked.clear(); link.value = mobile
        regions.updateInstalled()
        await<DownloadState.Waiting>()
        Thread.sleep(300)
        assertEquals(emptyList<String>(), mapsAsked())
        assertArrayEquals(old, map.readBytes())
        assertTrue(regions.updateUnfinished)

        link.value = wifi
        await<DownloadState.Complete>()
        assertArrayEquals(content, map.readBytes())
        assertFalse(regions.updateUnfinished)
    }

    @Test fun `mobile data is used while the rider allows it`() {
        link.value = mobile
        regions.download(RegionAsset.MAP)
        await<DownloadState.Waiting>()
        hold = CountDownLatch(1)
        regions.setAllowMobileData(true)
        await<DownloadState.Downloading> { it.progress > 0.3f }
        regions.setAllowMobileData(false)
        hold!!.countDown(); hold = null
        await<DownloadState.Waiting>()
        assertFalse(map.exists())

        regions.setAllowMobileData(true)
        await<DownloadState.Complete>()
        assertTrue(asked.last(), asked.last().startsWith("map.pmtiles bytes="))
        assertArrayEquals(content, map.readBytes())
        assertTrue(RegionManager(app, Router(app), network).allowMobileData.value)
    }

    @Test fun `a WiFi that drops halfway does not go on over mobile data`() {
        hold = CountDownLatch(1); cut = true
        regions.download(RegionAsset.MAP)
        await<DownloadState.Downloading> { it.progress > 0.3f }
        link.value = mobile
        hold!!.countDown(); hold = null
        await<DownloadState.Waiting>()
        assertEquals(1, mapsAsked().size)

        cut = false; link.value = wifi
        await<DownloadState.Complete>()
        assertArrayEquals(content, map.readBytes())
        assertEquals(2, mapsAsked().size)
    }

    @Test fun `cancelling while it waits is not taken up again`() {
        install()
        version = "2"; link.value = null
        regions.updateInstalled()
        await<DownloadState.Waiting>()
        regions.cancelDownload()
        assertFalse(regions.updateUnfinished)
        link.value = wifi
        Thread.sleep(300)
        assertEquals(DownloadState.Idle, regions.downloadState.value)
    }

    @Test fun `without network there is no manifest, but the last one is still known`() {
        install()
        server.stop(0)
        assertNull(runBlocking { regions.fetchManifest() })
        assertEquals("Equis", runBlocking { regions.manifest(forceRefresh = true) }?.name)
    }
}
