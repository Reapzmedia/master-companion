package com.mastercompanion.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mastercompanion.data.Settings
import com.mastercompanion.data.WakeRole
import com.mastercompanion.data.battery.Battery
import com.mastercompanion.data.battery.BatterySample
import com.mastercompanion.data.battery.LimiterState
import com.mastercompanion.data.calendar.CalendarEvent
import com.mastercompanion.data.lyrics.LyricsSource
import com.mastercompanion.data.lyrics.LyricsState
import com.mastercompanion.data.pc.FoundPc
import com.mastercompanion.data.pc.WakeState
import com.mastercompanion.data.spotify.Connection
import com.mastercompanion.data.spotify.Device
import com.mastercompanion.data.spotify.Part
import com.mastercompanion.data.spotify.Playback
import com.mastercompanion.data.spotify.PlaylistItem
import com.mastercompanion.data.spotify.SongSource
import com.mastercompanion.data.spotify.SpotifyUsage
import com.mastercompanion.data.spotify.Track
import com.mastercompanion.data.update.UpdateState

/**
 * Everything the screens show. Each field is its own snapshot state, so a battery reading every two
 * seconds redraws one number, not the whole screen.
 */
@Stable
class AppState {
    var settings by mutableStateOf(Settings())
    var battery by mutableStateOf(Battery())
    var history by mutableStateOf<List<BatterySample>>(emptyList())
    var limiter by mutableStateOf(LimiterState.OFF)
    var event by mutableStateOf<CalendarEvent?>(null)
    var calendarAllowed by mutableStateOf(false)

    var connection by mutableStateOf(Connection.LOADING)
    var playback by mutableStateOf(Playback())
    var liked by mutableStateOf<Boolean?>(null)
    var devices by mutableStateOf<List<Device>>(emptyList())
    var queue by mutableStateOf<List<Track>>(emptyList())
    var playlists by mutableStateOf<List<PlaylistItem>?>(null)
    var offline by mutableStateOf(false)
    /** Spotify's rate limit ends then, 0 when there is none. */
    var spotifyPausedUntil by mutableStateOf(0L)
    var spotifyLimits by mutableStateOf<Map<Part, Long>>(emptyMap())
    var spotifyUsage by mutableStateOf(SpotifyUsage())
    /** Who the song on screen comes from. */
    var songSource by mutableStateOf(SongSource.SPOTIFY)
    /** Whether Android lets the app see what Spotify on this phone plays. */
    var phoneSongsAllowed by mutableStateOf(false)
    var lyrics by mutableStateOf<LyricsState>(LyricsState.Loading)
    /** The source picked for this song, null for the best match. */
    var lyricsSource by mutableStateOf<LyricsSource?>(null)
    /** Correction for songs whose lyrics run early or late. Reset for each song. */
    var lyricsOffset by mutableStateOf(0)
    /** Goes up on each hardware volume key press, so the volume bar shows even at 0% and 100%. */
    var volumeKeyPresses by mutableStateOf(0)

    var wake by mutableStateOf<WakeState>(WakeState.Idle)
    var pcUp by mutableStateOf<Boolean?>(null)
    var hubOnline by mutableStateOf(false)
    /** Null when no scan was started yet. */
    var found by mutableStateOf<List<FoundPc>?>(null)
    var scanning by mutableStateOf(false)

    var bridgeRunning by mutableStateOf(false)
    var address by mutableStateOf<String?>(null)
    var update by mutableStateOf<UpdateState>(UpdateState.Idle)
    var batteryExempt by mutableStateOf(true)
    var notificationsAllowed by mutableStateOf(true)
    var canOpenOnDock by mutableStateOf(true)
}

/** Everything the screens can do. The defaults do nothing, for tests. */
interface AppActions {
    fun togglePlay() {}
    fun next() {}
    fun previous() {}
    fun seek(ms: Long) {}
    fun toggleShuffle() {}
    fun cycleRepeat() {}
    fun toggleLike() {}
    fun setVolume(percent: Int) {}
    fun openQueue() {}
    fun openDevices() {}
    fun openLibrary() {}
    fun playFromQueue(track: Track) {}
    fun playPlaylist(uri: String) {}
    fun playLikedSongs() {}
    fun transferTo(device: Device) {}
    fun connectSpotify() {}
    fun checkSpotify() {}
    fun disconnectSpotify() {}
    fun openSpotify() {}
    fun setMusicView(index: Int) {}
    fun setDialPlayer(on: Boolean) {}
    fun setDialCase(index: Int) {}
    fun setDialNight(on: Boolean) {}
    /** The dial player shows lyrics on its own screen, whatever the normal music view is. */
    fun showLyrics(on: Boolean) {}
    fun setLyricsStyle(index: Int) {}
    fun setLyricsSize(size: Int) {}
    fun nudgeLyrics(ms: Int) {}
    fun setLyricsSource(source: LyricsSource?) {}
    fun setSpotifyClientId(id: String) {}
    fun setPhoneSongs(on: Boolean) {}
    fun allowPhoneSongs() {}

    fun wakePc() {}
    fun scanForPc() {}
    fun savePc(name: String, mac: String, ip: String): Boolean = true
    fun setWakeRole(role: WakeRole) {}
    fun newPairing(server: String) {}
    fun acceptPairing(code: String): Boolean = true
    fun scanPairing() {}

    fun setUse24Hour(on: Boolean) {}
    fun setTheme(id: String) {}
    fun setClockStyle(index: Int) {}
    fun setFadeControls(on: Boolean) {}
    fun setPixelShift(on: Boolean) {}
    fun setShowCalendar(on: Boolean) {}
    fun setLaunchOnCharge(on: Boolean) {}
    fun allowOpeningOnDock() {}
    fun setRunInBackground(on: Boolean) {}
    fun setStartWithPhone(on: Boolean) {}
    fun closeApp() {}
    fun openNotificationSettings() {}
    fun setChargeLimit(on: Boolean) {}
    fun setChargeThresholds(stop: Int, resume: Int) {}
    fun retryRoot() {}
    fun setBridgeEnabled(on: Boolean) {}
    fun newBridgeToken() {}
    fun copy(label: String, text: String) {}
    fun setAutoCheckUpdates(on: Boolean) {}
    fun checkForUpdate() {}
    fun installUpdate() {}
    fun askBatteryExemption() {}
    fun openHuaweiLaunchSettings() {}
}

object NoActions : AppActions
