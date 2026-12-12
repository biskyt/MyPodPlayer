package com.biskyt.mypodplayer.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.biskyt.mypodplayer.core.schedule.DailyTime
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/** The app's own settings. Each show's settings are in its database row. */
data class Settings(
    val checkTime: DailyTime = DailyTime(2, 0),
    val wifiOnly: Boolean = true,
    /** Analyse downloads only while the phone charges. */
    val analyseWhileCharging: Boolean = true,
    val deletePlayed: Boolean = true,
    val skipBackSeconds: Int = 15,
    val skipForwardSeconds: Int = 30,
    val speed: Float = 1f,
    /** Make transcripts on the phone with Whisper, for podcasts with no transcript in their feed. */
    val whisper: Boolean = true,
    /** The country for Discover's search and chart. */
    val country: String = Locale.getDefault().country.ifEmpty { "GB" },
    val showDefaults: ShowDefaults = ShowDefaults(),
    /** A short, soft tone when the player skips an advert or another part (the owner, 2026-12-12). */
    val skipBleep: Boolean = true,
    /** A podcast's page lists only the episodes not played yet. */
    val hidePlayed: Boolean = false,
    /** Keeps each scan's transcript next to the episode, as subtitles (the owner, 2026-12-12). */
    val keepTranscripts: Boolean = true,
    /** The model that makes transcripts (Settings › Speech model). */
    val speechModel: SpeechModel = SpeechModel.QUALCOMM_BASE,
)

private val Context.store: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val hour = intPreferencesKey("check_hour")
        val minute = intPreferencesKey("check_minute")
        val wifi = booleanPreferencesKey("wifi_only")
        val charging = booleanPreferencesKey("analyse_while_charging")
        val deletePlayed = booleanPreferencesKey("delete_played")
        val back = intPreferencesKey("skip_back")
        val forward = intPreferencesKey("skip_forward")
        val speed = floatPreferencesKey("speed")
        val whisper = booleanPreferencesKey("whisper")
        val country = stringPreferencesKey("country")
        val showDefaults = stringPreferencesKey("show_defaults")
        val skipBleep = booleanPreferencesKey("skip_bleep")
        val hidePlayed = booleanPreferencesKey("hide_played")
        val keepTranscripts = booleanPreferencesKey("keep_transcripts")
        val speechModel = stringPreferencesKey("speech_model")
    }

    val settings: Flow<Settings> = context.store.data.map(::read)

    private fun read(p: Preferences): Settings {
        val d = Settings()
        return Settings(
            checkTime = DailyTime(p[Keys.hour] ?: d.checkTime.hour, p[Keys.minute] ?: d.checkTime.minute),
            wifiOnly = p[Keys.wifi] ?: d.wifiOnly,
            analyseWhileCharging = p[Keys.charging] ?: d.analyseWhileCharging,
            deletePlayed = p[Keys.deletePlayed] ?: d.deletePlayed,
            skipBackSeconds = p[Keys.back] ?: d.skipBackSeconds,
            skipForwardSeconds = p[Keys.forward] ?: d.skipForwardSeconds,
            speed = p[Keys.speed] ?: d.speed,
            whisper = p[Keys.whisper] ?: d.whisper,
            country = p[Keys.country] ?: d.country,
            skipBleep = p[Keys.skipBleep] ?: d.skipBleep,
            hidePlayed = p[Keys.hidePlayed] ?: d.hidePlayed,
            keepTranscripts = p[Keys.keepTranscripts] ?: d.keepTranscripts,
            speechModel = SpeechModel.named(p[Keys.speechModel]),
            showDefaults =
            p[Keys.showDefaults]?.let { saved -> runCatching { json.decodeFromString<ShowDefaults>(withoutOff(saved)) }.getOrNull() }
                ?: d.showDefaults,
        )
    }

    suspend fun current(): Settings = settings.first()

    suspend fun update(change: (Settings) -> Settings) {
        context.store.edit { p ->
            val new = change(read(p))
            p[Keys.hour] = new.checkTime.hour
            p[Keys.minute] = new.checkTime.minute
            p[Keys.wifi] = new.wifiOnly
            p[Keys.charging] = new.analyseWhileCharging
            p[Keys.deletePlayed] = new.deletePlayed
            p[Keys.back] = new.skipBackSeconds
            p[Keys.forward] = new.skipForwardSeconds
            p[Keys.speed] = new.speed
            p[Keys.whisper] = new.whisper
            p[Keys.country] = new.country
            p[Keys.showDefaults] = json.encodeToString(new.showDefaults)
            p[Keys.skipBleep] = new.skipBleep
            p[Keys.hidePlayed] = new.hidePlayed
            p[Keys.keepTranscripts] = new.keepTranscripts
            p[Keys.speechModel] = new.speechModel.name
        }
    }
}

/** Saved defaults from an earlier build can have the queue mode "Off", which is gone: it is Rotation now, and the rest stays. */
internal fun withoutOff(savedDefaults: String) = savedDefaults.replace("\"queueMode\":\"OFF\"", "\"queueMode\":\"ROTATION\"")

/**
 * The speech models that make transcripts on the phone (the owner, 2026-12-12: all of them, to compare them; the ones
 * not needed go later).
 * - [WHISPER_BASE_EN], [WHISPER_TINY_EN]: Hugging Face's ONNX copies of OpenAI's English Whisper, on the CPU. They are
 *   made for the CPU: on the Fold 6's NPU, base.en's encoder gave only "when, when, the first…" (speech lab, 2026-12-12).
 * - [QUALCOMM_BASE], [QUALCOMM_TINY]: Qualcomm's Whisper, compiled for the Snapdragon 8 Gen 3, all of it on the NPU.
 * - [WAV2VEC2]: a CTC model (Wav2Vec2 base 960h) on the CPU: all the words in one pass, with no word-by-word decoder.
 */
enum class SpeechModel(val label: String, val onNpu: Boolean) {
    WHISPER_BASE_EN("Whisper base.en (CPU)", onNpu = false),
    WHISPER_TINY_EN("Whisper tiny.en (CPU)", onNpu = false),
    QUALCOMM_BASE("Qualcomm Whisper-Base (NPU)", onNpu = true),
    QUALCOMM_TINY("Qualcomm Whisper-Tiny (NPU)", onNpu = true),
    WAV2VEC2("Wav2Vec2 (CTC, CPU)", onNpu = false),
    ;

    companion object {
        /** The model of this name, else the default (a name from another build). */
        fun named(name: String?) = entries.firstOrNull { it.name == name } ?: QUALCOMM_BASE
    }
}
