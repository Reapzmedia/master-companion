package com.mastercompanion.data.spotify

import com.mastercompanion.data.Prefs
import com.mastercompanion.data.await
import com.mastercompanion.di.AppJson
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The Spotify endpoints the app uses. Every failure surfaces as a [SpotifyException] with a readable message. */
@Singleton
class SpotifyApi @Inject constructor(private val http: OkHttpClient, private val auth: SpotifyAuth, private val prefs: Prefs) {

    /** Replaced by tests. */
    internal var baseUrl = "https://api.spotify.com/v1/"

    /** Milliseconds left of a rate limit, 0 when requests are allowed. Kept per client ID; a new one on the same developer account shares the quota and is simply told so again. */
    suspend fun rateLimitedFor(): Long =
        (prefs.spotifyBlockedUntil(auth.clientId()) - System.currentTimeMillis()).coerceAtLeast(0)

    /** Null when nothing is active anywhere (HTTP 204). `additional_types` is what makes podcasts show up. */
    suspend fun player(): PlayerDto? = get("me/player", "additional_types" to "track,episode")
    suspend fun devices(): List<DeviceDto> = get<DevicesDto>("me/player/devices")?.devices.orEmpty()
    suspend fun queue(): List<ItemDto> = get<QueueDto>("me/player/queue")?.queue.orEmpty()
    suspend fun lastPlayed(): HistoryItemDto? =
        get<HistoryDto>("me/player/recently-played", "limit" to "1")?.items?.firstOrNull()

    suspend fun play(deviceId: String?, body: PlayBody? = null) =
        send("PUT", "me/player/play", body?.let { AppJson.encodeToString(it) }, "device_id" to deviceId)

    suspend fun pause(deviceId: String?) = send("PUT", "me/player/pause", null, "device_id" to deviceId)
    suspend fun next(deviceId: String?) = send("POST", "me/player/next", null, "device_id" to deviceId)
    suspend fun previous(deviceId: String?) = send("POST", "me/player/previous", null, "device_id" to deviceId)
    suspend fun seek(ms: Long, deviceId: String?) =
        send("PUT", "me/player/seek", null, "position_ms" to "$ms", "device_id" to deviceId)
    suspend fun shuffle(on: Boolean, deviceId: String?) =
        send("PUT", "me/player/shuffle", null, "state" to "$on", "device_id" to deviceId)
    suspend fun repeat(mode: RepeatMode, deviceId: String?) =
        send("PUT", "me/player/repeat", null, "state" to mode.api, "device_id" to deviceId)
    suspend fun volume(percent: Int, deviceId: String?) =
        send("PUT", "me/player/volume", null, "volume_percent" to "$percent", "device_id" to deviceId)
    suspend fun transfer(deviceId: String, play: Boolean) =
        send("PUT", "me/player", AppJson.encodeToString(TransferBody(listOf(deviceId), play)))

    // Spotify's 2026 library API works on URIs. Apps with older access may only have /me/tracks.
    suspend fun isSaved(track: Track): Boolean = withLegacyLibrary(
        track,
        modern = { get<List<Boolean>>("me/library/contains", "uris" to track.uri) },
        legacy = { get<List<Boolean>>("me/tracks/contains", "ids" to it) },
    )?.firstOrNull() ?: false

    suspend fun setSaved(track: Track, saved: Boolean) {
        val method = if (saved) "PUT" else "DELETE"
        withLegacyLibrary(
            track,
            modern = { send(method, "me/library", null, "uris" to track.uri) },
            legacy = { send(method, "me/tracks", null, "ids" to it) },
        )
    }

    private suspend fun <T> withLegacyLibrary(track: Track, modern: suspend () -> T, legacy: suspend (String) -> T): T =
        try {
            modern()
        } catch (e: SpotifyException) {
            val id = track.id
            if (id == null || track.isEpisode || e.status !in listOf(400, 403, 404, 405, 410)) throw e
            try {
                legacy(id)
            } catch (_: SpotifyException) {
                throw e
            }
        }

    suspend fun playlists(): List<PlaylistDto> =
        get<PlaylistsDto>("me/playlists", "limit" to "50")?.items.orEmpty().filterNotNull()
    suspend fun playlistName(id: String): String? = get<PlaylistDto>("playlists/$id", "fields" to "name")?.name
    suspend fun savedTracks(): List<ItemDto> =
        get<SavedDto>("me/tracks", "limit" to "50")?.items.orEmpty().mapNotNull { it.track }
    suspend fun userId(): String = get<UserDto>("me")?.id.orEmpty()

