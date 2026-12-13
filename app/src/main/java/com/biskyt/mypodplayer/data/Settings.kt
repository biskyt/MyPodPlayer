package com.biskyt.mypodplayer.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.ads.Skips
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
    val skipBackSeconds: Int = 10,
    val skipForwardSeconds: Int = 30,
    val speed: Float = 1f,
    /** Make transcripts on the phone with Whisper, for podcasts with no transcript in their feed. */
    val whisper: Boolean = true,
    /** The country for Discover's search and chart. */
    val country: String = Locale.getDefault().country.ifEmpty { "GB" },
    val showDefaults: ShowDefaults = ShowDefaults(),
    /** What the player skips, for every show (the owner, 2026-12-12). */
    val skips: Skips = Skips(),
    /** A short, soft tone when the player skips an advert or another part (the owner, 2026-12-12). */
    val skipBleep: Boolean = true,
    /** A podcast's page lists only the episodes not played yet. */
    val hidePlayed: Boolean = false,
    /** Keeps each scan's transcript next to the episode, as subtitles (the owner, 2026-12-12). */
    val keepTranscripts: Boolean = true,
    /**
     * The NPU model did not start on this phone, in the app as installed at this time (`lastUpdateTime`):
     * transcripts use the CPU model until the app is updated. 0: no failure.
     */
    val npuFailedFor: Long = 0,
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

        // A new key for the new default (10 s, the owner, 2026-12-13): every save wrote the old default (15 s).
        val back = intPreferencesKey("skip_back_s")
        val forward = intPreferencesKey("skip_forward")
        val speed = floatPreferencesKey("speed")
        val whisper = booleanPreferencesKey("whisper")
        val country = stringPreferencesKey("country")
        val showDefaults = stringPreferencesKey("show_defaults")
        val skipBleep = booleanPreferencesKey("skip_bleep")
        val skipAdverts = booleanPreferencesKey("skip_adverts")
        val skipIntros = booleanPreferencesKey("skip_intros")
        val skipOutros = booleanPreferencesKey("skip_outros")
        val hidePlayed = booleanPreferencesKey("hide_played")
        val keepTranscripts = booleanPreferencesKey("keep_transcripts")
        val npuFailedFor = longPreferencesKey("npu_failed_for")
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
            skips = readSkips(p, d.skips),
            hidePlayed = p[Keys.hidePlayed] ?: d.hidePlayed,
            keepTranscripts = p[Keys.keepTranscripts] ?: d.keepTranscripts,
            npuFailedFor = p[Keys.npuFailedFor] ?: d.npuFailedFor,
            showDefaults =
            p[Keys.showDefaults]?.let { saved -> runCatching { readDefaults(saved) }.getOrNull() }
                ?: d.showDefaults,
        )
    }

    private fun readDefaults(saved: String) =
        json.decodeFromString<ShowDefaults>(withoutOff(saved)).let { it.copy(ads = AdSettings.fromSaved(saved, it.ads)) }

    private fun readSkips(p: Preferences, d: Skips) =
        Skips(p[Keys.skipAdverts] ?: d.adverts, p[Keys.skipIntros] ?: d.intros, p[Keys.skipOutros] ?: d.outros)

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
            p[Keys.skipAdverts] = new.skips.adverts
            p[Keys.skipIntros] = new.skips.intros
            p[Keys.skipOutros] = new.skips.outros
            p[Keys.hidePlayed] = new.hidePlayed
            p[Keys.keepTranscripts] = new.keepTranscripts
            p[Keys.npuFailedFor] = new.npuFailedFor
        }
    }
}

/** Saved defaults from an earlier build can have the queue mode "Off", which is gone: it is Rotation now, and the rest stays. */
internal fun withoutOff(savedDefaults: String) = savedDefaults.replace("\"queueMode\":\"OFF\"", "\"queueMode\":\"ROTATION\"")

/**
 * The speech models that the app can use. The app chooses one itself (the owner, 2026-12-12: "The final app will auto
 * select the best option for the device type"). The speech lab (`spikes/speech-lab`) compares the models.
 * - [QUALCOMM_BASE]: Qualcomm's Whisper-Base, all on the NPU. Its files are built for the Snapdragon 8 Gen 3 only. In
 *   the lab it gave the best words and found the most adverts, 22 times as fast as real time, with little CPU.
 * - [WHISPER_TINY_EN]: OpenAI's English Whisper-Tiny on the CPU, for every other phone: the lab's fastest CPU model
 *   with good words.
 */
enum class SpeechModel(val label: String, val onNpu: Boolean) {
    QUALCOMM_BASE("Qualcomm Whisper-Base (NPU)", onNpu = true),
    WHISPER_TINY_EN("Whisper tiny.en (CPU)", onNpu = false),
    ;

    companion object {
        /** The chip that Qualcomm's files are built for: the Snapdragon 8 Gen 3. */
        const val NPU_CHIP = "SM8650"

        /** The model for a phone with [chip]. After the NPU failed ([npuFailed]), the CPU model. */
        fun forPhone(chip: String?, npuFailed: Boolean) = if (chip == NPU_CHIP && !npuFailed) QUALCOMM_BASE else WHISPER_TINY_EN
    }
}
