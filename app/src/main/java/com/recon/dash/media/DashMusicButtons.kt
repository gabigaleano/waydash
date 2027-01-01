package com.recon.dash.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.recon.dash.util.DebugLog

/** The sound of the phone, asked for a while so that the player waits in silence. */
internal interface MusicFocus {
    /** False when Android says no (during a call). [onLost] tells that something else plays now. */
    fun take(onLost: () -> Unit): Boolean

    /** The player goes on by itself. */
    fun giveBack()

    /** Ends the wait without the music coming back. */
    fun leavePaused()
}

/**
 * Play/pause, next and previous from the dash.
 *
 * On a real pause the players stop their service, and Android 17 silences the one they start to
 * play again unless the order came from an app on screen or from a headset. Waydash is in a pocket,
 * so there it pauses by taking the sound ([focus]) and plays by giving it back: the player's
 * service never stops. If something else paused the music, play is still the plain key.
 */
internal class DashMusicButtons(
    private val playing: () -> Boolean,
    /** Null before Android 17, where the plain key works. */
    private val focus: MusicFocus?,
    private val key: (Int) -> Unit,
    private val later: (delayMs: Long, action: () -> Unit) -> Unit,
) {
    private var held = false

    /** The player shows that it plays up to a second late: a quick second press must not miss it. */
    private var justResumed = false

    fun playPause() {
        when {
            held -> giveBack()
            focus != null && (justResumed || playing()) && focus.take(onLost = { held = false }) -> held = true
            else -> key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
    }

    fun next() = skip(KeyEvent.KEYCODE_MEDIA_NEXT)
    fun previous() = skip(KeyEvent.KEYCODE_MEDIA_PREVIOUS)

    /** The dash is gone. Otherwise the music would come back alone once Android closes Waydash. */
    fun end() {
        if (!held) return
        held = false
        focus?.leavePaused()
    }

    private fun skip(code: Int) {
        if (!held) return key(code)
        giveBack()
        later(RESUME_MS) { key(code) }
    }

    private fun giveBack() {
        held = false
        focus?.giveBack()
        justResumed = true
        later(SHOWN_MS) { justResumed = false }
    }

    companion object {
        /** YouTube Music took 0.12 s to go on once the sound was given back. */
        const val RESUME_MS = 300L
        const val SHOWN_MS = 2_000L
        private const val TAG = "DashMusicButtons"
        private const val ANDROID_17 = 37

        /** All of it runs on the main thread. */
        fun create(context: Context): DashMusicButtons {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val main = Handler(Looper.getMainLooper())
            val key = { code: Int ->
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            }
            return DashMusicButtons(
                // Not by the sound: there is none between two songs, and a spoken direction has it.
                playing = { MediaSessionListener.nowPlaying.value?.isPlaying == true },
                focus = if (Build.VERSION.SDK_INT >= ANDROID_17) PhoneFocus(audio, main, key) else null,
                key = key,
                later = { ms, action -> main.postDelayed(action, ms) },
            )
        }

        private class PhoneFocus(
            private val audio: AudioManager,
            private val main: Handler,
            private val key: (Int) -> Unit,
        ) : MusicFocus {
            private var request: AudioFocusRequest? = null

            override fun take(onLost: () -> Unit): Boolean {
                val asked = ask(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) { change ->
                    // A call or the assistant only borrows it, and gives it back to us.
                    if (change == AudioManager.AUDIOFOCUS_LOSS) {
                        DebugLog.i(TAG) { "Something else plays now" }
                        request = null
                        onLost()
                    }
                }
                request = asked
                DebugLog.i(TAG) { if (asked != null) "Paused by taking the sound" else "No sound focus: plain key" }
                return asked != null
            }

            override fun giveBack() {
                request?.let(audio::abandonAudioFocusRequest)
                request = null
                DebugLog.i(TAG) { "Sound given back" }
            }

            /** Asking for the sound for good tells the player that it won't get it back. */
            override fun leavePaused() {
                val forGood = ask(AudioManager.AUDIOFOCUS_GAIN) {}
                if (forGood == null) key(KeyEvent.KEYCODE_MEDIA_PAUSE)
                giveBack()
                forGood?.let(audio::abandonAudioFocusRequest)
            }

            private fun ask(gain: Int, onChange: (Int) -> Unit): AudioFocusRequest? {
                val asked = AudioFocusRequest.Builder(gain)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    .setOnAudioFocusChangeListener(onChange, main)
                    .build()
                return asked.takeIf { audio.requestAudioFocus(it) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
            }
        }
    }
}
