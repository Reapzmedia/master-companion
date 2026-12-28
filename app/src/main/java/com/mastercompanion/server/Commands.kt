package com.mastercompanion.server

import com.mastercompanion.data.Prefs
import com.mastercompanion.data.pc.PcRepository
import com.mastercompanion.data.spotify.SpotifyRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class Page { SETTINGS, HOME, MUSIC, POWER;
    companion object {
        /** Takes a name or the page number. Names from 1.x still work. */
        fun find(value: String): Page? = when (value.trim().lowercase()) {
            "settings", "0" -> SETTINGS
            "home", "clock", "1" -> HOME
            "music", "spotify", "audio", "2" -> MUSIC
            "power", "battery", "system", "3" -> POWER
            else -> null
        }
    }
}

@Serializable
data class CommandRequest(val action: String = "", val params: JsonObject = JsonObject(emptyMap())) {
    operator fun get(name: String): String? = (params[name] as? JsonPrimitive)?.content
}

@Serializable
data class CommandResult(val status: String, val message: String) {
    companion object {
        fun ok(message: String) = CommandResult("ok", message)
        fun error(message: String) = CommandResult("error", message)
    }
}

/** What the macro pad and the web remote can ask for. There is deliberately no way to run shell commands. */
@Singleton
class Commands @Inject constructor(
    private val spotify: SpotifyRepository,
    private val pc: PcRepository,
    private val prefs: Prefs,
) {
    private val _pages = MutableSharedFlow<Page>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val pages: SharedFlow<Page> = _pages.asSharedFlow()

    /** Screen brightness of the app from 0 to 1; null follows the system. Needs no permission or root. */
    val brightness = MutableStateFlow<Float?>(null)

    suspend fun run(request: CommandRequest): CommandResult = when (request.action.lowercase()) {
        "ping" -> CommandResult.ok("pong")
        "play_pause", "spotify_play_pause" -> spotify.togglePlay().reply("Play/pause")
        "next", "spotify_next" -> spotify.next().reply("Next song")
        "prev", "previous", "spotify_prev" -> spotify.previous().reply("Previous song")
        "shuffle", "spotify_shuffle" -> spotify.toggleShuffle().reply("Shuffle switched")
        "repeat", "spotify_repeat" -> spotify.cycleRepeat().reply("Repeat switched")
        "like", "spotify_like" -> spotify.toggleLike().reply("Like switched")
        "volume_up" -> stepVolume(request["step"]?.toIntOrNull() ?: 5)
        "volume_down" -> stepVolume(-(request["step"]?.toIntOrNull() ?: 5))
        "set_volume", "volume", "spotify_volume" -> {
            val value = (request["value"] ?: request["percent"])?.toIntOrNull()
            val delta = request["delta"]?.toIntOrNull()
            when {
                delta != null -> stepVolume(delta)
                value == null -> CommandResult.error("Give a value from 0 to 100, or a delta.")
                spotify.playback.value.device == null -> CommandResult.error("No active Spotify device.")
                else -> { spotify.setVolume(value); CommandResult.ok("Volume $value%") }
            }
        }
        "wol", "wake" -> {
            if (pc.canWake(prefs.current())) { pc.startWake(); CommandResult.ok("Waking the PC") }
            else CommandResult.error("No PC is set up in the app.")
        }
        "navigate" -> Page.find(request["page"] ?: request["index"] ?: "")?.let { _pages.tryEmit(it); CommandResult.ok("Showing ${it.name.lowercase()}") }
            ?: CommandResult.error("Unknown page. Use settings, home, music or power.")
        "toggle_charge_limit" -> {
            val on = request["enabled"]?.toBooleanStrictOrNull() ?: !prefs.current().chargeLimitEnabled
            prefs.setChargeLimitEnabled(on)
            CommandResult.ok("Charge limit ${if (on) "on" else "off"}")
        }
        "set_brightness" -> {
            val value = request["value"]?.toIntOrNull()
            // -1 hands brightness back to the system.
            brightness.value = value?.takeIf { it >= 0 }?.let { it.coerceIn(1, 255) / 255f }
            if (value == null) CommandResult.error("Give a value from 0 to 255, or -1 for automatic.") else CommandResult.ok("Brightness $value")
        }
        else -> CommandResult.error("Unknown action \"${request.action}\".")
    }

    private fun stepVolume(delta: Int) =
        if (spotify.stepVolume(delta)) CommandResult.ok("Volume ${if (delta > 0) "+" else ""}$delta%")
        else CommandResult.error("No active Spotify device with volume control.")

    private fun Result<Unit>.reply(done: String) =
        fold({ CommandResult.ok(done) }, { CommandResult.error(it.message ?: "Failed") })
}
