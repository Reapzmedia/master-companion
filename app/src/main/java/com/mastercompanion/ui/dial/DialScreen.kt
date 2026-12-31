package com.mastercompanion.ui.dial

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mastercompanion.R
import com.mastercompanion.data.lyrics.LyricsState
import com.mastercompanion.data.spotify.Connection
import com.mastercompanion.server.Page
import com.mastercompanion.ui.AppActions
import com.mastercompanion.ui.AppState
import com.mastercompanion.ui.common.LocalPageActive
import com.mastercompanion.ui.common.duration
import com.mastercompanion.ui.common.isWide
import com.mastercompanion.ui.common.rememberPosition
import com.mastercompanion.ui.home.rememberNow
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val DotFont = FontFamily(Font(R.font.dotgothic16))

enum class DialView { SONG, LYRICS, MENU, QUEUE, DEVICES }

private class Item(val label: String, val value: String = "", val marked: Boolean = false, val pick: () -> Unit)

private const val VISIBLE = 5

/**
 * The clock and music pages as an old music player. Drawn for 360 by 760 dp (or 760 by 360 docked) and
 * scaled as a whole, so every phone gets the same proportions.
 */
@Composable
fun DialScreen(
    state: AppState, actions: AppActions, music: Boolean, go: (Page) -> Unit,
    fixedTime: LocalDateTime? = null, initialView: DialView = DialView.SONG,
) {
    val case = Cases[(state.settings.dialCase).coerceIn(Cases.indices)]
    val night = state.settings.dialNight
    val lcd = if (night) NightLcd else DayLcd
    var view by remember { mutableStateOf(initialView) }
    var row by remember { mutableIntStateOf(0) }
    var rest by remember { mutableFloatStateOf(0f) }
    /** Volume while it is being turned. Null shows the song again. */
    var level by remember { mutableStateOf<Float?>(null) }
    val playback = state.playback
    val connected = state.connection == Connection.CONNECTED
    val position = rememberPosition(playback)
    val active = LocalPageActive.current

    fun open(v: DialView) {
        when (v) {
            DialView.QUEUE -> actions.openQueue()
            DialView.DEVICES -> actions.openDevices()
            else -> Unit
        }
        row = 0
        rest = 0f
        view = v
    }
    val items = when (view) {
        DialView.MENU -> listOf(
            Item(if (music) "Clock" else "Spotify") { view = DialView.SONG; go(if (music) Page.HOME else Page.MUSIC) },
            Item("Up next", ">") { open(DialView.QUEUE) },
            Item("Devices", ">") { open(DialView.DEVICES) },
            Item("Night screen", if (night) "On" else "Off") { actions.setDialNight(!night) },
            Item("Body", case.name) { actions.setDialCase((state.settings.dialCase + 1) % Cases.size) },
            Item("Battery") { view = DialView.SONG; go(Page.POWER) },
            Item("Settings") { view = DialView.SONG; go(Page.SETTINGS) },
            Item("Normal player") { actions.setDialPlayer(false) },
        )
        DialView.QUEUE -> state.queue.map { t -> Item(t.title, duration(t.durationMs)) { actions.playFromQueue(t); view = DialView.SONG } }
        DialView.DEVICES -> state.devices.map { d -> Item(d.name, if (d.active) "On" else "", d.active) { actions.transferTo(d); view = DialView.SONG } }
        else -> null
    }

    LaunchedEffect(level) { if (level != null) { delay(1_500); level = null } }
    LaunchedEffect(view) { // A forgotten menu goes back to the song by itself.
        if (initialView == DialView.SONG && view != DialView.SONG && view != DialView.LYRICS) { delay(60_000); view = DialView.SONG }
    }
    val readsLyrics = active && view == DialView.LYRICS
    DisposableEffect(readsLyrics) {
        if (readsLyrics) actions.showLyrics(true)
        onDispose { if (readsLyrics) actions.showLyrics(false) }
    }

    // The dial keeps the first version of these functions it gets, so they may only read live state.
    val shown by rememberUpdatedState(items)
    fun turn(degrees: Float) {
        val list = shown
        if (list != null) {
            rest += degrees
            val steps = (rest / STEP).toInt()
            if (steps != 0) { rest -= steps * STEP; row = (row + steps).coerceIn(0, (list.size - 1).coerceAtLeast(0)) }
            return
        }
        val from = level ?: state.playback.device?.volume?.toFloat() ?: return
        val to = (from + degrees / 7.5f).coerceIn(0f, 100f) // Fifteen degrees are two percent.
        level = to
        if (to.roundToInt() != from.roundToInt()) actions.setVolume(to.roundToInt())
    }
    fun centre() {
        val list = shown
        when {
            list != null -> { val item = list.getOrNull(row); if (item != null) item.pick() else view = DialView.SONG }
            state.connection != Connection.CONNECTED -> actions.connectSpotify()
            else -> view = if (view == DialView.LYRICS) DialView.SONG else DialView.LYRICS
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = isWide(maxWidth, maxHeight)
        Image(painterResource(if (wide) case.wide else case.tall), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = if (night) Dimmed else null)
        val w = if (wide) 760.dp else 360.dp
        val h = if (wide) 360.dp else 760.dp
        val density = LocalDensity.current
        val scale = minOf(maxWidth / w, maxHeight / h)
        // The seam runs from edge to edge, also where the screen is longer than the drawing.
        Canvas(Modifier.fillMaxSize()) {
            val s = density.density * scale
            val line = Size(if (wide) s else size.width, if (wide) size.height else s)
            val at = if (wide) Offset(size.width / 2 + (392 - 380) * s, 0f) else Offset(0f, size.height / 2 + (408 - 380) * s)
            drawRect(case.edge, at + if (wide) Offset(s, 0f) else Offset(0f, s), line)
            drawRect(case.seam, at, line)
        }
        CompositionLocalProvider(LocalDensity provides Density(density.density * scale, 1f)) {
            Box(Modifier.align(Alignment.Center).requiredSize(w, h)) {
                val left = if (wide) 40.dp else 28.dp
                val lcdTop = if (music) (if (wide) 68.dp else 76.dp) else if (wide) 20.dp else 28.dp
                val lcdHeight = if (music) (if (wide) 200.dp else 236.dp) else if (wide) 176.dp else 204.dp
                if (music) Row(Modifier.offset(left, if (wide) 10.dp else 14.dp).width(304.dp), Arrangement.spacedBy(40.dp, Alignment.CenterHorizontally)) {
                    Key("Up next", view == DialView.QUEUE, case, night) { if (view == DialView.QUEUE) view = DialView.SONG else open(DialView.QUEUE) }
                    Key("Devices", view == DialView.DEVICES, case, night) { if (view == DialView.DEVICES) view = DialView.SONG else open(DialView.DEVICES) }
                }
                Screen(case, lcd, Modifier.offset(left, lcdTop).size(304.dp, lcdHeight)) {
                    when {
                        items != null -> List(view, items, row, lcd, if (lcdHeight < 200.dp) VISIBLE - 1 else VISIBLE) { i -> row = i; items[i].pick() }
                        !connected -> Words(if (state.connection == Connection.LOADING) "" else "Connect Spotify", if (state.connection == Connection.LOADING) "" else "Press the middle of the dial.", lcd)
                        playback.track == null -> Words(
                            if (state.spotifyPausedUntil > 0) "Spotify is taking a break" else if (state.offline) "No internet" else "Nothing playing",
                            if (state.spotifyPausedUntil > 0) "Settings > Music shows until when." else "Press play here or in Spotify.", lcd,
                        )
                        view == DialView.LYRICS -> LyricsLines(state, { position.value }, lcd, level)
                        else -> Song(state, music, { position.value }, lcd, night, level, tight = wide && !music)
                    }
                }
                if (!music) {
                    val now by rememberNow(seconds = false, fixedTime)
                    val time = now.format(DateTimeFormatter.ofPattern(if (state.settings.use24Hour) "HH:mm" else "hh:mm"))
                    HoleClock(if (time.startsWith("0")) " " + time.drop(1) else time, case, night, Modifier.offset(left, if (wide) 208.dp else 250.dp))
                }
                Row(
                    Modifier.offset(left, if (wide) (if (music) 284.dp else 288.dp) else if (music) 330.dp else 336.dp).size(304.dp, 60.dp).padding(horizontal = 14.dp),
                    Arrangement.SpaceBetween, Alignment.CenterVertically,
                ) {
                    RoundButton("Previous song", 54, case, night, actions::previous) { skip(it, back = true) }
                    RoundButton(if (playback.playing) "Pause" else "Play", 60, case, night, actions::togglePlay) { if (playback.playing) pause(it) else play(it) }
                    RoundButton("Next song", 54, case, night, actions::next) { skip(it, back = false) }
                }
                Dial(
                    case, night, { playback.track?.durationMs?.takeIf { it > 0 }?.let { position.value.toFloat() / it } ?: 0f }, ::turn,
                    centreLabel = if (items != null) "Select" else if (!connected) "Connect Spotify" else if (view == DialView.LYRICS) "Show the cover" else "Show lyrics",
                    onCentre = ::centre, volume = playback.device?.volume, onVolume = actions::setVolume,
                    modifier = Modifier.offset(if (wide) 420.dp else 20.dp, if (wide) 20.dp else 424.dp),
                )
                val cornerTop = if (wide) 304.dp else 704.dp
                Corner(if (view == DialView.MENU) "Close menu" else "Menu", Modifier.offset(if (wide) 394.dp else 2.dp, cornerTop), { if (view == DialView.MENU) view = DialView.SONG else open(DialView.MENU) }) {
                    val ink = case.print.dim(night)
                    for (i in -1..1) drawRect(ink, Offset(center.x - 12.dp.toPx(), center.y + (i * 7 - 1.25f).dp.toPx()), Size(24.dp.toPx(), 2.5.dp.toPx()))
                }
                if (music) Corner(if (state.liked == true) "Remove like" else "Like", Modifier.offset(if (wide) 704.dp else 302.dp, cornerTop), actions::toggleLike) {
                    heart(case.print.dim(night), filled = state.liked == true)
                }
            }
        }
    }
}

// ---- The case ---------------------------------------------------------------------------------------

@Composable
private fun Key(label: String, on: Boolean, case: Case, night: Boolean, onClick: () -> Unit) = Column(
    Modifier.size(92.dp, 48.dp).clickable(role = Role.Button, onClick = onClick).semantics { selected = on },
    Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Box(Modifier.size(7.dp).background(if (on) Lime else case.hole, CircleShape))
    DotText(label, 17, 20, case.print.dim(night))
}

@Composable
private fun RoundButton(label: String, size: Int, case: Case, night: Boolean, onClick: () -> Unit, symbol: DrawScope.(Color) -> Unit) {
    val ink = if (night) Color(0xFFF0F4F2).dim(true) else case.mark
    Canvas(Modifier.size(size.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }) {
        val r = this.size.minDimension / 2 - 1.dp.toPx()
        drawCircle(case.edge, r, center + Offset(0f, 1.dp.toPx()))
        drawCircle(case.seam)
        drawCircle(Brush.radialGradient(0f to case.dish[0].dim(night), 0.45f to case.dish[1].dim(night), 1f to case.dish[2].dim(night), center = center + Offset(r * 0.12f, r * 0.56f), radius = r * 1.75f), r)
        drawCircle(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.32f), 0.3f to Color.Transparent), r)
        symbol(ink)
    }
}

