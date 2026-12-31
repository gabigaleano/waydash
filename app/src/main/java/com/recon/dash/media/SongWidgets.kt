package com.recon.dash.media

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import java.util.Locale

/**
 * The song from the players' own home screen widgets, which Waydash holds without showing them.
 * It is the way to know it without notification access, which gets the published app blocked. Android
 * asks the rider once for each player.
 *
 * Nothing is polled: the player sends its widget when something changes. The widgets are only
 * listened to while somebody collects [songs]. Main thread only.
 */
class SongWidgets private constructor(private val app: Context) {

    private val manager: AppWidgetManager? = AppWidgetManager.getInstance(app)
    private val ids = AppWidgetHost(app, HOST_ID)
    private var pending = AppWidgetManager.INVALID_APPWIDGET_ID

    private val _enabled = MutableStateFlow<Map<SongPlayer, Int>>(emptyMap())
    /** The players the rider turned on, with the widget held for each. Android remembers them. */
    val enabled: StateFlow<Map<SongPlayer, Int>> = _enabled.asStateFlow()

    /** What each player that is on shows now. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val songs: StateFlow<Map<SongPlayer, WidgetSong>> = _enabled
        .flatMapLatest { if (it.isEmpty()) flowOf(emptyMap()) else listen(it) }
        .stateIn(CoroutineScope(SupervisorJob() + Dispatchers.Main), SharingStarted.WhileSubscribed(0, 0), emptyMap())

    init { refresh() }

    /** Players on this phone that have a widget to read. */
    fun installed(): List<SongPlayer> = SongPlayer.entries.filter { widgetOf(it) != null }

    /** Looks again at which widgets are held: uninstalling a player takes its own away. */
    fun refresh() {
        _enabled.value = ids.appWidgetIds.toList()
            .mapNotNull { id -> playerOf(id)?.let { it to id } }
            .toMap()
    }

    /** Turns [player] on. If Android has to ask the rider first, returns the question to show. */
    fun turnOn(player: SongPlayer): Intent? {
        val widget = widgetOf(player) ?: return null
        // Left behind by a question that was never answered.
        ids.appWidgetIds.filter { playerOf(it) == null }.forEach(ids::deleteAppWidgetId)
        val id = ids.allocateAppWidgetId()
        pending = id
        if (manager?.bindAppWidgetIdIfAllowed(id, widget) == true) {
            answered()
            return null
        }
        return Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, widget)
    }

    /** The rider answered the question of [turnOn]: Android has tied the widget, or not. */
    fun answered() {
        val id = pending
        pending = AppWidgetManager.INVALID_APPWIDGET_ID
        if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            if (playerOf(id) == null) ids.deleteAppWidgetId(id)
            else manager?.updateAppWidgetOptions(id, Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, WIDTH_DP)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, WIDTH_DP)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, HEIGHT_DP)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, HEIGHT_DP)
            })
        }
        refresh()
    }

    fun turnOff(player: SongPlayer) {
        ids.appWidgetIds.filter { playerOf(it) == player }.forEach(ids::deleteAppWidgetId)
        refresh()
    }

    private fun playerOf(id: Int): SongPlayer? =
        manager?.getAppWidgetInfo(id)?.provider?.let { widget ->
            SongPlayer.entries.firstOrNull { it.packageName == widget.packageName }
        }

    private fun widgetOf(player: SongPlayer): ComponentName? {
        val offered = manager?.getInstalledProvidersForPackage(player.packageName, null).orEmpty().map { it.provider }
        return player.widgets.firstNotNullOfOrNull { name -> offered.firstOrNull { it.className == name } }
    }

    private fun listen(held: Map<SongPlayer, Int>): Flow<Map<SongPlayer, WidgetSong>> = callbackFlow {
        val songs = mutableMapOf<SongPlayer, WidgetSong>()
        val host = object : AppWidgetHost(app, HOST_ID) {
            override fun onCreateView(context: Context, id: Int, info: AppWidgetProviderInfo?): AppWidgetHostView {
                val player = held.entries.first { it.value == id }.key
                val pauseLabels = pauseLabels(player)
                return SongView(context) { parts, pictures ->
                    val song = player.read(parts, pauseLabels)
                        ?.copy(cover = player.cover(parts)?.let { pictures[it] }?.let(SongCover::of))
                    DebugLog.i(TAG) {
                        "$player widget: song=${song != null} playing=${song?.isPlaying} cover=${song?.cover != null} " +
                            "pictures=${parts.mapNotNull { it.picture }}"
                    }
                    if (song == null) songs.remove(player) else songs[player] = song
                    trySend(songs.toMap())
                }
            }
        }
        host.startListening()
        val views = held.values.mapNotNull { id ->
            manager?.getAppWidgetInfo(id)?.let { host.createView(app, id, it) as SongView }
        }
        DebugLog.i(TAG) { "Listening to ${held.keys}" }
        awaitClose {
            host.stopListening()
            views.forEach { it.close() }
            DebugLog.i(TAG) { "Stopped listening" }
        }
    }

    /** "Pause" as the player writes it: in the phone's language, which may not be Waydash's. */
    private fun pauseLabels(player: SongPlayer): Set<String> = PAUSE_WORDS + runCatching {
        val theirs = app.createPackageContext(player.packageName, 0)
        val name = theirs.resources.getIdentifier(PAUSE_STRING, "string", player.packageName)
        val phone = Resources.getSystem().configuration.locales
        (0 until phone.size()).map { phone[it] }.plus(Locale.getDefault()).map { locale ->
            val config = Configuration(theirs.resources.configuration).apply { setLocale(locale) }
            theirs.createConfigurationContext(config).getString(name)
        }
    }.getOrDefault(emptyList())

    companion object {
        private const val TAG = "SongWidgets"
        private const val HOST_ID = 1
        private const val PAUSE_STRING = "npv_widget_playback_pause"
        private val PAUSE_WORDS = setOf("Pause", "Pausar", "Pausa")
        internal const val WIDTH_DP = 320
        internal const val HEIGHT_DP = 160

        @Volatile private var instance: SongWidgets? = null
        fun get(context: Context): SongWidgets = instance ?: synchronized(this) {
            instance ?: SongWidgets(context.applicationContext).also { instance = it }
        }
    }
}

