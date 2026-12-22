package com.recon.dash.dash.nav

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import com.recon.dash.R
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class VoiceMode { OFF, CHIME, FULL }

/**
 * Turn-by-turn voice guidance. We own this layer (CLAUDE.md feature 2), so it's a plain
 * per-trip setting: OFF (silent), CHIME (a beep before each turn), or FULL (spoken
 * directions). Singleton so the RouteScreen toggle and the nav loop in [DashViewModel]
 * share one engine + persisted mode.
 *
 * Announcements run through [maybeAnnounce]: as the rider approaches a maneuver it fires
 * once at a FAR range ("in 400 m, turn left onto X") and once NEAR it ("turn left now"),
 * de-duped per maneuver so it never nags.
 */
class VoiceManager private constructor(context: Context) {

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("voice", Context.MODE_PRIVATE)

    private val _mode = MutableStateFlow(
        runCatching { VoiceMode.valueOf(prefs.getString(KEY_MODE, VoiceMode.CHIME.name)!!) }
            .getOrDefault(VoiceMode.CHIME)
    )
    val mode = _mode.asStateFlow()

    fun setMode(m: VoiceMode) {
        prefs.edit().putString(KEY_MODE, m.name).apply()
        _mode.value = m
        if (m == VoiceMode.OFF) tts?.stop()
        else if (m == VoiceMode.FULL) ensureTts()  // warm up so the first turn isn't silent
    }

    // ── TTS engine (lazy; created only when FULL is actually used) ──────────────
    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    private var tone: ToneGenerator? = null

