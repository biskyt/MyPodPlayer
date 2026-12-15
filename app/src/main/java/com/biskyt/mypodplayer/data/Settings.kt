package com.biskyt.mypodplayer.data

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.biskyt.mypodplayer.core.ads.Skips
import com.biskyt.mypodplayer.core.queue.Priorities
import com.biskyt.mypodplayer.core.schedule.DailyTime
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The app's own settings. Each show's settings are in its database row. */
data class Settings(
    val checkTime: DailyTime = DailyTime(2, 0),
    val wifiOnly: Boolean = true,
    /** Analyse downloads only while the phone charges. */
    val analyseWhileCharging: Boolean = true,
    val deletePlayed: Boolean = true,
    /**
     * The new releases that a Hybrid podcast can download past its "Episodes to keep" (the owner, 2026-12-15). Past
     * them, its back-catalogue downloads that play last go (`CatchUp.hybridPlan`).
     */
    val hybridExtra: Int = 3,
    val skipBackSeconds: Int = 10,
    val skipForwardSeconds: Int = 30,
    /** After a pause, the player goes back [PAUSE_BACK_MS], so that the next play starts with the last words again (the owner, 2026-12-14). */
    val backOnPause: Boolean = true,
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
    /** How often the app makes a backup by itself (the owner, 2026-12-13). */
    val backupEvery: BackupSchedule = BackupSchedule.DAILY,
)

/** How far the player goes back after a pause, with [Settings.backOnPause] on. */
const val PAUSE_BACK_MS = 3_000L

enum class BackupSchedule(val days: Int) { OFF(0), DAILY(1), WEEKLY(7) }

private val Context.store: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    produceMigrations = { listOf(KeepOnlyChoices) },
)

private val json = Json { ignoreUnknownKeys = true }

/** The defaults, made once: each save compares with them. */
private val defaults = Settings()
private val defaultShowDefaults = json.encodeToString(defaults.showDefaults)

private object Keys {
    val hour = intPreferencesKey("check_hour")
    val minute = intPreferencesKey("check_minute")
    val wifi = booleanPreferencesKey("wifi_only")
    val charging = booleanPreferencesKey("analyse_while_charging")
    val deletePlayed = booleanPreferencesKey("delete_played")
    val hybridExtra = intPreferencesKey("hybrid_extra")

    // A new key in build 13: every save before it wrote the old default (15 s) under "skip_back".
    val back = intPreferencesKey("skip_back_s")
    val forward = intPreferencesKey("skip_forward")
    val speed = floatPreferencesKey("speed")
    val whisper = booleanPreferencesKey("whisper")
    val showDefaults = stringPreferencesKey("show_defaults")
    val skipBleep = booleanPreferencesKey("skip_bleep")
    val backOnPause = booleanPreferencesKey("back_on_pause")
    val skipAdverts = booleanPreferencesKey("skip_adverts")
    val skipIntros = booleanPreferencesKey("skip_intros")
    val skipOutros = booleanPreferencesKey("skip_outros")
    val skipPromos = booleanPreferencesKey("skip_promos")
    val hidePlayed = booleanPreferencesKey("hide_played")
    val keepTranscripts = booleanPreferencesKey("keep_transcripts")
    val npuFailedFor = longPreferencesKey("npu_failed_for")
    val backupEvery = stringPreferencesKey("backup_every")

    /** The names of every setting that this build has: a restore takes only these. Add each new key here. */
    val names = listOf(
        hour, minute, wifi, charging, deletePlayed, back, forward, speed, whisper, showDefaults, skipBleep, skipAdverts,
        skipIntros, skipOutros, skipPromos, hidePlayed, keepTranscripts, backupEvery, backOnPause, hybridExtra,
    ).map { it.name }.toSet()

    /** Keys of settings that are gone or renamed: skip back's old key, the speech model, the NPU flag, the old Whisper switch and the country (the phone's own, read each time). */
    val retired = listOf(
        intPreferencesKey("skip_back"),
        stringPreferencesKey("speech_model"),
        booleanPreferencesKey("npu_failed"),
        booleanPreferencesKey("speech_on_device"),
        stringPreferencesKey("country"),
    )
}

class SettingsRepository(private val context: Context) {
    val settings: Flow<Settings> = context.store.data.map(::read)

    suspend fun current(): Settings = settings.first()

    /**
     * Saves [change]. Only a setting that differs from its default is saved; a setting at its default has no saved
     * value, so it follows a later change of the default (skip back went from 15 s to 10 s, 2026-12-13).
     */
    suspend fun update(change: (Settings) -> Settings) {
        context.store.edit { p -> write(p, change(read(p))) }
    }

