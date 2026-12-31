package com.mastercompanion

import android.app.Application
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.net.Uri
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.mastercompanion.data.Prefs
import com.mastercompanion.data.battery.BatteryMonitor
import com.mastercompanion.data.pc.PcRepository
import com.mastercompanion.data.pc.PcScanner
import com.mastercompanion.data.pc.RelayClient
import com.mastercompanion.data.pc.WolSender
import com.mastercompanion.data.spotify.Connection
import com.mastercompanion.data.spotify.Part
import com.mastercompanion.data.spotify.SongReport
import com.mastercompanion.data.spotify.SongSource
import com.mastercompanion.data.spotify.SpotifyApi
import com.mastercompanion.data.spotify.SpotifyAuth
import com.mastercompanion.data.spotify.SpotifyRepository
import com.mastercompanion.server.Bridge
import com.mastercompanion.server.Commands
import com.mastercompanion.server.NowPlaying
import com.mastercompanion.service.PhoneSongs
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** Songs told by the PC or the phone's own Spotify, with a fake Spotify server and the real bridge. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class SongFeedTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val calls = CopyOnWriteArrayList<String>()
    private val answers = ConcurrentHashMap<String, () -> MockResponse>()
    private val http = OkHttpClient()
    private lateinit var prefs: Prefs
    private lateinit var spotify: SpotifyRepository
    private lateinit var bridge: Bridge

    @Before fun setUp() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val call = "${request.method} ${request.path!!.substringBefore('?').removePrefix("/v1/")}"
                calls += call
                return answers[call]?.invoke() ?: MockResponse().setResponseCode(204)
            }
        }
        server.start()
        prefs = Prefs(context, scope)
        prefs.setSpotifyClientId("")
        prefs.regenerateBridgeToken()
        for (part in Part.entries) prefs.setSpotifyLimit(SpotifyAuth.DEFAULT_CLIENT_ID, part.name, 0)
        prefs.saveTokens("good", "refresh", 3600, SpotifyAuth.SCOPES.joinToString(" "))
        val auth = SpotifyAuth(prefs, http, scope)
        auth.connection.first { it == Connection.CONNECTED }
        spotify = SpotifyRepository(SpotifyApi(http, auth, prefs).apply { baseUrl = server.url("/v1/").toString() }, auth, prefs, scope)
        val pc = PcRepository(prefs, WolSender(), PcScanner(), RelayClient(http), scope)
        bridge = Bridge(context, Commands(spotify, pc, prefs), prefs, spotify, BatteryMonitor(context, scope), NowPlaying(context, spotify)).apply { port = 0 }
        bridge.setEnabled(true)
        on("GET me/library/contains", "[true]")
        Unit
    }

    @After fun tearDown() { bridge.setEnabled(false); scope.cancel(); server.shutdown() }

    private fun on(route: String, json: String, code: Int = 200) { answers[route] = { MockResponse().setResponseCode(code).setBody(json) } }
    private fun limit(route: String) {
        answers[route] = { MockResponse().setResponseCode(429).setHeader("Retry-After", "79200").setBody("""{"error":{"reason":"QUOTA_EXCEEDED"}}""") }
    }
    private fun count(route: String) = calls.count { it == route }
    private fun pass(seconds: Long) = ShadowSystemClock.advanceBy(Duration.ofSeconds(seconds))

    private fun track(id: String, title: String) =
        """{"id":"$id","uri":"spotify:track:$id","name":"$title","type":"track","duration_ms":200000,"artists":[{"name":"A"},{"name":"B"}],"album":{"name":"Album","images":[{"url":"http://x/$id","width":640}]}}"""
    private fun player(id: String, title: String, playing: Boolean = true) =
        """{"is_playing":$playing,"progress_ms":50000,"shuffle_state":true,"repeat_state":"off","device":{"id":"d1","name":"PC","type":"Computer","is_active":true,"volume_percent":40},"item":${track(id, title)}}"""

    private fun post(path: String, body: String, token: String? = prefs.settings.value!!.bridgeToken): Pair<Int, String> {
        val request = Request.Builder().url("http://127.0.0.1:${bridge.openPort}$path").post(body.toRequestBody())
        if (token != null) request.header("X-Auth-Token", token)
        return http.newCall(request.build()).execute().use { it.code to it.body!!.string() }
    }
    private fun pc(title: String, positionMs: Long = 1_000, playing: Boolean = true) =
        post("/now-playing", """{"title":"$title","artist":"A","album":"Album","durationMs":200000,"positionMs":$positionMs,"playing":$playing,"shuffle":false,"repeat":"off"}""")

    /** What the loop does while the screen is on, for this long. The PC repeats itself like the script does. */
    private fun live(seconds: Long, pcSays: ((Long) -> Unit)? = null) = runBlocking {
        for (s in 0 until seconds) {
            if (pcSays != null && s % 10 == 0L) pcSays(s)
            if (s % 4 == 0L) spotify.step()
            pass(1)
        }
    }

    @Test fun `a song from the PC shows at once and costs one question`() = runBlocking {
        on("GET me/player", player("t1", "Song"))
        on("GET me/player/queue", """{"queue":[${track("t2", "Second")}]}""")
        assertEquals(200, pc("Song").first)
        assertEquals("Song", spotify.playback.value.track!!.title)
        assertTrue(spotify.playback.value.playing && spotify.playback.value.live)
        assertEquals(SongSource.PC, spotify.songSource.value)
        assertTrue(calls.isEmpty())

        live(120) { pc("Song", 1_000 + it * 1_000) }
        assertEquals("t1", spotify.playback.value.track!!.id)
        assertEquals("http://x/t1", spotify.playback.value.track!!.artUrl)
        assertEquals("PC", spotify.playback.value.device!!.name)
        assertEquals(true, spotify.liked.value)
        assertEquals(1, count("GET me/player"))
        assertEquals(1, count("GET me/player/queue"))

        // The next one was already in the queue, so nobody has to be asked who it is.
        pc("Second")
        assertEquals("t2", spotify.playback.value.track!!.id)
        live(60) { pc("Second", 1_000 + it * 1_000) }
        assertEquals(1, count("GET me/player"))
    }

    @Test fun `the song goes on while Spotify limits the app`() = runBlocking {
        limit("GET me/player"); limit("GET me/player/queue"); limit("GET me/library/contains")
        spotify.refresh()
        assertNull(spotify.playback.value.track)
        for (n in 1..5) {
            pc("Song $n", 30_000)
            assertEquals("Song $n", spotify.playback.value.track!!.title)
            live(20) { pc("Song $n", 30_000 + it * 1_000) }
        }
        assertEquals(1, count("GET me/player"))
        assertTrue(count("GET me/player/queue") <= 1)
        assertTrue(spotify.pausedUntil.value > System.currentTimeMillis())
        assertEquals("Spotify hasn't recognised this song yet.", spotify.toggleLike().exceptionOrNull()!!.message)
    }

    @Test fun `the queue names the song when the player is limited`() = runBlocking {
        limit("GET me/player")
        on("GET me/player/queue", """{"currently_playing":${track("t1", "Song")},"queue":[${track("t2", "Second")}]}""")
        spotify.refresh()
        pc("Song")
        live(12) { pc("Song", 1_000 + it * 1_000) }
        assertEquals("t1", spotify.playback.value.track!!.id)
        assertEquals(true, spotify.liked.value)
        assertEquals(1, count("GET me/player"))
        assertEquals(1, count("GET me/player/queue"))
    }

    @Test fun `skipping on the PC asks only about the song that stays`() = runBlocking {
        on("GET me/player", player("t9", "Nine"))
        for (n in listOf("One", "Two", "Three", "Four", "Nine")) {
            pc(n); spotify.step(); pass(1)
            assertEquals(n, spotify.playback.value.track!!.title)
        }
        assertEquals(0, count("GET me/player"))
        live(20) { pc("Nine", 2_000 + it * 1_000) }
        assertEquals("t9", spotify.playback.value.track!!.id)
        assertEquals(1, count("GET me/player"))
    }

    @Test fun `a server that lags behind doesn't bring the old song back`() = runBlocking {
        on("GET me/player", player("t1", "Old"))
        spotify.refresh()
        pc("New")
        live(60) { pc("New", 1_000 + it * 1_000) }
        assertEquals("New", spotify.playback.value.track!!.title)
        assertEquals("PC", spotify.playback.value.device!!.name)
        assertTrue(count("GET me/player") in 2..4)
    }

    @Test fun `position follows the PC without jitter`() = runBlocking {
        pc("Song", 10_000)
        val first = spotify.playback.value
        pass(10)
        pc("Song", 20_300)
        assertEquals(first, spotify.playback.value)
        pass(1)
        pc("Song", 90_000)
        assertEquals(90_000L, spotify.playback.value.progressMs)
        pc("Song", 91_000, playing = false)
        assertFalse(spotify.playback.value.playing)
        pass(60)
        assertEquals(91_000L, spotify.playback.value.positionAt(android.os.SystemClock.elapsedRealtime()))
    }

    @Test fun `when the PC goes quiet or closes Spotify, the usual checks return`() = runBlocking {
        on("GET me/player", player("t1", "Song"))
        pc("Song")
        live(8)
        assertEquals(SongSource.PC, spotify.songSource.value)
        assertTrue(spotify.pollDelay() > 4_000)
        pass(41)
        spotify.step()
        assertEquals(SongSource.SPOTIFY, spotify.songSource.value)
        assertEquals(4_000L, spotify.pollDelay())
        pc("Song")
        assertEquals(SongSource.PC, spotify.songSource.value)
        post("/now-playing", """{"closed":true}""")
        assertEquals(SongSource.SPOTIFY, spotify.songSource.value)
        assertEquals(4_000L, spotify.pollDelay())
    }

    @Test fun `a paused PC gives way to a speaker that plays`() = runBlocking {
        on("GET me/player", player("t5", "On the speaker"))
        pc("On the PC", playing = false)
        live(16) { pc("On the PC", playing = false) }
        assertEquals("On the speaker", spotify.playback.value.track!!.title)
        assertEquals(SongSource.SPOTIFY, spotify.songSource.value)
        pc("On the PC", playing = false)
        assertEquals("On the speaker", spotify.playback.value.track!!.title)
        pc("On the PC", playing = true)
        assertEquals("On the PC", spotify.playback.value.track!!.title)
    }

    @Test fun `a button isn't undone by what the PC said before`() = runBlocking {
        on("GET me/player", player("t1", "Song"))
        pc("Song")
        live(8) { pc("Song", 1_000 + it * 1_000) }
        val asked = count("GET me/player")
        assertTrue(spotify.pause().isSuccess)
        pc("Song", 9_000)
        assertFalse(spotify.playback.value.playing)
        pass(1)
        pc("Song", 9_000, playing = false)
        assertFalse(spotify.playback.value.playing)
        assertEquals(asked, count("GET me/player"))
        // Nothing came of it: the PC is right in the end.
        spotify.resume()
        pass(5)
        pc("Song", 9_000, playing = false)
        assertFalse(spotify.playback.value.playing)
    }

    @Test fun `the bridge needs the token for songs too`() {
        for (path in listOf("/now-playing", "/now-playing/cover")) {
            assertEquals(401, post(path, """{"title":"X"}""", token = null).first)
            assertEquals(401, post(path, """{"title":"X"}""", token = "wrong").first)
        }
        assertNull(spotify.playback.value.track)
    }

    @Test fun `the bridge refuses songs that make no sense`() {
        val bad = listOf(
            "", "nonsense", "[]", """{"title":""}""", """{"title":"   "}""", """{"title":"${"x".repeat(301)}"}""", """{"title":"X","artist":"${"x".repeat(301)}"}""",
            """{"title":"X","durationMs":-1}""", """{"title":"X","positionMs":99999999999}""", """{"title":"X","durationMs":"long"}""", """{"title":"X","repeat":"maybe"}""", """{"title":{"a":1}}""",
        )
        for (body in bad) assertEquals(body, 400, post("/now-playing", body).first)
        assertNull(spotify.playback.value.track)
        assertEquals(200, post("/now-playing", """{"title":"A\u0000\n\u202eB","playing":true}""").first)
        assertEquals("AB", spotify.playback.value.track!!.title)
    }

    private fun picture(size: Int): String {
        val out = ByteArrayOutputStream()
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    @Test fun `the PC's cover is used until Spotify has a better one`() = runBlocking {
        assertTrue("\"cover\":true" in pc("Song").second)
        assertEquals(400, post("/now-playing/cover", """{"title":"Song","artist":"A","image":"bm90IGEgcGljdHVyZQ=="}""").first)
        assertEquals(400, post("/now-playing/cover", """{"title":"Song","artist":"A","image":"%%%"}""").first)
        assertEquals(400, post("/now-playing/cover", """{"title":"Song","artist":"A","image":"${picture(2_000)}"}""").first)
        assertNull(spotify.playback.value.track!!.artUrl)

        assertEquals(200, post("/now-playing/cover", """{"title":"Other","artist":"A","image":"${picture(64)}"}""").first)
        assertNull(spotify.playback.value.track!!.artUrl)
        assertEquals(200, post("/now-playing/cover", """{"title":"Song","artist":"A","image":"${picture(64)}"}""").first)
        val url = spotify.playback.value.track!!.artUrl!!
        assertTrue(url.startsWith("file:") && File(Uri.decode(url.removePrefix("file://"))).let { it.parentFile!!.name == "covers" && it.length() > 0 })
        assertTrue("\"cover\":false" in pc("Song").second)
        assertEquals(url, spotify.playback.value.track!!.artUrl)

        on("GET me/player", player("t1", "Song"))
        live(8) { pc("Song", 2_000 + it * 1_000) }
        assertEquals("http://x/t1", spotify.playback.value.track!!.artUrl)
    }

    @Test fun `reads what the phone's own Spotify says`() = runBlocking {
        val song = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Song").putString(MediaMetadata.METADATA_KEY_ARTIST, "A, B")
            .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "spotify:track:t1").putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, "https://i.example/x")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, 200_000).build()
        val state = PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 5_000, 1f, 50).build()
        val report = PhoneSongs.reportOf(song, state)!!
        assertEquals(SongReport(SongSource.PHONE, "Song", "A, B", "", 200_000, 5_000, 50, true, uri = "spotify:track:t1", artUrl = "https://i.example/x"), report)
        assertNull(PhoneSongs.reportOf(MediaMetadata.Builder().build(), state))

        // It names the song itself, so only the like and the queue are left to ask. It stays valid without repeating itself.
        spotify.heard(report)
        live(60)
        assertEquals("t1", spotify.playback.value.track!!.id)
        assertEquals(SongSource.PHONE, spotify.songSource.value)
        assertEquals(1, count("GET me/library/contains"))
        assertTrue(count("GET me/player") <= 1)
        spotify.gone(SongSource.PHONE)
        assertEquals(SongSource.SPOTIFY, spotify.songSource.value)
    }

    @Test fun `without a login nothing is shown`() = runBlocking {
        prefs.clearTokens()
        spotify.connection.first { it != Connection.CONNECTED }
        assertEquals(200, pc("Song").first)
        assertNull(spotify.playback.value.track)
    }
}
