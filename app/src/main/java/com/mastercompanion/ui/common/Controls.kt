package com.mastercompanion.ui.common

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.ripple.rememberRipple
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.ui.platform.LocalDensity
import com.mastercompanion.ui.theme.Type
import com.mastercompanion.ui.theme.look
import com.mastercompanion.ui.theme.palette
import com.mastercompanion.ui.theme.pill
import com.mastercompanion.ui.theme.rounded

/** Set by the root from the space the window really has, not from the sensor. */
fun isWide(width: Dp, height: Dp) = width > height && width >= 560.dp

@Composable
fun IconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = palette.text,
    size: Dp = 48.dp,
    iconSize: Dp = 24.dp,
    enabled: Boolean = true,
    /** Read out by screen readers, for buttons that show an on/off state only by colour. */
    state: String? = null,
) {
    val touch = remember { MutableInteractionSource() }
    Box(
        Modifier
            .pressable(touch)
            .then(modifier)
            .size(size)
            .clip(CircleShape)
            .clickable(touch, rememberRipple(), enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                if (state != null) stateDescription = state
            },
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(icon, animationSpec = tween(180), label = "icon") { Icon(it, null, Modifier.size(iconSize).alpha(if (enabled) 1f else 0.38f), tint = tint) }
    }
}

enum class ButtonKind { PRIMARY, SECONDARY, PLAIN }

@Composable
fun Button(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.SECONDARY,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    color: Color? = null,
    tint: Color? = null,
) {
    val p = palette
    val background = color ?: when (kind) {
        ButtonKind.PRIMARY -> p.accent
        ButtonKind.SECONDARY -> p.raisedHigh
        ButtonKind.PLAIN -> Color.Transparent
    }
    val content = when {
        color != null -> Color.Black
        kind == ButtonKind.PRIMARY -> p.onAccent
        kind == ButtonKind.PLAIN -> tint ?: p.accent
        else -> p.text
    }
    Row(
        modifier
            // Text-only buttons line up by their text, not by their invisible edge.
            .offset(x = if (kind == ButtonKind.PLAIN) (-12).dp else 0.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(pill)
            .background(background)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = if (kind == ButtonKind.PLAIN) 12.dp else 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = content)
        Text(text, style = Type.strong, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(rounded(12.dp))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 56.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.strong)
            if (detail != null) Text(detail, style = Type.small, color = palette.dim)
        }
        trailing()
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, detail: String? = null) {
    SettingRow(title, modifier, detail, onClick = { onChange(!checked) }) { Toggle(checked, onChange, title) }
}

@Composable
fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit, label: String) {
    val p = palette
    Switch(
        checked, onChange,
        Modifier.semantics { contentDescription = label },
        colors = SwitchDefaults.colors(
            checkedThumbColor = p.onAccent, checkedTrackColor = p.accent, checkedBorderColor = p.accent,
            uncheckedThumbColor = p.dim, uncheckedTrackColor = Color.Transparent, uncheckedBorderColor = p.faint,
        ),
    )
}

/** One of several options, with an explanation under each. */
@Composable
fun ChoiceRow(title: String, selected: Boolean, onClick: () -> Unit, detail: String? = null) {
    val p = palette
    SettingRow(title, Modifier.background(if (selected) p.raisedHigh else Color.Transparent, rounded(12.dp)), detail, onClick) {
        Box(Modifier.size(24.dp)) { if (selected) Icon(Icons.Rounded.Check, "Selected", tint = p.accent) }
    }
}

