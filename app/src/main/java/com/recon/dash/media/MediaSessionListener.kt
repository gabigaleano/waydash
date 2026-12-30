package com.recon.dash.media

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import com.recon.dash.R
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class NowPlaying(
    val title: String,
    val artist: String,
    val album: String,
    val isPlaying: Boolean,
)

/**
 * Listens to active media sessions (Spotify, YT Music, any player) via
 * MediaSessionManager. Android asks for notification access for that, which only the test builds
 * declare. Without it the song is unknown: [nowPlaying] just says that music plays, enough for the
 * dash to open its Music screen.
 *
 * Exposes [nowPlaying] as a StateFlow that the DashViewModel reads and
 * forwards to the dash's media widget at 1 Hz.
 */
object MediaSessionListener {

    private const val TAG = "MediaSessionListener"
    private const val LISTENER = "com.recon.dash.media.MediaNotificationListener"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var unnamedJob: Job? = null

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying = _nowPlaying.asStateFlow()

    private var sessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null
    private var callback: MediaController.Callback? = null

    private val sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        pickBestController(controllers)
    }

    /** The service that needs notification access, null in the published app: it has none. */
    fun listener(context: Context): ComponentName? = ComponentName(context, LISTENER)
        .takeIf { runCatching { context.packageManager.getServiceInfo(it, 0) }.isSuccess }

    fun start(context: Context) {
        unnamedJob?.cancel()
        val componentName = listener(context) ?: return startUnnamed(context)
        val sm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        sessionManager = sm ?: return

        try {
            sm.addOnActiveSessionsChangedListener(sessionListener, componentName)
            pickBestController(sm.getActiveSessions(componentName))
            DebugLog.i(TAG) { "Started listening for media sessions" }
        } catch (e: SecurityException) {
            DebugLog.w(TAG) { "NotificationListener permission not granted: ${e.message}" }
            startUnnamed(context)
        }
    }

    private fun startUnnamed(context: Context) {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        DebugLog.i(TAG) { "No access to the song: only whether music plays" }
        unnamedJob = scope.launch {
            unnamedMusic(audio.musicPlaying(), context.getString(R.string.music_unnamed)).collect { _nowPlaying.value = it }
        }
    }

    fun stop() {
        unnamedJob?.cancel(); unnamedJob = null
        sessionManager?.removeOnActiveSessionsChangedListener(sessionListener)
        detachController()
        sessionManager = null
        _nowPlaying.value = null
    }

    private fun pickBestController(controllers: List<MediaController>?) {
        val playing = controllers?.firstOrNull { c ->
            c.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers?.firstOrNull()

        if (playing == activeController) return
        detachController()
        if (playing == null) {
            _nowPlaying.value = null
            return
        }

        val cb = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) {
                updateFromController(playing)
            }
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                updateFromController(playing)
            }
        }
        playing.registerCallback(cb)
        activeController = playing
        callback = cb
        updateFromController(playing)
    }

    private fun updateFromController(controller: MediaController) {
        val meta = controller.metadata
        val state = controller.playbackState

        if (meta == null) {
            _nowPlaying.value = null
            return
        }

        _nowPlaying.value = NowPlaying(
            title = meta.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
            album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
            isPlaying = state?.state == PlaybackState.STATE_PLAYING,
        )
    }

    private fun detachController() {
        callback?.let { activeController?.unregisterCallback(it) }
        activeController = null
        callback = null
    }
}
