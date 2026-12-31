package com.mastercompanion

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.ImageLoader
import coil.decode.DataSource
import coil.request.SuccessResult
import com.github.takahirom.roborazzi.captureRoboImage
import com.mastercompanion.data.Settings
import com.mastercompanion.data.WakeRole
import com.mastercompanion.data.battery.Battery
import com.mastercompanion.data.battery.BatterySample
import com.mastercompanion.data.battery.LimiterState
import com.mastercompanion.data.battery.PowerSource
import com.mastercompanion.data.battery.PowerState
import com.mastercompanion.data.calendar.CalendarEvent
import com.mastercompanion.data.lyrics.LyricLine
import com.mastercompanion.data.lyrics.Lyrics
import com.mastercompanion.data.lyrics.LyricsSource
import com.mastercompanion.data.lyrics.LyricsState
import com.mastercompanion.data.pc.WakeState
import com.mastercompanion.data.spotify.Connection
import com.mastercompanion.data.spotify.Device
import com.mastercompanion.data.spotify.PlayContext
import com.mastercompanion.data.spotify.Part
import com.mastercompanion.data.spotify.Playback
import com.mastercompanion.data.spotify.PlaylistItem
import com.mastercompanion.data.spotify.RepeatMode
import com.mastercompanion.data.spotify.SongSource
import com.mastercompanion.data.spotify.SpotifyUsage
import com.mastercompanion.data.spotify.Track
import com.mastercompanion.server.Page
import com.mastercompanion.ui.AppRoot
import com.mastercompanion.ui.AppState
import com.mastercompanion.ui.NoActions
import com.mastercompanion.ui.StartAt
import com.mastercompanion.ui.dial.DialView
import com.mastercompanion.ui.music.MusicPanel
import com.mastercompanion.ui.settings.Section
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders each screen at the P20 Lite's size on Android 9. Images land in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class)
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val time = LocalDateTime.of(2026, 3, 18, 21, 48, 24)

    @Before fun fakeCovers() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        Coil.setImageLoader(ImageLoader.Builder(context).components {
            add(coil.intercept.Interceptor { chain ->
                val seed = chain.request.data.toString().hashCode()
                val bitmap = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
                val hue = Math.floorMod(seed, 360).toFloat()
                val colors = intArrayOf(android.graphics.Color.HSVToColor(floatArrayOf(hue, .8f, .9f)), android.graphics.Color.HSVToColor(floatArrayOf((hue + 50) % 360, .7f, .3f)))
                Canvas(bitmap).apply {
                    drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 300f, 300f, colors, null, Shader.TileMode.CLAMP) })
                    drawCircle(200f, 110f, 60f, Paint().apply { color = 0xFFF5E6C8.toInt(); isAntiAlias = true })
                }
                SuccessResult(BitmapDrawable(context.resources, bitmap), chain.request, DataSource.MEMORY_CACHE)
            })
        }.build())
    }

    private fun track(n: Int, title: String, artist: String) = Track("spotify:track:$n", "$n", title, artist, "Album", "art$n", "art$n", 234_000)

    private fun sample() = AppState().apply {
        settings = Settings(pcName = "Workstation", pcMac = "A1:B2:C3:D4:E5:F6", pcIp = "192.168.1.20", bridgeToken = "5b0f3c9d11aa47e2b6c0d8e4f7a19c35", chargeLimitEnabled = true, pixelShift = false)
        battery = Battery(72, PowerState.CHARGING, PowerSource.AC, 4.21f, 1.42f, 33.5f, "Good", "Li-poly")
        val now = android.os.SystemClock.elapsedRealtime()
        history = (0..180).map { BatterySample(now - (180 - it) * 90_000L, if (it < 90) 80 - it / 4 else 58 + (it - 90) / 6, 5f) }
        limiter = LimiterState.READY
        event = CalendarEvent("Design review with the team", time.plusMinutes(42).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), 0, false, "")
        calendarAllowed = true
        connection = Connection.CONNECTED
        playback = Playback(
            track(1, "Everything in Its Right Place", "Radiohead"), false, 92_000, now, true, RepeatMode.ALL,
            Device("d", "Workstation", "Computer", true, 64, true), PlayContext("x", "playlist", "Late night coding"), true,
        )
        liked = true
        queue = listOf(track(2, "Teardrop", "Massive Attack"), track(3, "Roads", "Portishead"), track(4, "A Really Long Song Title That Will Not Fit on One Line", "Several Artists, Another One, And More"), track(5, "Xtal", "Aphex Twin"), track(6, "Avril 14th", "Aphex Twin"))
        devices = listOf(Device("d", "Workstation", "Computer", true, 64, true), Device("e", "Living room", "Speaker", false, 30, true), Device("f", "P20 lite", "Smartphone", false, 30, true))
        playlists = listOf(PlaylistItem("a", "Late night coding", "Sam", "p1"), PlaylistItem("b", "Focus", "Sam", "p2"), PlaylistItem("c", "Sunday morning", "", "p3"))
        lyrics = LyricsState.Found(Lyrics((0..30).map { LyricLine(it * 8_000L, listOf("The street lights hum a quiet song", "I count the windows one by one", "", "And nobody is keeping time", "We leave before the night is done")[it % 5]) }, true), LyricsSource.LRCLIB)
        pcUp = false
        bridgeRunning = true
        hubOnline = true
        address = "192.168.1.42"
    }

    private fun shot(name: String, start: StartAt, change: AppState.() -> Unit = {}) {
        val state = sample().apply(change)
        rule.setContent { AppRoot(state, NoActions, start = start) }
        repeat(12) { rule.waitForIdle(); Thread.sleep(25) } // Covers arrive from a background thread.
        rule.onRoot().captureRoboImage("build/screens/$name.png")
    }

    private fun clock(style: Int, quiet: Boolean) = shot("home_clock$style${if (quiet) "_quiet" else ""}", StartAt(time = time, quiet = quiet)) { settings = settings.copy(clockStyle = style) }
    @Test fun home() = clock(0, false)
    @Test fun homeQuiet() = clock(0, true)
    @Test fun homeAnalog() = clock(1, false)
    @Test fun homeFlip() = clock(2, false)
    @Test fun homeWords() = clock(3, false)
    @Test fun homeThin() = clock(4, true)
    @Test fun homeStacked() = clock(5, true)
    @Test fun homeOrbit() = clock(6, true)
    @Test fun homeDots() = clock(7, true)
    @Test fun homeRings() = clock(8, true)
    @Test fun homeDotsDetails() = clock(7, false)
    @Test fun homeEmpty() = shot("home_empty", StartAt(time = time)) {
        settings = Settings(pixelShift = false); playback = Playback(); event = null; battery = Battery()
    }
    @Test fun homeFailed() = shot("home_failed", StartAt(time = time)) { wake = WakeState.Failed("Nothing at home answered. Is the home phone on, online and set as the hub?") }

    private fun theme(id: String, page: Page, view: Int = 0) = shot("theme_${id}_${page.name.lowercase()}", StartAt(page, time)) { settings = settings.copy(theme = id, musicView = view) }
    @Test fun daylightHome() = theme("daylight", Page.HOME)
    @Test fun daylightMusic() = theme("daylight", Page.MUSIC)
    @Test fun daylightPower() = theme("daylight", Page.POWER)
    @Test fun elegantHome() = theme("elegant", Page.HOME)
    @Test fun elegantMusic() = theme("elegant", Page.MUSIC)
    @Test fun elegantPower() = theme("elegant", Page.POWER)
    @Test fun minimalHome() = theme("minimal", Page.HOME)
    @Test fun minimalMusic() = theme("minimal", Page.MUSIC)
    @Test fun minimalPower() = theme("minimal", Page.POWER)
    @Test fun radioHome() = theme("radio", Page.HOME)
    @Test fun radioMusic() = theme("radio", Page.MUSIC, 1)
    @Test fun radioPower() = theme("radio", Page.POWER)
    @Test fun duskHome() = theme("dusk", Page.HOME)
    @Test fun duskMusic() = theme("dusk", Page.MUSIC)
    @Test fun duskPower() = theme("dusk", Page.POWER)
    @Test fun settingsTheme() = shot("settings_theme", StartAt(Page.SETTINGS, time, section = Section.THEME))
    @Config(qualifiers = "w360dp-h760dp-port-xxhdpi") @Test fun portraitThemes() = shot("portrait_themes", StartAt(Page.SETTINGS, time)) { settings = settings.copy(theme = "elegant") }

    private fun music(view: Int, panel: MusicPanel = MusicPanel.NONE) = shot("music_$view${if (panel == MusicPanel.NONE) "" else "_" + panel.name.lowercase()}", StartAt(Page.MUSIC, time, panel = panel)) { settings = settings.copy(musicView = view) }
    @Test fun player() = music(0)
    @Test fun vinyl() = music(1)
    @Test fun lyrics() = music(2)
    @Test fun musicClock() = music(3)
    @Test fun artwork() = music(4)
    @Test fun queue() = music(0, MusicPanel.QUEUE)
    @Test fun devices() = music(0, MusicPanel.DEVICES)
    @Test fun library() = music(0, MusicPanel.LIBRARY)
    @Test fun views() = music(0, MusicPanel.VIEWS)
    private fun lyrics(style: Int, quiet: Boolean = true) = shot("lyrics_$style${if (quiet) "_quiet" else ""}", StartAt(Page.MUSIC, time, quiet)) { settings = settings.copy(musicView = 2, lyricsStyle = style) }
    @Test fun lyricsSideQuiet() = lyrics(0)
    @Test fun lyricsFlow() = lyrics(1)
    @Test fun lyricsFlowControls() = lyrics(1, false)
    @Test fun lyricsSpotlight() = lyrics(2)
    @Test fun lyricsKaraoke() = lyrics(3)
    @Test fun lyricsPoster() = lyrics(4)
    @Test fun lyricsPanel() = shot("lyrics_panel", StartAt(Page.MUSIC, time, panel = MusicPanel.VIEWS)) { settings = settings.copy(musicView = 2) }
    @Test fun lyricsSources() = shot("lyrics_sources", StartAt(Page.MUSIC, time, panel = MusicPanel.LYRICS_SOURCE)) { settings = settings.copy(musicView = 2); lyricsSource = LyricsSource.LYRICS_OVH }
    @Test fun lyricsNone() = shot("lyrics_none", StartAt(Page.MUSIC, time)) { settings = settings.copy(musicView = 2); lyrics = LyricsState.None(setOf(LyricsSource.LYRICS_OVH)) }
    @Test fun lyricsPlain() = shot("lyrics_plain", StartAt(Page.MUSIC, time)) {
        settings = settings.copy(musicView = 2); lyrics = LyricsState.Found(Lyrics(listOf("First line", "Second line", "", "Last line").map { LyricLine(0, it) }, false), LyricsSource.LYRICS_OVH)
    }
    @Test fun playerQuiet() = shot("music_0_quiet", StartAt(Page.MUSIC, time, quiet = true))
    @Test fun artworkQuiet() = shot("music_4_quiet", StartAt(Page.MUSIC, time, quiet = true)) { settings = settings.copy(musicView = 4) }
    @Test fun paused() = shot("music_paused", StartAt(Page.MUSIC, time)) { playback = Playback(); spotifyPausedUntil = System.currentTimeMillis() + 36_000_000 }
    @Test fun connect() = shot("music_connect", StartAt(Page.MUSIC, time)) { connection = Connection.DISCONNECTED }
    @Test fun nothing() = shot("music_nothing", StartAt(Page.MUSIC, time)) { playback = Playback() }

    private fun dial(name: String, page: Page, view: DialView = DialView.SONG, change: Settings.() -> Settings = { this }) =
        shot("dial_$name", StartAt(page, time, dial = view)) { settings = settings.copy(dialPlayer = true).change() }
    @Test fun dialHome() = dial("home", Page.HOME)
    @Test fun dialMusic() = dial("music", Page.MUSIC)
    @Test fun dialLyrics() = dial("lyrics", Page.MUSIC, DialView.LYRICS)
    @Test fun dialMenu() = dial("menu", Page.HOME, DialView.MENU)
    @Test fun dialQueue() = dial("queue", Page.MUSIC, DialView.QUEUE) { copy(dialCase = 1) }
    @Test fun dialNight() = dial("night", Page.HOME) { copy(dialNight = true) }
    @Test fun dialNothing() = shot("dial_nothing", StartAt(Page.MUSIC, time)) { settings = settings.copy(dialPlayer = true); connection = Connection.DISCONNECTED }
    @Config(qualifiers = "w360dp-h760dp-port-xxhdpi") @Test fun dialPortraitHome() = dial("portrait_home", Page.HOME)
    @Config(qualifiers = "w360dp-h760dp-port-xxhdpi") @Test fun dialPortraitMusic() = dial("portrait_music", Page.MUSIC)
    @Config(qualifiers = "w411dp-h891dp-port-xxhdpi") @Test fun dialPortraitTall() = dial("portrait_tall", Page.MUSIC) { copy(dialCase = 1) }

    @Test fun power() = shot("power", StartAt(Page.POWER, time))
    @Test fun powerNoRoot() = shot("power_noroot", StartAt(Page.POWER, time)) { limiter = LimiterState.NEEDS_ROOT; battery = battery.copy(amps = null) }
    @Config(qualifiers = "w1000dp-h900dp-land-hdpi") @Test fun settingsBackground() = shot("settings_background", StartAt(Page.SETTINGS, time, section = Section.BACKGROUND)) { settings = settings.copy(wakeRole = WakeRole.HUB) }
    @Config(qualifiers = "w1000dp-h900dp-land-hdpi") @Test fun settingsBackgroundOff() = shot("settings_background_off", StartAt(Page.SETTINGS, time, section = Section.BACKGROUND)) {
        settings = settings.copy(wakeRole = WakeRole.HUB, runInBackground = false); limiter = LimiterState.HOLDING; notificationsAllowed = false
    }
    @Test fun settingsBackgroundP20() = shot("settings_background_p20", StartAt(Page.SETTINGS, time, section = Section.BACKGROUND)) { settings = settings.copy(startWithPhone = false) }
    @Test fun settingsDockBackgroundOff() = shot("settings_dock_background_off", StartAt(Page.SETTINGS, time, section = Section.DOCK)) { settings = settings.copy(runInBackground = false) }
    @Test fun settingsDisplay() = shot("settings_display", StartAt(Page.SETTINGS, time, section = Section.DISPLAY))
    @Test fun settingsPc() = shot("settings_pc", StartAt(Page.SETTINGS, time, section = Section.PC))
    @Test fun settingsMusicLimited() = shot("settings_music_limited", StartAt(Page.SETTINGS, time, section = Section.MUSIC)) {
        spotifyLimits = mapOf(Part.LIKES to System.currentTimeMillis() + 36_000_000); spotifyUsage = SpotifyUsage(System.currentTimeMillis(), 214)
    }
    @Config(qualifiers = "w1000dp-h900dp-land-hdpi") @Test fun settingsMusicFromPc() = shot("settings_music_pc", StartAt(Page.SETTINGS, time, section = Section.MUSIC)) {
        spotifyLimits = mapOf(Part.PLAYER to System.currentTimeMillis() + 36_000_000); spotifyUsage = SpotifyUsage(System.currentTimeMillis(), 31); songSource = SongSource.PC
    }
    @Config(qualifiers = "w1000dp-h900dp-land-hdpi") @Test fun settingsMusicPhone() = shot("settings_music_phone", StartAt(Page.SETTINGS, time, section = Section.MUSIC)) { settings = settings.copy(phoneSongs = true) }
    @Test fun settingsPad() = shot("settings_pad", StartAt(Page.SETTINGS, time, section = Section.PAD))
    @Test fun settingsLight() = shot("settings_light", StartAt(Page.SETTINGS, time, section = Section.ABOUT)) { settings = settings.copy(theme = "daylight") }

    @Config(qualifiers = "w360dp-h760dp-port-xxhdpi") @Test fun portraitHome() = shot("portrait_home", StartAt(time = time))
    @Config(qualifiers = "w360dp-h760dp-port-xxhdpi") @Test fun portraitPlayer() = shot("portrait_player", StartAt(Page.MUSIC, time))
    @Config(qualifiers = "w360dp-h760dp-port-xxhdpi") @Test fun portraitLyrics() = shot("portrait_lyrics", StartAt(Page.MUSIC, time)) { settings = settings.copy(musicView = 2) }
    @Config(qualifiers = "w360dp-h760dp-port-xxhdpi") @Test fun portraitQueue() = shot("portrait_queue", StartAt(Page.MUSIC, time, panel = MusicPanel.QUEUE))
    @Config(qualifiers = "w360dp-h760dp-port-xxhdpi") @Test fun portraitPower() = shot("portrait_power", StartAt(Page.POWER, time))
    @Config(qualifiers = "w360dp-h2600dp-port-hdpi") @Test fun portraitSettings() = shot("portrait_settings", StartAt(Page.SETTINGS, time)) { settings = settings.copy(wakeRole = WakeRole.HUB, relayKey = "0".repeat(48)) }
}
