package com.mastercompanion.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.mastercompanion.ui.common.Drift
import com.mastercompanion.ui.common.FitText
import com.mastercompanion.ui.common.LocalPageActive
import com.mastercompanion.ui.theme.Type
import com.mastercompanion.ui.theme.look
import com.mastercompanion.ui.theme.palette
import com.mastercompanion.ui.theme.rounded
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

val ClockNames = listOf("Digital", "Analog", "Flip", "Words", "Seconds", "Stacked", "Orbit", "Dots", "Rings")
private val WithSeconds = setOf(1, 4, 6, 8)

/** The current time, ticking exactly on the minute or second. Replaced by a fixed time in tests. */
@Composable
fun rememberNow(seconds: Boolean, fixed: LocalDateTime? = null): State<LocalDateTime> =
    produceState(fixed ?: LocalDateTime.now(), seconds, fixed) {
        if (fixed != null) return@produceState
        while (true) {
            value = LocalDateTime.now()
            val period = if (seconds) 1_000L else 60_000L
            delay(period - System.currentTimeMillis() % period + 5)
        }
    }

@Composable
fun Clock(style: Int, h24: Boolean, modifier: Modifier = Modifier, fixed: LocalDateTime? = null) {
    val now by rememberNow(seconds = style in WithSeconds && LocalPageActive.current, fixed)
    val spoken = now.format(DateTimeFormatter.ofPattern(if (h24) "HH:mm" else "h:mm a"))
    Box(modifier.clearAndSetSemantics { contentDescription = spoken }, contentAlignment = Alignment.Center) {
        when (style) {
            1 -> AnalogClock(now)
            2 -> FlipClock(now, h24)
            3 -> WordClock(now)
            4 -> SecondsClock(now, h24)
            5 -> StackedClock(now, h24)
            6 -> OrbitClock(now, h24)
            7 -> DotClock(now, h24)
            8 -> RingClock(now, h24)
            else -> DigitalClock(now, h24)
        }
    }
}

private fun hour(now: LocalDateTime, h24: Boolean) = if (h24) "%02d".format(Locale.ROOT, now.hour) else "${(now.hour + 11) % 12 + 1}"
private fun minute(now: LocalDateTime) = two(now.minute)
private fun two(n: Int) = "%02d".format(Locale.ROOT, n)

/** One line of time. Each part has its own weight, and only the digits that change move. */
@Composable
private fun TimeLine(parts: List<Pair<String, FontWeight>>, modifier: Modifier = Modifier.fillMaxSize(), color: Color = if (look.segments) palette.accent else palette.text) {
    val look = look
    val style = if (look.segments) Type.clock else Type.clock.copy(letterSpacing = (-0.03).em)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val shape = parts.map { (text, weight) -> text.replace(Regex("[0-9!]"), "8") to weight }
        val size = remember(shape, style, constraints, density) {
            with(density) {
                val width = shape.sumOf { (text, weight) -> measurer.measure(text, style.copy(fontSize = 100f.toSp(), fontWeight = weight), softWrap = false).size.width }
                // Digits are about 0.72 em tall; segment digits fill the whole em.
                val byHeight = constraints.maxHeight / if (look.segments) 1.02f else 0.80f
                minOf(100f * constraints.maxWidth / width * 0.985f, byHeight).toSp()
            }
        }
        val sized = style.copy(fontSize = size, lineHeight = size)
        Row(Modifier.wrapContentSize(unbounded = true)) {
            parts.forEach { (text, weight) ->
                text.forEach { c ->
                    val digit = sized.copy(fontWeight = weight)
                    if (look.segments) Box {
                        // Unlit segments. "!" is a blank as wide as a digit in this font.
                        if (c != ':') Text("8", style = digit, color = color.copy(alpha = 0.10f), maxLines = 1, softWrap = false)
                        Text("$c", style = digit, color = color, maxLines = 1, softWrap = false)
                    } else if (c == ':') Text(":", style = digit, color = color, maxLines = 1, softWrap = false)
                    else Drift(c, fraction = 4, millis = 520) { Text("$it", style = digit, color = color, maxLines = 1, softWrap = false) }
                }
            }
        }
    }
}

/** Most designs draw heavy hours and light minutes, so the hour reads from across the room. */
@Composable
private fun DigitalClock(now: LocalDateTime, h24: Boolean, modifier: Modifier = Modifier.fillMaxSize()) = TimeLine(
    listOf((if (look.segments) hour(now, h24).padStart(2, '!') else hour(now, h24)) to look.hourWeight, ":${minute(now)}" to look.minuteWeight), modifier,
)

@Composable
private fun SecondsClock(now: LocalDateTime, h24: Boolean) = TimeLine(
    listOf((if (look.segments) hour(now, h24).padStart(2, '!') else hour(now, h24)) + ":${minute(now)}:${two(now.second)}" to look.minuteWeight),
)

