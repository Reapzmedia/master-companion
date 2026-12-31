package com.mastercompanion.data.lyrics

import com.mastercompanion.BuildConfig
import com.mastercompanion.data.await
import com.mastercompanion.data.spotify.Track
import com.mastercompanion.di.AppJson
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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

/** Where words can come from, best first. All of them are public and need no key. */
enum class LyricsSource(val label: String, val about: String) {
    LRCLIB("LRCLIB", "Most songs, usually in time with the music"),
    AMLL("AMLL TTML DB", "Fewer songs, timed by volunteers"),
    LYRICS_OVH("lyrics.ovh", "Words only, without timing"),
}

sealed interface LyricsState {
    data object Loading : LyricsState
    data class Found(val lyrics: Lyrics, val source: LyricsSource) : LyricsState
    /** [unreachable] didn't answer, so the words may still turn up there. */
    data class None(val unreachable: Set<LyricsSource> = emptySet()) : LyricsState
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

@Serializable private data class OvhDto(val lyrics: String = "")

/** Looks a song up in every [LyricsSource]. Each one answers, fails and is remembered on its own. */
@Singleton
class LyricsRepository @Inject constructor(private val http: OkHttpClient) {

    /** Replaced by tests. */
    internal var lrclibUrl = "https://lrclib.net/api/"
    internal var amllUrl = "https://raw.githubusercontent.com/amll-dev/amll-ttml-db/refs/heads/main/spotify-lyrics/"
    internal var ovhUrl = "https://api.lyrics.ovh/v1/"
    /** LRCLIB is alone for this long. After that the others are asked too. */
    internal var headStartMs = 2_500L
    internal var patienceMs = 12_000L

    /** What a source said. Both empty when it answered that it doesn't have the song. */
    private class Answer(val lyrics: Lyrics? = null, val instrumental: Boolean = false)