/** A widget that is never shown, only read. Players send several updates per song: they are joined. */
private class SongView(
    context: Context,
    /** The parts, and the picture of each one that has it. */
    private val onRead: (List<WidgetPart>, List<Bitmap?>) -> Unit,
) : AppWidgetHostView(context) {
    private val main = Handler(Looper.getMainLooper())
    private var latest: RemoteViews? = null
    private val read = Runnable {
        latest?.let { super.updateAppWidget(it) }
        latest = null
        settle()
        val found = buildList { collect(this@SongView) }
        onRead(found.map { it.first }, found.map { it.second })
    }

    init { settle() }

    override fun updateAppWidget(remoteViews: RemoteViews?) {
        if (remoteViews == null) return
        if (latest == null) main.postDelayed(read, JOIN_MS)
        latest = remoteViews
    }

    fun close() = main.removeCallbacks(read)

    /** Off screen nobody lays it out, and without a size it picks the player's smallest version. */
    private fun settle() {
        val density = resources.displayMetrics.density
        val width = (SongWidgets.WIDTH_DP * density).toInt()
        val height = (SongWidgets.HEIGHT_DP * density).toInt()
        measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        layout(0, 0, width, height)
    }

    private fun MutableList<Pair<WidgetPart, Bitmap?>>.collect(view: View) {
        if (view.visibility != VISIBLE) return
        val id = if (view.id == NO_ID) "" else runCatching { view.resources.getResourceEntryName(view.id) }.getOrDefault("")
        val text = (view as? TextView)?.text?.toString().orEmpty()
        val label = view.contentDescription?.toString().orEmpty()
        val picture = ((view as? ImageView)?.drawable as? BitmapDrawable)?.bitmap
        if (id.isNotEmpty() || text.isNotEmpty() || label.isNotEmpty() || picture != null) {
            val pauseIcon = id == PLAY_PAUSE_BUTTON && (view as? ImageView)?.drawable?.showsPause() == true
            add(WidgetPart(id, text, label, pauseIcon, picture?.let { it.width to it.height }) to picture)
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
    }

    private fun Drawable.showsPause(): Boolean {
        val copy = constantState?.newDrawable(resources)?.mutate() ?: return false
        val bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        copy.setBounds(0, 0, ICON_PX, ICON_PX)
        copy.draw(Canvas(bitmap))
        return isPauseIcon(List(ICON_PX) { Color.alpha(bitmap.getPixel(it, ICON_PX / 2)) > 128 })
    }

    private companion object {
        const val JOIN_MS = 300L
        const val ICON_PX = 24
    }
}
