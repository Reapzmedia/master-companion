package com.mastercompanion.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastercompanion.data.WakeRole
import com.mastercompanion.data.battery.PowerState
import com.mastercompanion.data.calendar.CalendarEvent
import com.mastercompanion.data.pc.WakeState
import com.mastercompanion.ui.AppActions
import com.mastercompanion.ui.AppState
import com.mastercompanion.ui.common.IconButton
import com.mastercompanion.ui.common.LocalChrome
import com.mastercompanion.ui.common.SidePanel
import com.mastercompanion.ui.common.clearOfNotch
import com.mastercompanion.ui.common.describe
import com.mastercompanion.ui.common.fades
import com.mastercompanion.ui.common.isWide
import com.mastercompanion.ui.common.makesRoom
import com.mastercompanion.ui.music.Art
import com.mastercompanion.ui.theme.Type
import com.mastercompanion.ui.theme.look
import com.mastercompanion.ui.theme.palette
import com.mastercompanion.ui.theme.rounded
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun HomeScreen(
    state: AppState,
    actions: AppActions,
    onTap: () -> Unit,
    onOpenMusic: () -> Unit,
    onOpenPower: () -> Unit,
    onOpenPcSettings: () -> Unit,
    onBusy: (Boolean) -> Unit,
    fixedTime: LocalDateTime? = null,
) {
    val settings = state.settings
    var choosing by remember { mutableStateOf(false) }
    val now by rememberNow(seconds = false, fixedTime)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = isWide(maxWidth, maxHeight)
        // Moves everything by a few pixels each minute, so nothing burns in or leaves a ghost image.
        val step = if (settings.pixelShift) now.minute else 0
        val dx = listOf(0, 2, 4, 2, 0, -2, -4, -2)[step % 8].dp
        val dy = listOf(0, 1, 2, 3, 2, 1, 0, -1, -2, -3, -2, -1)[step % 12].dp
        val chrome = LocalChrome.current
        val details by remember(chrome) { derivedStateOf { chrome.shown.value > 0.02f } }
        val tap by rememberUpdatedState(onTap)
        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onLongPress = { choosing = true }) { tap() } }
                .semantics { customActions = listOf(CustomAccessibilityAction("Change clock style") { choosing = true; true }) }
                .clearOfNotch().makesRoom().offset(dx, dy)
                .padding(horizontal = 24.dp, vertical = 14.dp),
        ) {
            val top = if (wide) 34.dp else 84.dp
            val bottom = if (wide) 68.dp else 200.dp
            // Always laid out at full size. Showing the details only scales the finished picture.
            Clock(
                settings.clockStyle, settings.use24Hour,
                Modifier.fillMaxSize().padding(top = top).graphicsLayer {
                    val s = 1 - chrome.shown.value * (bottom.toPx() / size.height) * if (wide) 1f else 0.4f
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(0.5f, 0f)
                },
                fixedTime,
            )
            DateLine(now, state.event.takeIf { settings.showCalendar }, settings.use24Hour, wide)
            if (details) Box(Modifier.align(Alignment.BottomCenter).fades(slide = 20.dp)) {
                if (wide) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        BatteryGlance(state, onOpenPower, Modifier.weight(0.8f))
                        MusicGlance(state, actions, onOpenMusic, Modifier.weight(1.35f))
                        PcGlance(state, actions, onOpenPcSettings, Modifier.weight(1.1f))
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        MusicGlance(state, actions, onOpenMusic, Modifier.fillMaxWidth())
                        PcGlance(state, actions, onOpenPcSettings, Modifier.fillMaxWidth())
                        BatteryGlance(state, onOpenPower, Modifier.fillMaxWidth())
                    }
                }
            }
        }
        LaunchedEffect(choosing) { onBusy(choosing) }
        SidePanel(choosing, "Clock style", wide, { choosing = false }) {
            LazyColumn(contentPadding = com.mastercompanion.ui.common.ListPadding) {
                itemsIndexed(ClockNames) { i, name ->
                    val selected = i == settings.clockStyle
                    Row(
                        Modifier.fillMaxWidth().clip(rounded(16.dp))
                            .background(if (selected) palette.raisedHigh else Color.Transparent)
                            .clickable { actions.setClockStyle(i); choosing = false }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        Clock(i, settings.use24Hour, Modifier.size(132.dp, 66.dp), fixedTime)
                        Text(name, style = Type.strong, color = if (selected) palette.accent else palette.text)
                    }
                }
            }
        }
    }
}

