package com.mastercompanion.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.mastercompanion.data.pc.PcRepository
import com.mastercompanion.data.pc.WakeState
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

@AndroidEntryPoint
class QuickWakeTileService : TileService() {
    @Inject lateinit var pc: PcRepository
    private val scope: CoroutineScope = MainScope()
    private var watching: Job? = null

    override fun onStartListening() {
        watching = scope.launch(Dispatchers.Main.immediate) {
            pc.wake.collect { state ->
                val tile = qsTile ?: return@collect
                tile.state = if (state is WakeState.Waking) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                tile.label = shortLabel(state)
                if (Build.VERSION.SDK_INT >= 29) tile.subtitle = (state as? WakeState.Failed)?.reason
                tile.updateTile()
            }
        }
    }

    override fun onStopListening() { watching?.cancel() }

    override fun onClick() { pc.startWake() }
}

fun shortLabel(state: WakeState): String = when (state) {
    WakeState.Idle -> "Wake PC"
    is WakeState.Waking -> if (state.viaHub) "Starting…" else "Waking…"
    is WakeState.Online -> "PC is on"
    WakeState.Sent -> "Signal sent"
    is WakeState.Failed -> "Didn't wake"
}
