package com.mastercompanion.data.spotify

/**
 * Requests that share one of Spotify's limits. Spotify counts groups of requests separately, but doesn't
 * publish the groups. These are the parts of the app that can keep working without each other.
 */
enum class Part(val label: String) {
    PLAYER("Now playing"),
    CONTROLS("Playback buttons"),
    QUEUE("Queue"),
    DEVICES("Device list"),
    HISTORY("Last played song"),
    LIKES("Likes"),
    PLAYLISTS("Playlists"),
    ACCOUNT("Account");

    companion object {
        fun of(method: String, path: String) = when {
            path == "me" -> ACCOUNT
            path == "me/player/queue" -> QUEUE
            path == "me/player/devices" -> DEVICES
            path == "me/player/recently-played" -> HISTORY
            path.startsWith("me/player") -> if (method == "GET") PLAYER else CONTROLS
            "playlists" in path -> PLAYLISTS
            else -> LIKES
        }
    }
}

/** What the app has asked Spotify lately, for the settings page. Times are wall clock, 0 for never. */
data class SpotifyUsage(val lastAnswer: Long = 0, val lastHour: Int = 0)

data class Track(
    val uri: String,
    val id: String?,
    val title: String,
    val artist: String,
    val album: String = "",
    val artUrl: String? = null,
    val thumbUrl: String? = null,
    val durationMs: Long = 0,
    val year: String = "",
    val isEpisode: Boolean = false,
)

enum class RepeatMode(val api: String) {
    OFF("off"), ALL("context"), ONE("track");

    fun next() = when (this) { OFF -> ALL; ALL -> ONE; ONE -> OFF }
}

data class Device(
    val id: String?,
    val name: String,
    val type: String,
    val active: Boolean,
    val volume: Int?,
    val supportsVolume: Boolean,
)

data class PlayContext(val uri: String, val type: String, val name: String? = null) {
    /** "PLAYING FROM ..." line above the title. */
    val label: String
        get() = when (type) {
            "album" -> "Playing from album"
            "artist" -> "Playing from artist"
            "collection" -> "Playing from your library"
            "show" -> "Playing from podcast"
            else -> "Playing from playlist"
        }
}

data class Playback(
    val track: Track? = null,
    val playing: Boolean = false,
    /** Position at [atElapsedMs] on the elapsedRealtime clock. */
    val progressMs: Long = 0,
    val atElapsedMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val device: Device? = null,
    val context: PlayContext? = null,
    /** False when nothing is active and [track] is just the last thing that was played. */
    val live: Boolean = false,
) {
    fun positionAt(elapsedMs: Long): Long {
        val p = if (playing) progressMs + (elapsedMs - atElapsedMs) else progressMs
        val max = track?.durationMs?.takeIf { it > 0 } ?: Long.MAX_VALUE
        return p.coerceIn(0, max)
    }
}

data class PlaylistItem(val uri: String, val name: String, val owner: String, val artUrl: String?)

enum class Connection { LOADING, DISCONNECTED, CONNECTED, EXPIRED }

enum class Problem { NOT_CONNECTED, EXPIRED, OFFLINE, RATE_LIMITED, NO_DEVICE, PREMIUM, NOT_ALLOWED, MISSING_PERMISSION, OTHER }

class SpotifyException(val problem: Problem, message: String, val status: Int = 0) : Exception(message)
