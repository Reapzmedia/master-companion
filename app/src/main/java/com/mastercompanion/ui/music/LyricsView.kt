package com.mastercompanion.ui.music

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mastercompanion.data.lyrics.Lyrics
import com.mastercompanion.data.lyrics.LyricsSource
import com.mastercompanion.data.lyrics.LyricsState
import com.mastercompanion.data.spotify.Playback
import com.mastercompanion.ui.common.BarHeight
import com.mastercompanion.ui.common.Button
import com.mastercompanion.ui.common.FitText
import com.mastercompanion.ui.common.LocalPageActive
import com.mastercompanion.ui.common.Message
import com.mastercompanion.ui.common.RailWidth
import com.mastercompanion.ui.common.clearOfNotch
import com.mastercompanion.ui.common.fades
import com.mastercompanion.ui.common.makesRoom
import com.mastercompanion.ui.common.rememberPosition
import com.mastercompanion.ui.theme.Type
import com.mastercompanion.ui.theme.look
import com.mastercompanion.ui.theme.palette
import com.mastercompanion.ui.theme.rounded
import kotlinx.coroutines.delay

val LyricsStyleNames = listOf("Side by side", "Flow", "Spotlight", "Karaoke", "Poster")
private const val SIDE = 0
private const val FLOW = 1
private const val SPOTLIGHT = 2
private const val KARAOKE = 3
private const val POSTER = 4

@Composable
internal fun LyricsView(v: MusicContext, wide: Boolean) {
    if (v.state.settings.lyricsStyle == SIDE && wide) {
        Row(Modifier.fillMaxSize().clearOfNotch().makesRoom().padding(start = 16.dp, end = 24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            MiniPlayer(v, Modifier.width(272.dp).fillMaxHeight().padding(vertical = 16.dp))
            LyricsBody(v, Modifier.weight(1f).fillMaxHeight())
        }
        return
    }
    // The words get the whole screen. The player floats over them and fades with the other controls.
    Box(Modifier.fillMaxSize()) {
        LyricsBody(v, Modifier.fillMaxSize().clearOfNotch().makesRoom().padding(horizontal = 24.dp))
        Column(
            Modifier.align(Alignment.BottomCenter).fades(slide = 24.dp).fillMaxWidth()
                .background(Brush.verticalGradient(0f to palette.bg.copy(alpha = 0f), 0.4f to palette.bg.copy(alpha = 0.88f), 1f to palette.bg))
                .clearOfNotch().padding(start = if (wide) RailWidth + 16.dp else 24.dp, end = 24.dp, top = 36.dp, bottom = if (wide) 12.dp else BarHeight),
        ) {
            SeekBar(v, times = false)
            SongStrip(v, wide)
        }
    }
}

/** True for lyrics that are fading out. They must not follow the new song on their way. */
private val LocalLeaving = compositionLocalOf { false }

/** One song's lyrics melt into the next. Only layers fade, nothing is laid out again. */
@OptIn(ExperimentalAnimationApi::class)
@Composable
private fun LyricsBody(v: MusicContext, modifier: Modifier) = AnimatedContent(
    v.state.lyrics, modifier,
    transitionSpec = { fadeIn(tween(420, delayMillis = 120)) togetherWith fadeOut(tween(260)) using null },
    contentAlignment = Alignment.Center, label = "lyrics",
) { state ->
    CompositionLocalProvider(LocalLeaving provides (transition.targetState == EnterExitState.PostExit)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LyricsContent(v, state) }
    }
}

/** Most songs are found at once. A spinner that only flashes up would be the one thing that isn't smooth. */
@Composable
private fun PatientLoading() {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(700); shown = true }
    if (shown) Loading()
}

@Composable
private fun LyricsContent(v: MusicContext, state: LyricsState) {
    when (state) {
        LyricsState.Loading -> PatientLoading()
        is LyricsState.None -> Message(noLyrics(v.state.lyricsSource), whyNoLyrics(v.state.lyricsSource, state)) {
            Button("Change source", { v.open(MusicPanel.LYRICS_SOURCE) })
        }
        LyricsState.Instrumental -> Message("Instrumental", "This one has no words.")
        LyricsState.Offline -> Message("Couldn't load lyrics", "They load by themselves once ${v.state.lyricsSource?.label ?: "a lyrics source"} can be reached.") {
            if (v.state.lyricsSource != null) Button("Change source", { v.open(MusicPanel.LYRICS_SOURCE) })
        }
        is LyricsState.Found -> {
            val lyrics = state.lyrics
            val style = v.state.settings.lyricsStyle
            // Without timestamps nobody knows which line is being sung, so those are always a plain list.
            if (!lyrics.synced || style <= FLOW) Lines(v, lyrics, state.source, centered = style != SIDE)
            else {
                val current = rememberLine(v, lyrics)
                when (style) {
                    SPOTLIGHT -> Spotlight(v, lyrics, current)
                    KARAOKE -> Karaoke(v, lyrics, current)
                    POSTER -> Poster(v, lyrics, current)
                }
            }
        }
    }
}