    /** The saved settings as they are stored, for a backup. A fact about this phone (its NPU) is left out. */
    suspend fun saved(): List<SavedSetting> = context.store.data.first().asMap()
        .filterKeys { it.name != Keys.npuFailedFor.name }
        .mapNotNull { (key, value) -> SavedSetting.of(key.name, value) }

    /**
     * Replaces the settings with a backup's: only the settings that this build has, and only values that read. Then
     * the normal rules apply (values at their defaults go). This phone's NPU fact stays.
     */
    suspend fun restore(saved: List<SavedSetting>) {
        context.store.edit { p ->
            val npu = p[Keys.npuFailedFor]
            p.clear()
            saved.filter { it.name in Keys.names }.forEach { it.putIn(p) }
            npu?.let { p[Keys.npuFailedFor] = it }
            write(p, read(p))
        }
    }

    /** The names of the saved settings (for tests). */
    internal suspend fun savedNames(): Set<String> = context.store.data.first().asMap().keys.map { it.name }.toSet()
}

private fun read(p: Preferences): Settings {
    val d = defaults
    return Settings(
        checkTime = DailyTime(p[Keys.hour] ?: d.checkTime.hour, p[Keys.minute] ?: d.checkTime.minute),
        wifiOnly = p[Keys.wifi] ?: d.wifiOnly,
        analyseWhileCharging = p[Keys.charging] ?: d.analyseWhileCharging,
        deletePlayed = p[Keys.deletePlayed] ?: d.deletePlayed,
        hybridExtra = p[Keys.hybridExtra] ?: d.hybridExtra,
        skipBackSeconds = p[Keys.back] ?: d.skipBackSeconds,
        skipForwardSeconds = p[Keys.forward] ?: d.skipForwardSeconds,
        speed = p[Keys.speed] ?: d.speed,
        whisper = p[Keys.whisper] ?: d.whisper,
        // The phone's country, read each time: the user does not choose it (Settings says which it is).
        country = Settings().country,
        skipBleep = p[Keys.skipBleep] ?: d.skipBleep,
        backOnPause = p[Keys.backOnPause] ?: d.backOnPause,
        skips = readSkips(p),
        hidePlayed = p[Keys.hidePlayed] ?: d.hidePlayed,
        keepTranscripts = p[Keys.keepTranscripts] ?: d.keepTranscripts,
        npuFailedFor = p[Keys.npuFailedFor] ?: d.npuFailedFor,
        backupEvery = BackupSchedule.entries.firstOrNull { it.name == p[Keys.backupEvery] } ?: d.backupEvery,
        showDefaults = p[Keys.showDefaults]?.let { saved -> runCatching { readDefaults(saved) }.getOrNull() } ?: d.showDefaults,
    )
}

private fun readSkips(p: Preferences) = defaults.skips.let { d ->
    Skips(p[Keys.skipAdverts] ?: d.adverts, p[Keys.skipIntros] ?: d.intros, p[Keys.skipOutros] ?: d.outros, p[Keys.skipPromos] ?: d.promos)
}

private fun readDefaults(saved: String) = json.decodeFromString<ShowDefaults>(withPriority(saved))

/** Writes [new]: each setting only when it differs from its default. Also drops the retired keys. */
private fun write(p: MutablePreferences, new: Settings) {
    fun <T> save(key: Preferences.Key<T>, get: (Settings) -> T) = p.put(key, get(new), get(defaults))
    // The time as one choice: an hour or a minute alone at its default must not follow a new default.
    val time = new.checkTime != defaults.checkTime
    p.put(Keys.hour, new.checkTime.hour, if (time) null else defaults.checkTime.hour)
    p.put(Keys.minute, new.checkTime.minute, if (time) null else defaults.checkTime.minute)
    save(Keys.wifi) { it.wifiOnly }
    save(Keys.charging) { it.analyseWhileCharging }
    save(Keys.deletePlayed) { it.deletePlayed }
    save(Keys.hybridExtra) { it.hybridExtra }
    save(Keys.back) { it.skipBackSeconds }
    save(Keys.forward) { it.skipForwardSeconds }
    save(Keys.speed) { it.speed }
    save(Keys.whisper) { it.whisper }
    save(Keys.skipBleep) { it.skipBleep }
    save(Keys.backOnPause) { it.backOnPause }
    save(Keys.skipAdverts) { it.skips.adverts }
    save(Keys.skipIntros) { it.skips.intros }
    save(Keys.skipOutros) { it.skips.outros }
    save(Keys.skipPromos) { it.skips.promos }
    save(Keys.hidePlayed) { it.hidePlayed }
    save(Keys.keepTranscripts) { it.keepTranscripts }
    save(Keys.npuFailedFor) { it.npuFailedFor }
    save(Keys.backupEvery) { it.backupEvery.name }
    p.put(Keys.showDefaults, json.encodeToString(new.showDefaults), defaultShowDefaults)
    Keys.retired.forEach { p.remove(it) }
}