@Composable
private fun StackedClock(now: LocalDateTime, h24: Boolean) = Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
    TimeLine(listOf(hour(now, h24).let { if (look.segments) it.padStart(2, '!') else it } to look.hourWeight), Modifier.weight(1f).padding(bottom = 6.dp))
    TimeLine(listOf(minute(now) to look.minuteWeight), Modifier.weight(1f).padding(top = 6.dp), palette.accent)
}

/** The time inside a circle that fills once a minute. */
@Composable
private fun OrbitClock(now: LocalDateTime, h24: Boolean) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    val p = palette
    val angle = sweep(now.second * 6f, now.second == 0)
    Canvas(Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true)) {
        val stroke = 5.dp.toPx()
        val r = size.minDimension / 2 - 9.dp.toPx()
        drawCircle(p.line, r, style = Stroke(stroke / 2))
        val corner = Offset(center.x - r, center.y - r)
        drawArc(p.accent, -90f, angle.value, false, corner, Size(r * 2, r * 2), style = Stroke(stroke, cap = StrokeCap.Round))
        rotate(angle.value) { drawCircle(p.accent, 8.dp.toPx(), Offset(center.x, center.y - r)) }
    }
    DigitalClock(now, h24, Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true).padding(34.dp))
}

/** Moves on with a small swing each second instead of redrawing 60 times a second all day. */
@Composable
private fun sweep(target: Float, restart: Boolean): State<Float> {
    val value = remember { Animatable(target) }
    LaunchedEffect(target) {
        if (restart && value.value > 180f) { value.animateTo(360f, tween(420, easing = FastOutSlowInEasing)); value.snapTo(0f) }
        else value.animateTo(target, spring(dampingRatio = 0.6f, stiffness = 260f))
    }
    return value.asState()
}

/** Hours, minutes and seconds as three circles around the time. */
@Composable
private fun RingClock(now: LocalDateTime, h24: Boolean) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    val p = palette
    val seconds = sweep(now.second * 6f, now.second == 0)
    val minutes = animateFloatAsState((now.minute + now.second / 60f) * 6f, tween(700), label = "minutes")
    val hours = (now.hour % 12 + now.minute / 60f) * 30f
    Canvas(Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true)) {
        val width = size.minDimension * 0.05f
        fun ring(index: Int, degrees: Float, color: Color) {
            val r = size.minDimension / 2 - width * (0.6f + index * 1.5f)
            drawCircle(color.copy(alpha = 0.14f), r, style = Stroke(width))
            drawArc(color, -90f, degrees.coerceAtLeast(0.1f), false, Offset(center.x - r, center.y - r), Size(r * 2, r * 2), style = Stroke(width, cap = StrokeCap.Round))
        }
        ring(0, hours, p.text)
        ring(1, minutes.value, p.accent)
        ring(2, seconds.value, p.dim)
    }
    DigitalClock(now, h24, Modifier.fillMaxHeight(0.5f).aspectRatio(1f, matchHeightConstraintsFirst = true).padding(6.dp))
}

private val DOTS = listOf( // 5 x 7, one row per number, highest bit on the left.
    listOf(14, 17, 17, 17, 17, 17, 14), listOf(4, 12, 4, 4, 4, 4, 14), listOf(14, 17, 1, 2, 4, 8, 31), listOf(31, 2, 4, 2, 1, 17, 14),
    listOf(2, 6, 10, 18, 31, 2, 2), listOf(31, 16, 30, 1, 1, 17, 14), listOf(6, 8, 16, 30, 17, 17, 14), listOf(31, 1, 2, 4, 8, 8, 8),
    listOf(14, 17, 17, 14, 17, 17, 14), listOf(14, 17, 17, 15, 1, 2, 12),
)

/** A dot-matrix board. Dots grow and shrink as the digits change. */
@Composable
private fun DotClock(now: LocalDateTime, h24: Boolean) {
    val p = palette
    val text = hour(now, h24).padStart(2, ' ') + minute(now)
    var from by remember { mutableStateOf(text) }
    var to by remember { mutableStateOf(text) }
    val change = remember { Animatable(1f) }
    LaunchedEffect(text) {
        if (text == to) return@LaunchedEffect
        from = to
        to = text
        change.snapTo(0f)
        change.animateTo(1f, tween(600))
    }
    Canvas(Modifier.fillMaxSize()) {
        val columns = 25 // Four digits of 5, gaps of 1, and 2 for the colon.
        val cell = minOf(size.width / columns, size.height / 7)
        val left = (size.width - cell * columns) / 2 + cell / 2
        val top = (size.height - cell * 7) / 2 + cell / 2
        fun lit(c: Char, row: Int, column: Int) = c.isDigit() && DOTS[c - '0'][row] shr (4 - column) and 1 == 1
        for (d in 0..3) {
            val x0 = d * 6 + if (d > 1) 2 else 0
            for (row in 0 until 7) for (column in 0 until 5) {
                val a = if (lit(from[d], row, column)) 1f else 0f
                val b = if (lit(to[d], row, column)) 1f else 0f
                val on = a + (b - a) * change.value
                val at = Offset(left + (x0 + column) * cell, top + row * cell)
                drawCircle(p.line, cell * 0.16f, at)
                if (on > 0) drawCircle(if (d < 2) p.text else p.accent, cell * 0.42f * on, at)
            }
        }
        for (row in listOf(2, 4)) drawCircle(p.text, cell * 0.42f, Offset(left + 12 * cell - cell * 0.5f, top + row * cell))
    }
}