@Composable
fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    keyboard: KeyboardType = KeyboardType.Text,
) {
    val p = palette
    Column(modifier) {
        Text(label, style = Type.small, color = p.dim, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
        BasicTextField(
            value, onChange,
            Modifier.fillMaxWidth().semantics { contentDescription = label },
            textStyle = Type.body.copy(color = p.text),
            singleLine = true,
            cursorBrush = SolidColor(p.accent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrect = false),
        ) { inner ->
            Box(
                Modifier.background(p.raisedHigh, rounded(12.dp)).heightIn(min = 48.dp).padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(placeholder, color = p.faint)
                inner()
            }
        }
    }
}

/**
 * A thin bar with a 40dp touch area. [value] is a lambda so a moving song position only redraws the
 * bar. While dragging, the finger wins over [value].
 */
@Composable
fun Scrubber(
    value: () -> Float,
    onChange: ((Float) -> Unit)?,
    label: String,
    modifier: Modifier = Modifier,
    color: Color = palette.text,
    track: Color = color.copy(alpha = 0.22f),
    onDrag: (Float?) -> Unit = {},
    /** Volume follows the finger; seeking waits until it is lifted. */
    live: Boolean = false,
) {
    var dragged by remember { mutableFloatStateOf(-1f) }
    val change by rememberUpdatedState(onChange)
    val dragging by rememberUpdatedState(onDrag)
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(value().coerceIn(0f, 1f), 0f..1f)
                if (onChange != null) setProgress { change?.invoke(it.coerceIn(0f, 1f)); true }
            }
            .then(
                if (onChange == null) Modifier else Modifier.pointerInput(live) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        fun set(x: Float) {
                            dragged = (x / size.width).coerceIn(0f, 1f)
                            dragging(dragged)
                            if (live) change?.invoke(dragged)
                        }
                        set(down.position.x)
                        val finished = horizontalDrag(down.id) { set(it.position.x); it.consume() }
                        if (finished && !live) change?.invoke(dragged)
                        dragged = -1f
                        dragging(null)
                    }
                },
            )
            .drawBehind {
                val f = (if (dragged >= 0) dragged else value()).coerceIn(0f, 1f)
                val h = 4.dp.toPx()
                val top = (size.height - h) / 2
                drawRoundRect(track, Offset(0f, top), Size(size.width, h), CornerRadius(h / 2))
                drawRoundRect(color, Offset(0f, top), Size(size.width * f, h), CornerRadius(h / 2))
                if (onChange != null) {
                    drawCircle(color, (if (dragged >= 0) 9.dp else 6.dp).toPx(), Offset(size.width * f, size.height / 2))
                }
            },
    )
}

/** Text as large as fits. Used for clocks, which would otherwise be cut off at large system font sizes. */
@Composable
fun FitText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = palette.text,
    /** Measured instead of [text], so the size stays the same as the digits change. */
    widest: String = text,
    maxSize: Dp = 400.dp,
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val fitted = remember(widest, style, constraints, density) {
            with(density) {
                val reference = 100.dp.toPx()
                val measured = measurer.measure(widest, style.copy(fontSize = reference.toSp(), lineHeight = (reference * 1.0f).toSp()), softWrap = false)
                val factor = minOf(
                    constraints.maxWidth / measured.size.width.toFloat(),
                    constraints.maxHeight / measured.size.height.toFloat(),
                    maxSize.toPx() / reference,
                ) * 0.98f
                (reference * factor).toSp()
            }
        }
        Text(text, style = style.copy(fontSize = fitted, lineHeight = fitted), color = color, maxLines = 1, softWrap = false)
    }
}

/** Slides in from the right on a wide screen and from the bottom on a tall one. */
@Composable
fun SidePanel(open: Boolean, title: String, wide: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val p = palette
    BackHandler(open, onClose)
    AnimatedVisibility(open, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).pointerInput(Unit) { detectTapGestures { onClose() } })
    }
    Box(Modifier.fillMaxSize(), contentAlignment = if (wide) Alignment.CenterEnd else Alignment.BottomCenter) {
        AnimatedVisibility(
            open,
            enter = if (wide) slideInHorizontally(tween(220)) { it } else slideInVertically(tween(220)) { it },
            exit = if (wide) slideOutHorizontally(tween(180)) { it } else slideOutVertically(tween(180)) { it },
        ) {
            val r = 24.dp * look.corners
            val shape = if (wide) RoundedCornerShape(topStart = r, bottomStart = r) else RoundedCornerShape(topStart = r, topEnd = r)
            Column(
                (if (wide) Modifier.fillMaxHeight().width(380.dp) else Modifier.fillMaxWidth().fillMaxHeight(0.72f))
                    .background(p.raised, shape)
                    // Swallow touches so they don't reach the pager behind.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .windowInsetsPadding(WindowInsets.displayCutout.only(if (wide) WindowInsetsSides.End else WindowInsetsSides.Bottom))
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = Type.heading, modifier = Modifier.weight(1f))
                    IconButton(Icons.Rounded.Close, "Close", onClose)
                }
                content()
            }
        }
    }
}

@Composable
fun Message(title: String, detail: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Column(
        modifier.widthIn(max = 420.dp).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = Type.heading, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(detail, color = palette.dim, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.padding(2.dp))
        action()
    }
}

fun Modifier.quietClick(onClick: () -> Unit) = pointerInput(onClick) { detectTapGestures { onClick() } }

val ListPadding = PaddingValues(bottom = 24.dp)