private fun <T> MutablePreferences.put(key: Preferences.Key<T>, value: T, default: T?) {
    if (value == default) remove(key) else this[key] = value
}

/**
 * Builds before 13 saved every setting at each save, defaults too, so those values would never follow a new default.
 * DataStore runs this once, when it opens the settings and finds such values or a retired key.
 */
internal object KeepOnlyChoices : DataMigration<Preferences> {
    private fun tidied(current: Preferences) = current.toMutablePreferences().also { write(it, read(current)) }

    override suspend fun shouldMigrate(currentData: Preferences) = tidied(currentData).asMap() != currentData.asMap()

    override suspend fun migrate(currentData: Preferences): Preferences = tidied(currentData)

    override suspend fun cleanUp() = Unit
}

/**
 * Saved defaults from before build 23 have a queue mode in place of a priority: "Next" is "Always next" now, and the
 * other modes are the default priority, which a value with no priority gets anyway.
 */
internal fun withPriority(savedDefaults: String) = savedDefaults.replace("\"queueMode\":\"NEXT\"", "\"priority\":${Priorities.ALWAYS_NEXT}")

/**
 * The speech models that the app can use. The app chooses one itself (the owner, 2026-12-12: "The final app will auto
 * select the best option for the device type"). The speech lab (`spikes/speech-lab`) compares the models.
 * - [QUALCOMM_TINY]: Qualcomm's Whisper-Tiny, all on the NPU. Its files are built for the Snapdragon 8 Gen 3 only. In
 *   the lab it was 25 times as fast as real time on 8 minutes, and about 16 times on whole episodes, and the advert
 *   classifier works on its words (test 2). Whisper-Base (builds 12 to 20) gave better words but was slower.
 * - [WHISPER_TINY_EN]: OpenAI's English Whisper-Tiny on the CPU, for every other phone: the lab's fastest CPU model
 *   with good words.
 */
enum class SpeechModel(val label: String, val onNpu: Boolean) {
    /** Qualcomm's Whisper-Tiny (build 21, the owner, 2026-12-13: "we already know the tiny NPU model gives good results"). */
    QUALCOMM_TINY("Qualcomm Whisper-Tiny (NPU)", onNpu = true),
    WHISPER_TINY_EN("Whisper tiny.en (CPU)", onNpu = false),
    ;

    companion object {
        /** The chip that Qualcomm's files are built for: the Snapdragon 8 Gen 3. */
        const val NPU_CHIP = "SM8650"

        /** The model for a phone with [chip]. After the NPU failed ([npuFailed]), the CPU model. */
        fun forPhone(chip: String?, npuFailed: Boolean) = if (chip == NPU_CHIP && !npuFailed) QUALCOMM_TINY else WHISPER_TINY_EN
    }
}

/** One saved setting, as text, for a backup: its key, its type and its value. */
@Serializable
data class SavedSetting(val name: String, val type: Char, val value: String) {
    fun putIn(p: MutablePreferences) {
        when (type) {
            // A value that does not read (a hand edit, a later type) is left out, not a failed restore.
            'b' -> value.toBooleanStrictOrNull()?.let { p[booleanPreferencesKey(name)] = it }
            'i' -> value.toIntOrNull()?.let { p[intPreferencesKey(name)] = it }
            'l' -> value.toLongOrNull()?.let { p[longPreferencesKey(name)] = it }
            'f' -> value.toFloatOrNull()?.let { p[floatPreferencesKey(name)] = it }
            's' -> p[stringPreferencesKey(name)] = value
        }
    }

    companion object {
        fun of(name: String, value: Any): SavedSetting? = when (value) {
            is Boolean -> SavedSetting(name, 'b', value.toString())
            is Int -> SavedSetting(name, 'i', value.toString())
            is Long -> SavedSetting(name, 'l', value.toString())
            is Float -> SavedSetting(name, 'f', value.toString())
            is String -> SavedSetting(name, 's', value)
            else -> null
        }
    }
}
