package com.mastercompanion.ui.power

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mastercompanion.data.battery.Battery
import com.mastercompanion.data.battery.BatteryMonitor
import com.mastercompanion.data.battery.BatterySample
import com.mastercompanion.data.battery.LimiterState
import com.mastercompanion.data.battery.PowerSource
import com.mastercompanion.data.battery.PowerState
import com.mastercompanion.ui.AppActions
import com.mastercompanion.ui.AppState
import com.mastercompanion.ui.common.Button
import com.mastercompanion.ui.common.IconButton
import com.mastercompanion.ui.common.SettingRow
import com.mastercompanion.ui.common.SwitchRow
import com.mastercompanion.ui.common.describe
import com.mastercompanion.ui.common.isWide
import com.mastercompanion.ui.settings.BackgroundOff
import com.mastercompanion.ui.theme.Type
import com.mastercompanion.ui.theme.palette
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun PowerScreen(state: AppState, actions: AppActions, nowMs: Long = SystemClock.elapsedRealtime()) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (isWide(maxWidth, maxHeight)) {
            Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                Column(Modifier.weight(1f).padding(vertical = 16.dp)) {
                    Level(state)
                    Spacer(Modifier.height(12.dp))
                    History(state.history, state.battery, nowMs, Modifier.weight(1f).fillMaxWidth())
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
                    Metrics(state.battery)
                    Spacer(Modifier.height(16.dp))
                    Column(Modifier.offset(x = (-12).dp)) { Limit(state, actions) } // Rows have their own inset.
                }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Level(state)
                History(state.history, state.battery, nowMs, Modifier.fillMaxWidth().height(180.dp))
                Metrics(state.battery)
                Column(Modifier.offset(x = (-12).dp)) { Limit(state, actions) } // Rows have their own inset.
            }
        }
    }
}

@Composable
private fun Level(state: AppState) {
    val b = state.battery
    val color = when {
        b.state == PowerState.CHARGING -> palette.good
        !b.plugged && (b.level ?: 100) <= 20 -> palette.bad
        else -> palette.text
    }
    Column {
        Text(b.level?.let { "$it%" } ?: "–", style = Type.title.copy(fontSize = 76.sp, lineHeight = 80.sp, fontFeatureSettings = "tnum, lnum"), color = color)
        Text(sentence(b, state.limiter, state.settings.chargeStop, state.settings.chargeResume), style = Type.heading, color = palette.dim)
    }
}

internal fun sentence(b: Battery, limiter: LimiterState, stop: Int, resume: Int): String {
    val from = when (b.source) {
        PowerSource.AC -> ""
        PowerSource.USB -> " over USB"
        PowerSource.WIRELESS -> " wirelessly"
        PowerSource.NONE -> ""
    }
    return when {
        limiter == LimiterState.HOLDING -> "Charging paused at $stop%, resumes at $resume%"
        b.state == PowerState.CHARGING -> "Charging$from"
        b.state == PowerState.HOLDING -> "Plugged in, not charging"
        else -> b.describe(limiter)
    }
}

