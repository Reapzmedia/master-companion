package com.mastercompanion.ui.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.mastercompanion.ui.theme.look
import com.mastercompanion.ui.theme.palette
import com.mastercompanion.ui.theme.rounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun Art(url: String?, modifier: Modifier = Modifier, corner: Dp = 14.dp) {
    Box(modifier.clip(rounded(corner)).background(palette.raisedHigh), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.MusicNote, null, tint = palette.faint)
        if (url != null) {
            // The last cover stays until the next one has loaded, then melts into it.
            var last by remember { mutableStateOf<Painter?>(null) }
            AsyncImage(
                ImageRequest.Builder(LocalContext.current).data(url).crossfade(500).build(), null,
                Modifier.matchParentSize(), placeholder = last, error = last, onSuccess = { last = it.painter }, contentScale = ContentScale.Crop,
            )
        }
    }
}

/** [backdrop] is a tiny, already blurred copy: live blur needs Android 12 and is too slow for a Mali-T830. */
@Immutable
data class ArtLook(val tint: Color, val backdrop: ImageBitmap?)

@Composable
fun rememberArtLook(url: String?): State<ArtLook> {
    val fromCover = look.coverColors
    val plain = ArtLook(if (fromCover) palette.text else palette.accent, null)
    val onLight = !palette.dark
    val context = LocalContext.current
    val result = remember { mutableStateOf(plain) }
    LaunchedEffect(url, plain) {
        result.value = url?.takeIf { fromCover }?.let { load(context, it) }?.let { if (onLight) it.copy(tint = it.tint.darkened()) else it } ?: plain
    }
    return result
}

/** The same hue, dark enough to read on a light page. */
private fun Color.darkened() = Color(red * 0.42f, green * 0.42f, blue * 0.42f)

private suspend fun load(context: Context, url: String): ArtLook? {
    val request = ImageRequest.Builder(context).data(url).allowHardware(false).size(SIZE).build()
    val drawable = (context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable ?: return null
    return withContext(Dispatchers.Default) {
        val small = Bitmap.createScaledBitmap(drawable.bitmap, SIZE, SIZE, true)
        val px = IntArray(SIZE * SIZE)
        small.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE)
        ArtLook(Color(tintOf(px)), Bitmap.createBitmap(blur(px, SIZE), SIZE, SIZE, Bitmap.Config.ARGB_8888).asImageBitmap())
    }
}

private const val SIZE = 48

/** The strongest colour in the picture, brightened until it is readable on black. */
internal fun tintOf(pixels: IntArray): Int {
    val weight = FloatArray(12)
    val sums = Array(12) { FloatArray(3) }
    val hsv = FloatArray(3)
    for (c in pixels) {
        android.graphics.Color.colorToHSV(c, hsv)
        val w = hsv[1] * hsv[1] * hsv[2]
        if (w < 0.06f) continue
        val bin = (hsv[0] / 30f).toInt().coerceIn(0, 11)
        weight[bin] += w
        sums[bin][0] += w * android.graphics.Color.red(c)
        sums[bin][1] += w * android.graphics.Color.green(c)
        sums[bin][2] += w * android.graphics.Color.blue(c)
    }
    val best = weight.indices.maxBy { weight[it] }
    if (weight[best] < pixels.size * 0.01f) return 0xFFF2F3F5.toInt() // Black-and-white covers.
    val rgb = sums[best].map { (it / weight[best]).toInt().coerceIn(0, 255) }
    android.graphics.Color.RGBToHSV(rgb[0], rgb[1], rgb[2], hsv)
    hsv[1] = hsv[1].coerceAtMost(0.62f)
    hsv[2] = 1f
    return android.graphics.Color.HSVToColor(hsv)
}

/** Three box blurs, which is close to a Gaussian. */
internal fun blur(source: IntArray, size: Int, radius: Int = 6): IntArray {
    var a = source
    repeat(3) { a = pass(pass(a, size, radius), size, radius) } // Each pass transposes, so two cover both directions.
    return a
}

private fun pass(src: IntArray, n: Int, r: Int): IntArray {
    val out = IntArray(src.size)
    for (y in 0 until n) for (x in 0 until n) {
        var red = 0; var green = 0; var blue = 0
        for (k in -r..r) {
            val c = src[y * n + (x + k).coerceIn(0, n - 1)]
            red += c shr 16 and 255; green += c shr 8 and 255; blue += c and 255
        }
        val d = 2 * r + 1
        out[x * n + y] = 255 shl 24 or (red / d shl 16) or (green / d shl 8) or blue / d
    }
    return out
}