    private val cache = Collections.synchronizedMap(object : LinkedHashMap<String, Answer>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Answer>?) = size > 120
    })
    /** Sources that asked for a break, and until when (wall clock). */
    private val resting = ConcurrentHashMap<LyricsSource, Long>()

    /**
     * Synced lyrics from any source win over plain ones. Plain ones are shown while the search goes on, so a
     * slow source never holds the others up. With [only], just that source is asked.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun lookup(track: Track, only: LyricsSource? = null): Flow<LyricsState> = channelFlow {
        val answers = Channel<Pair<LyricsSource, Answer?>>(Channel.UNLIMITED)
        val asked = mutableSetOf<LyricsSource>()
        val failed = mutableSetOf<LyricsSource>()
        fun ask(source: LyricsSource) {
            if (asked.add(source)) launch { answers.send(source to answer(source, track)) }
        }
        ask(only ?: LyricsSource.LRCLIB)
        var othersAsked = only != null
        var received = 0
        var shown = false
        while (received < asked.size || !othersAsked) {
            val next = if (othersAsked) answers.receive() else select<Pair<LyricsSource, Answer?>?> {
                answers.onReceive { it }
                onTimeout(headStartMs) { null }
            }
            if (next != null) {
                received++
                val (source, answer) = next
                val lyrics = answer?.lyrics
                if (answer == null) failed += source
                else if (lyrics != null && (lyrics.synced || !shown)) {
                    send(LyricsState.Found(lyrics, source))
                    shown = true
                } else if (answer.instrumental && !shown) send(LyricsState.Instrumental)
                if (lyrics?.synced == true || (answer?.instrumental == true && !shown)) {
                    coroutineContext.cancelChildren() // Nothing better can come.
                    return@channelFlow
                }
            }
            if (!othersAsked) {
                othersAsked = true
                ask(LyricsSource.AMLL)
                if (!shown) ask(LyricsSource.LYRICS_OVH)
            }
        }
        if (!shown) send(if (failed.size == asked.size) LyricsState.Offline else LyricsState.None(failed))
    }.flowOn(Dispatchers.Default)

    /** Null when the source couldn't be asked. That is never remembered, so it is tried again next time. */
    private suspend fun answer(source: LyricsSource, track: Track): Answer? {
        val key = "$source|${mainArtist(track.artist)}|${track.title}|${track.durationMs / 1000}".lowercase() + if (source == LyricsSource.AMLL) track.id else ""
        cache[key]?.let { return it }
        if ((resting[source] ?: 0) > System.currentTimeMillis()) return null
        return try {
            withTimeoutOrNull(patienceMs) {
                when (source) {
                    LyricsSource.LRCLIB -> lrclib(track.title.trim(), track.artist.trim(), track.album.trim(), track.durationMs / 1000.0)
                    LyricsSource.AMLL -> amll(track)
                    LyricsSource.LYRICS_OVH -> ovh(track)
                }
            }?.also { cache[key] = it }
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun lrclib(title: String, artist: String, album: String, seconds: Double): Answer {
        val mainArtist = mainArtist(artist)
        val exact = json<LrcDto>(LyricsSource.LRCLIB, (lrclibUrl + "get").toHttpUrl().newBuilder().apply {
            addQueryParameter("track_name", title)
            addQueryParameter("artist_name", mainArtist)
            if (album.isNotBlank()) addQueryParameter("album_name", album)
            if (seconds > 0) addQueryParameter("duration", seconds.toInt().toString())
        }.build())
        exact?.toAnswer()?.takeIf { it.instrumental || it.lyrics?.synced == true }?.let { return it }

        val candidates = listOfNotNull(exact) + json<List<LrcDto>>(LyricsSource.LRCLIB, (lrclibUrl + "search").toHttpUrl().newBuilder().apply {
            addQueryParameter("track_name", cleanTitle(title))
            addQueryParameter("artist_name", mainArtist)
        }.build()).orEmpty()
        return best(candidates, seconds)?.toAnswer() ?: Answer()
    }

    /** Live and extended versions share a title; only timestamps from a recording of the same length line up. */
    private fun best(all: List<LrcDto>, seconds: Double): LrcDto? {
        fun off(d: LrcDto) = if (d.duration == null || seconds <= 0) 0.0 else abs(d.duration - seconds)
        return all.filter { !it.syncedLyrics.isNullOrBlank() && off(it) <= 4 }.minByOrNull(::off)
            ?: all.filter { !it.plainLyrics.isNullOrBlank() }.minByOrNull(::off)?.copy(syncedLyrics = null)
            ?: all.firstOrNull { it.instrumental && off(it) <= 4 }
    }

    private fun LrcDto.toAnswer(): Answer {
        val synced = parseLrc(syncedLyrics.orEmpty())
        return when {
            synced.isNotEmpty() -> Answer(Lyrics(synced, true))
            instrumental -> Answer(instrumental = true)
            else -> Answer(plain(plainLyrics.orEmpty()))
        }
    }

    /** One file per Spotify song, so there is nothing to match, only to check that it fits. */
    private suspend fun amll(track: Track): Answer {
        val id = track.id?.takeIf { !track.isEpisode && it.all(Char::isLetterOrDigit) } ?: return Answer()
        val lines = parseLrc(get(LyricsSource.AMLL, "$amllUrl$id.lrc".toHttpUrl()).orEmpty())
        val fits = track.durationMs <= 0 || (lines.lastOrNull()?.atMs ?: 0) <= track.durationMs + 4_000
        return if (lines.isEmpty() || !fits) Answer() else Answer(Lyrics(lines, true))
    }

    private suspend fun ovh(track: Track): Answer {
        val url = ovhUrl.toHttpUrl().newBuilder().addPathSegment(mainArtist(track.artist)).addPathSegment(cleanTitle(track.title)).build()
        val text = json<OvhDto>(LyricsSource.LYRICS_OVH, url)?.lyrics.orEmpty()
        // One of the sites behind it puts a French headline on top.
        return Answer(plain(if (text.startsWith("Paroles de la chanson")) text.substringAfter('\n', "") else text))
    }

    private fun plain(text: String): Lyrics? =
        text.lines().map { it.trim() }.dropWhile { it.isEmpty() }.dropLastWhile { it.isEmpty() }
            .takeIf { it.isNotEmpty() }?.let { lines -> Lyrics(lines.map { LyricLine(0, it) }, false) }

    private suspend inline fun <reified T> json(source: LyricsSource, url: HttpUrl): T? = get(source, url)?.let {
        try {
            AppJson.decodeFromString<T>(it)
        } catch (e: SerializationException) {
            throw IOException("$source sent something unexpected", e)
        }
    }

    /** Null when the source says it has nothing. Anything else that isn't an answer is an [IOException]. */
    private suspend fun get(source: LyricsSource, url: HttpUrl): String? {
        val request = Request.Builder().url(url).header("User-Agent", "MasterCompanion/${BuildConfig.VERSION_NAME}").build()
        return http.newCall(request).await().use { r ->
            if (r.code == 429) {
                val seconds = r.header("Retry-After")?.toLongOrNull()?.coerceIn(1, 86_400) ?: 60
                resting[source] = System.currentTimeMillis() + seconds * 1000
            }
            when {
                r.isSuccessful -> withContext(Dispatchers.IO) {
                    val body = r.body!!
                    if (body.source().request(LONGEST)) throw IOException("$source sent far too much")
                    body.string()
                }
                r.code == 404 || r.code == 400 -> null
                else -> throw IOException("$source ${r.code}")
            }
        }
    }

    companion object {
        /** Bytes. Search results with twenty versions of a long song stay well below. */
        private const val LONGEST = 2_000_000L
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

        /** The same for every version of a song that differs only in extras like "Remastered". */
        fun songKey(track: Track): String = "${mainArtist(track.artist)}|${cleanTitle(track.title)}".lowercase()

        /** Spotify separates artists with ", ". Splitting on "&" would break names like Simon & Garfunkel. */
        fun mainArtist(artist: String): String = artist.substringBefore(", ").trim()
    }
}
