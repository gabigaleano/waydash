package com.recon.dash.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppReleaseTest {
    private fun asset(name: String, digest: String? = "sha256:AB12") =
        """{"name":"$name","size":48000000,"digest":${digest?.let { "\"$it\"" }},"browser_download_url":"https://example.test/$name"}"""

    private fun json(tag: String = "v0.2.0", body: String = "\"\"", vararg assets: String) =
        """{"tag_name":"$tag","body":$body,"assets":[${assets.joinToString()}]}"""

    @Test fun `each build takes its own installer`() {
        val both = json(assets = arrayOf(asset("notes.txt"), asset("Waydash-0.2.0-debug.apk"), asset("Waydash-0.2.0.apk")))
        assertEquals("https://example.test/Waydash-0.2.0.apk", AppRelease.parse(both, debug = false)?.apkUrl)
        val debug = AppRelease.parse(both, debug = true)!!
        assertEquals("https://example.test/Waydash-0.2.0-debug.apk", debug.apkUrl)
        assertEquals("0.2.0", debug.version)
        assertEquals("ab12", debug.sha256)
        assertNull(AppRelease.parse(json(assets = arrayOf(asset("Waydash-0.2.0.apk"))), debug = true))
    }

    @Test fun `nothing usable is no release`() {
        assertNull(AppRelease.parse(json(), debug = false))
        assertNull(AppRelease.parse(json(tag = "nightly", assets = arrayOf(asset("a.apk"))), debug = false))
        assertNull(AppRelease.parse("""{"message":"Not Found"}""", debug = false))
        assertNull(AppRelease.parse("<html>", debug = false))
        val bare = AppRelease.parse(json(body = "null", assets = arrayOf(asset("a.apk", digest = null))), debug = false)!!
        assertEquals("" to null, bare.notes to bare.sha256)
    }

    @Test fun `notes lose their Markdown`() {
        val body = "\"## Novedades\\r\\n- **Voz** con `calles`\\n* Clima\""
        assertEquals("Novedades\n• Voz con calles\n• Clima", AppRelease.parse(json(body = body, assets = arrayOf(asset("a.apk"))), false)?.notes)
    }

    @Test fun `the releases page gives the version`() {
        val base = "https://github.com/gabigaleano/waydash/releases"
        assertEquals("v0.1.2", AppRelease.tagIn("$base/tag/v0.1.2"))
        // Where it sends to with nothing published.
        assertNull(AppRelease.tagIn(base))
        assertNull(AppRelease.tagIn("https://github.com/login?return_to=x"))
        assertNull(AppRelease.tagIn("$base/tag/v0.1.2/../../x"))
        assertNull(AppRelease.tagIn(null))
    }

    @Test fun `a release found on the page reads like GitHub's`() {
        for (debug in listOf(false, true)) {
            val name = AppRelease.apkName("v0.1.2", debug)
            assertEquals(if (debug) "Waydash-0.1.2-debug.apk" else "Waydash-0.1.2.apk", name)
            val json = AppRelease.json("v0.1.2", name, "https://example.test/$name", 25_759_460)
            assertEquals(AppRelease("0.1.2", "", "https://example.test/$name", 25_759_460, null), AppRelease.parse(json, debug))
            assertNull(AppRelease.parse(json, !debug))
        }
    }

    @Test fun `versions compare by number`() {
        fun newer(a: String, b: String) = AppRelease(a, "", "", 1, null).isNewerThan(b)
        assertTrue(newer("0.10.0", "0.9.3"))
        assertTrue(newer("1.0", "0.9.9"))
        assertTrue(newer("0.1.1", "0.1"))
        assertFalse(newer("0.1.0", "0.1.0"))
        assertFalse(newer("0.1", "0.1.0"))
        assertFalse(newer("0.0.9", "0.1.0"))
    }
}
