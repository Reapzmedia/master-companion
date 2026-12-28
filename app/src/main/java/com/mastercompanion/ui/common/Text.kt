package com.mastercompanion.ui.common

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import com.mastercompanion.data.battery.Battery
import com.mastercompanion.data.battery.LimiterState
import com.mastercompanion.data.battery.PowerState
import com.mastercompanion.data.pc.WakeState
import com.mastercompanion.data.spotify.Playback
import java.util.Locale
import kotlinx.coroutines.delay

fun duration(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
}

fun Battery.describe(limiter: LimiterState = LimiterState.OFF): String = when {
    limiter == LimiterState.HOLDING -> "Charging paused"
    state == PowerState.CHARGING -> "Charging"
    state == PowerState.FULL -> "Fully charged"
    state == PowerState.HOLDING -> "Plugged in"
    state == PowerState.DISCHARGING -> "On battery"
    else -> "Reading"
}

fun WakeState.describe(pcUp: Boolean?, away: Boolean): String = when (this) {
    WakeState.Idle -> when {
        pcUp == true -> "On"
        pcUp == false -> "Off"
        away -> "Wakes through home"
        else -> "Ready to wake"
    }
    is WakeState.Waking -> if (viaHub) "Signal sent, starting" else "Waking"
    is WakeState.Online -> tookMs?.let { "On after ${it / 1000} seconds" } ?: "Already on"
    WakeState.Sent -> "Wake signal sent"
    is WakeState.Failed -> reason
}

/** Song position that moves by itself between polls. Read it inside a draw or a small text only. */
@Composable
fun rememberPosition(playback: Playback): State<Long> {
    val position = remember { mutableLongStateOf(playback.positionAt(SystemClock.elapsedRealtime())) }
    LaunchedEffect(playback) {
        while (true) {
            position.longValue = playback.positionAt(SystemClock.elapsedRealtime())
            if (!playback.playing) break
            delay(250)
        }
    }
    return position
}