@Composable
private fun Corner(label: String, modifier: Modifier, onClick: () -> Unit, symbol: DrawScope.() -> Unit) =
    Canvas(modifier.size(56.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }) { symbol() }

private fun DrawScope.triangle(ink: Color, from: Float, to: Float, half: Float) =
    drawPath(Path().apply { moveTo(center.x + from.dp.toPx(), center.y - half.dp.toPx()); lineTo(center.x + from.dp.toPx(), center.y + half.dp.toPx()); lineTo(center.x + to.dp.toPx(), center.y); close() }, ink)

private fun DrawScope.play(ink: Color) = triangle(ink, -7f, 9f, 9.5f)
private fun DrawScope.pause(ink: Color) = listOf(-7.4f, 2.1f).forEach { drawRect(ink, Offset(center.x + it.dp.toPx(), center.y - 9.5.dp.toPx()), Size(5.3.dp.toPx(), 19.dp.toPx())) }
private fun DrawScope.skip(ink: Color, back: Boolean) {
    val s = if (back) -1f else 1f
    triangle(ink, -9.6f * s, -1.2f * s, 7.2f)
    triangle(ink, -0.8f * s, 7.6f * s, 7.2f)
    val x = if (back) -9.6f else 7.6f
    drawRect(ink, Offset(center.x + x.dp.toPx(), center.y - 7.2.dp.toPx()), Size(2.dp.toPx(), 14.4.dp.toPx()))
}