private fun noLyrics(picked: LyricsSource?) = if (picked == null) "No lyrics for this song" else "No lyrics on ${picked.label}"

private fun whyNoLyrics(picked: LyricsSource?, state: LyricsState.None) = when {
    picked != null -> "Another source may have this song."
    state.unreachable.isNotEmpty() -> "${state.unreachable.joinToString(" and ") { it.label }} couldn't be reached. The app tries again in a few minutes."
    else -> "None of the lyrics sources has it. Anyone can add words at lrclib.net."
}

/** The line being sung. Lines change a touch early, which feels on time. */
@Composable
private fun rememberLine(v: MusicContext, lyrics: Lyrics): State<Int> {
    val position = rememberPosition(v.state.playback)
    val leaving by rememberUpdatedState(LocalLeaving.current)
    return remember(lyrics, position) {
        var last = -1
        derivedStateOf { if (leaving) last else lyrics.lineAt(position.value + 150 + v.state.lyricsOffset).also { last = it } }
    }
}

@Composable
private fun big(v: MusicContext, size: Int): TextStyle {
    val scaled = size * listOf(0.8f, 1f, 1.25f)[v.state.settings.lyricsSize.coerceIn(0, 2)]
    return Type.title.copy(fontSize = scaled.sp, lineHeight = (scaled * 1.22f).sp)
}

private fun Lyrics.words(i: Int) = lines.getOrNull(i)?.text?.ifEmpty { "♪" }.orEmpty()

/** A scrolling list that follows the song. Tap a line to jump there. */
@Composable
private fun Lines(v: MusicContext, lyrics: Lyrics, source: LyricsSource, centered: Boolean) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val playback = v.state.playback
    val current by rememberLine(v, lyrics)
    val list = rememberLazyListState()
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var following by remember { mutableStateOf(true) }
    // Scrolling by hand wins for a few seconds, then the song takes over again.
    LaunchedEffect(dragged) { if (dragged) following = false else { delay(4_000); following = true } }
    LaunchedEffect(lyrics) { if (current < 0) list.scrollToItem(0) }
    LaunchedEffect(current, following) {
        if (current < 0 || !following) return@LaunchedEffect
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == current }
        if (item != null) list.animateScrollBy(item.offset.toFloat(), tween(650, easing = FastOutSlowInEasing)) else list.scrollToItem(current)
    }
    val style = if (lyrics.synced) big(v, if (centered) 30 else 26) else big(v, 19).copy(fontWeight = FontWeight.Medium, fontFamily = look.body)
    LazyColumn(
        state = list, modifier = Modifier.fillMaxSize(),
        // Keeps the line being sung about a third of the way down.
        contentPadding = if (lyrics.synced) PaddingValues(top = maxHeight * 0.34f, bottom = maxHeight * 0.6f) else PaddingValues(top = 28.dp, bottom = 140.dp),
    ) {
        itemsIndexed(lyrics.lines) { i, line ->
            val active = i == current
            val distance = if (i > current) i - current else (current - i) + 1
            val alpha by animateFloatAsState(if (!lyrics.synced || active) 1f else (0.62f - distance * 0.1f).coerceAtLeast(0.2f), tween(500), label = "alpha")
            val scale = animateFloatAsState(if (!lyrics.synced || active) 1f else 0.9f, spring(0.8f, 180f), label = "scale")
            val color by animateColorAsState(if (active) v.tint else palette.text, tween(400), label = "color")
            Text(
                line.text.ifEmpty { if (lyrics.synced) "♪" else "" },
                Modifier.fillMaxWidth().clip(rounded(10.dp))
                    .then(if (lyrics.synced && playback.live) Modifier.clickable { v.actions.seek(line.atMs); following = true } else Modifier)
                    .graphicsLayer {
                        this.alpha = alpha
                        scaleX = scale.value
                        scaleY = scale.value
                        transformOrigin = TransformOrigin(if (centered) 0.5f else 0f, 0.5f)
                    }
                    .padding(vertical = if (lyrics.synced) 8.dp else 3.dp),
                style = style, color = color, textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            )
        }
        item {
            Text("Lyrics from ${source.label}", Modifier.fillMaxWidth().padding(top = 28.dp), style = Type.small, color = palette.dim, textAlign = if (centered) TextAlign.Center else TextAlign.Start)
        }
    }
}

