package com.mastercompanion.data.lyrics

import com.mastercompanion.BuildConfig
import com.mastercompanion.data.await
import com.mastercompanion.di.AppJson
import java.io.IOException
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

data class LyricLine(val atMs: Long, val text: String)

/** [synced] is false for plain lyrics: there are no real timestamps, so nothing should be highlighted. */
data class Lyrics(val lines: List<LyricLine>, val synced: Boolean) {
    /** Index of the line being sung, or -1 before the first one. */
    fun lineAt(positionMs: Long): Int {
        if (!synced) return -1
        var lo = 0
        var hi = lines.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].atMs <= positionMs) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        return found
    }
}

sealed interface LyricsState {
    data object Loading : LyricsState
    data class Found(val lyrics: Lyrics) : LyricsState
    data object None : LyricsState
    data object Instrumental : LyricsState
    data object Offline : LyricsState
}

@Serializable
private data class LrcDto(
    val duration: Double? = null,
    val instrumental: Boolean = false,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null,
)

/** Time-synced lyrics from lrclib.net. */
@Singleton
class LyricsRepository @Inject constructor(private val http: OkHttpClient) {

    /** Replaced by tests. */
    internal var baseUrl = "https://lrclib.net/api/"

    private val cache = Collections.synchronizedMap(object : LinkedHashMap<String, LyricsState>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, LyricsState>?) = size > 60
    })

    suspend fun find(title: String, artist: String, album: String, durationMs: Long): LyricsState {
        val key = "$artist|$title|${durationMs / 1000}".lowercase()
        cache[key]?.let { return it }
        return try {
            search(title.trim(), artist.trim(), album.trim(), durationMs / 1000.0).also { cache[key] = it }
        } catch (_: IOException) {
            LyricsState.Offline // Not cached, so it is looked up again once there is a connection.
        }
    }

    private suspend fun search(title: String, artist: String, album: String, seconds: Double): LyricsState {
        val cleanTitle = cleanTitle(title)
        val mainArtist = mainArtist(artist)
        val exact = get<LrcDto>("get") {
            addQueryParameter("track_name", title)
            addQueryParameter("artist_name", mainArtist)
            if (album.isNotBlank()) addQueryParameter("album_name", album)
            if (seconds > 0) addQueryParameter("duration", seconds.toInt().toString())
        }
        exact?.toState()?.takeIf { it is LyricsState.Instrumental || (it is LyricsState.Found && it.lyrics.synced) }
            ?.let { return it }

        val candidates = listOfNotNull(exact) + get<List<LrcDto>>("search") {
            addQueryParameter("track_name", cleanTitle)
            addQueryParameter("artist_name", mainArtist)
        }.orEmpty()
        return best(candidates, seconds)?.toState() ?: LyricsState.None
    }

    /** Live and extended versions share a title; only timestamps from a recording of the same length line up. */
    private fun best(all: List<LrcDto>, seconds: Double): LrcDto? {
        fun off(d: LrcDto) = if (d.duration == null || seconds <= 0) 0.0 else abs(d.duration - seconds)
        return all.filter { !it.syncedLyrics.isNullOrBlank() && off(it) <= 4 }.minByOrNull(::off)
            ?: all.filter { !it.plainLyrics.isNullOrBlank() }.minByOrNull(::off)
            ?: all.firstOrNull { it.instrumental && off(it) <= 4 }
    }

    private fun LrcDto.toState(): LyricsState? {
        parseLrc(syncedLyrics.orEmpty()).takeIf { it.isNotEmpty() }?.let { return LyricsState.Found(Lyrics(it, true)) }
        if (instrumental) return LyricsState.Instrumental
        val plain = plainLyrics.orEmpty().lines().map { it.trim() }.dropWhile { it.isEmpty() }.dropLastWhile { it.isEmpty() }
        return if (plain.isEmpty()) null else LyricsState.Found(Lyrics(plain.map { LyricLine(0, it) }, false))
    }

    private suspend inline fun <reified T> get(path: String, query: HttpUrl.Builder.() -> Unit): T? {
        val url = (baseUrl + path).toHttpUrl().newBuilder().apply(query).build()
        val request = Request.Builder().url(url)
            .header("User-Agent", "MasterCompanion/${BuildConfig.VERSION_NAME}").build()
        return http.newCall(request).await().use { r ->
            if (r.code >= 500) throw IOException("lrclib ${r.code}")
            if (!r.isSuccessful) return null
            try {
                AppJson.decodeFromString<T>(r.body!!.string())
            } catch (_: SerializationException) {
                null
            }
        }
    }

    companion object {
        private val STAMP = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
        private const val EXTRA = """(?:\d{4}\s+)?(?:remaster(?:ed)?|deluxe|bonus|live|radio|acoustic|official|single|album|explicit|mono|stereo|anniversary)\b"""
        private val FEATURING = Regex("""\s*[(\[]\s*(?:feat\.?|featuring|with|ft\.?)\s[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
        private val BRACKETED = Regex("""\s*[(\[]\s*$EXTRA[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
        private val TRAILING = Regex("""\s+-\s+$EXTRA.*$""", RegexOption.IGNORE_CASE)

        /** Handles several stamps on one line and 1 to 3 digits of fraction. */
        fun parseLrc(text: String): List<LyricLine> = text.lines().flatMap { raw ->
            val stamps = STAMP.findAll(raw).toList()
            if (stamps.isEmpty()) return@flatMap emptyList()
            val words = raw.substring(stamps.last().range.last + 1).trim()
            stamps.map { m ->
                val (min, sec, frac) = m.destructured
                val ms = if (frac.isEmpty()) 0 else frac.padEnd(3, '0').toLong()
                LyricLine(min.toLong() * 60_000 + sec.toLong() * 1_000 + ms, words)
            }
        }.sortedBy { it.atMs }

        fun cleanTitle(title: String): String =
            title.replace(FEATURING, "").replace(BRACKETED, "").replace(TRAILING, "").trim().ifEmpty { title.trim() }

        /** Spotify separates artists with ", ". Splitting on "&" would break names like Simon & Garfunkel. */
        fun mainArtist(artist: String): String = artist.substringBefore(", ").trim()
    }
}
