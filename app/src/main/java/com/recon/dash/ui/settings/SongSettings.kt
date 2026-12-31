package com.recon.dash.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.R
import com.recon.dash.media.SongPlayer
import com.recon.dash.media.WidgetSong
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.Success

/** Showing the song on the dash, one switch per player on this phone. Rows for a card. */
@Composable
internal fun SongSettings(viewModel: SettingsViewModel) {
    val players by viewModel.songPlayers.collectAsStateWithLifecycle()
    val enabled by viewModel.songWidgets.enabled.collectAsStateWithLifecycle()
    val songs by viewModel.songWidgets.songs.collectAsStateWithLifecycle()
    val question = rememberLauncherForActivityResult(StartActivityForResult()) { viewModel.songWidgets.answered() }
    LifecycleResumeEffect(Unit) {
        viewModel.refreshSongPlayers()
        onPauseOrDispose { }
    }
    SongRows(players, enabled.keys, songs) { player ->
        if (player in enabled) viewModel.songWidgets.turnOff(player)
        else viewModel.songWidgets.turnOn(player)?.let { ask ->
            // A phone without Android's question: gives the widget back.
            runCatching { question.launch(ask) }.onFailure { viewModel.songWidgets.answered() }
        }
    }
}

@Composable
internal fun SongRows(
    players: List<SongPlayer>,
    enabled: Set<SongPlayer>,
    songs: Map<SongPlayer, WidgetSong>,
    onToggle: (SongPlayer) -> Unit,
) {
    for (player in players) {
        val on = player in enabled
        val playing = songs[player]?.takeIf { on && it.isPlaying }
        SettingsToggleRow(
            title = player.label,
            subtitle = when {
                playing == null -> stringResource(R.string.settings_song_subtitle)
                playing.artist.isBlank() -> stringResource(R.string.settings_song_playing, playing.title)
                else -> stringResource(R.string.settings_song_playing_by, playing.title, playing.artist)
            },
            checked = on,
            onToggle = { onToggle(player) },
            subtitleColor = if (playing != null) Success else OnSurface.copy(alpha = 0.45f),
        )
    }
}
