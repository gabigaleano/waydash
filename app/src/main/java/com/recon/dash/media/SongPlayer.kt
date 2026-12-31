package com.recon.dash.media

/** A visible piece of a player's home screen widget. [id] is the name the player gave it, if any. */
internal data class WidgetPart(
    val id: String = "",
    val text: String = "",
    val label: String = "",
    val pauseIcon: Boolean = false,
    /** Width and height of its picture, if it has one. */
    val picture: Pair<Int, Int>? = null,
)

data class WidgetSong(val title: String, val artist: String, val isPlaying: Boolean, val cover: SongCover? = null)

/**
 * The players whose widget says which song plays. Their other text (an ad, a suggested mix, the
 * welcome) looks just like a song, so each one is read by what sets its player controls apart.
 */
enum class SongPlayer(
    val label: String,
    val packageName: String,
    /** Best first: older versions of the player may not have it. */
    val widgets: List<String>,
) {
    SPOTIFY(
        "Spotify", "com.spotify.music",
        listOf("com.spotify.proactiveplatforms.npvwidget.NpvWidgetProvider"),
    ) {
        /** Its parts have no names: title and artist are the texts before the pause button. */
        override fun read(parts: List<WidgetPart>, pauseLabels: Set<String>): WidgetSong? {
            val button = parts.indexOfFirst { it.label in pauseLabels }
            if (button < 0) return null
            val texts = parts.take(button).map { it.text }.filter { it.isNotBlank() }
            return texts.firstOrNull()?.let { WidgetSong(it, texts.getOrElse(1) { "" }, isPlaying = true) }
        }

        override fun cover(parts: List<WidgetPart>): Int? = coverAmong(parts)
    },
    YOUTUBE_MUSIC(
        "YouTube Music", "com.google.android.apps.youtube.music",
        listOf(
            "com.google.android.apps.youtube.music.player.widget.gm3.NowPlayingWidgetProvider",
            "com.google.android.apps.youtube.music.player.widget.MusicWidgetProvider",
        ),
    ) {
        /** Its button always says "Play": only the icon changes. */
        override fun read(parts: List<WidgetPart>, pauseLabels: Set<String>): WidgetSong? {
            fun text(id: String) = parts.firstOrNull { it.id == id }?.text.orEmpty()
            val title = text("trackname").ifBlank { return null }
            return WidgetSong(title, text("byline"), parts.any { it.id == PLAY_PAUSE_BUTTON && it.pauseIcon })
        }

        /** By its name: the widget may also show the covers of songs played before. */
        override fun cover(parts: List<WidgetPart>): Int? =
            parts.indexOfFirst { it.id == "album_art" && it.picture != null }.takeIf { it >= 0 }
    };

    /** The song in the widget's visible [parts], null when they show something else. */
    internal abstract fun read(parts: List<WidgetPart>, pauseLabels: Set<String>): WidgetSong?

    /** Which of the [parts] is the cover of that song, null without any. */
    internal abstract fun cover(parts: List<WidgetPart>): Int?
}

internal const val PLAY_PAUSE_BUTTON = "play_pause_button"

/** Whether a row across the middle of an icon crosses the two bars of "pause"; "play" is one shape. */
internal fun isPauseIcon(inked: List<Boolean>): Boolean =
    inked.indices.count { inked[it] && (it == 0 || !inked[it - 1]) } == 2
