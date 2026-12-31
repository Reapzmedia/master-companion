package com.mastercompanion.data.spotify

import kotlin.math.abs

/** Who tells the app what is playing. The first two cost no Spotify requests. */
enum class SongSource(val label: String) {
    PC("your PC"),
    PHONE("Spotify on this phone"),
    SPOTIFY("Spotify's servers"),
}

/** What a player next to the app says about itself. Null means it didn't say. */
data class SongReport(
    val source: SongSource,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0,
    /** Position at [atElapsedMs] on the elapsedRealtime clock. */
    val positionMs: Long = 0,
    val atElapsedMs: Long = 0,
    val playing: Boolean = false,
    val shuffle: Boolean? = null,
    val repeat: RepeatMode? = null,
    /** Only the phone's own Spotify knows this one. */
    val uri: String = "",
    val artUrl: String? = null,
) {
    fun positionAt(elapsedMs: Long): Long {
        val p = if (playing) positionMs + (elapsedMs - atElapsedMs) else positionMs
        return p.coerceIn(0, if (durationMs > 0) durationMs else Long.MAX_VALUE)
    }

    /** Names are all there is to go by. The length tells a live version from the original. */
    fun isAbout(track: Track): Boolean =
        plain(title) == plain(track.title) && sameArtist(artist, track.artist) &&
            (durationMs <= 0 || track.durationMs <= 0 || abs(durationMs - track.durationMs) <= 5_000)

    fun sameSong(other: SongReport): Boolean =
        title == other.title && artist == other.artist && abs(durationMs - other.durationMs) <= 5_000

    fun toTrack() = Track(
        uri = uri, id = uri.takeIf { it.startsWith("spotify:track:") || it.startsWith("spotify:episode:") }?.substringAfterLast(':'),
        title = title, artist = artist, album = album, artUrl = artUrl, thumbUrl = artUrl, durationMs = durationMs,
        isEpisode = uri.startsWith("spotify:episode:"),
    )

    private companion object {
        fun plain(text: String) = text.filter { it.isLetterOrDigit() }.lowercase().ifEmpty { text.trim() }

        /** Windows is told one artist where Spotify lists several. */
        fun sameArtist(a: String, b: String): Boolean {
            val x = plain(a.substringBefore(", "))
            val y = plain(b.substringBefore(", "))
            return x == y || plain(a) == plain(b) || a.isBlank() || b.isBlank()
        }
    }
}
