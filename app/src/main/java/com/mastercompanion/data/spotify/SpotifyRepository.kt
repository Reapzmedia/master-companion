package com.mastercompanion.data.spotify

import android.os.SystemClock
import com.mastercompanion.data.Prefs
import com.mastercompanion.di.AppScope
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class SpotifyRepository @Inject constructor(
    private val api: SpotifyApi,
    private val auth: SpotifyAuth,
    private val prefs: Prefs,
    @AppScope private val scope: CoroutineScope,
) {
    val connection = auth.connection

    private val _playback = MutableStateFlow(Playback())
    val playback: StateFlow<Playback> = _playback.asStateFlow()
    /** Null while unknown. */
    private val _liked = MutableStateFlow<Boolean?>(null)
    val liked: StateFlow<Boolean?> = _liked.asStateFlow()
    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()
    private val _queue = MutableStateFlow<List<Track>>(emptyList())
    val queue: StateFlow<List<Track>> = _queue.asStateFlow()
    private val _playlists = MutableStateFlow<List<PlaylistItem>?>(null)
    val playlists: StateFlow<List<PlaylistItem>?> = _playlists.asStateFlow()
    private val _offline = MutableStateFlow(false)
    val offline: StateFlow<Boolean> = _offline.asStateFlow()

    /** Wall-clock end of a rate limit, 0 when there is none. */
    private val _pausedUntil = MutableStateFlow(0L)
    val pausedUntil: StateFlow<Long> = _pausedUntil.asStateFlow()

    /** Everything Spotify is holding back right now and when it ends (wall clock). */
    val limits: Flow<Map<Part, Long>> = prefs.settings.filterNotNull().map { it.spotifyClientId }.distinctUntilChanged()
        .flatMapLatest { prefs.spotifyLimits(auth.clientId()) }
        .map { m -> Part.entries.mapNotNull { p -> m[p.name]?.let { p to it } }.toMap() }
    val usage = api.usage

    private val _songSource = MutableStateFlow(SongSource.SPOTIFY)
    /** Who the song on screen comes from. */
    val songSource: StateFlow<SongSource> = _songSource.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Short, user-facing explanations of things that did not work. */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** Polling only runs while a screen is showing. */
    val visible = MutableStateFlow(false)

    private val refreshLock = Mutex()
    /** Bumped by every command so that a poll which started earlier cannot undo its result on screen. */
    @Volatile private var commandCount = 0
    private var likedFor: String? = null
    private var queueFor: String? = null
    private var queueContext: String? = null
    private var seenTrack: String? = null
    private var seenAt = 0L
    /** When the next check is due, on the elapsedRealtime clock. */
    @Volatile private var nextCheck = 0L
    private var fallbackLoaded = false
    private var volumeJob: Job? = null
    private var settleJob: Job? = null
    private val contextNames = mutableMapOf<String, String?>()

    /** The latest word of each player next to the app. While one of them leads, Spotify is hardly asked at all. */
    private val reports = ConcurrentHashMap<SongSource, SongReport>()
    /** Paused players that were wrong, because music plays somewhere else. They count again once they change. */
    private val overruled: MutableSet<SongSource> = ConcurrentHashMap.newKeySet()
    /** All on the elapsedRealtime clock. */
    @Volatile private var changedAt = 0L
    @Volatile private var songAt = 0L
    @Volatile private var askedAt = NEVER
    @Volatile private var commandAt = NEVER
    /** How often Spotify was asked what the reported song is. It can lag behind, or use another name. */
    @Volatile private var tries = 0
    private val wake = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            // A new client ID isn't held back by the old one's limit, so changing it starts over.
            val clientId = prefs.settings.map { it?.spotifyClientId }.distinctUntilChanged()
            combine(visible, connection, clientId) { v, c, id -> Triple(v, c, id) }.distinctUntilChanged().collectLatest { (v, c, _) ->
                if (c != Connection.CONNECTED) {
                    if (c != Connection.LOADING) reset()
                    return@collectLatest
                }
                while (v) {
                    step()
                    // In short steps: a long delay stands still while the phone sleeps.
                    withTimeoutOrNull(pollDelay().coerceAtMost(60_000)) { wake.receive() }
                }
            }
        }
    }

    private fun reset() {
        _playback.value = Playback()
        _liked.value = null
        _devices.value = emptyList()
        _queue.value = emptyList()
        _playlists.value = null
        likedFor = null
        queueFor = null
        seenTrack = null
        fallbackLoaded = false
        contextNames.clear()
        _songSource.value = SongSource.SPOTIFY
        askedAt = NEVER
    }

    // ---- Players next to the app ----------------------------------------------------------------

    /** A player says what it is playing. The PC repeats itself every few seconds, so silence means it's gone. */
    @Synchronized
    fun heard(report: SongReport) {
        val old = reports.put(report.source, report)?.takeIf(::isFresh)
        val changed = old == null || !old.sameSong(report) || old.playing != report.playing
        if (changed) {
            overruled -= report.source
            changedAt = SystemClock.elapsedRealtime()
        }
        follow(changed)
    }

    /** That player was closed. */
    @Synchronized
    fun gone(source: SongSource) {
        reports.remove(source) ?: return
        overruled -= source
        follow(true)
    }

    private fun isFresh(r: SongReport) = r.source == SongSource.PHONE || SystemClock.elapsedRealtime() - r.atElapsedMs < FRESH_MS

    /** The player to believe right now, or null when only Spotify's servers can tell. */
    private fun leading(): SongReport? = reports.values.filter { it.source !in overruled && isFresh(it) }
        .minWithOrNull(compareByDescending<SongReport> { it.playing }.thenBy { it.source })

    @Synchronized
    private fun follow(changed: Boolean) {
        if (connection.value != Connection.CONNECTED) return
        val r = leading()
        val before = _songSource.value
        _songSource.value = r?.source ?: SongSource.SPOTIFY
        if (r == null) {
            if (before != SongSource.SPOTIFY) wake.trySend(Unit)
            return
        }
        val news = changed || before != r.source
        val now = SystemClock.elapsedRealtime()
        // Right after a command the screen already shows its result, and the player still repeats the old state.
        if (!news && now - commandAt < 4_000) return
        var newSong = false
        _playback.update { p ->
            newSong = p.track?.let(r::isAbout) != true
            merged(p, r)
        }
        if (newSong) {
            songAt = now
            tries = 0
        }
        if (news || newSong) {
            nextCheck = minOf(nextCheck, now + 3_000)
            wake.trySend(Unit)
        }
    }

    /** Song, position and buttons from the player; device, playlist and cover as far as Spotify told them. */
    private fun merged(p: Playback, r: SongReport): Playback {
        val now = SystemClock.elapsedRealtime()
        val known = p.track?.takeIf(r::isAbout)
        val track = when {
            known == null -> _queue.value.firstOrNull(r::isAbout) ?: r.toTrack()
            known.uri.isBlank() && r.uri.isNotBlank() -> r.toTrack().copy(artUrl = r.artUrl ?: known.artUrl, thumbUrl = r.artUrl ?: known.thumbUrl)
            known.artUrl == null && r.artUrl != null -> known.copy(artUrl = r.artUrl, thumbUrl = r.artUrl)
            else -> known
        }
        // Tiny differences are only the way the message took. Following them would make lyrics jitter.
        val steady = known != null && p.playing == r.playing && abs(p.positionAt(now) - r.positionAt(now)) < 750
        return p.copy(
            track = track, playing = r.playing,
            progressMs = if (steady) p.progressMs else r.positionAt(now), atElapsedMs = if (steady) p.atElapsedMs else now,
            shuffle = r.shuffle ?: p.shuffle, repeat = r.repeat ?: p.repeat,
            // A song from outside the known queue was started from somewhere else.
            context = p.context.takeIf { known != null || track.uri.isNotBlank() }, live = true,
        )
    }

    /**
     * Until Spotify is worth asking although a player next to the app leads: once for a song it hasn't
     * identified (not while someone skips), and now and then for the device and volume.
     */
    private fun untilCheck(r: SongReport): Long {
        val due = if (_playback.value.track?.uri.isNullOrBlank() && tries < 3) maxOf(songAt + 2_500, askedAt + 5_000)
        else askedAt + if (r.playing) 300_000 else 60_000
        return (due - SystemClock.elapsedRealtime()).coerceAtLeast(0)
    }

    /** One round of the loop. Asks Spotify for the song only when nobody nearer knows it. */
    internal suspend fun step() {
        follow(false)
        val r = leading()
        val held = api.limitedFor(Part.PLAYER)
        if (r == null || (held == 0L && untilCheck(r) == 0L)) return refresh()
        refreshLock.withLock {
            if (held == 0L) _pausedUntil.value = 0 else if (_pausedUntil.value == 0L) _pausedUntil.value = System.currentTimeMillis() + held
            loadTrackExtras()
            nextCheck = SystemClock.elapsedRealtime() + pollDelay()
        }
    }

    /**
     * Quick while music plays, so a song changed on the PC shows up almost at once, and slow otherwise:
     * a dock is on all day, and Spotify locks an app out for hours when it asks too often. The position
     * is animated locally. The end of a song is known in advance and gets its own request.
     */
    internal suspend fun pollDelay(): Long {
        leading()?.let { r ->
            val now = SystemClock.elapsedRealtime()
            val silence = if (r.source == SongSource.PHONE) Long.MAX_VALUE else r.atElapsedMs + FRESH_MS - now
            val extras = if (extrasMissing()) 4_000 else Long.MAX_VALUE
            return minOf(maxOf(untilCheck(r), api.limitedFor(Part.PLAYER)), silence, extras).coerceAtLeast(250)
        }
        val p = _playback.value
        val normal = when {
            p.playing -> 4_000L
            p.live -> 20_000L
            else -> 45_000L
        }
        val duration = p.track?.durationMs ?: 0
        val untilEnd = if (p.playing && duration > 0) duration - p.positionAt(SystemClock.elapsedRealtime()) + 400 else normal
        return maxOf(minOf(normal, untilEnd.coerceAtLeast(3_000)), api.limitedFor(Part.PLAYER))
    }

    /** For the web remote, which asks every few seconds: only passes on what the app would have asked anyway. */
    suspend fun refreshIfDue() {
        if (SystemClock.elapsedRealtime() < nextCheck) return
        nextCheck = SystemClock.elapsedRealtime() + 3_000
        step()
    }

    suspend fun refresh() = refreshLock.withLock {
        val before = commandCount
        try {
            val started = SystemClock.elapsedRealtime()
            askedAt = started
            val dto = api.player()
            tries++
            val now = SystemClock.elapsedRealtime()
            _offline.value = false
            _pausedUntil.value = 0
            if (commandCount != before) return@withLock
            if (dto?.item == null) showLastPlayed(dto) else show(dto, sampledAt = (started + now) / 2)
        } catch (e: SpotifyException) {
            _offline.value = e.problem == Problem.OFFLINE
            _pausedUntil.value = api.limitedFor(Part.PLAYER).let { if (it > 0) System.currentTimeMillis() + it else 0 }
            Timber.d("Spotify refresh: ${e.message}")
        }
        loadTrackExtras()
        nextCheck = SystemClock.elapsedRealtime() + pollDelay()
    }

    private suspend fun show(dto: PlayerDto, sampledAt: Long) {
        fallbackLoaded = false
        dto.device?.id?.let { rememberDevice(it) }
        // Together with follow(), so that this answer can't replace a song that came in after it.
        synchronized(this) { place(dto, dto.item!!.toTrack(), sampledAt) }
    }

    private fun place(dto: PlayerDto, track: Track, sampledAt: Long) {
        // A paused player that hasn't just been paused, while Spotify hears music: it plays on another device.
        leading()?.takeIf { !it.playing && dto.isPlaying && SystemClock.elapsedRealtime() - changedAt > 5_000 }?.let {
            overruled += it.source
            _songSource.value = leading()?.source ?: SongSource.SPOTIFY
        }
        val leader = leading()
        if (leader != null && !leader.isAbout(track)) {
            // Spotify's servers are a moment behind. The song stays, the rest is still right.
            _playback.update { it.copy(device = dto.device?.toDevice()) }
            return
        }
        val answer = Playback(
            track = track,
            playing = dto.isPlaying,
            progressMs = dto.progressMs,
            atElapsedMs = sampledAt,
            shuffle = dto.shuffle,
            repeat = RepeatMode.entries.firstOrNull { it.api == dto.repeat } ?: RepeatMode.OFF,
            device = dto.device?.toDevice(),
            context = dto.context?.let { PlayContext(it.uri, it.type, contextNames[it.uri]) },
            live = true,
        )
        _playback.value = if (leader == null) answer else merged(answer, leader)
    }

    private suspend fun showLastPlayed(dto: PlayerDto?) {
        val device = dto?.device?.toDevice()
        if (leading() != null) return
        if (_playback.value.live) _playback.update { it.copy(playing = false, live = false, device = device) }
        if (fallbackLoaded) return
        fallbackLoaded = true
        val last = try {
            api.lastPlayed()
        } catch (e: SpotifyException) {
            if (e.problem == Problem.OFFLINE || e.problem == Problem.RATE_LIMITED) fallbackLoaded = false
            throw e
        }
        val track = last?.track ?: return
        _playback.value = Playback(
            track = track.toTrack(),
            device = device,
            context = last.context?.let { PlayContext(it.uri, it.type, contextNames[it.uri]) },
        )
    }

    private suspend fun loadTrackExtras() {
        val p = _playback.value
        val track = p.track ?: return
        resolveContextName(p)
        // While someone skips through songs, only the song itself matters. The rest follows once they stay on one.
        val now = SystemClock.elapsedRealtime()
        // Being told a song's address afterwards doesn't make it another song.
        if (seenTrack == "?${track.title}") seenTrack = track.key
        val skipping = seenTrack != null && track.key != seenTrack && now - seenAt < 6_000
        if (track.key != seenTrack) { seenTrack = track.key; seenAt = now }
        if (track.uri.isBlank()) {
            // Only a player next to the app knows this song so far. Likes and the queue need its address.
            _liked.value = null
            likedFor = null
            if (queueFor != track.key) _queue.value = emptyList()
            // The queue also names the current song, for when that is all Spotify still answers.
            if (!skipping && queueFor != track.key && api.limitedFor(Part.PLAYER) > 0) {
                queueFor = track.key
                loadQueue()
            }
            return
        }
        if (track.uri != likedFor) _liked.value = null
        if (track.uri != likedFor && !skipping) {
            likedFor = track.uri
            if (track.id != null) {
                try {
                    _liked.value = api.isSaved(track)
                } catch (e: SpotifyException) {
                    if (e.problem == Problem.OFFLINE || e.problem == Problem.RATE_LIMITED) likedFor = null
                }
            }
        }
        if (p.live && track.uri != queueFor) {
            val next = _queue.value.indexOfFirst { it.uri == track.uri }
            val follows = queueFor != null && queueContext == p.context?.uri && next >= 0 && next < _queue.value.lastIndex
            if (follows || !skipping) {
                queueFor = track.uri
                queueContext = p.context?.uri
            }
            // When the next song simply came up, the rest of the queue is already known.
            if (follows) _queue.update { it.drop(next + 1) }
            else if (skipping) _queue.value = emptyList()
            else loadQueue()
        }
    }

    private val Track.key get() = uri.ifBlank { "?$title" }

    private suspend fun extrasMissing(): Boolean {
        val p = _playback.value
        val track = p.track ?: return false
        if (track.uri.isBlank()) return queueFor != track.key && api.limitedFor(Part.PLAYER) > 0
        return track.uri != likedFor || (p.live && track.uri != queueFor)
    }

    private suspend fun resolveContextName(p: Playback) {
        val c = p.context ?: return
        if (c.uri !in contextNames) {
            contextNames[c.uri] = when (c.type) {
                "album" -> p.track?.album
                "show" -> p.track?.artist
                "collection" -> "Liked Songs"
                "artist" -> p.track?.artist?.substringBefore(",")
                "playlist" -> _playlists.value?.firstOrNull { it.uri == c.uri }?.name ?: try {
                    api.playlistName(c.uri.substringAfterLast(":"))
                } catch (e: SpotifyException) {
                    // Spotify hides its own generated playlists from apps. Remember that instead of asking forever.
                    if (e.problem == Problem.OFFLINE || e.problem == Problem.RATE_LIMITED) return
                    null
                }
                else -> null
            }
        }
        val name = contextNames[c.uri]
        _playback.update { if (it.context?.uri == c.uri) it.copy(context = c.copy(name = name)) else it }
    }

    suspend fun loadQueue() {
        try {
            val answer = api.queue()
            _queue.value = answer.queue.filter { it.uri.isNotBlank() }.map { it.toTrack() }
            val current = answer.current?.toTrack()?.takeIf { it.uri.isNotBlank() } ?: return
            _playback.update { p ->
                val unnamed = p.track?.uri?.isBlank() == true && leading()?.isAbout(current) == true
                if (unnamed) p.copy(track = current).also { queueFor = current.uri } else p
            }
        } catch (e: SpotifyException) {
            // A refusal would only be repeated on every poll. The next song tries again.
            if (e.problem == Problem.OFFLINE || e.problem == Problem.RATE_LIMITED) queueFor = null
        }
    }

    suspend fun loadDevices() {
        try {
            _devices.value = api.devices().filter { !it.isRestricted && it.id != null }.map { it.toDevice() }
            // With a player nearby Spotify is asked too rarely to notice a volume changed elsewhere.
            if (leading() != null) _devices.value.firstOrNull { it.active }?.let { d -> _playback.update { it.copy(device = d) } }
        } catch (e: SpotifyException) {
            _messages.tryEmit(e.message!!)
        }
    }

    suspend fun loadPlaylists() {
        if (!auth.hasScope(SpotifyAuth.SCOPE_PLAYLISTS)) {
            _playlists.value = emptyList()
            _messages.tryEmit("Reconnect Spotify in Settings to see your playlists.")
            return
        }
        try {
            _playlists.value = api.playlists().filter { it.uri.isNotBlank() }.map {
                PlaylistItem(it.uri, it.name.ifBlank { "Untitled playlist" }, it.owner?.displayName.orEmpty(), it.images?.firstOrNull()?.url)
            }
        } catch (e: SpotifyException) {
            if (_playlists.value == null) _playlists.value = emptyList()
            _messages.tryEmit(e.message!!)
        }
    }

    // ---- Commands -------------------------------------------------------------------------------

    suspend fun togglePlay(): Result<Unit> = if (_playback.value.playing) pause() else resume()

    suspend fun pause(): Result<Unit> = command(
        { p -> p.copy(playing = false, progressMs = p.positionAt(SystemClock.elapsedRealtime())) }, audible = true,
    ) { api.pause(it) }

    suspend fun resume(): Result<Unit> {
        val p = _playback.value
        // With a live session a bare "play" resumes exactly where it stopped. Without one Spotify has
        // nothing to resume, so say what to play, inside its playlist or album so the music continues.
        val body = p.track?.takeIf { !p.live && it.uri.isNotBlank() }?.let { startBody(it, p.context) }
        return command({ it.copy(playing = true, atElapsedMs = SystemClock.elapsedRealtime()) }) { device ->
            try {
                api.play(device, body)
            } catch (e: SpotifyException) {
                if (body?.contextUri == null || e.status !in listOf(400, 403, 404) || e.problem == Problem.NO_DEVICE) throw e
                api.play(device, PlayBody(uris = listOf(p.track!!.uri)))
            }
        }
    }

    suspend fun next(): Result<Unit> = command({ p ->
        val up = _queue.value.firstOrNull() ?: return@command p
        // Take it off the queue, so that pressing again right away shows the song after it.
        if (_queue.value.size > 1) { _queue.update { it.drop(1) }; queueFor = up.uri }
        p.copy(track = up, progressMs = 0, atElapsedMs = SystemClock.elapsedRealtime(), playing = true)
    }, audible = true) { api.next(it) }.onFailure { queueFor = null }

    /** Like every music player: restarts the song first, goes back only near its beginning. */
    suspend fun previous(): Result<Unit> {
        if (_playback.value.positionAt(SystemClock.elapsedRealtime()) > 4_000) return seek(0)
        return command({ it }, audible = true) { device ->
            try {
                api.previous(device)
            } catch (e: SpotifyException) {
                if (e.problem != Problem.NOT_ALLOWED) throw e
                api.seek(0, device) // First song of a playlist.
            }
        }
    }

    suspend fun seek(ms: Long): Result<Unit> = command(
        { it.copy(progressMs = ms.coerceAtLeast(0), atElapsedMs = SystemClock.elapsedRealtime()) }, audible = true,
    ) { api.seek(ms.coerceAtLeast(0), it) }

    suspend fun toggleShuffle(): Result<Unit> {
        val on = !_playback.value.shuffle
        queueFor = null
        return command({ it.copy(shuffle = on) }, audible = true) { api.shuffle(on, it) }
    }

    suspend fun cycleRepeat(): Result<Unit> {
        val mode = _playback.value.repeat.next()
        return command({ it.copy(repeat = mode) }, audible = true) { api.repeat(mode, it) }
    }

    /** Updates the screen at once and sends only the last value of a drag or a run of key presses. */
    fun setVolume(percent: Int) {
        val v = percent.coerceIn(0, 100)
        val device = _playback.value.device ?: return
        if (!device.supportsVolume) {
            _messages.tryEmit("${device.name} doesn't allow changing its volume from here.")
            return
        }
        commandCount++
        _playback.update { it.copy(device = device.copy(volume = v)) }
        volumeJob?.cancel()
        volumeJob = scope.launch {
            delay(150)
            command({ it }, audible = true) { api.volume(v, it) }
        }
    }

    /** False when there is no Spotify device whose volume could change. */
    fun stepVolume(delta: Int): Boolean {
        val current = _playback.value.device?.takeIf { it.supportsVolume }?.volume ?: return false
        setVolume(current + delta)
        return true
    }

    suspend fun toggleLike(): Result<Unit> {
        val track = _playback.value.track?.takeIf { it.id != null }
            ?: return Result.failure<Unit>(IllegalStateException(
                if (_playback.value.track?.uri?.isBlank() == true) "Spotify hasn't recognised this song yet." else "Local files can't be saved.",
            )).also { report(it) }
        val was = _liked.value
        val now = was != true
        _liked.value = now
        return runCatchingSpotify { api.setSaved(track, now) }.onFailure { _liked.value = was }.also { report(it) }
    }

    suspend fun transferTo(deviceId: String): Result<Unit> {
        val play = _playback.value.playing
        commandCount++
        return runCatchingSpotify { api.transfer(deviceId, play) }.onSuccess {
            rememberDevice(deviceId)
            _devices.update { list -> list.map { it.copy(active = it.id == deviceId) } }
            settle(900)
        }.also { report(it) }
    }

    suspend fun playPlaylist(uri: String): Result<Unit> = start { api.play(it, PlayBody(contextUri = uri)) }

    suspend fun playLikedSongs(): Result<Unit> = start { device ->
        try {
            api.play(device, PlayBody(contextUri = "spotify:user:${api.userId()}:collection"))
        } catch (e: SpotifyException) {
            if (e.status !in listOf(400, 403, 404) || e.problem == Problem.NO_DEVICE) throw e
            api.play(device, PlayBody(uris = api.savedTracks().map { it.toTrack().uri }.filter { it.startsWith("spotify:track:") }))
        }
    }

    /** Jumps to a song in the queue without losing what comes after it. */
    suspend fun playFromQueue(track: Track): Result<Unit> {
        val rest = _queue.value.dropWhile { it.uri != track.uri }.map { it.uri }.ifEmpty { listOf(track.uri) }
        val context = _playback.value.context
        return start { device ->
            try {
                api.play(device, startBody(track, context))
            } catch (e: SpotifyException) {
                // Songs queued by hand are not part of the playlist.
                if (e.status !in listOf(400, 403, 404) || e.problem == Problem.NO_DEVICE) throw e
                api.play(device, PlayBody(uris = rest))
            }
        }
    }

    private fun startBody(track: Track, context: PlayContext?): PlayBody = when (context?.type) {
        "playlist", "album", "show", "collection" -> PlayBody(contextUri = context.uri, offset = OffsetDto(track.uri))
        else -> PlayBody(uris = listOf(track.uri))
    }

    private suspend fun start(call: suspend (String?) -> Unit): Result<Unit> = command({ it }, call = call)

    /**
     * Shows the expected result at once, sends the command, and rolls back if Spotify refuses. With [audible],
     * a player next to the app will report the result itself, which saves asking Spotify.
     */
    private suspend fun command(expect: (Playback) -> Playback, audible: Boolean = false, call: suspend (String?) -> Unit): Result<Unit> {
        commandCount++
        commandAt = SystemClock.elapsedRealtime()
        val before = _playback.value
        _playback.update(expect)
        val result = runCatchingSpotify { onSomeDevice(before.device?.takeIf { before.live }?.id, call) }
        commandCount++
        if (result.isFailure) {
            _playback.value = before
            report(result)
        }
        if (!audible || leading() == null) settle(500)
        return result
    }

    /** If no device is active, wakes up the one used last (or the only one there is) and tries again. */
    private suspend fun onSomeDevice(activeId: String?, call: suspend (String?) -> Unit) {
        try {
            call(activeId)
        } catch (e: SpotifyException) {
            if (e.problem != Problem.NO_DEVICE && e.status != 404) throw e
            val found = api.devices().filter { !it.isRestricted && it.id != null }
            val last = prefs.current().spotifyDeviceId
            val target = found.firstOrNull { it.isActive } ?: found.firstOrNull { it.id == last } ?: found.firstOrNull()
                ?: throw SpotifyException(Problem.NO_DEVICE, "Spotify isn't open on any device. Start it on one, then try again.", 404)
            call(target.id)
        }
    }

    /** Spotify needs a moment before /me/player reflects a command. */
    private fun settle(afterMs: Long) {
        settleJob?.cancel()
        settleJob = scope.launch {
            delay(afterMs)
            refresh()
        }
    }

    private suspend fun rememberDevice(id: String) {
        if (prefs.current().spotifyDeviceId != id) prefs.setSpotifyDeviceId(id)
    }

    private fun report(result: Result<Unit>) {
        result.exceptionOrNull()?.message?.let { _messages.tryEmit(it) }
    }

    private suspend fun runCatchingSpotify(block: suspend () -> Unit): Result<Unit> = try {
        block()
        Result.success(Unit)
    } catch (e: SpotifyException) {
        Result.failure(e)
    }

    private companion object {
        const val NEVER = -1_000_000_000L
        /** The PC reports at least every 15 seconds. */
        const val FRESH_MS = 40_000L
    }
}
