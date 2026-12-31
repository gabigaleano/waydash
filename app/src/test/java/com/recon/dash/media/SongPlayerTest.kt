package com.recon.dash.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parts as seen in the real widgets on 2026-12-30: Spotify 9.2.10 and YouTube Music 9.51. */
class SongPlayerTest {
    private val pause = setOf("Pause", "Pausar")
    private fun text(t: String) = WidgetPart(text = t)
    private fun label(l: String) = WidgetPart(label = l)

    private fun spotify(vararg parts: WidgetPart) = SongPlayer.SPOTIFY.read(parts.toList(), pause)

    @Test fun `Spotify playing gives title and artist, not the suggestions below`() {
        for (button in pause) assertEquals(
            WidgetSong("Caña Doble", "Juanon Lucero", isPlaying = true),
            spotify(label("Spotify"), text("Caña Doble"), text("Juanon Lucero"), label("Spotify"),
                label("Previous track"), label(button), label("Next track"), label("90s Mix")),
        )
    }

    @Test fun `Spotify's ad, suggested mix and paused song are not what plays`() {
        assertNull(spotify(label("Spotify"), text("Play your top songs of the year"), text("Let’s go"), label("Dismiss Wrapped")))
        assertNull(spotify(label("Spotify"), text("90s Mix"), text("Ice Cube, The Verve, Nirvana and more"), label("Spotify")))
        assertNull(spotify(text("Tan Solo"), text("Los Piojos"), label("Previous track"), label("Play"), label("Next track")))
        assertNull(spotify(label("Pause")))
    }

    private fun ytMusic(pauseIcon: Boolean, title: String = "trackname") = SongPlayer.YOUTUBE_MUSIC.read(listOf(
        WidgetPart("album_art", label = "Album art. Click to open YouTube Music."),
        WidgetPart(title, "Dracula (feat. JENNIE)"), WidgetPart("byline", "Tame Impala"),
        WidgetPart("play_pause_button", label = "Play video", pauseIcon = pauseIcon),
    ), pause)

    @Test fun `YouTube Music plays when its icon says so, whatever the label`() {
        assertEquals(WidgetSong("Dracula (feat. JENNIE)", "Tame Impala", isPlaying = true), ytMusic(pauseIcon = true))
        assertEquals(false, ytMusic(pauseIcon = false)?.isPlaying)
    }

    @Test fun `YouTube Music's welcome is not a song`() = assertNull(ytMusic(pauseIcon = false, title = "welcome"))

    @Test fun `the pause icon has two bars`() {
        fun row(s: String) = isPauseIcon(s.map { it == '#' })
        assertTrue(row("...##..##..."))
        assertTrue(row("##........##"))
        assertFalse(row("....#####..."))
        assertFalse(row("............"))
        assertFalse(row("#..#..#....."))
    }

    private fun picture(id: String, w: Int, h: Int = w) = WidgetPart(id, picture = w to h)

    @Test fun `the cover is the big square picture of Spotify's widget`() {
        val parts = listOf(picture("", 1200, 600), picture("", 48), text("Tan Solo"), picture("", 300, 298), picture("", 72))
        assertEquals(3, SongPlayer.SPOTIFY.cover(parts))
        assertNull(SongPlayer.SPOTIFY.cover(listOf(picture("", 48), text("Tan Solo"))))
    }

    @Test fun `YouTube Music's cover is not one of the songs played before`() {
        assertEquals(1, SongPlayer.YOUTUBE_MUSIC.cover(listOf(picture("recent_track", 500), picture("album_art", 200))))
        assertNull(SongPlayer.YOUTUBE_MUSIC.cover(listOf(picture("recent_track", 500), WidgetPart("album_art", label = "Album art"))))
    }
}