private fun DrawScope.heart(ink: Color, filled: Boolean) {
    val u = 1.3.dp.toPx()
    fun x(v: Float) = center.x + (v - 10f) * u
    fun y(v: Float) = center.y + (v - 9.5f) * u
    val path = Path().apply {
        moveTo(x(10f), y(16.5f))
        cubicTo(x(6f), y(12.6f), x(1.5f), y(9.5f), x(1.5f), y(6.2f))
        cubicTo(x(1.5f), y(1.6f), x(7.6f), y(0.4f), x(10f), y(4.2f))
        cubicTo(x(12.4f), y(0.4f), x(18.5f), y(1.6f), x(18.5f), y(6.2f))
        cubicTo(x(18.5f), y(9.5f), x(14f), y(12.6f), x(10f), y(16.5f))
        close()
    }
    if (filled) drawPath(path, ink)
    drawPath(path, ink, style = Stroke(1.8f * u))
}

// ---- The screen -------------------------------------------------------------------------------------

/** Printed twice, a hair apart: the font has one thin weight, which is hard to read across a desk. */
@Composable
private fun DotText(text: String, size: Int, line: Int, color: Color, modifier: Modifier = Modifier, maxLines: Int = 1) {
    val hair = with(LocalDensity.current) { 0.5.dp.toPx() }
    Text(
        text, modifier, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        style = TextStyle(fontFamily = DotFont, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight.Normal, shadow = Shadow(color, Offset(hair, 0f), 0.01f)),
    )
}

