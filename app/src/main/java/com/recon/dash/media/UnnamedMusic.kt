package com.recon.dash.media

import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/** Longer than a spoken direction, which Android also counts as media. */
private const val SURELY_MUSIC_MS = 6_000L

/** Whether any app is playing media. It takes no permission, and says neither what nor who. */
internal fun AudioManager.musicPlaying(): Flow<Boolean> = callbackFlow {
    fun media(playing: List<AudioPlaybackConfiguration>) =
        playing.any { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA }
    val callback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
            trySend(media(configs))
        }
    }
    registerAudioPlaybackCallback(callback, Handler(Looper.getMainLooper()))
    trySend(media(activePlaybackConfigurations))
    awaitClose { unregisterAudioPlaybackCallback(callback) }
}.distinctUntilChanged()

/** [title] once something has been [playing] for a while; when it stops it stays, as paused, to play it again. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun unnamedMusic(playing: Flow<Boolean>, title: String): Flow<NowPlaying> {
    var shown = false
    return playing.transformLatest { on ->
        if (on) delay(SURELY_MUSIC_MS)
        if (on || shown) emit(NowPlaying(title, artist = "", album = "", isPlaying = on))
        shown = shown || on
    }
}