/** One line at a time, large, with the next one waiting underneath. */
@Composable
private fun Spotlight(v: MusicContext, lyrics: Lyrics, current: State<Int>) = AnimatedContent(
    current.value,
    transitionSpec = {
        (fadeIn(tween(450)) + slideInVertically(tween(550, easing = FastOutSlowInEasing)) { it / 4 } + scaleIn(tween(550, easing = FastOutSlowInEasing), 0.9f)) togetherWith
            (fadeOut(tween(300)) + slideOutVertically(tween(450)) { -it / 4 }) using SizeTransform(clip = false)
    },
    contentAlignment = Alignment.Center, label = "spotlight",
) { i ->
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(lyrics.words(i), style = big(v, 46), color = v.tint, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
        Text(lyrics.words(i + 1), Modifier.padding(top = 20.dp), style = big(v, 20), color = palette.dim, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Fills the line from left to right. The source has a time per line, not per word, so the pace is even. */
@Composable
private fun Karaoke(v: MusicContext, lyrics: Lyrics, current: State<Int>) {
    val position = rememberSmoothPosition(v.state.playback)
    val offset by rememberUpdatedState(v.state.lyricsOffset)
    AnimatedContent(
        current.value,
        transitionSpec = {
            (fadeIn(tween(350)) + slideInVertically(tween(480, easing = FastOutSlowInEasing)) { it / 3 }) togetherWith
                (fadeOut(tween(260)) + slideOutVertically(tween(480, easing = FastOutSlowInEasing)) { -it / 3 }) using SizeTransform(clip = false)
        },
        label = "karaoke",
    ) { i ->
        val words = lyrics.words(i)
        val from = lyrics.lines.getOrNull(i)?.atMs ?: 0
        val until = lyrics.lines.getOrNull(i + 1)?.atMs ?: (from + 5_000)
        // Before a long break the singer finishes well before the next line starts.
        val length = (until - from).coerceAtMost(900L + words.length * 110L).coerceAtLeast(300L)
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        val lit = v.tint
        Column(Modifier.fillMaxSize(), Arrangement.Center) {
            Text(lyrics.words(i - 1), Modifier.padding(bottom = 14.dp), style = big(v, 20), color = palette.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                words,
                Modifier.drawWithContent {
                    drawContent()
                    val text = layout ?: return@drawWithContent
                    if (i < 0) return@drawWithContent
                    val done = ((position.value + offset - from) / length.toFloat()).coerceIn(0f, 1f)
                    val lines = 0 until text.lineCount
                    var left = done * lines.sumOf { (text.getLineRight(it) - text.getLineLeft(it)).toDouble() }.toFloat()
                    for (line in lines) {
                        if (left <= 0) break
                        val width = text.getLineRight(line) - text.getLineLeft(line)
                        clipRect(text.getLineLeft(line), text.getLineTop(line), text.getLineLeft(line) + minOf(left, width), text.getLineBottom(line)) { drawText(text, lit) }
                        left -= width
                    }
                },
                style = big(v, 44), color = palette.text.copy(alpha = 0.3f), maxLines = 4, onTextLayout = { layout = it },
            )
            Text(lyrics.words(i + 1), Modifier.padding(top = 18.dp), style = big(v, 20), color = palette.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Moves every frame. Only read it while drawing. */
@Composable
private fun rememberSmoothPosition(playback: Playback): State<Long> {
    val position = remember { mutableLongStateOf(0) }
    val active = LocalPageActive.current
    val leaving = LocalLeaving.current
    LaunchedEffect(playback, active, leaving) {
        if (leaving) return@LaunchedEffect
        position.longValue = playback.positionAt(SystemClock.elapsedRealtime())
        while (playback.playing && active) withFrameNanos { position.longValue = playback.positionAt(SystemClock.elapsedRealtime()) }
    }
    return position
}

/** Each line becomes a poster: rows of words as wide as the screen, landing one after another. */
@Composable
private fun Poster(v: MusicContext, lyrics: Lyrics, current: State<Int>) = AnimatedContent(
    current.value, transitionSpec = { fadeIn(tween(120)) togetherWith fadeOut(tween(220)) }, label = "poster",
) { i ->
    val rows = remember(i, lyrics) { posterRows(lyrics.words(i)) }
    val longest = rows.indices.maxByOrNull { rows[it].length }
    Column(Modifier.fillMaxSize().padding(vertical = 16.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        rows.forEachIndexed { n, row ->
            val landed = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                delay(n * 110L)
                landed.animateTo(1f, spring(0.72f, 240f))
            }
            FitText(
                row, Type.title.copy(fontWeight = if (n == longest) look.hourWeight else look.minuteWeight, fontFamily = look.titles),
                Modifier.weight(1f, fill = false).graphicsLayer {
                    alpha = landed.value.coerceIn(0f, 1f)
                    translationY = (1 - landed.value) * 48.dp.toPx()
                    scaleX = 0.92f + 0.08f * landed.value
                    scaleY = scaleX
                },
                color = if (n == longest) v.tint else palette.text, maxSize = 150.dp,
            )
        }
    }
}

/** Splits a line into one to four rows of similar length. */
internal fun posterRows(line: String): List<String> {
    val words = line.split(' ').filter { it.isNotBlank() }
    val count = when { line.length <= 9 -> 1; line.length <= 24 -> 2; line.length <= 48 -> 3; else -> 4 }.coerceAtMost(words.size)
    if (count <= 1) return listOf(line)
    val rows = mutableListOf<String>()
    var rest = words
    for (left in count downTo 1) {
        val target = rest.sumOf { it.length + 1 } / left.toFloat()
        var take = 1
        while (left > 1 && take < rest.size - (left - 1) && rest.take(take + 1).sumOf { it.length + 1 } <= target + 2) take++
        if (left == 1) take = rest.size
        rows += rest.take(take).joinToString(" ")
        rest = rest.drop(take)
    }
    return rows
}
