package com.mastercompanion

import com.mastercompanion.data.lyrics.LyricsRepository
import com.mastercompanion.data.lyrics.LyricsSource
import com.mastercompanion.data.lyrics.LyricsState
import com.mastercompanion.data.spotify.Track
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Runs the real lookup against fake lyrics services. */
class LyricsTest {
    private val server = MockWebServer()
    private val calls = CopyOnWriteArrayList<String>()
    private val answers = ConcurrentHashMap<String, () -> MockResponse>()
    private lateinit var lyrics: LyricsRepository
    private val song = Track("spotify:track:t1", "t1", "Song - Remastered 2011", "A/B, C", "Album", durationMs = 200_000)

    private val exact = "/lrclib/get"
    private val search = "/lrclib/search"
    private val amll = "/amll/t1.lrc"
    private val ovh = "/ovh/A%2FB/Song"

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!.substringBefore('?')
                calls += path
                return answers[path]?.invoke() ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
        lyrics = LyricsRepository(OkHttpClient()).apply {
            lrclibUrl = server.url("/lrclib/").toString()
            amllUrl = server.url("/amll/").toString()
            ovhUrl = server.url("/ovh/").toString()
        }
    }

    @After fun tearDown() = server.shutdown()

    private fun on(path: String, body: String, code: Int = 200, delayMs: Long = 0) {
        answers[path] = { MockResponse().setResponseCode(code).setBody(body).setHeadersDelay(delayMs, TimeUnit.MILLISECONDS) }
    }
    private fun find(track: Track = song, only: LyricsSource? = null) = runBlocking { lyrics.lookup(track, only).last() }
    private fun LyricsState.source() = (this as LyricsState.Found).source
    private fun LyricsState.words() = (this as LyricsState.Found).lyrics.lines.map { it.text }
    private fun LyricsState.synced() = (this as LyricsState.Found).lyrics.synced
    private fun count(path: String) = calls.count { it == path }

    private fun lrc(text: String, duration: Int = 200) = """{"duration":$duration,"syncedLyrics":"[00:01.00]$text","plainLyrics":"$text plain"}"""
    private fun words(text: String) = """{"duration":200,"plainLyrics":"$text"}"""

    @Test fun `synced lyrics on LRCLIB need nobody else`() {
        on(exact, lrc("one"))
        val found = find()
        assertEquals(LyricsSource.LRCLIB, found.source())
        assertEquals(listOf("one"), found.words())
        assertEquals(listOf(exact), calls)
    }

    @Test fun `synced lyrics elsewhere beat plain ones on LRCLIB`() = runBlocking {
        on(exact, words("plain"))
        on(amll, "[00:01.00]timed")
        val all = lyrics.lookup(song).toList()
        // The plain ones are shown meanwhile.
        assertEquals(listOf(LyricsSource.LRCLIB, LyricsSource.AMLL), all.map { it.source() })
        assertEquals(listOf("timed"), all.last().words())
        assertEquals(0, count(ovh))
    }

    @Test fun `falls back to plain words`() {
        on(ovh, """{"lyrics":"Paroles de la chanson Song par A\r\nHello\n\nthere\n"}""")
        val found = find()
        assertEquals(LyricsSource.LYRICS_OVH, found.source())
        assertEquals(listOf("Hello", "", "there"), found.words())
        assertFalse(found.synced())
    }

    @Test fun `synced lyrics must fit the song's length`() {
        on(search, "[${lrc("live", duration = 260)}]")
        val found = find()
        assertFalse(found.synced())
        assertEquals(listOf("live plain"), found.words())
        on(amll, "[00:01.00]a\n[05:00.00]much too long")
        assertEquals(LyricsState.None(), find(only = LyricsSource.AMLL))
    }

    @Test fun `a slow source doesn't hold up the others`() {
        lyrics.headStartMs = 100
        on(exact, lrc("late"), delayMs = 3_500)
        on(amll, "[00:01.00]timed")
        val took = measureTimeMillis { assertEquals(LyricsSource.AMLL, find().source()) }
        assertTrue("took $took ms", took < 2_500)
    }

    @Test fun `a slow source is waited for only so long, and better lyrics still replace plain ones`() = runBlocking {
        lyrics.headStartMs = 50
        on(ovh, """{"lyrics":"words"}""")
        on(exact, lrc("late"), delayMs = 700)
        assertEquals(listOf(LyricsSource.LYRICS_OVH, LyricsSource.LRCLIB), lyrics.lookup(song).toList().map { it.source() })

        lyrics.patienceMs = 300
        val other = song.copy(title = "Other", id = null)
        on("/ovh/A%2FB/Other", """{"lyrics":"words"}""")
        assertEquals(listOf(LyricsSource.LYRICS_OVH), lyrics.lookup(other).toList().map { it.source() })
    }

    @Test fun `a broken source doesn't break the others and isn't remembered`() {
        answers[exact] = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START) }
        on(amll, "oops", 500)
        on(ovh, """{"lyrics":"words"}""")
        assertEquals(LyricsSource.LYRICS_OVH, find().source())
        on(exact, lrc("back"))
        assertEquals(LyricsSource.LRCLIB, find().source())
        assertEquals(1, count(ovh))
    }

    @Test fun `failures are never taken for no lyrics`() {
        on(exact, "<html>maintenance</html>")
        assertEquals(LyricsState.None(setOf(LyricsSource.LRCLIB)), find())
        for (path in listOf(exact, amll, ovh)) on(path, "", 503)
        val other = song.copy(title = "Song", album = "Another") // Same words, but nothing remembered under this title.
        assertEquals(LyricsState.Offline, find(other))
        on(exact, lrc("back"))
        assertEquals(listOf("back"), find(other).words())
    }

    @Test fun `answers are remembered, also that there is nothing`() {
        assertEquals(LyricsState.None(), find())
        val before = calls.size
        assertEquals(LyricsState.None(), find())
        assertEquals(before, calls.size)
    }

    @Test fun `a source that asks for a break gets it`() {
        answers[exact] = { MockResponse().setResponseCode(429).setHeader("Retry-After", "3600") }
        assertEquals(LyricsState.None(setOf(LyricsSource.LRCLIB)), find())
        find(song.copy(title = "Another"))
        assertEquals(1, count(exact))
    }

    @Test fun `one source can be picked`() {
        on(exact, lrc("wrong song"))
        on(ovh, """{"lyrics":"right"}""")
        assertEquals(listOf("right"), find(only = LyricsSource.LYRICS_OVH).words())
        assertEquals(listOf(ovh), calls)
        assertEquals(LyricsState.None(), find(only = LyricsSource.AMLL))
        assertEquals(LyricsSource.LRCLIB, find().source())
    }

    @Test fun `instrumentals`() {
        on(exact, """{"duration":200,"instrumental":true}""")
        assertEquals(LyricsState.Instrumental, find())
        assertEquals(1, calls.size)
    }

    @Test fun `songs without a Spotify ID skip the source that needs one`() {
        assertEquals(LyricsState.None(), find(song.copy(id = null)))
        assertTrue(calls.none { it.startsWith("/amll") })
    }
}