@Composable
private fun Metrics(b: Battery) {
    fun Float?.show(digits: Int, unit: String) = this?.let { "%.${digits}f %s".format(Locale.ROOT, abs(it), unit) }
    val filling = b.state == PowerState.CHARGING
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row {
            Metric(if (filling) "Charging power" else "Power use", b.watts.show(1, "W"), Modifier.weight(1f))
            Metric("Temperature", b.celsius.show(1, "°C"), Modifier.weight(1f))
            Metric("Condition", b.health, Modifier.weight(1f))
        }
        Row {
            Metric("Current", b.amps.show(2, "A"), Modifier.weight(1f))
            Metric("Voltage", b.volts.show(2, "V"), Modifier.weight(1f))
            Metric("Type", b.technology, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Metric(label: String, value: String?, modifier: Modifier) = Column(modifier) {
    Text(value ?: "Not reported", style = Type.number.copy(fontSize = if (value == null) 15.sp else 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold), color = if (value == null) palette.faint else palette.text)
    Text(label, style = Type.small, color = palette.dim)
}

/** Battery level over the last six hours. Tap or hold to read a point. */
@Composable
private fun History(samples: List<BatterySample>, battery: Battery, nowMs: Long, modifier: Modifier) {
    val p = palette
    var picked by remember { mutableStateOf<Float?>(null) }
    val span = maxOf(30 * 60_000L, samples.firstOrNull()?.let { nowMs - it.atMs } ?: 0L).coerceAtMost(BatteryMonitor.KEEP_MS)
    val start = nowMs - span
    val point = picked?.let { x -> samples.minByOrNull { abs(it.atMs - (start + (x * span).toLong())) } }
    Column(modifier) {
        Canvas(
            Modifier.weight(1f).fillMaxWidth()
                .semantics { contentDescription = "Battery level history, now ${battery.level ?: "unknown"} percent" }
                .pointerInput(Unit) {
                    detectTapGestures(onPress = { picked = it.x / size.width; tryAwaitRelease(); picked = null })
                },
        ) {
            val top = 6.dp.toPx()
            val h = size.height - top * 2
            fun y(level: Int) = top + h * (1 - level / 100f)
            fun x(at: Long) = (at - start).toFloat() / span * size.width
            for (level in listOf(0, 50, 100)) drawLine(p.line, Offset(0f, y(level)), Offset(size.width, y(level)), 1.dp.toPx(), pathEffect = if (level == 0) null else PathEffect.dashPathEffect(floatArrayOf(6f, 8f)))
            val shown = samples.filter { it.atMs >= start }
            if (shown.size > 1) {
                val path = Path()
                shown.forEachIndexed { i, s -> if (i == 0) path.moveTo(x(s.atMs), y(s.level)) else path.lineTo(x(s.atMs), y(s.level)) }
                drawPath(path, p.accent, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            (point ?: shown.lastOrNull())?.let {
                if (point != null) drawLine(p.faint, Offset(x(it.atMs), top), Offset(x(it.atMs), top + h), 1.dp.toPx())
                drawCircle(p.accent, 5.dp.toPx(), Offset(x(it.atMs).coerceIn(5.dp.toPx(), size.width - 5.dp.toPx()), y(it.level)))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            val style = Type.number.copy(fontSize = 13.sp)
            if (samples.size < 2) Text("The chart fills in while the app runs.", style = style, color = p.dim)
            else {
                Text(point?.let { "${ago(nowMs - it.atMs)}: ${it.level}%" } ?: ago(span), style = style, color = if (point != null) p.text else p.dim)
                Spacer(Modifier.weight(1f))
                Text("Now", style = style, color = p.dim)
            }
        }
    }
}

private fun ago(ms: Long): String {
    val minutes = (ms / 60_000f).roundToInt()
    return if (minutes < 60) "$minutes min ago" else "%dh %02dm ago".format(Locale.ROOT, minutes / 60, minutes % 60)
}

@Composable
fun Limit(state: AppState, actions: AppActions) {
    val s = state.settings
    Column {
        SwitchRow("Limit charging", s.chargeLimitEnabled, actions::setChargeLimit, detail = "Easier on a battery that's always docked.")
        if (!s.chargeLimitEnabled) return@Column
        BackgroundOff(s)
        Stepper("Stop at", s.chargeStop, 55..100) { actions.setChargeThresholds(it, minOf(s.chargeResume, it - 5)) }
        Stepper("Start again at", s.chargeResume, 40..(s.chargeStop - 5)) { actions.setChargeThresholds(s.chargeStop, it) }
        Column(Modifier.padding(horizontal = 12.dp)) {
            val problem = when (state.limiter) {
                LimiterState.NEEDS_ROOT -> "Android only lets rooted phones stop charging. Without root you get a notification at ${s.chargeStop}% so you can unplug."
                LimiterState.UNSUPPORTED -> "This phone's charger ignores every known switch, so you get a notification at ${s.chargeStop}% instead."
                else -> null
            }
            if (problem != null) {
                Text(problem, Modifier.padding(top = 12.dp), color = palette.dim)
                Button("Check for root again", actions::retryRoot, Modifier.padding(top = 10.dp))
            }
        }
    }
}

@Composable
private fun Stepper(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) = SettingRow(label) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(Icons.Rounded.Remove, "$label: lower", { onChange((value - 5).coerceAtLeast(range.first)) }, enabled = value > range.first)
        Text("$value%", Modifier.width(56.dp), style = Type.number.copy(fontSize = 19.sp, fontWeight = FontWeight.SemiBold), textAlign = TextAlign.Center)
        IconButton(Icons.Rounded.Add, "$label: higher", { onChange((value + 5).coerceAtMost(range.last)) }, enabled = value < range.last)
    }
}
