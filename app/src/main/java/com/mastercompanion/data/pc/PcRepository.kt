package com.mastercompanion.data.pc

import android.os.SystemClock
import com.mastercompanion.data.Prefs
import com.mastercompanion.data.Settings
import com.mastercompanion.data.WakeRole
import com.mastercompanion.di.AppScope
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

sealed interface WakeState {
    data object Idle : WakeState
    /** [viaHub] is true once the phone at home confirmed that it sent the packet. */
    data class Waking(val startedAt: Long, val viaHub: Boolean = false) : WakeState
    /** The PC answered. [tookMs] is null if it was on already. */
    data class Online(val tookMs: Long?) : WakeState
    /** Sent, but there is no PC address to check, so whether it started is unknown. */
    data object Sent : WakeState
    data class Failed(val reason: String) : WakeState
}

val Settings.pairing: Pairing? get() = relayKey.takeIf { it.isNotBlank() }?.let { Pairing(relayServer, it) }

@Singleton
class PcRepository @Inject constructor(
    private val prefs: Prefs,
    private val wol: WolSender,
    private val scanner: PcScanner,
    private val relay: RelayClient,
    @AppScope private val scope: CoroutineScope,
) {
    private val _wake = MutableStateFlow<WakeState>(WakeState.Idle)
    val wake: StateFlow<WakeState> = _wake.asStateFlow()

    /** Null when unknown (no address set, or not on the home network). */
    private val _pcUp = MutableStateFlow<Boolean?>(null)
    val pcUp: StateFlow<Boolean?> = _pcUp.asStateFlow()

    private val _hubOnline = MutableStateFlow(false)
    /** Whether this phone, as the home hub, is currently connected and listening. */
    val hubOnline: StateFlow<Boolean> = _hubOnline.asStateFlow()

    val visible = MutableStateFlow(false)
    private var wakeJob: Job? = null

    init {
        scope.launch {
            combine(visible, prefs.settings.filterNotNull().map { it.pcIp }.distinctUntilChanged()) { v, ip -> v to ip }
                .collectLatest { (v, ip) ->
                    if (ip.isBlank()) { _pcUp.value = null; return@collectLatest }
                    while (v) {
                        _pcUp.value = if (localNetworks().isEmpty()) null else scanner.isUp(ip)
                        delay(15_000)
                    }
                }
        }
    }

    fun canWake(s: Settings) = s.hasPc || (s.wakeRole == WakeRole.REMOTE && s.pairing != null)

    fun startWake(): Job = scope.launch { wake() }.also {
        wakeJob?.cancel()
        wakeJob = it
    }

    /** Uses the LAN if there is one, the relay if this phone is paired as a remote, or both. */
    private suspend fun wake() {
        val s = prefs.current()
        if (!canWake(s)) {
            _wake.value = WakeState.Failed("Add your PC first, or pair with the phone at home.")
            return
        }
        val started = SystemClock.elapsedRealtime()
        _wake.value = WakeState.Waking(started)
        if (s.pcIp.isNotBlank() && scanner.isUp(s.pcIp)) {
            _pcUp.value = true
            finish(WakeState.Online(null))
            return
        }
        val pairing = s.pairing.takeIf { s.wakeRole == WakeRole.REMOTE }
        val sentLocally = s.hasPc && wol.send(s.pcMac)
        val result = when {
            pairing != null -> wakeThroughHub(pairing, started, sentLocally, s)
            sentLocally -> waitForPc(s, started)
            else -> WakeState.Failed("Not on your home network. Set up Wake from anywhere in Settings.")
        }
        finish(result)
    }

    private suspend fun waitForPc(s: Settings, started: Long): WakeState {
        if (s.pcIp.isBlank()) return WakeState.Sent
        val up = withTimeoutOrNull(BOOT_TIMEOUT_MS) {
            while (!scanner.isUp(s.pcIp)) delay(1_000)
            true
        }
        if (up == true) _pcUp.value = true
        return if (up == true) WakeState.Online(SystemClock.elapsedRealtime() - started)
        else WakeState.Failed("Your PC didn't come up. Check that Wake-on-LAN is on in its BIOS and network adapter.")
    }

    private suspend fun wakeThroughHub(pairing: Pairing, started: Long, sentLocally: Boolean, s: Settings): WakeState {
        val id = try {
            relay.publish(pairing, "wake")
        } catch (e: IOException) {
            return if (sentLocally) waitForPc(s, started)
            else WakeState.Failed("Can't reach the relay server. Check your internet connection.")
        }
        val confirmed = MutableStateFlow(false)
        var outcome: RelayMessage? = null
        coroutineScope {
            val listening = launch {
                while (outcome == null) {
                    try {
                        outcome = relay.listen(pairing, since = "2m").first { m ->
                            if (m.id == id && m.type != "wake" && !confirmed.value) {
                                confirmed.value = true
                                _wake.value = WakeState.Waking(started, viaHub = true)
                            }
                            m.id == id && m.type in FINAL_REPLIES
                        }
                    } catch (e: IOException) {
                        delay(1_500)
                    }
                }
            }
            // Someone at home should answer within seconds. If nobody does, say so early.
            withTimeoutOrNull(20_000) { confirmed.first { it } }
            if (confirmed.value) withTimeoutOrNull(BOOT_TIMEOUT_MS) { listening.join() }
            listening.cancel()
        }
        return when (outcome?.type) {
            "online" -> WakeState.Online(SystemClock.elapsedRealtime() - started)
            "unverified" -> WakeState.Sent
            "error" -> WakeState.Failed("The phone at home couldn't send the wake packet. Is it on Wi-Fi?")
            else -> when {
                confirmed.value -> WakeState.Failed("The wake packet was sent at home, but the PC didn't come up.")
                sentLocally -> waitForPc(s, started)
                else -> WakeState.Failed("Nothing at home answered. Is the home phone on, online and set as the hub?")
            }
        }
    }

    private suspend fun finish(state: WakeState) {
        _wake.value = state
        delay(12_000)
        _wake.value = WakeState.Idle
    }

    fun scan() = scanner.scan()

    /** Runs in the foreground service for as long as this phone is the home hub. */
    suspend fun runHub(pairing: Pairing) {
        val handled = LinkedHashSet<String>()
        var backoff = 2_000L
        try {
            coroutineScope {
                while (true) {
                    try {
                        relay.listen(pairing, since = "1m", onConnected = { _hubOnline.value = true; backoff = 2_000L })
                            .collect { m ->
                                if (m.type != "wake" || !handled.add(m.id)) return@collect
                                if (handled.size > 200) handled.remove(handled.first())
                                launch { serve(pairing, m.id) }
                            }
                    } catch (e: IOException) {
                        Timber.d("Relay connection lost: ${e.message}")
                    }
                    _hubOnline.value = false
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(60_000)
                }
            }
        } finally {
            _hubOnline.value = false
        }
    }

    private suspend fun serve(pairing: Pairing, id: String) {
        val started = SystemClock.elapsedRealtime()
        val s = prefs.current()
        val sent = s.hasPc && wol.send(s.pcMac)
        reply(pairing, if (sent) "sent" else "error", id)
        if (!sent) return
        when (val result = waitForPc(s, started)) {
            is WakeState.Online -> reply(pairing, "online", id, result.tookMs)
            is WakeState.Sent -> reply(pairing, "unverified", id)
            else -> reply(pairing, "timeout", id)
        }
    }

    private suspend fun reply(pairing: Pairing, type: String, id: String, ms: Long? = null) {
        repeat(3) {
            try {
                relay.publish(pairing, type, id, ms)
                return
            } catch (_: IOException) {
                delay(1_000)
            }
        }
    }

    private companion object {
        const val BOOT_TIMEOUT_MS = 90_000L
        val FINAL_REPLIES = listOf("online", "unverified", "timeout", "error")
    }
}