@Composable
private fun Screen(case: Case, lcd: Lcd, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) = Box(
    modifier.drawBehind {
        val b = 5.dp.toPx()
        val round = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx())
        val frame = Size(size.width + b * 2, size.height + b * 2)
        drawRoundRect(case.edge, Offset(-b, -b + 1.5.dp.toPx()), frame, round)
        drawRoundRect(case.bezel, Offset(-b, -b), frame, round)
    }.clip(RoundedCornerShape(6.dp)).background(lcd.paper),
) {
    Box(Modifier.fillMaxWidth().height(6.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.25f), Color.Transparent))))
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp), content = content)
}

@Composable
private fun Line(text: String, color: Color, modifier: Modifier = Modifier) = DotText(text, 16, 20, color, modifier)

@Composable
private fun Bar(fraction: () -> Float, ink: Color) = Canvas(Modifier.fillMaxWidth().height(10.dp)) {
    val b = 2.dp.toPx()
    drawRect(ink, Offset(b / 2, b / 2), Size(size.width - b, size.height - b), style = Stroke(b))
    drawRect(ink, Offset(b * 1.5f, b * 1.5f), Size((size.width - b * 3) * fraction().coerceIn(0f, 1f), size.height - b * 3))
}

/** Its own small scope, so a passing second redraws two numbers and nothing else. */
@Composable
private fun Times(state: AppState, position: () -> Long, remaining: Boolean, ink: Color, level: Float?) {
    val length = state.playback.track?.durationMs ?: 0
    val seconds by remember(position, state.playback) { derivedStateOf { position() / 1000 } }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Line(if (level != null) "Volume" else duration(seconds * 1000), ink)
        Line(if (level != null) "${level.roundToInt()}%" else if (remaining) "-" + duration(length - seconds * 1000) else duration(length), ink)
    }
}

