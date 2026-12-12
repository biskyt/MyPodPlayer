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
    /** Use the phone's own speech engine for shows with no transcript in their feed. */
    val speechOnDevice: Boolean = false,
    /** The country for Discover's search and chart. */
    val country: String = Locale.getDefault().country.ifEmpty { "GB" },
    val showDefaults: ShowDefaults = ShowDefaults(),
    /** A short, soft tone when the player skips an advert or another part (the owner, 2026-12-12). */
    val skipBleep: Boolean = true,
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
        val speech = booleanPreferencesKey("speech_on_device")
        val country = stringPreferencesKey("country")
        val showDefaults = stringPreferencesKey("show_defaults")
        val skipBleep = booleanPreferencesKey("skip_bleep")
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
            speechOnDevice = p[Keys.speech] ?: d.speechOnDevice,
            country = p[Keys.country] ?: d.country,
            skipBleep = p[Keys.skipBleep] ?: d.skipBleep,
            showDefaults =
            p[Keys.showDefaults]?.let { runCatching { json.decodeFromString<ShowDefaults>(it) }.getOrNull() } ?: d.showDefaults,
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
            p[Keys.speech] = new.speechOnDevice
            p[Keys.country] = new.country
            p[Keys.showDefaults] = json.encodeToString(new.showDefaults)
            p[Keys.skipBleep] = new.skipBleep
        }
    }
}