    private suspend inline fun <reified T> get(path: String, vararg query: Pair<String, String?>): T? {
        val body = send("GET", path, null, *query)
        if (body.isBlank()) return null
        return try {
            AppJson.decodeFromString<T>(body)
        } catch (e: SerializationException) {
            throw SpotifyException(Problem.OTHER, "Spotify sent something unexpected.")
        }
    }

    private suspend fun send(method: String, path: String, json: String?, vararg query: Pair<String, String?>): String {
        if (rateLimitedFor() > 0) throw rateLimited()
        val token = auth.accessToken()
        val first = exchange(method, path, json, query, token)
        // The token can be revoked or expire early; refresh once and repeat.
        val (status, body) = if (first.first == 401) {
            exchange(method, path, json, query, auth.accessToken(rejected = token))
        } else {
            first
        }
        if (status in 200..299) return body
        throw failure(status, body)
    }

    private suspend fun exchange(
        method: String, path: String, json: String?, query: Array<out Pair<String, String?>>, token: String,
    ): Pair<Int, String> {
        val url = (baseUrl + path).toHttpUrl().newBuilder().apply {
            query.forEach { (k, v) -> if (v != null) addQueryParameter(k, v) }
        }.build()
        // PUT and POST always need a body object, even an empty one.
        val body = if (method == "GET" || (method == "DELETE" && json == null)) null else json.orEmpty().toRequestBody(JSON)
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").method(method, body).build()
        return try {
            http.newCall(request).await().use { r ->
                if (r.code == 429) {
                    val seconds = r.header("Retry-After")?.toLongOrNull() ?: 300 // Some long limits come without a time.
                    prefs.setSpotifyBlockedUntil(auth.clientId(), System.currentTimeMillis() + seconds * 1000)
                }
                r.code to r.body?.string().orEmpty()
            }
        } catch (e: IOException) {
            throw SpotifyException(Problem.OFFLINE, "Can't reach Spotify. Check your internet connection.")
        }
    }

    private suspend fun rateLimited() =
        SpotifyException(Problem.RATE_LIMITED, "Spotify has paused this app. Try again in ${waitText(rateLimitedFor())}.", 429)

    private suspend fun failure(status: Int, body: String): SpotifyException {
        val error = runCatching { AppJson.decodeFromString<ErrorDto>(body).error }.getOrNull()
        val message = error?.message.orEmpty()
        return when {
            status == 429 -> rateLimited()
            status == 401 -> SpotifyException(Problem.EXPIRED, "Your Spotify login expired. Connect again.", status)
            error?.reason == "NO_ACTIVE_DEVICE" || (status == 404 && "device" in message.lowercase()) ->
                SpotifyException(Problem.NO_DEVICE, "Spotify isn't open on any device. Start it on one, then try again.", status)
            error?.reason == "PREMIUM_REQUIRED" || "premium" in message.lowercase() ->
                SpotifyException(Problem.PREMIUM, "Spotify only allows remote control with a Premium account.", status)
            status == 403 && "scope" in message.lowercase() ->
                SpotifyException(Problem.MISSING_PERMISSION, "Reconnect Spotify in Settings to allow this.", status)
            status == 403 && "Restriction" in message ->
                SpotifyException(Problem.NOT_ALLOWED, "Spotify doesn't allow that right now.", status)
            status == 403 ->
                SpotifyException(Problem.NOT_ALLOWED, message.ifBlank { "Spotify refused that." }, status)
            status >= 500 -> SpotifyException(Problem.OTHER, "Spotify is having trouble. Try again shortly.", status)
            else -> SpotifyException(Problem.OTHER, message.ifBlank { "Spotify error $status." }, status)
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}

/** "40 seconds", "12 minutes" or "10 hours". Rounded up, so it is never too early. */
internal fun waitText(ms: Long): String {
    val seconds = ms / 1000 + 1
    val minutes = (seconds + 59) / 60
    return when {
        seconds < 90 -> "$seconds seconds"
        minutes < 90 -> "$minutes minutes"
        else -> "${(minutes + 59) / 60} hours"
    }
}
