package com.mastercompanion.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as SystemSettings
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastercompanion.data.Prefs
import com.mastercompanion.data.WakeRole
import com.mastercompanion.data.battery.BatteryMonitor
import com.mastercompanion.data.battery.ChargeLimiter
import com.mastercompanion.data.battery.RootShell
import com.mastercompanion.data.battery.RootState
import com.mastercompanion.data.calendar.CalendarRepository
import com.mastercompanion.data.lyrics.LyricsRepository
import com.mastercompanion.data.lyrics.LyricsSource
import com.mastercompanion.data.lyrics.LyricsState
import com.mastercompanion.data.pc.Pairing
import com.mastercompanion.data.pc.PcRepository
import com.mastercompanion.data.pc.WakeState
import com.mastercompanion.data.pc.WolSender
import com.mastercompanion.data.pc.localNetworks
import com.mastercompanion.data.spotify.Device
import com.mastercompanion.data.spotify.SpotifyAuth
import com.mastercompanion.data.spotify.SpotifyRepository
import com.mastercompanion.data.spotify.Track
import com.mastercompanion.data.update.UpdateRepository
import com.mastercompanion.server.Bridge
import com.mastercompanion.server.Commands
import com.mastercompanion.server.Page
import com.mastercompanion.service.CompanionService
import com.mastercompanion.service.PhoneSongs
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class AppViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: Prefs,
    private val spotify: SpotifyRepository,
    private val auth: SpotifyAuth,
    private val lyrics: LyricsRepository,
    private val pc: PcRepository,
    private val monitor: BatteryMonitor,
    private val limiter: ChargeLimiter,
    private val calendar: CalendarRepository,
    private val updates: UpdateRepository,
    private val root: RootShell,
    private val commands: Commands,
    private val phoneSongs: PhoneSongs,
    bridge: Bridge,
) : ViewModel(), AppActions {
    val state = AppState()

    private val notices = MutableSharedFlow<String>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: Flow<String> = merge(notices, spotify.messages)
    val pages: Flow<Page> = commands.pages
    val brightness = commands.brightness
    /** False until the settings are read, so the first frame never flashes the wrong theme. */
    val ready = MutableStateFlow(false)

    /** Things only an activity can do. */
    sealed interface Request { data object SpotifyLogin : Request; data object ScanCode : Request; data object Calendar : Request }
    val requests = MutableSharedFlow<Request>(extraBufferCapacity = 2, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val calendarAllowed = MutableStateFlow(false)
    private val dialLyrics = MutableStateFlow(false)
    private var scanJob: Job? = null
    /** Goes up when another lyrics source is picked. */
    private val lyricsPicks = MutableStateFlow(0)

    init {
        prefs.settings.filterNotNull().into { state.settings = it; ready.value = true }
        monitor.battery.into { state.battery = it }
        monitor.history.into { state.history = it }
        limiter.state.into { state.limiter = it }
        spotify.connection.into { state.connection = it }
        spotify.playback.into { state.playback = it }
        spotify.liked.into { state.liked = it }
        spotify.devices.into { state.devices = it }
        spotify.queue.into { state.queue = it }
        spotify.playlists.into { state.playlists = it }
        spotify.offline.into { state.offline = it }
        spotify.pausedUntil.into { state.spotifyPausedUntil = it }
        spotify.limits.into { state.spotifyLimits = it }
        spotify.usage.into { state.spotifyUsage = it }
        spotify.songSource.into { state.songSource = it }
        pc.wake.into { state.wake = it; if (it is WakeState.Failed) notices.tryEmit(it.reason) }
        pc.pcUp.into { state.pcUp = it }
        pc.hubOnline.into { state.hubOnline = it }
        bridge.running.into { state.bridgeRunning = it }
        updates.state.into { state.update = it }
        viewModelScope.launch {
            // Not behind a hidden screen: it reads the calendar every minute.
            val wanted = combine(calendarAllowed, prefs.settings.filterNotNull().map { it.showCalendar }.distinctUntilChanged()) { a, s -> a && s }
            combine(wanted, spotify.visible, ::Pair).collectLatest { (on, visible) ->
                if (!on) state.event = null else if (visible) calendar.nextEvent().collect { e -> state.event = e }
            }
        }
        viewModelScope.launch {
            // Fetched only while the lyrics are on screen.
            var shownFor: Pair<String, LyricsSource?>? = null
            combine(
                // The PC names a song before Spotify adds its ID, cover and exact length. Only the ID opens another source.
                spotify.playback.map { it.track }.distinctUntilChanged { a, b -> a?.title == b?.title && a?.artist == b?.artist && a?.id == b?.id },
                combine(prefs.settings.filterNotNull(), dialLyrics, spotify.visible) { s, dial, visible -> visible && if (s.dialPlayer) dial else s.musicView == 2 }.distinctUntilChanged(),
                lyricsPicks, ::Triple,
            ).collectLatest { (track, showing, _) ->
                if (!showing || track == null) return@collectLatest
                val song = LyricsRepository.songKey(track)
                // At once, so the old words don't jump to the new song's position first.
                if (shownFor?.first != song) state.lyrics = LyricsState.Loading
                val source = prefs.lyricsSource(song)?.let { name -> LyricsSource.entries.firstOrNull { it.name == name } }
                state.lyricsSource = source
                if (shownFor?.first != song) state.lyricsOffset = 0
                if (shownFor != song to source) state.lyrics = LyricsState.Loading
                shownFor = song to source
                while (true) {
                    if (track.isEpisode) state.lyrics = LyricsState.None() else lyrics.lookup(track, source).collect { state.lyrics = it }
                    val now = state.lyrics
                    // A source that is down may come back, but it isn't worth asking often.
                    if (now == LyricsState.Offline) delay(20_000) else if (now is LyricsState.None && now.unreachable.isNotEmpty()) delay(300_000) else break
                }
            }
        }
        viewModelScope.launch { if (prefs.current().autoCheckUpdates) updates.check(quiet = true) }
    }

    private fun <T> Flow<T>.into(set: (T) -> Unit) = viewModelScope.launch { collect { set(it) } }
    private fun act(block: suspend CoroutineScope.() -> Unit) { viewModelScope.launch(block = block) }

    /** Called each time the app comes to the front: these can change in the system settings. */
    fun onVisible(visible: Boolean) {
        spotify.visible.value = visible
        pc.visible.value = visible
        monitor.visible.value = visible
        if (!visible) return
        phoneSongs.recheck()
        state.phoneSongsAllowed = phoneSongs.isAllowed()
        calendarAllowed.value = calendar.hasPermission()
        state.calendarAllowed = calendarAllowed.value
        state.batteryExempt = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        state.notificationsAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        state.canOpenOnDock = Build.VERSION.SDK_INT < 29 || SystemSettings.canDrawOverlays(context) || root.state.value == RootState.GRANTED
        act { state.address = withContext(Dispatchers.IO) { localNetworks().firstOrNull()?.address?.hostAddress } }
    }

    fun volumeKey(up: Boolean): Boolean = spotify.stepVolume(if (up) 5 else -5).also { if (it) state.volumeKeyPresses++ }

    suspend fun login(activity: Context) {
        if (!auth.startLogin(activity)) notices.tryEmit("Install a web browser to sign in to Spotify.")
    }

    fun loginReturned(uri: Uri) = act { notices.tryEmit(auth.finishLogin(uri) ?: "Spotify connected") }

    override fun togglePlay() = act { spotify.togglePlay() }
    override fun next() = act { spotify.next() }
    override fun previous() = act { spotify.previous() }
    override fun seek(ms: Long) = act { spotify.seek(ms) }
    override fun toggleShuffle() = act { spotify.toggleShuffle() }
    override fun cycleRepeat() = act { spotify.cycleRepeat() }
    override fun toggleLike() = act { spotify.toggleLike() }
    override fun setVolume(percent: Int) = spotify.setVolume(percent)
    override fun openQueue() = act { spotify.loadQueue() }
    override fun openDevices() = act { spotify.loadDevices() }
    override fun openLibrary() = act { spotify.loadPlaylists() }
    override fun playFromQueue(track: Track) = act { spotify.playFromQueue(track) }
    override fun playPlaylist(uri: String) = act { spotify.playPlaylist(uri) }
    override fun playLikedSongs() = act { spotify.playLikedSongs() }
    override fun transferTo(device: Device) = act { device.id?.let { spotify.transferTo(it) } }
    override fun connectSpotify() { requests.tryEmit(Request.SpotifyLogin) }
    override fun checkSpotify() = act { spotify.refresh() }
    override fun disconnectSpotify() = act { auth.logout() }
    override fun setDialPlayer(on: Boolean) = act { prefs.setDialPlayer(on) }
    override fun setDialCase(index: Int) = act { prefs.setDialCase(index) }
    override fun setDialNight(on: Boolean) = act { prefs.setDialNight(on) }
    override fun showLyrics(on: Boolean) { dialLyrics.value = on }
    override fun setMusicView(index: Int) = act { prefs.setMusicView(index) }
    override fun setLyricsStyle(index: Int) = act { prefs.setLyricsStyle(index) }
    override fun setLyricsSize(size: Int) = act { prefs.setLyricsSize(size) }
    override fun nudgeLyrics(ms: Int) { state.lyricsOffset += ms }
    override fun setLyricsSource(source: LyricsSource?) = act {
        val track = state.playback.track ?: return@act
        prefs.setLyricsSource(LyricsRepository.songKey(track), source?.name)
        lyricsPicks.value++
    }
    override fun setSpotifyClientId(id: String) = act { prefs.setSpotifyClientId(id) }
    override fun setPhoneSongs(on: Boolean) {
        act { prefs.setPhoneSongs(on) }
        if (on && !phoneSongs.isAllowed()) allowPhoneSongs()
    }
    override fun allowPhoneSongs() = open(Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    override fun openSpotify() {
        val intent = context.packageManager.getLaunchIntentForPackage("com.spotify.music")
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://open.spotify.com"))
        open(intent, "Spotify isn't installed on this phone.")
    }

    override fun wakePc() { pc.startWake() }
    override fun scanForPc() {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            if (withContext(Dispatchers.IO) { localNetworks().isEmpty() }) {
                notices.tryEmit("Connect this phone to your home Wi-Fi to search.")
                return@launch
            }
            state.found = emptyList()
            state.scanning = true
            try {
                pc.scan().collect { state.found = state.found.orEmpty() + it }
            } finally {
                state.scanning = false
            }
        }
    }
    override fun savePc(name: String, mac: String, ip: String): Boolean {
        val normal = WolSender.normalizeMac(mac) ?: return false
        act { prefs.setPc(name, normal, ip); state.found = null }
        return true
    }
    override fun setWakeRole(role: WakeRole) = act {
        val s = prefs.current()
        // A hub makes its own code. A remote must get the hub's, so never keep one across that switch.
        val key = when {
            role == s.wakeRole -> s.relayKey
            role == WakeRole.HUB -> Pairing.create(s.relayServer).key
            else -> ""
        }
        prefs.setRelay(role, s.relayServer, key)
    }
    override fun newPairing(server: String) = act {
        val url = if ("://" in server) server else "https://$server"
        val pairing = Pairing.parse(Pairing.create(url).toString())
        if (pairing == null || !url.startsWith("https://")) notices.tryEmit("The server address must start with https://")
        else prefs.setRelay(WakeRole.HUB, pairing.server, pairing.key)
    }
    override fun acceptPairing(code: String): Boolean {
        val pairing = Pairing.parse(code) ?: return false
        act { prefs.setRelay(WakeRole.REMOTE, pairing.server, pairing.key); notices.tryEmit("Paired. You can wake your PC from anywhere now.") }
        return true
    }
    override fun scanPairing() { requests.tryEmit(Request.ScanCode) }
    fun scanned(text: String) { if (!acceptPairing(text)) notices.tryEmit("That isn't a Master Companion pairing code.") }

    override fun setUse24Hour(on: Boolean) = act { prefs.setUse24Hour(on) }
    override fun setTheme(id: String) = act { prefs.setTheme(id) }
    override fun setClockStyle(index: Int) = act { prefs.setClockStyle(index) }
    override fun setFadeControls(on: Boolean) = act { prefs.setFadeControls(on) }
    override fun setPixelShift(on: Boolean) = act { prefs.setPixelShift(on) }
    override fun setShowCalendar(on: Boolean) {
        if (on && !calendarAllowed.value) requests.tryEmit(Request.Calendar)
        act { prefs.setShowCalendar(on) }
    }
    fun calendarAnswered(granted: Boolean) {
        calendarAllowed.value = granted
        state.calendarAllowed = granted
        if (!granted) notices.tryEmit("Allow calendar access in Android's settings to see your events.")
    }
    override fun setLaunchOnCharge(on: Boolean) = act { prefs.setLaunchOnCharge(on) }
    override fun setRunInBackground(on: Boolean) = act { prefs.setRunInBackground(on) }
    override fun setStartWithPhone(on: Boolean) = act { prefs.setStartWithPhone(on) }
    override fun closeApp() { context.startService(CompanionService.intent(context, CompanionService.ACTION_CLOSE)) }
    override fun openNotificationSettings() = open(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
    override fun allowOpeningOnDock() = open(Intent(SystemSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
    override fun setChargeLimit(on: Boolean) = act { prefs.setChargeLimitEnabled(on) }
    override fun setChargeThresholds(stop: Int, resume: Int) = act { prefs.setChargeThresholds(stop, resume) }
    override fun retryRoot() = act {
        if (withContext(Dispatchers.IO) { limiter.retryRoot() }) limiter.apply(prefs.current(), monitor.refresh())
        else notices.tryEmit("Root wasn't granted.")
    }
    override fun setBridgeEnabled(on: Boolean) = act { prefs.setBridgeEnabled(on) }
    override fun newBridgeToken() = act { prefs.regenerateBridgeToken(); notices.tryEmit("New token made. The old one no longer works.") }
    override fun copy(label: String, text: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
        notices.tryEmit("$label copied")
    }
    override fun setAutoCheckUpdates(on: Boolean) = act { prefs.setAutoCheckUpdates(on) }
    override fun checkForUpdate() = act { updates.check() }
    override fun installUpdate() = act { updates.downloadAndInstall() }
    @android.annotation.SuppressLint("BatteryLife") // Sideloaded companion whose core job is running on a dock.
    override fun askBatteryExemption() = open(Intent(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
    override fun openHuaweiLaunchSettings() {
        val screens = listOf(
            "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity", // EMUI 8 and 9
            "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
            "com.huawei.systemmanager.optimize.process.ProtectActivity", // Older
        )
        for (name in screens) if (launch(Intent().setComponent(ComponentName("com.huawei.systemmanager", name)))) return
        open(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
    }

    private fun open(intent: Intent, otherwise: String = "This phone doesn't have that settings screen.") {
        if (!launch(intent)) notices.tryEmit(otherwise)
    }

    private fun launch(intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false // Some EMUI versions don't export these screens.
    }
}
