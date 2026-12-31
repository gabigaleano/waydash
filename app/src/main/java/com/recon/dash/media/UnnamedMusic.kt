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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transformLatest

/** Longer than a spoken direction, which Android also counts as media. */
private const val SURELY_MUSIC_MS = 6_000L

private const val BETWEEN_SONGS_MS = 1_500L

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

/**
 * What to tell the dash: the [song] that plays, or [title] once something nobody names has been
 * [playing] for a while. When the sound stops the last one stays, as paused, to play it again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun shownMusic(song: Flow<NowPlaying?>, playing: Flow<Boolean>, title: String): Flow<NowPlaying> {
    var last: NowPlaying? = null
    return combine(song, playing, ::Pair).transformLatest { (named, on) ->
        if (on && named?.isPlaying == true) {
            emit(named)
        } else if (on) {
            delay(SURELY_MUSIC_MS)
            emit(NowPlaying(title, artist = "", album = "", isPlaying = true))
        } else {
            // The player says it still plays: it is the silence between two songs.
            if (named?.isPlaying == true) delay(BETWEEN_SONGS_MS)
            last?.let { emit(it.copy(isPlaying = false)) }
        }
    }.onEach { last = it }
}

/** The song of the player that started last, null when none of [songs] plays. */
internal fun playingSong(songs: Flow<Map<SongPlayer, WidgetSong>>): Flow<NowPlaying?> = flow {
    var order = emptyList<SongPlayer>()
    songs.collect { shown ->
        val playing = shown.filterValues { it.isPlaying }
        order = order.filter { it in playing } + playing.keys.filter { it !in order }
        emit(order.lastOrNull()?.let { playing.getValue(it) }?.let { NowPlaying(it.title, it.artist, album = "", isPlaying = true, it.cover) })
    }
}
