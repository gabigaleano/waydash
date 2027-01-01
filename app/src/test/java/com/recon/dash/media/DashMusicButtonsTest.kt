package com.recon.dash.media

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class DashMusicButtonsTest {

    private val done = mutableListOf<String>()
    private var playing = true
    private var granted = true
    private var lost: () -> Unit = {}
    private var shown: () -> Unit = {}

    private val focus = object : MusicFocus {
        override fun take(onLost: () -> Unit): Boolean {
            if (granted) { done += "take"; lost = onLost }
            return granted
        }
        override fun giveBack() { done += "give back" }
        override fun leavePaused() { done += "leave paused" }
    }

    private fun buttons(focus: MusicFocus? = this.focus) = DashMusicButtons(
        playing = { playing },
        focus = focus,
        key = {
            done += when (it) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "play/pause"
                KeyEvent.KEYCODE_MEDIA_NEXT -> "next"
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "previous"
                else -> "?"
            }
        },
        later = { ms, action -> if (ms == DashMusicButtons.RESUME_MS) { done += "wait"; action() } else shown = action },
    )

    @Test
    fun `pausing takes the sound and playing gives it back`() {
        val buttons = buttons()
        repeat(2) { buttons.playPause(); buttons.playPause() }
        assertEquals(listOf("take", "give back", "take", "give back"), done)
    }

    @Test
    fun `a quick second pause takes the sound too`() {
        val buttons = buttons()
        buttons.playPause()
        playing = false
        buttons.playPause()
        buttons.playPause()
        buttons.playPause()
        shown()
        buttons.playPause()
        assertEquals(listOf("take", "give back", "take", "give back", "play/pause"), done)
    }

    @Test
    fun `music paused by something else starts with the key`() {
        playing = false
        buttons().playPause()
        assertEquals(listOf("play/pause"), done)
    }

    @Test
    fun `without the sound it is the plain key`() {
        granted = false
        buttons().playPause()
        assertEquals(listOf("play/pause"), done)
    }

    @Test
    fun `before Android 17 it is always the key`() {
        buttons(focus = null).run { playPause(); playPause(); next(); end() }
        assertEquals(listOf("play/pause", "play/pause", "next"), done)
    }

    @Test
    fun `skipping while it plays is just the key`() {
        buttons().run { next(); previous() }
        assertEquals(listOf("next", "previous"), done)
    }

    @Test
    fun `skipping while paused plays first`() {
        buttons().run { playPause(); next(); playPause() }
        assertEquals(listOf("take", "give back", "wait", "next", "take"), done)
    }

    @Test
    fun `music started on the phone can be paused again`() {
        val buttons = buttons()
        buttons.playPause()
        lost()
        buttons.playPause()
        assertEquals(listOf("take", "take"), done)
    }

    @Test
    fun `music paused from the dash stays paused when the dash goes`() {
        val buttons = buttons()
        buttons.end()
        buttons.playPause()
        buttons.end()
        buttons.end()
        assertEquals(listOf("take", "leave paused"), done)
    }
}