@Composable
private fun ColumnScope.Song(state: AppState, music: Boolean, position: () -> Long, lcd: Lcd, night: Boolean, level: Float?, tight: Boolean) {
    val track = state.playback.track ?: return
    val cover = rememberDots(track.thumbUrl ?: track.artUrl, night)
    if (!music) Row(Modifier.fillMaxWidth().height(20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Line(state.playback.device?.name ?: if (state.playback.live) "" else "Last played", lcd.ink, Modifier.weight(1f))
        BatteryMark(state.battery.level, lcd.ink)
    }
    Row(if (music) Modifier.weight(1f) else Modifier.padding(top = if (tight) 4.dp else 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Cover(cover, lcd.ink, Modifier.size(if (music) 96.dp else 76.dp).border(1.dp, lcd.ink))
        Column(Modifier.weight(1f), Arrangement.spacedBy(if (tight) 3.dp else 6.dp)) {
            DotText(track.title, 22, if (tight) 24 else 26, lcd.ink, maxLines = if (music) 3 else 2)
            Line(track.artist, lcd.soft)
        }
    }
    if (!music) Spacer(Modifier.weight(1f))
    if (!music || level != null) Bar({ if (level != null) level / 100 else position().toFloat() / track.durationMs.coerceAtLeast(1) }, lcd.ink)
    Spacer(Modifier.height(if (music && level == null) 0.dp else 6.dp))
    Times(state, position, remaining = music, lcd.ink, level)
}

@Composable
private fun BatteryMark(level: Int?, ink: Color) = Canvas(Modifier.size(26.dp, 12.dp).semantics { contentDescription = "Battery ${level ?: "unknown"} percent" }) {
    val u = size.height / 12
    drawRect(ink, Offset(u, u), Size(21 * u, 10 * u), style = Stroke(2 * u))
    drawRect(ink, Offset(24 * u, 3 * u), Size(2 * u, 6 * u))
    val bars = ((level ?: 0) + 24) / 25
    for (i in 0 until bars.coerceAtMost(4)) drawRect(ink, Offset((3 + i * 4.4f) * u, 3 * u), Size(3.4f * u, 6 * u))
}

@Composable
private fun ColumnScope.LyricsLines(state: AppState, position: () -> Long, lcd: Lcd, level: Float?) {
    val found = state.lyrics as? LyricsState.Found
    if (found == null) {
        val text = when (state.lyrics) { LyricsState.Loading -> "Looking for lyrics" ; LyricsState.Instrumental -> "Instrumental"; LyricsState.Offline -> "Couldn't load lyrics"; else -> "No lyrics for this song" }
        Words(text, state.playback.track?.title.orEmpty(), lcd, Modifier.weight(1f))
    } else {
        val lines = found.lyrics.lines
        val length = state.playback.track?.durationMs ?: 0
        val at by remember(found, position, state.playback, state.lyricsOffset) {
            derivedStateOf {
                if (found.lyrics.synced) found.lyrics.lineAt(position() + 150 + state.lyricsOffset)
                else if (length > 0) (lines.size * position() / length).toInt().coerceIn(0, lines.lastIndex) else 0 // Untimed: roughly follows the song.
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
            Line(lines.getOrNull(at - 1)?.text.orEmpty(), lcd.soft)
            DotText(lines.getOrNull(at)?.text?.ifBlank { "..." } ?: "...", 22, 26, lcd.ink, maxLines = 3)
            Line(lines.getOrNull(at + 1)?.text.orEmpty(), lcd.soft)
        }
    }
    if (level != null) Bar({ level / 100 }, lcd.ink)
}

@Composable
private fun Words(title: String, detail: String, lcd: Lcd, modifier: Modifier = Modifier) = Column(modifier.fillMaxSize(), Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
    DotText(title, 22, 26, lcd.ink, maxLines = 2)
    DotText(detail, 16, 20, lcd.soft, maxLines = 2)
}

@Composable
private fun ColumnScope.List(view: DialView, items: List<Item>, row: Int, lcd: Lcd, visible: Int, onPick: (Int) -> Unit) {
    Line(when (view) { DialView.QUEUE -> "Up next"; DialView.DEVICES -> "Play on"; else -> "Menu" }, lcd.ink)
    Box(Modifier.padding(top = 4.dp, bottom = 4.dp).fillMaxWidth().height(2.dp).background(lcd.ink))
    if (items.isEmpty()) {
        Words(if (view == DialView.QUEUE) "Nothing up next" else "No devices found", if (view == DialView.QUEUE) "" else "Open Spotify on one of them.", lcd, Modifier.weight(1f))
        return
    }
    val first = firstRow(row, items.size, visible)
    items.subList(first, minOf(first + visible, items.size)).forEachIndexed { i, item ->
        val on = first + i == row
        Row(
            // Edge to edge, past the padding.
            Modifier.requiredWidth(304.dp).height(30.dp).background(if (on) lcd.ink else Color.Transparent)
                .clickable(role = Role.Button) { onPick(first + i) }.semantics { selected = on }.padding(horizontal = 14.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            val ink = if (on) lcd.paper else lcd.ink
            Line(item.label, ink, Modifier.weight(1f))
            if (item.value.isNotEmpty()) Line(item.value, ink)
        }
    }
}

/** Keeps the chosen row in view, near the middle when there are rows on both sides. */
internal fun firstRow(row: Int, count: Int, visible: Int) = (row - visible / 2).coerceIn(0, (count - visible).coerceAtLeast(0))
