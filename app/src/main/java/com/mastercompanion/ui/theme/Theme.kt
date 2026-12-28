package com.mastercompanion.ui.theme

import androidx.annotation.FontRes
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.mastercompanion.R

@Immutable
data class Palette(
    val bg: Color,
    val raised: Color,
    val raisedHigh: Color,
    val line: Color,
    val text: Color,
    val dim: Color,
    val faint: Color,
    val accent: Color,
    val onAccent: Color,
    val good: Color,
    val bad: Color,
) {
    val dark get() = bg.luminance() < 0.4f
}

/**
 * A complete design: colours, typefaces, corners and how the clock is drawn.
 * To add one, write it below and add it to [Looks]; every screen, the settings and the tests pick it up.
 */
@Immutable
data class Look(
    /** Stored in the settings. Never change it. */
    val id: String,
    val name: String,
    val about: String,
    val palette: Palette,
    val body: FontFamily = Figtree,
    val titles: FontFamily = body,
    val titleWeight: FontWeight = FontWeight.Bold,
    val clock: FontFamily = body,
    val hourWeight: FontWeight = FontWeight.Bold,
    val minuteWeight: FontWeight = FontWeight.Light,
    /** Multiplies every corner radius. 0 is square. */
    val corners: Float = 1f,
    /** Filled squares behind icons. */
    val tiles: Boolean = true,
    /** Whether the music page takes its colours from the cover. */
    val coverColors: Boolean = true,
    /** Unlit segments behind the digits, like a real LED clock. */
    val segments: Boolean = false,
    /** Second background colour, for a fade from top to bottom. */
    val bottom: Color? = null,
)

private fun family(@FontRes font: Int, vararg weights: Int) = FontFamily(
    weights.map { Font(font, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) },
)
private val Figtree = family(R.font.figtree, 300, 400, 500, 600, 700, 800)
private val Jost = family(R.font.jost, 200, 300, 400, 500, 600)
private val Nunito = family(R.font.nunito, 300, 400, 500, 600, 700, 800)
private val Bodoni = family(R.font.bodoni_moda, 400, 500, 600)
private val Segments = FontFamily(Font(R.font.dseg7))

val Midnight = Look(
    "midnight", "Midnight", "Black and amber",
    Palette(
        bg = Color(0xFF000000), raised = Color(0xFF131316), raisedHigh = Color(0xFF212126), line = Color(0xFF2A2A31),
        text = Color(0xFFF2F3F5), dim = Color(0xFFA0A3AD), faint = Color(0xFF747782),
        accent = Color(0xFFFFB454), onAccent = Color(0xFF201300), good = Color(0xFF57D98A), bad = Color(0xFFFF7A6B),
    ),
)

