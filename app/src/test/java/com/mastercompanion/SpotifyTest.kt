package com.mastercompanion

import androidx.test.core.app.ApplicationProvider
import com.mastercompanion.data.Prefs
import com.mastercompanion.data.spotify.Connection
import com.mastercompanion.data.spotify.Part
import com.mastercompanion.data.spotify.RepeatMode
import com.mastercompanion.data.spotify.SpotifyApi
import com.mastercompanion.data.spotify.SpotifyAuth
import com.mastercompanion.data.spotify.SpotifyRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.OkHttpClient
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

/** Runs the real client against a fake Spotify. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SpotifyTest {
    private class Call(val method: String, val path: String, val body: String, val token: String?)

    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val calls = CopyOnWriteArrayList<Call>()
    private val answers = java.util.concurrent.ConcurrentHashMap<String, (Call) -> MockResponse>()
    private lateinit var prefs: Prefs
    private lateinit var auth: SpotifyAuth
    private lateinit var spotify: SpotifyRepository

    @Before fun setUp() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val call = Call(request.method!!, request.path!!, request.body.readUtf8(), request.getHeader("Authorization"))
                calls += call
                return answers["${call.method} ${call.path.substringBefore('?')}"]?.invoke(call) ?: MockResponse().setResponseCode(204)
            }
        }
        server.start()
        prefs = Prefs(ApplicationProvider.getApplicationContext(), scope)
        prefs.setSpotifyDeviceId("")
        prefs.setSpotifyClientId("")
        for (part in Part.entries) prefs.setSpotifyLimit(SpotifyAuth.DEFAULT_CLIENT_ID, part.name, 0)
        val http = OkHttpClient()
        auth = SpotifyAuth(prefs, http, scope).apply { tokenUrl = server.url("/token").toString() }
        prefs.saveTokens("good", "refresh", 3600, SpotifyAuth.SCOPES.joinToString(" "))
        auth.connection.first { it == Connection.CONNECTED }
        spotify = SpotifyRepository(SpotifyApi(http, auth, prefs).apply { baseUrl = server.url("/v1/").toString() }, auth, prefs, scope)
    }

    @After fun tearDown() { scope.cancel(); server.shutdown() }

    private fun on(route: String, json: String, code: Int = 200) { answers[route] = { MockResponse().setResponseCode(code).setBody(json) } }
    private fun sent(method: String, path: String) = calls.filter { it.method == method && it.path.substringBefore('?') == path }

    private val track = """{"id":"t1","uri":"spotify:track:t1","name":"Song","type":"track","duration_ms":200000,"artists":[{"name":"A"},{"name":"B"}],"album":{"name":"Album","images":[{"url":"http://x/s","width":64},{"url":"http://x/l","width":640}],"release_date":"1999-01-01"}}"""
    private fun player(playing: Boolean, item: String = track) =
        """{"is_playing":$playing,"progress_ms":50000,"shuffle_state":true,"repeat_state":"context","device":{"id":"d1","name":"PC","type":"Computer","is_active":true,"volume_percent":40},"context":{"type":"playlist","uri":"spotify:playlist:p1"},"item":$item}"""

    @Test fun `reads the player`() = runBlocking {
        on("GET /v1/me/player", player(true))
        on("GET /v1/playlists/p1", """{"name":"Mix"}""")
        on("GET /v1/me/library/contains", "[true]")
        on("GET /v1/me/player/queue", """{"queue":[$track]}""")
        spotify.refresh()
        val p = spotify.playback.value
        assertEquals("A, B", p.track!!.artist)
        assertEquals("http://x/l", p.track!!.artUrl)
        assertTrue(p.shuffle)
        assertEquals(RepeatMode.ALL, p.repeat)
        assertEquals("Mix", p.context!!.name)
        assertEquals(true, spotify.liked.value)
        assertEquals(1, spotify.queue.value.size)
    }

    @Test fun `play after pause sends a bare play with a real request body`() = runBlocking {
        on("GET /v1/me/player", player(false))
        spotify.refresh()
        assertTrue(spotify.togglePlay().isSuccess)
        val call = sent("PUT", "/v1/me/player/play").single()
        assertEquals("", call.body)
        assertTrue("device_id=d1" in call.path)
        assertTrue(spotify.playback.value.playing)
    }

    @Test fun `every control reaches the right endpoint`() = runBlocking {
        on("GET /v1/me/player", player(true))
        spotify.refresh()
        spotify.next(); spotify.seek(1000); spotify.previous(); spotify.toggleShuffle(); spotify.cycleRepeat(); spotify.pause()
        assertEquals(1, sent("POST", "/v1/me/player/next").size)
        assertTrue("position_ms=1000" in sent("PUT", "/v1/me/player/seek").first().path)
        assertEquals(1, sent("POST", "/v1/me/player/previous").size)
        assertTrue("state=false" in sent("PUT", "/v1/me/player/shuffle").single().path)
        assertTrue("state=track" in sent("PUT", "/v1/me/player/repeat").single().path)
        assertEquals(1, sent("PUT", "/v1/me/player/pause").size)
    }

    @Test fun `with nothing active it wakes the last device and keeps the playlist`() = runBlocking {
        on("GET /v1/me/player/recently-played", """{"items":[{"track":$track,"context":{"type":"playlist","uri":"spotify:playlist:p1"}}]}""")
        on("GET /v1/me/player/devices", """{"devices":[{"id":"tv","name":"TV","type":"TV"},{"id":"pc","name":"PC","type":"Computer"}]}""")
        answers["PUT /v1/me/player/play"] = {
            if ("device_id" in it.path) MockResponse().setResponseCode(204)
            else MockResponse().setResponseCode(404).setBody("""{"error":{"status":404,"message":"No active device","reason":"NO_ACTIVE_DEVICE"}}""")
        }
        prefs.setSpotifyDeviceId("pc")
        prefs.settings.first { it?.spotifyDeviceId == "pc" }
        spotify.refresh()
        assertFalse(spotify.playback.value.live)
        assertTrue(spotify.togglePlay().isSuccess)
        val last = sent("PUT", "/v1/me/player/play").last()
        assertTrue("device_id=pc" in last.path)
        assertTrue("\"context_uri\":\"spotify:playlist:p1\"" in last.body)
        assertTrue("\"uri\":\"spotify:track:t1\"" in last.body)
        assertFalse("null" in last.body)
    }

    @Test fun `says so when no device exists and undoes the button`() = runBlocking {
        on("GET /v1/me/player/recently-played", """{"items":[{"track":$track}]}""")
        on("GET /v1/me/player/devices", """{"devices":[]}""")
        on("PUT /v1/me/player/play", """{"error":{"status":404,"message":"x","reason":"NO_ACTIVE_DEVICE"}}""", 404)
        spotify.refresh()
        val result = spotify.togglePlay()
        assertTrue("isn't open on any device" in result.exceptionOrNull()!!.message!!)
        assertFalse(spotify.playback.value.playing)
    }

    @Test fun `local files and podcasts don't break it`() = runBlocking {
        on("GET /v1/me/player", player(true, """{"id":null,"uri":"spotify:local:x","name":"File","type":"track","duration_ms":1000,"artists":null,"album":{"name":null,"images":null,"release_date":null}}"""))
        spotify.refresh()
        assertEquals("File", spotify.playback.value.track!!.title)
        assertTrue(spotify.toggleLike().isFailure)
        on("GET /v1/me/player", player(true, """{"id":"e","uri":"spotify:episode:e","name":"Episode","type":"episode","duration_ms":1000,"show":{"name":"Show","images":[]}}"""))
        spotify.refresh()
        assertEquals("Show", spotify.playback.value.track!!.artist)
        assertTrue("episode" in sent("GET", "/v1/me/player").first().path)
    }

    @Test fun `likes with the new library and falls back to the old one`() = runBlocking {
        on("GET /v1/me/player", player(true))
        on("GET /v1/me/library/contains", "[false]")
        spotify.refresh()
        spotify.toggleLike()
        assertTrue("spotify%3Atrack%3At1" in sent("PUT", "/v1/me/library").single().path)
        assertEquals(true, spotify.liked.value)
        on("DELETE /v1/me/library", "{}", 404)
        spotify.toggleLike()
        assertTrue("ids=t1" in sent("DELETE", "/v1/me/tracks").single().path)
        assertEquals(false, spotify.liked.value)
    }

    @Test fun `parallel requests refresh the login once`() = runBlocking {
        answers["GET /v1/me/player/devices"] = {
            if (it.token == "Bearer new") MockResponse().setBody("""{"devices":[]}""") else MockResponse().setResponseCode(401)
        }
        on("POST /token", """{"access_token":"new","refresh_token":"refresh2","expires_in":3600}""")
        List(5) { async(Dispatchers.IO) { spotify.loadDevices() } }.awaitAll()
        assertEquals(1, sent("POST", "/token").size)
        assertEquals("refresh2", prefs.tokens.first()!!.refresh)
        assertTrue("playlist-read-private" in prefs.tokens.first()!!.scopes)
    }

    @Test fun `offline keeps the login, a revoked one asks to sign in again`() = runBlocking {
        prefs.saveTokens("old", "refresh", -10, null)
        on("POST /token", "busy", 503)
        spotify.refresh()
        assertEquals("refresh", prefs.tokens.first()!!.refresh)
        on("POST /token", """{"error":"invalid_grant"}""", 400)
        spotify.refresh()
        assertNull(prefs.tokens.first())
        assertEquals(Connection.EXPIRED, auth.connection.first { it != Connection.CONNECTED })
    }

    @Test fun `stops asking while rate limited`() = runBlocking {
        answers["GET /v1/me/player"] = { MockResponse().setResponseCode(429).setHeader("Retry-After", "30") }
        spotify.refresh()
        val before = calls.size
        spotify.refresh()
        assertEquals(before, calls.size)
        assertTrue(spotify.pausedUntil.value > System.currentTimeMillis() + 20_000)
        // Restarting the app must not ask again either.
        val restarted = SpotifyRepository(SpotifyApi(OkHttpClient(), auth, prefs).apply { baseUrl = server.url("/v1/").toString() }, auth, prefs, scope)
        restarted.refresh()
        assertEquals(before, calls.size)
        // The limit belongs to the client ID.
        prefs.setSpotifyClientId("mine")
        prefs.settings.first { it?.spotifyClientId == "mine" }
        restarted.refresh()
        assertTrue(calls.size > before)
    }

    @Test fun `a used-up quota only stops what it is for`() = runBlocking {
        on("GET /v1/me/player", player(true))
        answers["GET /v1/me/library/contains"] = {
            MockResponse().setResponseCode(429).setHeader("Retry-After", "79200").setBody("""{"error":{"status":429,"message":"Too many requests","reason":"QUOTA_EXCEEDED"}}""")
        }
        repeat(3) { spotify.refresh() }
        assertEquals(3, sent("GET", "/v1/me/player").size)
        assertEquals(1, sent("GET", "/v1/me/library/contains").size)
        assertEquals(0, spotify.pausedUntil.value)
        assertEquals("Song", spotify.playback.value.track!!.title)
        assertEquals(setOf(Part.LIKES), spotify.limits.first().keys)
        assertTrue(spotify.pause().isSuccess)
    }

    @Test fun `a long limit without a reason doesn't stop the player either`() = runBlocking {
        on("GET /v1/me/player", player(true))
        answers["GET /v1/me/player/queue"] = { MockResponse().setResponseCode(429).setHeader("Retry-After", "79200") }
        repeat(2) { spotify.refresh() }
        assertEquals(2, sent("GET", "/v1/me/player").size)
        assertEquals(1, sent("GET", "/v1/me/player/queue").size)
    }

    @Test fun `a burst limit pauses everything`() = runBlocking {
        on("GET /v1/me/player", player(true))
        answers["GET /v1/playlists/p1"] = { MockResponse().setResponseCode(429).setHeader("Retry-After", "20") }
        spotify.refresh()
        val before = calls.size
        spotify.refresh(); spotify.loadDevices(); spotify.pause()
        assertEquals(before, calls.size)
        assertEquals(Part.entries.toSet(), spotify.limits.first().keys)
    }

    @Test fun `the web remote doesn't add requests`() = runBlocking {
        on("GET /v1/me/player", player(true))
        repeat(5) { spotify.refreshIfDue() }
        assertEquals(1, sent("GET", "/v1/me/player").size)
    }

    @Test fun `the next song uses the known queue`() = runBlocking {
        fun song(n: Int) = track.replace("t1", "t$n")
        on("GET /v1/me/player", player(true))
        on("GET /v1/me/player/queue", """{"queue":[${song(2)},${song(3)},${song(4)}]}""")
        spotify.refresh()
        on("GET /v1/me/player", player(true, song(2)))
        spotify.refresh()
        assertEquals(1, sent("GET", "/v1/me/player/queue").size)
        assertEquals(listOf("t3", "t4"), spotify.queue.value.map { it.id })
        on("GET /v1/me/player", player(true, song(9)))
        repeat(2) { spotify.refresh() }
        assertEquals(2, sent("GET", "/v1/me/player/queue").size)
    }

    @Test fun `skipping quickly shows every song but asks for the rest only once`() = runBlocking {
        on("GET /v1/me/library/contains", "[true]")
        on("GET /v1/me/player", player(true))
        spotify.refresh()
        assertEquals(4_000L, spotify.pollDelay())
        for (n in 5..9) {
            on("GET /v1/me/player", player(true, track.replace("t1", "t$n")))
            spotify.refresh()
            assertEquals("t$n", spotify.playback.value.track!!.id)
            assertNull(spotify.liked.value)
        }
        assertEquals(1, sent("GET", "/v1/me/library/contains").size)
        spotify.refresh()
        assertEquals(2, sent("GET", "/v1/me/library/contains").size)
        assertEquals(true, spotify.liked.value)
    }

    @Test fun `pressing next twice shows the song after next`() = runBlocking {
        on("GET /v1/me/player", player(true))
        on("GET /v1/me/player/queue", """{"queue":[${track.replace("t1", "t2")},${track.replace("t1", "t3")},${track.replace("t1", "t4")}]}""")
        spotify.refresh()
        spotify.next(); spotify.next()
        assertEquals("t3", spotify.playback.value.track!!.id)
        assertEquals(listOf("t4"), spotify.queue.value.map { it.id })
    }

    @Test fun `refused extras are not repeated on every poll`() = runBlocking {
        on("GET /v1/me/player", player(true))
        on("GET /v1/me/player/queue", "{}", 403)
        on("GET /v1/me/library/contains", "{}", 403)
        on("GET /v1/playlists/p1", "{}", 404)
        spotify.refresh()
        val before = calls.size
        repeat(3) { spotify.refresh() }
        assertEquals(before + 3, calls.size)
        answers.remove("GET /v1/me/player")
        on("GET /v1/me/player/recently-played", "{}", 403)
        repeat(3) { spotify.refresh() }
        assertEquals(1, sent("GET", "/v1/me/player/recently-played").size)
    }

    @Test fun `playlists, liked songs, queue and transfer`() = runBlocking {
        on("GET /v1/me/player", player(true))
        on("GET /v1/me/player/queue", """{"queue":[$track,${track.replace("t1", "t2")}]}""")
        on("GET /v1/me/playlists", """{"items":[null,{"uri":"spotify:playlist:p1","name":"Mix","images":null,"owner":{"display_name":"Me"}}]}""")
        on("GET /v1/me", """{"id":"me"}""")
        spotify.refresh()
        spotify.loadPlaylists()
        assertEquals(listOf("Mix"), spotify.playlists.value!!.map { it.name })
        spotify.playPlaylist("spotify:playlist:p1")
        spotify.playLikedSongs()
        assertTrue("spotify:user:me:collection" in sent("PUT", "/v1/me/player/play").last().body)
        // A song queued by hand isn't in the playlist: fall back to the queue itself.
        answers["PUT /v1/me/player/play"] = { MockResponse().setResponseCode(if ("context_uri" in it.body) 403 else 204) }
        assertTrue(spotify.playFromQueue(spotify.queue.value[1]).isSuccess)
        assertTrue("\"uris\":[\"spotify:track:t2\"]" in sent("PUT", "/v1/me/player/play").last().body)
        spotify.transferTo("d2")
        assertEquals("""{"device_ids":["d2"],"play":true}""", sent("PUT", "/v1/me/player").single().body)
    }
}
