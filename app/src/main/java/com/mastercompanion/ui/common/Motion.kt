package com.mastercompanion.ui.common

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val RailWidth = 72.dp
val BarHeight = 68.dp

/**
 * The menu and buttons that fade away on the clock and music pages. Everything here moves with GPU
 * layers only: nothing is measured or laid out again while it fades, which keeps a P20 Lite smooth.
 */
@Stable
class Chrome(/** 1 is fully visible, 0 is gone. */ val shown: State<Float>, val wide: Boolean)

val LocalChrome = staticCompositionLocalOf { Chrome(mutableFloatStateOf(1f), true) }

/** True only for the page on screen, so that neighbours prepared for swiping don't animate. */
val LocalPageActive = staticCompositionLocalOf { true }

/** Disappears together with the menu. */
@Composable
fun Modifier.fades(slide: Dp = 0.dp): Modifier {
    val chrome = LocalChrome.current
    return graphicsLayer {
        alpha = chrome.shown.value
        translationY = (1 - chrome.shown.value) * slide.toPx()
    }
}

/** Moves down into the space that [fades] leaves behind. */
@Composable
fun Modifier.settles(by: Dp): Modifier {
    val chrome = LocalChrome.current
    return graphicsLayer { translationY = (1 - chrome.shown.value) * by.toPx() }
}

/** Shrinks slightly to let the menu in, and fills the screen again without it. */
@Composable
fun Modifier.makesRoom(): Modifier {
    val chrome = LocalChrome.current
    return graphicsLayer {
        val taken = chrome.shown.value * if (chrome.wide) RailWidth.toPx() / size.width else BarHeight.toPx() / size.height
        scaleX = 1 - taken
        scaleY = 1 - taken
        transformOrigin = if (chrome.wide) TransformOrigin(1f, 0.5f) else TransformOrigin(0.5f, 0f)
    }
}

/** Keeps clear of the notch while backgrounds still run under it. */
@Composable
fun Modifier.clearOfNotch() = windowInsetsPadding(WindowInsets.displayCutout)

/** Gives under the finger. */
@Composable
fun Modifier.pressable(source: InteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) 0.86f else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "press")
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

/** Old content drifts up and out as the new one comes in. Where only the rest of it changes but not the [key], it just changes. */
@Composable
fun <T> Drift(value: T, modifier: Modifier = Modifier, fraction: Int = 3, millis: Int = 420, key: (T) -> Any? = { it }, content: @Composable (T) -> Unit) =
    AnimatedContent(
        value, modifier,
        transitionSpec = {
            (fadeIn(tween(millis)) + slideInVertically(tween(millis)) { it / fraction }) togetherWith
                (fadeOut(tween(millis * 2 / 3)) + slideOutVertically(tween(millis)) { -it / fraction }) using SizeTransform(clip = false)
        },
        label = "drift", contentKey = key,
    ) { content(it) }
