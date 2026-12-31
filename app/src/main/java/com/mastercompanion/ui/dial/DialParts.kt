package com.mastercompanion.ui.dial

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.view.HapticFeedbackConstants
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.mastercompanion.R
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A colour of the case. The metal is drawn in advance: live gradients like these are too slow for a P20 Lite. */
@Immutable
internal class Case(
    val name: String,
    @DrawableRes val tall: Int, @DrawableRes val wide: Int, @DrawableRes val dial: Int, @DrawableRes val cap: Int,
    /** Symbols on the round buttons, and words printed on the case. */
    val mark: Color, val print: Color,
    val hole: Color, val seam: Color, val bezel: Color, val edge: Color,
    val hollow: List<Color>, val dish: List<Color>,
)

internal val Cases = listOf(
    Case(
        "Sage", R.drawable.dial_sage_tall, R.drawable.dial_sage_wide, R.drawable.dial_sage_dial, R.drawable.dial_sage_cap,
        mark = Color(0xFF0B0D0C), print = Color(0xFFF0F4F2), hole = Color(0xFF1D2220), seam = Color(0x9E000000), bezel = Color(0xFF171B19), edge = Color(0x21FFFFFF),
        hollow = listOf(Color(0xFF97A19C), Color(0xFF6A7470), Color(0xFF3B4340)), dish = listOf(Color(0xFF8E9994), Color(0xFF6D7773), Color(0xFF4A5350)),
    ),
    Case(
        "Black", R.drawable.dial_black_tall, R.drawable.dial_black_wide, R.drawable.dial_black_dial, R.drawable.dial_black_cap,
        mark = Color(0xFFE9ECEA), print = Color(0xFFC9CECB), hole = Color(0xFF020202), seam = Color.Black, bezel = Color(0xFF050606), edge = Color(0x1AFFFFFF),
        hollow = listOf(Color(0xFF7C8180), Color(0xFF4B4F4F), Color(0xFF202323)), dish = listOf(Color(0xFF3A3E3D), Color(0xFF242726), Color(0xFF121413)),
    ),
)

internal val Lime = Color(0xFFCDD13A)

/** The old LCD: dark ink on a pale screen, or the other way round at night. */
@Immutable
internal class Lcd(val paper: Color, val ink: Color, val soft: Color)
internal val DayLcd = Lcd(Color(0xFFC5CCB9), Color(0xFF1C2117), Color(0xFF434A3B))
internal val NightLcd = Lcd(Color(0xFF10160F), Color(0xFFB9C4AE), Color(0xFF8C9782))

private const val DIM = 0.42f
/** Turns the light down on the metal at night. */
internal val Dimmed = ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(DIM, DIM, DIM, 1f) })
internal fun Color.dim(night: Boolean) = if (night) Color(red * DIM, green * DIM, blue * DIM, alpha) else this

/**
 * Turned with a finger like an old telephone. [onTurn] gets degrees, clockwise positive. The line around
 * it shows [progress] of the song and is read while drawing only, so it moves without recomposing.
 */
@Composable
internal fun Dial(
    case: Case, night: Boolean, progress: () -> Float, onTurn: (Float) -> Unit,
    centreLabel: String, onCentre: () -> Unit, volume: Int?, onVolume: (Int) -> Unit, modifier: Modifier = Modifier,
) {
    var turned by remember { mutableFloatStateOf(140f) }
    val turn by rememberUpdatedState(onTurn)
    val view = LocalView.current
    val filter = if (night) Dimmed else null
    Box(
        modifier.size(320.dp).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val c = Offset(size.width / 2f, size.height / 2f)
                val r = hypot(down.position.x - c.x, down.position.y - c.y)
                // The middle is a button and the corners belong to the page behind.
                if (r < size.width * 0.18f || r > size.width * 0.5f) return@awaitEachGesture
                down.consume() // Otherwise the pages would swipe.
                fun angle(p: Offset) = atan2(p.y - c.y, p.x - c.x) * 180f / PI.toFloat()
                var last = angle(down.position)
                var sinceTick = 0f
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val now = angle(change.position)
                    val by = shortestTurn(last, now)
                    last = now
                    change.consume()
                    if (by == 0f) continue
                    turned = (turned + by) % 360f
                    sinceTick += by
                    if (kotlin.math.abs(sinceTick) >= STEP) { sinceTick %= STEP; view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                    turn(by)
                }
            }
        }.semantics {
            contentDescription = "Volume dial"
            if (volume != null) {
                progressBarRangeInfo = ProgressBarRangeInfo(volume.toFloat(), 0f..100f)
                setProgress { onVolume(it.roundToInt()); true }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = 157.dp.toPx()
            drawCircle(case.edge, r, center + Offset(0f, 1.dp.toPx()), style = Stroke(5.dp.toPx()))
            drawCircle(Color(0xFF0B0D0C), r, style = Stroke(5.dp.toPx()))
            drawArc(Lime, -90f, 360f * progress().coerceIn(0f, 1f), false, center - Offset(r, r), Size(r * 2, r * 2), style = Stroke(3.dp.toPx()))
        }
        Image(painterResource(case.dial), null, Modifier.size(304.dp), colorFilter = filter)
        Canvas(Modifier.fillMaxSize()) {
            // The hollow travels, but its light always comes from the same side.
            val a = turned * PI.toFloat() / 180f
            val at = center + Offset(sin(a), -cos(a)) * 103.dp.toPx()
            val r = 23.dp.toPx()
            drawCircle(case.edge, r, at + Offset(0f, 1.dp.toPx()))
            drawCircle(Brush.radialGradient(0f to case.hollow[0].dim(night), 0.45f to case.hollow[1].dim(night), 1f to case.hollow[2].dim(night), center = at + Offset(r * 0.16f, r * 0.44f), radius = r * 1.6f), r, at)
            drawCircle(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.45f), 0.45f to Color.Transparent, startY = at.y - r, endY = at.y + r), r, at)
        }
        Box(
            Modifier.size(114.dp).clip(CircleShape).clickable(role = Role.Button) {
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onCentre()
            }.semantics { contentDescription = centreLabel },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) { drawCircle(Color(0xFF0B0D0C)) }
            Image(painterResource(case.cap), null, Modifier.size(112.dp), colorFilter = filter)
        }
    }
}

