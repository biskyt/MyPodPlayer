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
        }
    }
}

/** Saved defaults from an earlier build can have the queue mode "Off", which is gone: it is Rotation now, and the rest stays. */
internal fun withoutOff(savedDefaults: String) = savedDefaults.replace("\"queueMode\":\"OFF\"", "\"queueMode\":\"ROTATION\"")