@Composable
private fun DateLine(now: LocalDateTime, event: CalendarEvent?, h24: Boolean, wide: Boolean) {
    val date = now.format(DateTimeFormatter.ofPattern("EEEE d MMMM"))
    val next = event?.let { "${eventTime(it, now, h24)}  ${it.title}" }
    if (wide) {
        Row(Modifier.fillMaxWidth().heightIn(min = 26.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Text(date, style = Type.heading, maxLines = 1)
            if (next != null) {
                Text(
                    next, Modifier.weight(1f), style = Type.heading, color = palette.dim, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.End,
                )
            }
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            Text(date, style = Type.title)
            if (next != null) Text(next, style = Type.heading, color = palette.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun eventTime(e: CalendarEvent, now: LocalDateTime, h24: Boolean): String {
    val start = Instant.ofEpochMilli(e.startMs).atZone(ZoneId.systemDefault()).toLocalDateTime()
    val tomorrow = start.toLocalDate() > now.toLocalDate()
    return when {
        e.allDay -> if (tomorrow) "Tomorrow" else "Today"
        start <= now -> "Now"
        else -> (if (tomorrow) "Tomorrow " else "") + start.format(DateTimeFormatter.ofPattern(if (h24) "HH:mm" else "h:mm a"))
    }
}

@Composable
private fun Glance(
    onClick: () -> Unit, title: String, detail: String, modifier: Modifier,
    leading: @Composable () -> Unit, trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier.clip(rounded(16.dp)).clickable(onClick = onClick).heightIn(min = 60.dp).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = Type.small, color = palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
private fun GlanceIcon(icon: ImageVector, tint: Color) =
    Box(Modifier.size(if (look.tiles) 44.dp else 32.dp).background(if (look.tiles) palette.raised else Color.Transparent, rounded(10.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(if (look.tiles) 24.dp else 28.dp), tint = tint)
    }

@Composable
private fun BatteryGlance(state: AppState, onClick: () -> Unit, modifier: Modifier) {
    val b = state.battery
    val charging = b.state == PowerState.CHARGING
    val tint = when {
        charging -> palette.good
        !b.plugged && (b.level ?: 100) <= 20 -> palette.bad
        else -> palette.text
    }
    Glance(
        onClick, b.level?.let { "$it%" } ?: "Battery", b.describe(state.limiter), modifier,
        leading = { GlanceIcon(if (b.plugged) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryFull, tint) },
    )
}

@Composable
private fun MusicGlance(state: AppState, actions: AppActions, onClick: () -> Unit, modifier: Modifier) {
    val track = state.playback.track
    Glance(
        onClick, track?.title ?: "Spotify", track?.artist ?: "Nothing playing", modifier,
        leading = {
            if (track != null) Art(track.thumbUrl ?: track.artUrl, Modifier.size(44.dp), 10.dp)
            else GlanceIcon(Icons.Rounded.MusicNote, palette.text)
        },
        trailing = {
            if (track != null) {
                val playing = state.playback.playing
                IconButton(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", actions::togglePlay, iconSize = 30.dp)
            }
        },
    )
}

@Composable
private fun PcGlance(state: AppState, actions: AppActions, onSetUp: () -> Unit, modifier: Modifier) {
    val s = state.settings
    val remote = s.wakeRole == WakeRole.REMOTE && s.relayKey.isNotBlank()
    val ready = s.hasPc || remote
    val wake = state.wake
    val on = state.pcUp == true || wake is WakeState.Online
    val waking = wake is WakeState.Waking
    val failed = wake is WakeState.Failed
    val tint = when { on -> palette.good; failed -> palette.bad; waking -> palette.accent; else -> palette.text }
    Glance(
        if (ready) actions::wakePc else onSetUp,
        s.pcName.ifBlank { "PC" }, if (failed) "Didn't wake" else if (ready) wake.describe(state.pcUp, remote) else "Tap to set up", modifier,
        leading = { GlanceIcon(Icons.Rounded.Computer, tint) },
        trailing = { if (ready && !on && !waking) IconButton(Icons.Rounded.PowerSettingsNew, "Wake PC", actions::wakePc, tint = palette.accent) },
    )
}