val Looks = listOf(
    Midnight,
    Look(
        "daylight", "Daylight", "Bright, for a sunny desk",
        Palette(
            bg = Color(0xFFF1F2F5), raised = Color(0xFFFFFFFF), raisedHigh = Color(0xFFE1E3E9), line = Color(0xFFD5D7DE),
            text = Color(0xFF14151A), dim = Color(0xFF545762), faint = Color(0xFF6C6F7A),
            accent = Color(0xFF8F5200), onAccent = Color(0xFFFFFFFF), good = Color(0xFF17733B), bad = Color(0xFFB92C1A),
        ),
    ),
    Look(
        "elegant", "Elegant", "Bodoni, brass and bottle green",
        Palette(
            bg = Color(0xFF07140F), raised = Color(0xFF0F2119), raisedHigh = Color(0xFF193127), line = Color(0xFF284437),
            text = Color(0xFFF0EADB), dim = Color(0xFFA9B5A8), faint = Color(0xFF7C8E82),
            accent = Color(0xFFD3B26F), onAccent = Color(0xFF1D1503), good = Color(0xFF8FCB9B), bad = Color(0xFFEE8E7C),
        ),
        titles = Bodoni, titleWeight = FontWeight.Medium, clock = Bodoni, hourWeight = FontWeight.Normal, minuteWeight = FontWeight.Normal,
        corners = 0.35f, tiles = false, coverColors = false,
    ),
    Look(
        "minimal", "Minimal", "White, thin and nothing extra",
        Palette(
            bg = Color(0xFFFFFFFF), raised = Color(0xFFF5F5F5), raisedHigh = Color(0xFFEBEBEB), line = Color(0xFFDDDDDD),
            text = Color(0xFF000000), dim = Color(0xFF5C5C5C), faint = Color(0xFF757575),
            accent = Color(0xFF000000), onAccent = Color(0xFFFFFFFF), good = Color(0xFF1B6B3A), bad = Color(0xFFC0261A),
        ),
        body = Jost, titleWeight = FontWeight.Normal, hourWeight = FontWeight(200), minuteWeight = FontWeight(200),
        corners = 0f, tiles = false, coverColors = false,
    ),
    Look(
        "radio", "Radio", "A red LED alarm clock",
        Palette(
            bg = Color(0xFF0B0404), raised = Color(0xFF1A0B0A), raisedHigh = Color(0xFF2C1311), line = Color(0xFF42201C),
            text = Color(0xFFFFD9D1), dim = Color(0xFFC9948A), faint = Color(0xFF9A675F),
            accent = Color(0xFFFF4B33), onAccent = Color(0xFF1E0300), good = Color(0xFF7BE07F), bad = Color(0xFFFFC04D),
        ),
        clock = Segments, hourWeight = FontWeight.Normal, minuteWeight = FontWeight.Normal,
        corners = 0.5f, coverColors = false, segments = true,
    ),
    Look(
        "dusk", "Dusk", "Soft and rounded, plum to rose",
        Palette(
            bg = Color(0xFF17122B), raised = Color(0xFF241C40), raisedHigh = Color(0xFF362A58), line = Color(0xFF46386C),
            text = Color(0xFFFBF1F6), dim = Color(0xFFC3B2D0), faint = Color(0xFF9D8BB2),
            accent = Color(0xFFFFA7B5), onAccent = Color(0xFF380B1A), good = Color(0xFF8FE3B4), bad = Color(0xFFFFB07A),
        ),
        body = Nunito, titleWeight = FontWeight.ExtraBold, hourWeight = FontWeight.ExtraBold, minuteWeight = FontWeight.Medium,
        corners = 1.6f, bottom = Color(0xFF4A2348),
    ),
)

fun lookOf(id: String) = Looks.firstOrNull { it.id == id } ?: Midnight

val LocalLook = staticCompositionLocalOf { Midnight }
val look: Look @Composable get() = LocalLook.current
val palette: Palette @Composable get() = LocalLook.current.palette

/** Corners in the current design. */
@Composable
fun rounded(size: Dp): Shape = RoundedCornerShape(size * look.corners)

/** Fully round, except in square designs. */
val pill: Shape @Composable get() = if (look.corners == 0f) RoundedCornerShape(0) else CircleShape

@Composable
fun Modifier.pageBackground(): Modifier {
    val bottom = look.bottom ?: return background(palette.bg)
    return background(Brush.verticalGradient(listOf(palette.bg, bottom)))
}

/** Black or white, whichever can be read on this colour. */
fun Color.readable() = if (luminance() > 0.3f) Color.Black else Color.White

object Type {
    private val base @Composable get() = TextStyle(fontFamily = look.body)
    val title @Composable get() = base.copy(fontFamily = look.titles, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = look.titleWeight)
    val heading @Composable get() = base.copy(fontSize = 19.sp, lineHeight = 24.sp, fontWeight = if (look.titleWeight.weight < 500) FontWeight.Normal else FontWeight.SemiBold)
    val body @Composable get() = base.copy(fontSize = 15.sp, lineHeight = 21.sp)
    val strong @Composable get() = base.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = if (look.titleWeight.weight < 500) FontWeight.Medium else FontWeight.SemiBold)
    val small @Composable get() = base.copy(fontSize = 13.sp, lineHeight = 18.sp)
    /** Digits of equal width, so ticking numbers don't wobble. */
    val number @Composable get() = base.copy(fontFeatureSettings = "tnum, lnum")
    val clock @Composable get() = number.copy(fontFamily = look.clock)
}

@Composable
fun CompanionTheme(look: Look, content: @Composable () -> Unit) {
    val p = look.palette
    val scheme = (if (p.dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.accent, onPrimary = p.onAccent, background = p.bg, onBackground = p.text, surface = p.raised,
        onSurface = p.text, surfaceVariant = p.raisedHigh, onSurfaceVariant = p.dim, outline = p.line, error = p.bad,
    )
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalLook provides look, LocalContentColor provides p.text) {
            CompositionLocalProvider(LocalTextStyle provides Type.body, content = content)
        }
    }
}