/** Degrees between two clicks of the dial. */
internal const val STEP = 15f

/** From one angle to another the short way round, so crossing 180° doesn't spin the dial backwards. */
internal fun shortestTurn(from: Float, to: Float): Float {
    val d = to - from
    return if (d > 180f) d - 360f else if (d < -180f) d + 360f else d
}

/** Time on 38 by 9 speaker holes. Lit ones are larger. */
@Composable
internal fun HoleClock(time: String, case: Case, night: Boolean, modifier: Modifier = Modifier) {
    val lit = remember(time) { litHoles(time) }
    Canvas(modifier.size(304.dp, 72.dp).semantics { contentDescription = "Clock, ${time.trim()}" }) {
        val step = 8.dp.toPx()
        for (row in 0 until 9) for (col in 0 until 38) {
            val on = (row * 38 + col) in lit
            drawCircle(if (on) Color(0xFFF4F7F5) else case.hole.dim(night), if (on) 2.7.dp.toPx() else 1.6.dp.toPx(), Offset(col * step + step / 2, row * step + step / 2))
        }
    }
}

/** [time] is "HH:mm", with a space in front of a single-digit hour. */
internal fun litHoles(time: String): Set<Int> = buildSet {
    listOf(0 to 6, 1 to 12, 3 to 21, 4 to 27).forEach { (char, col) ->
        val bits = time[char].digitToIntOrNull()?.let { Digits[it] } ?: return@forEach
        bits.forEachIndexed { i, b -> if (b == '1') add((1 + i / 5) * 38 + col + i % 5) }
    }
    add(3 * 38 + 19); add(5 * 38 + 19)
}

/** Five by seven dots, row by row. */
private val Digits = listOf(
    "01110100011001110101110011000101110", "00100011000010000100001000010001110", "01110100010000100010001000100011111", "11111000100010000010000011000101110",
    "00010001100101010010111110001000010", "11111100001111000001000011000101110", "00110010001000011110100011000101110", "11111000010001000100010000100001000",
    "01110100011000101110100011000101110", "01110100011000101111000010001001100",
)

/** The cover in black dots only, as an LCD without greys would show it. Null until it has loaded. */
@Composable
internal fun rememberDots(url: String?, night: Boolean): ImageBitmap? {
    val context = LocalContext.current
    val dots by produceState<ImageBitmap?>(null, url, night) { value = url?.let { loadDots(context, it, night) } }
    return dots
}

@Composable
internal fun Cover(dots: ImageBitmap?, ink: Color, modifier: Modifier) = Canvas(modifier) {
    if (dots == null) return@Canvas
    drawImage(dots, dstSize = androidx.compose.ui.unit.IntSize(size.width.roundToInt(), size.height.roundToInt()), colorFilter = ColorFilter.tint(ink), filterQuality = FilterQuality.None)
}

private suspend fun loadDots(context: Context, url: String, night: Boolean): ImageBitmap? {
    val request = ImageRequest.Builder(context).data(url).allowHardware(false).size(COVER).build()
    val drawable = (context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable ?: return null
    return withContext(Dispatchers.Default) {
        val px = IntArray(COVER * COVER)
        Bitmap.createScaledBitmap(drawable.bitmap, COVER, COVER, true).getPixels(px, 0, COVER, 0, 0, COVER, COVER)
        Bitmap.createBitmap(dither(px, COVER, night), COVER, COVER, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

internal const val COVER = 48
private val Bayer = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

/** Ink where the picture is dark, or where it is light when [light] ink is used on a dark screen. */
internal fun dither(pixels: IntArray, size: Int, light: Boolean): IntArray {
    val grey = IntArray(pixels.size) { val c = pixels[it]; ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8 }
    // Stretched to the full range: many covers are dark all over and would turn into a black square.
    val sorted = grey.sortedArray()
    val lo = sorted[sorted.size / 50]
    val range = (sorted[sorted.size - 1 - sorted.size / 50] - lo).coerceAtLeast(24)
    return IntArray(pixels.size) { i ->
        val x = i % size
        val y = i / size
        val edge = x == 0 || y == 0 || x == size - 1 || y == size - 1
        val bright = (grey[i] - lo).toFloat() / range > (Bayer[y % 4 * 4 + x % 4] + 0.5f) / 16
        if (edge || bright == light) 0xFF000000.toInt() else 0
    }
}