@Composable
private fun AnalogClock(now: LocalDateTime) {
    val p = palette
    val second = sweep(now.second * 6f, now.second == 0)
    Canvas(Modifier.fillMaxSize().aspectRatio(1f, matchHeightConstraintsFirst = true)) {
        val r = size.minDimension / 2 * 0.96f
        for (i in 0 until 60) {
            val major = i % 5 == 0
            rotate(i * 6f) {
                drawLine(
                    if (major) p.text else p.line, Offset(center.x, center.y - r),
                    Offset(center.x, center.y - r * if (major) 0.9f else 0.95f),
                    strokeWidth = (if (major) 3.dp else 1.5.dp).toPx(), cap = StrokeCap.Round,
                )
            }
        }
        fun hand(degrees: Float, length: Float, width: Dp, color: Color, tail: Float = 0f) = rotate(degrees) {
            drawLine(color, Offset(center.x, center.y + r * tail), Offset(center.x, center.y - r * length), width.toPx(), StrokeCap.Round)
        }
        hand((now.hour % 12 + now.minute / 60f) * 30f, 0.5f, 9.dp, p.text)
        hand((now.minute + now.second / 60f) * 6f, 0.78f, 5.dp, p.text)
        hand(second.value, 0.84f, 2.dp, p.accent, tail = 0.16f)
        drawCircle(p.accent, 6.dp.toPx())
    }
}

@Composable
private fun FlipClock(now: LocalDateTime, h24: Boolean) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    // Two cards of 1.15 : 1 with a gap.
    val height = minOf(maxHeight, maxWidth / 2.42f)
    Row(horizontalArrangement = Arrangement.spacedBy(height * 0.12f)) {
        FlipCard(hour(now, h24), height)
        FlipCard(minute(now), height)
    }
}

/** The old top half falls away and the new bottom half lands, like a station board. */
@Composable
private fun FlipCard(value: String, height: Dp) {
    var from by remember { mutableStateOf(value) }
    var to by remember { mutableStateOf(value) }
    val turn = remember { Animatable(1f) }
    LaunchedEffect(value) {
        if (value == to) return@LaunchedEffect
        from = to
        to = value
        turn.snapTo(0f)
        turn.animateTo(0.5f, tween(200, easing = FastOutLinearInEasing))
        turn.animateTo(1f, tween(260, easing = LinearOutSlowInEasing))
    }
    val p = palette
    Box(Modifier.height(height).width(height * 1.15f)) {
        val t = turn.value
        Half(to, top = true)
        Half(if (t < 1f) from else to, top = false)
        if (t < 0.5f) Half(from, true, Modifier.graphicsLayer { rotationX = -180f * t; cameraDistance = 24f })
        else if (t < 1f) Half(to, false, Modifier.graphicsLayer { rotationX = 180f * (1 - t); cameraDistance = 24f })
        Box(Modifier.align(Alignment.Center).height(2.dp).width(height * 1.15f).background(p.bg))
    }
}

@Composable
private fun Half(text: String, top: Boolean, modifier: Modifier = Modifier) {
    val p = palette
    Box(
        modifier.fillMaxSize().drawWithContent {
            clipRect(top = if (top) 0f else size.height / 2, bottom = if (top) size.height / 2 else size.height) { this@drawWithContent.drawContent() }
        }.background(if (top) p.raisedHigh else p.raised, rounded(20.dp)).clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        FitText(text, Type.clock.copy(fontWeight = look.hourWeight), Modifier.fillMaxSize(0.94f), widest = "00")
    }
}

@Composable
private fun WordClock(now: LocalDateTime) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    val lines = inWords(now.hour, now.minute)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        lines.forEach { line ->
            Drift(line, fraction = 5) { line ->
            FitText(
                line, Type.title.copy(fontWeight = if (line in HOURS) FontWeight.Bold else FontWeight.Light, textAlign = TextAlign.Center),
                Modifier.height(this@BoxWithConstraints.maxHeight / 2.1f), widest = "twenty-five past",
            )
            }
        }
    }
}

private val HOURS = listOf("twelve", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven")
private val MINUTES = mapOf(5 to "five", 10 to "ten", 15 to "quarter", 20 to "twenty", 25 to "twenty-five", 30 to "half")

/** Rounded to five minutes, the way people say it. */
fun inWords(hour: Int, minute: Int): List<String> {
    val total = (hour * 60 + minute + 2) / 5 * 5
    val h = total / 60
    val m = total % 60
    return when {
        m == 0 -> listOf(HOURS[h % 12], "o'clock")
        m <= 30 -> listOf("${MINUTES[m]} past", HOURS[h % 12])
        else -> listOf("${MINUTES[60 - m]} to", HOURS[(h + 1) % 12])
    }
}
