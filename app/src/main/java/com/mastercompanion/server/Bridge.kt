package com.mastercompanion.server

import android.content.Context
import android.os.SystemClock
import com.mastercompanion.R
import com.mastercompanion.data.Prefs
import com.mastercompanion.data.battery.BatteryMonitor
import com.mastercompanion.data.spotify.SpotifyRepository
import com.mastercompanion.di.AppJson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import timber.log.Timber

@Serializable
data class StatusDto(
    val title: String? = null,
    val artist: String? = null,
    val art: String? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: String = "off",
    val liked: Boolean = false,
    val device: String? = null,
    val volume: Int? = null,
    val battery: Int? = null,
    val powerState: String = "",
    val watts: Float? = null,
)

/** Macro-pad API and web remote on port 8420. Everything except the empty page itself needs the token. */
@Singleton
class Bridge @Inject constructor(
    @ApplicationContext private val context: Context,
    private val commands: Commands,
    private val prefs: Prefs,
    private val spotify: SpotifyRepository,
    private val monitor: BatteryMonitor,
    private val nowPlaying: NowPlaying,
) {
    private var server: HttpServer? = null
    /** Replaced by tests, 0 takes any free one. */
    internal var port = PORT
    internal val openPort get() = server?.port
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    @Synchronized
    fun setEnabled(on: Boolean) {
        if (!on) {
            server?.stop()
            server = null
        } else if (server == null) {
            server = try {
                HttpServer(port, ::handle)
            } catch (e: IOException) {
                Timber.w(e, "Port $port is not available")
                null
            }
        }
        _running.value = server != null
    }

    private fun handle(r: HttpRequest): HttpResponse {
        if (r.method == "GET" && r.path == "/") return HttpResponse(200, HttpServer.HTML, page)
        if (r.method == "GET" && r.path == "/ping") return json(200, CommandResult.ok("pong"))
        return runBlocking {
            val token = prefs.current().bridgeToken
            val given = r.headers["x-auth-token"].orEmpty()
            // The header is also what stops other web pages from sending commands: browsers won't
            // attach a custom header to a cross-site request without asking us first.
            if (token.isEmpty() || !MessageDigest.isEqual(given.toByteArray(), token.toByteArray())) {
                return@runBlocking json(401, CommandResult.error("Wrong or missing X-Auth-Token. Copy it from the app's settings."))
            }
            when (r.method to r.path) {
                "GET" to "/status" -> json(200, status())
                "POST" to "/command" -> try {
                    json(200, commands.run(AppJson.decodeFromString<CommandRequest>(r.body)))
                } catch (_: SerializationException) {
                    json(400, CommandResult.error("The body must look like {\"action\":\"next\"}."))
                }
                "POST" to "/now-playing" -> nowPlaying.song(r.body).let { json(if (it.status == "ok") 200 else 400, it) }
                "POST" to "/now-playing/cover" -> nowPlaying.cover(r.body).let { json(if (it.status == "ok") 200 else 400, it) }
                else -> json(404, CommandResult.error("Use GET /status, POST /command or POST /now-playing."))
            }
        }
    }

    private suspend fun status(): StatusDto {
        // The app stops polling Spotify when its screen is off; the web remote still wants fresh data.
        if (!spotify.visible.value) spotify.refreshIfDue()
        val p = spotify.playback.value
        val b = if (monitor.visible.value) monitor.battery.value else monitor.refresh()
        return StatusDto(
            title = p.track?.title, artist = p.track?.artist, art = p.track?.artUrl?.takeIf { it.startsWith("http") }, playing = p.playing,
            positionMs = p.positionAt(SystemClock.elapsedRealtime()), durationMs = p.track?.durationMs ?: 0,
            shuffle = p.shuffle, repeat = p.repeat.api, liked = spotify.liked.value == true,
            device = p.device?.name, volume = p.device?.volume,
            battery = b.level, powerState = b.state.name.lowercase(), watts = b.watts,
        )
    }

    private inline fun <reified T> json(status: Int, value: T) =
        HttpResponse(status, HttpServer.JSON, AppJson.encodeToString(value))

    private val page: String by lazy { context.resources.openRawResource(R.raw.remote).use { it.readBytes().decodeToString() } }

    companion object {
        const val PORT = 8420
    }
}
