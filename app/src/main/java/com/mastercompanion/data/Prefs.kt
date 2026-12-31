package com.mastercompanion.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mastercompanion.di.AppJson
import com.mastercompanion.di.AppScope
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.encodeToString

private val Context.dataStore by preferencesDataStore(
    name = "master_companion_prefs", // Same file as 1.x, so the Spotify login survives the update.
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** What this phone does for remote wake. */
enum class WakeRole { OFF, HUB, REMOTE }

data class Settings(
    val use24Hour: Boolean = true,
    val theme: String = "midnight",
    val clockStyle: Int = 0,
    val fadeControls: Boolean = true,
    val pixelShift: Boolean = true,
    val showCalendar: Boolean = true,
    val musicView: Int = 0,
    val lyricsStyle: Int = 0,
    /** 0 small, 1 normal, 2 large. */
    val lyricsSize: Int = 1,
    val launchOnCharge: Boolean = true,
    /** The clock and music pages look like an old music player with a dial. */
    val dialPlayer: Boolean = false,
    val dialCase: Int = 0,
    val dialNight: Boolean = false,
    /** Off: nothing runs unless the app is on screen. */
    val runInBackground: Boolean = true,
    /** Whether a restart of the phone starts the service. Means nothing without [runInBackground]. */
    val startWithPhone: Boolean = true,

    val chargeLimitEnabled: Boolean = false,
    val chargeStop: Int = 80,
    val chargeResume: Int = 75,

    val pcName: String = "",
    val pcMac: String = "",
    val pcIp: String = "",
    val wakeRole: WakeRole = WakeRole.OFF,
    val relayServer: String = DEFAULT_RELAY,
    val relayKey: String = "",

    val bridgeEnabled: Boolean = true,
    val bridgeToken: String = "",

    val autoCheckUpdates: Boolean = true,
    val spotifyClientId: String = "",
    val spotifyDeviceId: String = "",
    /** Follow Spotify on this phone through Android. Also needs notification access. */
    val phoneSongs: Boolean = false,
) {
    val hasPc get() = pcMac.isNotBlank()

    companion object {
        const val DEFAULT_RELAY = "https://ntfy.sh"
    }
}

data class SpotifyTokens(
    val access: String,
    val refresh: String?,
    val expiresAt: Long,
    val scopes: String,
)

@Singleton
class Prefs @Inject constructor(
    @ApplicationContext context: Context,
    @AppScope scope: CoroutineScope,
) {
    private val store = context.dataStore

    /** Null until the first read from disk completes. */
    val settings: StateFlow<Settings?> =
        store.data.map(::read).stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun current(): Settings = settings.filterNotNull().first()

    val tokens = store.data.map { p ->
        p[ACCESS]?.takeIf { it.isNotBlank() }?.let {
            SpotifyTokens(it, p[REFRESH], p[EXPIRES] ?: 0L, p[SCOPES].orEmpty())
        }
    }

    private fun read(p: Preferences) = Settings(
        use24Hour = p[H24] ?: true,
        theme = p[THEME] ?: if (p[LIGHT] == true) "daylight" else "midnight",
        clockStyle = p[CLOCK] ?: 0,
        fadeControls = p[CLOCK_ONLY] ?: true,
        pixelShift = p[SHIFT] ?: true,
        showCalendar = p[CALENDAR] ?: true,
        musicView = p[MUSIC_VIEW] ?: 0,
        lyricsStyle = p[LYRICS_STYLE] ?: 0,
        lyricsSize = p[LYRICS_SIZE] ?: 1,
        launchOnCharge = p[LAUNCH] ?: true,
        dialPlayer = p[DIAL] ?: false,
        dialCase = p[DIAL_CASE] ?: 0,
        dialNight = p[DIAL_NIGHT] ?: false,
        runInBackground = p[BACKGROUND] ?: true,
        startWithPhone = p[BOOT] ?: true,
        chargeLimitEnabled = p[LIMIT] ?: false,
        chargeStop = (p[STOP] ?: 80).coerceIn(50, 100),
        chargeResume = (p[RESUME] ?: 75).coerceIn(40, 98),
        pcName = p[PC_NAME].orEmpty(),
        // 1.x stored an all-zero MAC as its "not set" value.
        pcMac = p[PC_MAC].orEmpty().takeUnless { it.replace(Regex("[:\\-0]"), "").isEmpty() }.orEmpty(),
        pcIp = p[PC_IP].orEmpty(),
        wakeRole = runCatching { WakeRole.valueOf(p[WAKE_ROLE].orEmpty()) }.getOrDefault(WakeRole.OFF),
        relayServer = p[RELAY_SERVER]?.takeIf { it.isNotBlank() } ?: Settings.DEFAULT_RELAY,
        relayKey = p[RELAY_KEY].orEmpty(),
        bridgeEnabled = p[BRIDGE] ?: true,
        bridgeToken = p[TOKEN].orEmpty(),
        autoCheckUpdates = p[UPDATES] ?: true,
        spotifyClientId = p[CLIENT_ID].orEmpty(),
        spotifyDeviceId = p[DEVICE_ID].orEmpty(),
        phoneSongs = p[PHONE_SONGS] ?: false,
    )

    suspend fun setUse24Hour(v: Boolean) = put(H24, v)
    suspend fun setTheme(v: String) = put(THEME, v)
    suspend fun setClockStyle(v: Int) = put(CLOCK, v)
    suspend fun setFadeControls(v: Boolean) = put(CLOCK_ONLY, v)
    suspend fun setPixelShift(v: Boolean) = put(SHIFT, v)
    suspend fun setShowCalendar(v: Boolean) = put(CALENDAR, v)
    suspend fun setMusicView(v: Int) = put(MUSIC_VIEW, v)
    suspend fun setLyricsStyle(v: Int) = put(LYRICS_STYLE, v)
    suspend fun setLyricsSize(v: Int) = put(LYRICS_SIZE, v)
    suspend fun setDialPlayer(v: Boolean) = put(DIAL, v)
    suspend fun setDialCase(v: Int) = put(DIAL_CASE, v)
    suspend fun setDialNight(v: Boolean) = put(DIAL_NIGHT, v)
    suspend fun setLaunchOnCharge(v: Boolean) = put(LAUNCH, v)
    suspend fun setRunInBackground(v: Boolean) = put(BACKGROUND, v)
    suspend fun setStartWithPhone(v: Boolean) = put(BOOT, v)
    suspend fun setChargeLimitEnabled(v: Boolean) = put(LIMIT, v)
    suspend fun setBridgeEnabled(v: Boolean) = put(BRIDGE, v)
    suspend fun setAutoCheckUpdates(v: Boolean) = put(UPDATES, v)
    suspend fun setSpotifyClientId(v: String) = put(CLIENT_ID, v.trim())
    suspend fun setPhoneSongs(v: Boolean) = put(PHONE_SONGS, v)
    suspend fun setSpotifyDeviceId(v: String) = put(DEVICE_ID, v)

    /** Resume is always kept at least 2% under stop, otherwise the charger would flap. */
    suspend fun setChargeThresholds(stop: Int, resume: Int) = edit {
        val s = stop.coerceIn(50, 100)
        it[STOP] = s
        it[RESUME] = resume.coerceIn(40, s - 2)
    }

    suspend fun setPc(name: String, mac: String, ip: String) = edit {
        it[PC_NAME] = name.trim()
        it[PC_MAC] = mac.trim().uppercase()
        it[PC_IP] = ip.trim()
    }

    suspend fun setRelay(role: WakeRole, server: String, key: String) = edit {
        it[WAKE_ROLE] = role.name
        it[RELAY_SERVER] = server.trim().trimEnd('/')
        it[RELAY_KEY] = key
    }

    suspend fun regenerateBridgeToken() = edit { it[TOKEN] = randomToken() }

    /** 1.x shipped one shared default token that disabled authentication entirely. */
    suspend fun ensureBridgeToken() = edit {
        if (it[TOKEN].isNullOrBlank() || it[TOKEN] == "master-companion-default-token") it[TOKEN] = randomToken()
    }

    suspend fun saveTokens(access: String, refresh: String?, expiresInSeconds: Long, scopes: String?) = edit {
        it[ACCESS] = access
        if (!refresh.isNullOrBlank()) it[REFRESH] = refresh
        it[EXPIRES] = System.currentTimeMillis() + expiresInSeconds * 1000
        if (!scopes.isNullOrBlank()) it[SCOPES] = scopes
    }

    suspend fun clearTokens() = edit {
        it.remove(ACCESS); it.remove(REFRESH); it.remove(EXPIRES); it.remove(SCOPES)
    }

    /**
     * When Spotify's limits end (wall clock) for each kind of request, for this client ID only. Kept so a
     * restart doesn't ask again and make it worse.
     */
    fun spotifyLimits(clientId: String): Flow<Map<String, Long>> = store.data.map { p ->
        if (p[LIMITS_ID] == clientId) decodeLimits(p[LIMITS]) else emptyMap()
    }.distinctUntilChanged()

    suspend fun setSpotifyLimit(clientId: String, part: String, until: Long) = edit {
        val now = System.currentTimeMillis()
        val old = if (it[LIMITS_ID] == clientId) decodeLimits(it[LIMITS]) else emptyMap()
        it[LIMITS_ID] = clientId
        it[LIMITS] = (old + (part to until)).filterValues { t -> t > now }.map { (k, t) -> "$k=$t" }.joinToString(",")
        // 2.0.0 kept one limit for everything, so a refused "like" also stopped the player.
        it.remove(BLOCKED); it.remove(BLOCKED_ID)
    }

    private fun decodeLimits(text: String?): Map<String, Long> = text.orEmpty().split(",").mapNotNull {
        val until = it.substringAfter("=", "").toLongOrNull() ?: return@mapNotNull null
        it.substringBefore("=") to until
    }.toMap()

    /** Songs whose lyrics should come from one source, because the automatic match was wrong. */
    suspend fun lyricsSource(song: String): String? = decodeSources(store.data.first()[LYRICS_SOURCES])[song]

    /** Null goes back to the automatic choice. Remembers the last 200 songs. */
    suspend fun setLyricsSource(song: String, source: String?) = edit {
        val others = decodeSources(it[LYRICS_SOURCES]) - song
        val all = if (source == null) others else others + (song to source)
        it[LYRICS_SOURCES] = AppJson.encodeToString(all.entries.toList().takeLast(200).associate { (k, v) -> k to v })
    }

    private fun decodeSources(text: String?): Map<String, String> =
        text?.let { runCatching { AppJson.decodeFromString<Map<String, String>>(it) }.getOrNull() }.orEmpty()

    /** Survives process death: the browser hands the login back to a possibly fresh process. */
    suspend fun savePendingLogin(verifier: String, state: String) = edit {
        it[VERIFIER] = verifier
        it[LOGIN_STATE] = state
    }

    suspend fun takePendingLogin(): Pair<String, String>? {
        val p = store.data.first()
        val pending = p[VERIFIER]?.let { v -> p[LOGIN_STATE]?.let { s -> v to s } }
        edit { it.remove(VERIFIER); it.remove(LOGIN_STATE) }
        return pending
    }

    /** Remembers that *we* switched charging off, so a restarted process can switch it back on. */
    suspend fun chargingHeldByUs() = store.data.first()[HELD] ?: false
    suspend fun setChargingHeldByUs(v: Boolean) = put(HELD, v)

    suspend fun batteryStatsRepaired() = store.data.first()[REPAIRED] ?: false
    suspend fun setBatteryStatsRepaired() = put(REPAIRED, true)

    private suspend fun <T> put(key: Preferences.Key<T>, value: T) = edit { it[key] = value }
    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        store.edit(block)
    }

    companion object {
        fun randomToken(bytes: Int = 16): String =
            ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

        private val H24 = booleanPreferencesKey("use_24_hour_format")
        private val THEME = stringPreferencesKey("theme")
        private val LIGHT = booleanPreferencesKey("white_theme") // 1.x
        private val CLOCK = intPreferencesKey("clock_style")
        private val CLOCK_ONLY = booleanPreferencesKey("auto_fullscreen_clock")
        private val SHIFT = booleanPreferencesKey("pixel_shift")
        private val CALENDAR = booleanPreferencesKey("calendar_enabled")
        private val MUSIC_VIEW = intPreferencesKey("music_layout")
        private val LYRICS_STYLE = intPreferencesKey("lyrics_style")
        private val LYRICS_SIZE = intPreferencesKey("lyrics_size")
        private val LYRICS_SOURCES = stringPreferencesKey("lyrics_sources")
        private val LAUNCH = booleanPreferencesKey("auto_launch_on_charging")
        private val DIAL = booleanPreferencesKey("dial_player")
        private val DIAL_CASE = intPreferencesKey("dial_case")
        private val DIAL_NIGHT = booleanPreferencesKey("dial_night")
        private val BACKGROUND = booleanPreferencesKey("run_in_background")
        private val BOOT = booleanPreferencesKey("start_with_phone")
        private val LIMIT = booleanPreferencesKey("charge_limit_enabled")
        private val STOP = intPreferencesKey("charge_stop_threshold")
        private val RESUME = intPreferencesKey("charge_resume_threshold")
        private val HELD = booleanPreferencesKey("charging_held")
        private val REPAIRED = booleanPreferencesKey("battery_stats_repaired")
        private val PC_NAME = stringPreferencesKey("pc_name")
        private val PC_MAC = stringPreferencesKey("pc_mac")
        private val PC_IP = stringPreferencesKey("pc_ip")
        private val WAKE_ROLE = stringPreferencesKey("wake_role")
        private val RELAY_SERVER = stringPreferencesKey("relay_server")
        private val RELAY_KEY = stringPreferencesKey("relay_key")
        private val BRIDGE = booleanPreferencesKey("server_enabled")
        private val TOKEN = stringPreferencesKey("auth_token")
        private val UPDATES = booleanPreferencesKey("auto_check_updates")
        private val CLIENT_ID = stringPreferencesKey("spotify_client_id")
        private val LIMITS = stringPreferencesKey("spotify_limits")
        private val LIMITS_ID = stringPreferencesKey("spotify_limits_client")
        private val BLOCKED = longPreferencesKey("spotify_blocked_until")
        private val BLOCKED_ID = stringPreferencesKey("spotify_blocked_client")
        private val DEVICE_ID = stringPreferencesKey("spotify_device_id")
        private val PHONE_SONGS = booleanPreferencesKey("phone_songs")
        private val ACCESS = stringPreferencesKey("spotify_access_token")
        private val REFRESH = stringPreferencesKey("spotify_refresh_token")
        private val EXPIRES = longPreferencesKey("spotify_expires_at")
        private val SCOPES = stringPreferencesKey("spotify_scopes")
        private val VERIFIER = stringPreferencesKey("spotify_code_verifier")
        private val LOGIN_STATE = stringPreferencesKey("spotify_login_state")
    }
}