    private fun ensureTts() {
        if (tts != null) return
        tts = TextToSpeech(app) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) matchLanguage()
            else DebugLog.w(TAG) { "TextToSpeech init failed: $status" }
        }
    }

    /** Language the phrases are in: the app's, which the rider can set apart from the phone's. */
    private fun appLocale(): Locale = app.resources.configuration.locales[0] ?: Locale.getDefault()

    @Volatile private var voiceLanguage: String? = null

    /**
     * Speak in the app's language. Spanish prefers a Latin American voice (es-US is Google's
     * neutral one), then any Spanish voice the phone has.
     */
    private fun matchLanguage() {
        val engine = tts ?: return
        val lang = appLocale().language
        if (lang == voiceLanguage) return
        val candidates = if (lang == "es") listOf(Locale("es", "US"), Locale("es", "419"), Locale("es", "MX"), Locale("es"))
                         else listOf(appLocale(), Locale(lang))
        val pick = candidates.firstOrNull { engine.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
        if (pick != null) engine.language = pick
        voiceLanguage = lang
        DebugLog.i(TAG) { "Voice language: $lang -> ${pick ?: "engine default"}" }
    }

    private fun str(id: Int, vararg args: Any): String = app.getString(id, *args)

    private fun chime() {
        runCatching {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 180)
        }.onFailure { DebugLog.w(TAG) { "chime failed: ${it.message}" } }
    }

    private fun speak(text: String) {
        ensureTts()
        if (ttsReady) matchLanguage()
        if (ttsReady) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, text.hashCode().toString())
        else chime() // engine not ready yet → at least beep
    }

    // ── Announcement scheduling ────────────────────────────────────────────────
    private var lastManeuverKey = -1.0   // cumulativeMeters of the maneuver we're tracking
    private var farDone = false
    private var nearDone = false
    private var arrived = false

    /**
     * Call every nav tick. [maneuver] is the upcoming turn (null = none), [distanceM] the
     * distance to it, [atDestination] whether navigation considers the trip finished.
     */
    fun maybeAnnounce(maneuver: Maneuver?, distanceM: Double, atDestination: Boolean) {
        if (_mode.value == VoiceMode.OFF) return

        // Arrival (announced once).
        if (atDestination && !arrived) {
            arrived = true
            if (_mode.value == VoiceMode.FULL) speak(str(R.string.voice_arrived)) else chime()
            return
        }
        if (!atDestination) arrived = false

        if (maneuver == null) return
        // New maneuver → reset the per-turn de-dupe flags.
        if (maneuver.cumulativeMeters != lastManeuverKey) {
            lastManeuverKey = maneuver.cumulativeMeters
            farDone = false; nearDone = false
        }
        when {
            distanceM in 0.0..NEAR_M && !nearDone -> {
                nearDone = true; farDone = true
                if (_mode.value == VoiceMode.FULL) speak(str(R.string.voice_now, turnPhrase(maneuver))) else chime()
            }
            distanceM in NEAR_M..FAR_M && !farDone -> {
                farDone = true
                if (_mode.value == VoiceMode.FULL) speak(str(R.string.voice_in, roundDist(distanceM), turnPhrase(maneuver))) else chime()
            }
        }
    }

    /** Off-route confirmed and a reroute has started (Google's "Rerouting…" cue). */
    fun announceRerouting() {
        when (_mode.value) {
            VoiceMode.OFF -> Unit
            VoiceMode.CHIME -> chime()
            VoiceMode.FULL -> speak(str(R.string.voice_rerouting))
        }
    }

    /** Fuel advice. Queued, so it never cuts a turn instruction short; its beep differs from a turn's. */
    fun announceFuel(text: String) = announceQueued(text, ToneGenerator.TONE_PROP_BEEP2)

    /** A traffic camera [meters] ahead; [phrase] builds the sentence around the spoken distance. */
    fun announceCamera(meters: Int, phrase: (String) -> String) =
        announceQueued(phrase(str(R.string.voice_m, meters)), ToneGenerator.TONE_PROP_PROMPT)

    /** Weather ahead: spoken, never a beep, which on its own would say nothing. */
    fun announceWeather(text: String) {
        if (_mode.value == VoiceMode.FULL) announceQueued(text, ToneGenerator.TONE_PROP_BEEP2)
    }

    private fun announceQueued(text: String, beep: Int) {
        when (_mode.value) {
            VoiceMode.OFF -> Unit
            VoiceMode.CHIME -> runCatching {
                if (tone == null) tone = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
                tone?.startTone(beep, 400)
            }
            VoiceMode.FULL -> {
                ensureTts()
                if (ttsReady) matchLanguage()
                if (ttsReady) tts?.speak(text, TextToSpeech.QUEUE_ADD, null, text.hashCode().toString()) else chime()
            }
        }
    }

    /** Reset trip state when nav starts/stops so the next route announces cleanly. */
    fun resetTrip() { lastManeuverKey = -1.0; farDone = false; nearDone = false; arrived = false }

    fun shutdown() {
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null; ttsReady = false
        runCatching { tone?.release() }; tone = null
    }

    private fun turnPhrase(m: Maneuver): String = when (m.type) {
        ManeuverType.TURN_LEFT    -> str(R.string.voice_turn_left)
        ManeuverType.TURN_RIGHT   -> str(R.string.voice_turn_right)
        ManeuverType.SLIGHT_LEFT  -> str(R.string.voice_slight_left)
        ManeuverType.SLIGHT_RIGHT -> str(R.string.voice_slight_right)
        ManeuverType.KEEP_LEFT    -> str(R.string.voice_keep_left)
        ManeuverType.KEEP_RIGHT   -> str(R.string.voice_keep_right)
        ManeuverType.MERGE_LEFT   -> str(R.string.voice_merge_left)
        ManeuverType.MERGE_RIGHT  -> str(R.string.voice_merge_right)
        ManeuverType.FERRY        -> str(R.string.voice_ferry)
        ManeuverType.SHARP_LEFT   -> str(R.string.voice_sharp_left)
        ManeuverType.SHARP_RIGHT  -> str(R.string.voice_sharp_right)
        ManeuverType.UTURN        -> str(R.string.voice_uturn)
        ManeuverType.ROUNDABOUT   -> roundaboutPhrase(m.roundaboutExitCount)
        ManeuverType.ARRIVE       -> str(R.string.voice_arrive_short)
        else                      -> str(R.string.voice_continue)
    }

    /** "take the third exit" for exits 1–8, else just "enter the roundabout". */
    private fun roundaboutPhrase(exit: Int): String {
        val ordinals = app.resources.getStringArray(R.array.voice_ordinals)
        return if (exit in 1..ordinals.size) str(R.string.voice_roundabout_exit, ordinals[exit - 1])
        else str(R.string.voice_roundabout)
    }

    /** Distance as spoken, in the app's language ("1,5 kilómetros" in Spanish). */
    private fun roundDist(m: Double): String = when {
        m >= 1000 -> str(R.string.voice_km, String.format(appLocale(), "%.1f", m / 1000.0))
        m >= 500  -> str(R.string.voice_m, 500)
        m >= 200  -> str(R.string.voice_m, 200)
        else      -> str(R.string.voice_m, (m / 50).toInt() * 50)
    }

    companion object {
        private const val TAG = "VoiceManager"
        private const val FAR_M = 450.0
        private const val NEAR_M = 60.0
        private const val KEY_MODE = "mode"

        @Volatile private var instance: VoiceManager? = null
        fun get(context: Context): VoiceManager =
            instance ?: synchronized(this) {
                instance ?: VoiceManager(context).also { instance = it }
            }
    }
}
