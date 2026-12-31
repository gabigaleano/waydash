package com.recon.dash.media

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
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
            out = shownMusic(flowOf(null), sound, "Música").map { assertEquals("Música", it.title); currentTime to it.isPlaying }.toList()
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

    /** [steps] are the time to wait and what comes then. */
    private fun <T> after(vararg steps: Pair<Long, T>): Flow<T> =
        flow { for ((wait, value) in steps) { delay(wait); emit(value) }; delay(60_000) }

    private fun shown(song: Flow<NowPlaying?>, sound: Flow<Boolean>): List<Triple<Long, String, Boolean>> {
        lateinit var out: List<Triple<Long, String, Boolean>>
        runTest { out = shownMusic(song, sound, "Música").map { Triple(currentTime, it.title, it.isPlaying) }.toList() }
        return out
    }

    private fun song(title: String) = NowPlaying(title, "Artista", "", isPlaying = true)

    @Test fun `a known song shows at once, changes at once and stays as paused`() {
        assertEquals(
            listOf(Triple(1_000L, "Uno", true), Triple(9_000L, "Dos", true), Triple(20_400L, "Dos", false)),
            shown(after(1_000L to song("Uno"), 8_000L to song("Dos"), 11_400L to null), after(0L to true, 20_000L to false)),
        )
    }

    @Test fun `the widget saying paused for a moment between songs does not show`() {
        assertEquals(
            listOf(Triple(0L, "Uno", true), Triple(10_500L, "Dos", true)),
            shown(after(0L to song("Uno"), 10_000L to null, 500L to song("Dos")), after(0L to true)),
        )
    }

    @Test fun `the silence between two songs is not a pause`() {
        assertEquals(
            listOf(Triple(0L, "Uno", true), Triple(10_400L, "Dos", true)),
            shown(after(0L to song("Uno"), 10_200L to song("Dos")), after(0L to true, 10_000L to false, 400L to true)),
        )
    }

    @Test fun `another app playing afterwards is not the old song`() {
        assertEquals(
            listOf(Triple(0L, "Uno", true), Triple(16_000L, "Música", true)),
            shown(after(0L to song("Uno"), 10_000L to null), after(0L to true)),
        )
    }

    @Test fun `with two players the one that started last counts`() = runTest {
        fun playing(title: String, on: Boolean = true) = WidgetSong(title, "", on)
        val spotify = SongPlayer.SPOTIFY; val yt = SongPlayer.YOUTUBE_MUSIC
        val titles = playingSong(flowOf(
            mapOf(yt to playing("Y", on = false)),
            mapOf(yt to playing("Y")),
            mapOf(yt to playing("Y"), spotify to playing("S")),
            mapOf(yt to playing("Y2"), spotify to playing("S")),
            mapOf(yt to playing("Y2")),
        )).map { it?.title }.toList()
        assertEquals(listOf(null, "Y", "S", "S", "Y2"), titles)
    }

    /** Google blocks an APK opened from a browser or a chat if it declares any of these. */
    @Test fun `the published app declares nothing that Play Protect blocks`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        for (name in listOf("BIND_NOTIFICATION_LISTENER_SERVICE", "BIND_ACCESSIBILITY_SERVICE", "READ_SMS", "RECEIVE_SMS")) {
            assertFalse(name, name in manifest)
        }
    }
}
