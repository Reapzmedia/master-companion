package com.mastercompanion.ui.music

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.ViewCarousel
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mastercompanion.data.spotify.Connection
import com.mastercompanion.data.spotify.Playback
import com.mastercompanion.data.spotify.RepeatMode
import com.mastercompanion.data.spotify.SongSource
import com.mastercompanion.ui.AppActions
import com.mastercompanion.ui.AppState
import com.mastercompanion.ui.common.BarHeight
import com.mastercompanion.ui.common.Button
import com.mastercompanion.ui.common.ButtonKind
import com.mastercompanion.ui.common.Drift
import com.mastercompanion.ui.common.IconButton
import com.mastercompanion.ui.common.LocalChrome
import com.mastercompanion.ui.common.LocalPageActive
import com.mastercompanion.ui.common.Message
import com.mastercompanion.ui.common.RailWidth
import com.mastercompanion.ui.common.Scrubber
import com.mastercompanion.ui.common.clearOfNotch
import com.mastercompanion.ui.common.duration
import com.mastercompanion.ui.common.fades
import com.mastercompanion.ui.common.isWide
import com.mastercompanion.ui.common.makesRoom
import com.mastercompanion.ui.common.rememberPosition
import com.mastercompanion.ui.common.settles
import com.mastercompanion.ui.home.Clock
import com.mastercompanion.ui.theme.Type
import com.mastercompanion.ui.theme.palette
import com.mastercompanion.ui.theme.readable
import java.time.LocalDateTime

val MusicViewNames = listOf("Player", "Vinyl", "Lyrics", "Clock", "Artwork")
private const val VINYL = 1
internal const val LYRICS = 2
private const val CLOCK = 3
private const val ARTWORK = 4

val SpotifyGreen = Color(0xFF1ED760)

enum class MusicPanel { NONE, QUEUE, DEVICES, LIBRARY, VIEWS, LYRICS_SOURCE }

@Composable
fun MusicScreen(
    state: AppState,
    actions: AppActions,
    onHide: () -> Unit,
    onBusy: (Boolean) -> Unit,
    fixedTime: LocalDateTime? = null,
    initialPanel: MusicPanel = MusicPanel.NONE,
) {
    var panel by remember { mutableStateOf(initialPanel) }
    fun open(p: MusicPanel) {
        when (p) {
            MusicPanel.QUEUE -> actions.openQueue()
            MusicPanel.DEVICES -> actions.openDevices()
            MusicPanel.LIBRARY -> actions.openLibrary()
            else -> Unit
        }
        panel = p
    }
    LaunchedEffect(panel) { onBusy(panel != MusicPanel.NONE) }
    val hide by rememberUpdatedState(onHide)
    val track = state.playback.track
    val look by rememberArtLook(track?.thumbUrl ?: track?.artUrl)
    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { hide() } }) {
        val wide = isWide(maxWidth, maxHeight)
        when {
            state.connection == Connection.LOADING -> Unit
            state.connection != Connection.CONNECTED -> Connect(state.connection == Connection.EXPIRED, actions)
            track == null && state.spotifyPausedUntil > 0 -> Message(
                "Spotify has paused this app",
                "It got too many requests. Music comes back by itself at ${clockTime(state.spotifyPausedUntil, state.settings.use24Hour)}. Signing in again doesn't shorten it.",
                Modifier.align(Alignment.Center),
            ) { Button("Open Spotify", actions::openSpotify) }
            track == null -> Message(
                if (state.offline) "No internet" else "Nothing playing",
                if (state.offline) "Playback appears here once this phone is back online."
                else "Start a playlist here, or press play in Spotify on any device.",
                Modifier.align(Alignment.Center),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button("Open library", { open(MusicPanel.LIBRARY) }, kind = ButtonKind.PRIMARY)
                    Button("Open Spotify", actions::openSpotify)
                }
            }
            else -> {
                if (state.settings.musicView != ARTWORK) Backdrop(look)
                val tint by animateColorAsState(look.tint, tween(800), label = "tint")
                val view = MusicContext(state, actions, tint, ::open)
                Crossfade(state.settings.musicView, animationSpec = tween(450), label = "view") { style ->
                    if (style == ARTWORK) ArtworkView(view, wide)
                    else if (style == LYRICS) LyricsView(view, wide)
                    else Box(Modifier.fillMaxSize().clearOfNotch().makesRoom()) {
                        when (style) {
                            CLOCK -> ClockView(view, wide, fixedTime)
                            else -> PlayerView(view, wide, vinyl = style == VINYL)
                        }
                    }
                }
            }
        }
        VolumeBar(state)
        MusicPanels(panel, state, actions, wide, ::open) { panel = MusicPanel.NONE }
    }
}

