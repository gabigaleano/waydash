package com.recon.dash.media

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class UnnamedMusicTest {
    /** What the dash is told, and when, for sound that turns on or off after each of [steps]. */
    private fun told(vararg steps: Pair<Long, Boolean>): List<Pair<Long, Boolean>> {
        lateinit var out: List<Pair<Long, Boolean>>
        runTest {
            val sound = flow { for ((wait, on) in steps) { delay(wait); emit(on) }; delay(60_000) }
            out = unnamedMusic(sound, "Música").map { assertEquals("Música", it.title); currentTime to it.isPlaying }.toList()
        }
        return out
    }

    @Test fun `a spoken direction is not music`() {
        assertEquals(emptyList<Any>(), told(0L to false, 1_000L to true, 4_000L to false))
    }

    @Test fun `music shows after a moment and stays as paused`() {
        assertEquals(listOf(6_000L to true, 20_000L to false, 36_000L to true),
            told(0L to true, 20_000L to false, 10_000L to true))
    }

    /** Google blocks an APK opened from a browser or a chat if it declares any of these. */
    @Test fun `the published app declares nothing that Play Protect blocks`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        for (name in listOf("BIND_NOTIFICATION_LISTENER_SERVICE", "BIND_ACCESSIBILITY_SERVICE", "READ_SMS", "RECEIVE_SMS")) {
            assertFalse(name, name in manifest)
        }
    }
}