/** Adds the day when it isn't today. */
internal fun clockTime(at: Long, h24: Boolean): String {
    val time = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
    val today = time.toLocalDate() == java.time.LocalDate.now()
    val pattern = (if (today) "" else "EEEE ") + if (h24) "HH:mm" else "h:mm a"
    return time.format(java.time.format.DateTimeFormatter.ofPattern(pattern))
}

class MusicContext(val state: AppState, val actions: AppActions, val tint: Color, val open: (MusicPanel) -> Unit)

@Composable
private fun BoxScope.Connect(expired: Boolean, actions: AppActions) = Message(
    if (expired) "Spotify signed you out" else "Connect Spotify",
    if (expired) "Sign in again to get your music back on the dock."
    else "See and control what's playing on your PC, phone or speakers. Controls need Spotify Premium.",
    Modifier.align(Alignment.Center),
) { Button(if (expired) "Sign in again" else "Connect Spotify", actions::connectSpotify, color = SpotifyGreen) }

@Composable
private fun Backdrop(look: ArtLook) {
    Crossfade(look.backdrop, animationSpec = tween(1_000), label = "backdrop") { blurred ->
        if (blurred != null) Image(blurred, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.42f)
    }
    if (look.backdrop == null) return
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(palette.bg.copy(alpha = 0.3f), palette.bg.copy(alpha = 0.8f)))))
}

@Composable
private fun PlayerView(v: MusicContext, wide: Boolean, vinyl: Boolean) {
    val playback = v.state.playback
    if (wide) {
        Row(Modifier.fillMaxSize().padding(start = 16.dp, end = 24.dp, top = 20.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Cover(playback, vinyl, Modifier.fillMaxHeight().padding(bottom = 8.dp).aspectRatio(1f))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                TopLine(v)
                Spacer(Modifier.weight(1f))
                Column(Modifier.settles(44.dp)) {
                    Titles(v, 30)
                    SeekBar(v)
                }
                Transport(v)
                Spacer(Modifier.weight(1f))
                BottomLine(v)
            }
        }
    } else {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp)) {
            TopLine(v)
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                Cover(playback, vinyl, Modifier.aspectRatio(1f))
            }
            Column(Modifier.settles(48.dp)) {
                Titles(v, 26)
                SeekBar(v)
            }
            Transport(v)
            BottomLine(v)
        }
    }
}

@Composable
private fun Cover(playback: Playback, vinyl: Boolean, modifier: Modifier) {
    val url = playback.track?.artUrl
    if (!vinyl) {
        Art(url, modifier, 16.dp)
        return
    }
    val angle = remember { mutableFloatStateOf(0f) }
    val speed = remember { mutableFloatStateOf(0f) }
    val active = LocalPageActive.current
    // Spins up and runs out like a real turntable instead of starting and stopping dead.
    LaunchedEffect(playback.playing, active) {
        if (!active) return@LaunchedEffect
        val target = if (playback.playing) 50f else 0f
        var last = withFrameNanos { it }
        while (target > 0f || speed.floatValue > 0.5f) withFrameNanos {
            val seconds = (it - last) / 1e9f
            speed.floatValue += (target - speed.floatValue) * (seconds * 2.5f).coerceAtMost(1f)
            angle.floatValue = (angle.floatValue + seconds * speed.floatValue) % 360f
            last = it
        }
    }
    Box(modifier.graphicsLayer { rotationZ = angle.floatValue }.drawBehind {
        drawCircle(Color(0xFF101012))
        val r = size.minDimension / 2
        for (i in 0..13) drawCircle(Color.White.copy(alpha = if (i % 4 == 0) 0.10f else 0.045f), r * (0.56f + i * 0.032f), style = Stroke(1.dp.toPx()))
        drawCircle(Color(0xFF2B2B30), r - 0.5f, style = Stroke(1.dp.toPx()))
    }, contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize(0.5f).clip(CircleShape)) { Art(url, Modifier.fillMaxSize(), 0.dp) }
        Box(Modifier.size(12.dp).background(Color.Black, CircleShape))
    }
}

@Composable
private fun TopLine(v: MusicContext) {
    val p = v.state.playback
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val c = p.context
            // Not worth a warning while the song comes from a player nearby.
            val cutOff = v.state.songSource == SongSource.SPOTIFY
            if (cutOff && v.state.spotifyPausedUntil > 0) Text("Paused by Spotify until ${clockTime(v.state.spotifyPausedUntil, v.state.settings.use24Hour)}", style = Type.small, color = palette.bad)
            else if (cutOff && v.state.offline) Text("Offline, waiting for a connection", style = Type.small, color = palette.bad)
            else if (!p.live) Text("Last played", style = Type.small, color = palette.dim)
            else if (c != null) {
                Text(c.label, style = Type.small, color = palette.dim)
                c.name?.let { Text(it, style = Type.strong, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        IconButton(Icons.Rounded.LibraryMusic, "Library", { v.open(MusicPanel.LIBRARY) }, Modifier.fades())
        IconButton(Icons.Rounded.ViewCarousel, "Change view", { v.open(MusicPanel.VIEWS) }, Modifier.fades())
    }
}

@Composable
private fun Titles(v: MusicContext, size: Int) {
    val track = v.state.playback.track ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Drift(track.title to track.artist, Modifier.weight(1f), key = { it.first }) { (title, artist) ->
            Column(Modifier.fillMaxWidth()) {
                Text(title, style = Type.title.copy(fontSize = size.sp, lineHeight = (size * 1.15f).sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(artist, style = Type.heading, color = palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
        }
        LikeButton(v)
    }
}

@Composable
private fun LikeButton(v: MusicContext) {
    val liked = v.state.liked == true
    IconButton(
        if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        if (liked) "Remove from Liked Songs" else "Save to Liked Songs", v.actions::toggleLike, Modifier.fades(),
        tint = if (liked) v.tint else palette.text, enabled = v.state.playback.track?.id != null,
    )
}

@Composable
internal fun SeekBar(v: MusicContext, times: Boolean = true) {
    val playback = v.state.playback
    val total = playback.track?.durationMs ?: 0
    val position by rememberPosition(playback)
    var dragged by remember { mutableStateOf<Float?>(null) }
    Column {
        Scrubber(
            { if (total > 0) position / total.toFloat() else 0f },
            if (playback.live && total > 0) { f -> v.actions.seek((f * total).toLong()) } else null,
            "Song position", color = v.tint, onDrag = { dragged = it },
        )
        if (times) {
            Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
                Text(duration(dragged?.let { (it * total).toLong() } ?: position), style = Type.number.copy(fontSize = 13.sp), color = palette.dim)
                Spacer(Modifier.weight(1f))
                Text(duration(total), style = Type.number.copy(fontSize = 13.sp), color = palette.dim)
            }
        }
    }
}

@Composable
internal fun Transport(v: MusicContext, compact: Boolean = false) {
    val p = v.state.playback
    Row(Modifier.fillMaxWidth().fades(slide = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            Icons.Rounded.Shuffle, "Shuffle", v.actions::toggleShuffle, tint = if (p.shuffle) v.tint else palette.faint,
            enabled = p.live, state = if (p.shuffle) "On" else "Off",
        )
        IconButton(Icons.Rounded.SkipPrevious, "Previous", v.actions::previous, size = 56.dp, iconSize = 38.dp, enabled = p.live)
        PlayButton(v, if (compact) 60.dp else 68.dp)
        IconButton(Icons.Rounded.SkipNext, "Next", v.actions::next, size = 56.dp, iconSize = 38.dp, enabled = p.live)
        IconButton(
            if (p.repeat == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repeat", v.actions::cycleRepeat,
            tint = if (p.repeat == RepeatMode.OFF) palette.faint else v.tint, enabled = p.live,
            state = when (p.repeat) { RepeatMode.OFF -> "Off"; RepeatMode.ALL -> "All"; RepeatMode.ONE -> "This song" },
        )
    }
}

@Composable
private fun PlayButton(v: MusicContext, size: Dp) {
    val playing = v.state.playback.playing
    IconButton(
        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", v.actions::togglePlay,
        Modifier.background(v.tint, CircleShape), tint = v.tint.readable(), size = size, iconSize = size * 0.56f,
    )
}

@Composable
private fun BottomLine(v: MusicContext) {
    val device = v.state.playback.device
    Row(Modifier.fades(slide = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Button(device?.name ?: "Choose a device", { v.open(MusicPanel.DEVICES) }, kind = ButtonKind.PLAIN, icon = Icons.Rounded.Devices, tint = v.tint)
        }
        IconButton(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", { v.open(MusicPanel.QUEUE) })
    }
}

/** Cover, title and controls in a narrow column, for the views that are about something else. */
@Composable
internal fun MiniPlayer(v: MusicContext, modifier: Modifier) {
    val track = v.state.playback.track ?: return
    Column(modifier) {
        Row {
            Art(track.artUrl, Modifier.size(96.dp), 12.dp)
            Spacer(Modifier.weight(1f))
            LikeButton(v)
            IconButton(Icons.Rounded.ViewCarousel, "Change view", { v.open(MusicPanel.VIEWS) }, Modifier.fades())
        }
        Spacer(Modifier.height(12.dp))
        Drift(track.title to track.artist, key = { it.first }) { (title, artist) ->
            Column(Modifier.fillMaxWidth()) {
                Text(title, style = Type.heading, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(artist, color = palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.weight(1f))
        Column(Modifier.settles(56.dp)) { SeekBar(v) }
        Transport(v, compact = true)
    }
}

/** One line: cover, title, controls. */
@Composable
internal fun SongStrip(v: MusicContext, wide: Boolean, modifier: Modifier = Modifier, cover: Boolean = true) {
    val p = v.state.playback
    val track = p.track ?: return
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (cover) Art(track.thumbUrl ?: track.artUrl, Modifier.size(56.dp), 10.dp)
        Drift(track.title to track.artist, Modifier.weight(1f), key = { it.first }) { (title, artist) ->
            Column(Modifier.fillMaxWidth()) {
                Text(title, style = Type.heading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(artist, color = palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.fades(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (wide) 12.dp else 2.dp)) {
            if (wide) IconButton(Icons.Rounded.SkipPrevious, "Previous", v.actions::previous, iconSize = 32.dp, enabled = p.live)
            PlayButton(v, 56.dp)
            IconButton(Icons.Rounded.SkipNext, "Next", v.actions::next, iconSize = 32.dp, enabled = p.live)
            if (wide) LikeButton(v)
            IconButton(Icons.Rounded.ViewCarousel, "Change view", { v.open(MusicPanel.VIEWS) })
        }
    }
}

@Composable
private fun ClockView(v: MusicContext, wide: Boolean, fixed: LocalDateTime?) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 14.dp)) {
        Clock(v.state.settings.clockStyle, v.state.settings.use24Hour, Modifier.weight(1f).fillMaxWidth(), fixed)
        SeekBar(v, times = false)
        SongStrip(v, wide)
    }
}

@Composable
private fun ArtworkView(v: MusicContext, wide: Boolean) {
    val chrome = LocalChrome.current
    Box(Modifier.fillMaxSize()) {
        Art(
            v.state.playback.track?.artUrl,
            // Drifts in very slightly while nothing is being touched.
            Modifier.fillMaxSize().graphicsLayer { scaleX = 1.06f - 0.06f * chrome.shown.value; scaleY = scaleX }, 0.dp,
        )
        if (wide) Box(Modifier.fades().fillMaxHeight().width(RailWidth * 2).background(Brush.horizontalGradient(listOf(palette.bg.copy(alpha = 0.85f), palette.bg.copy(alpha = 0f)))))
        Column(
            Modifier.align(Alignment.BottomCenter).fades().fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, palette.bg.copy(alpha = 0.78f), palette.bg.copy(alpha = 0.94f))))
                .clearOfNotch().padding(start = if (wide) RailWidth + 8.dp else 24.dp, end = 24.dp, top = 56.dp, bottom = if (wide) 12.dp else BarHeight),
        ) {
            SeekBar(v, times = false)
            SongStrip(v, wide, cover = false)
        }
    }
}

/** Appears when the volume keys are pressed. */
@Composable
private fun BoxScope.VolumeBar(state: AppState) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(state.volumeKeyPresses) {
        if (state.volumeKeyPresses == 0) return@LaunchedEffect
        visible = true
        kotlinx.coroutines.delay(1_600)
        visible = false
    }
    val volume = state.playback.device?.volume ?: return
    if (!visible) return
    Row(
        Modifier.align(Alignment.TopCenter).padding(top = 16.dp).background(palette.raisedHigh, CircleShape).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Volume", Modifier.size(22.dp))
        Scrubber({ volume / 100f }, null, "Volume", Modifier.width(200.dp))
        Text("$volume%", Modifier.widthIn(min = 44.dp), style = Type.number.copy(fontSize = 15.sp))
    }
}

@Composable
internal fun Loading(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(Modifier.size(28.dp), color = palette.dim, strokeWidth = 3.dp)
}
