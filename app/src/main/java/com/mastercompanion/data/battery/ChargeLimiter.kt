package com.mastercompanion.data.battery

import com.mastercompanion.data.Prefs
import com.mastercompanion.data.Settings
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

enum class LimiterState {
    OFF,
    /** Root is granted and a charging switch works (or has not been needed yet). */
    READY,
    /** Charging is paused by us right now. */
    HOLDING,
    /** No root: the app can only tell the user to unplug. */
    NEEDS_ROOT,
    /** Rooted, but none of the known switches stop this kernel from charging. */
    UNSUPPORTED,
}

/**
 * Pauses charging through the kernel's own switches.
 *
 * It never uses `cmd battery set ...`: that only fakes what Android reports, freezes the battery
 * level for every app, and (in 1.x) meant the resume threshold could never be reached.
 */
@Singleton
class ChargeLimiter @Inject constructor(
    private val root: RootShell,
    private val prefs: Prefs,
    private val monitor: BatteryMonitor,
) {
    private data class Switch(val path: String, val on: String, val off: String)

    private val mutex = Mutex()
    private var found: List<Switch>? = null
    private var pixelLevels: Boolean? = null
    private var pixelApplied: Pair<Int, Int>? = null
    private var active: Switch? = null
    private var failedAtLevel: Int? = null

    private val _state = MutableStateFlow(LimiterState.OFF)
    val state: StateFlow<LimiterState> = _state.asStateFlow()

    /** Call on every battery reading and whenever the settings change. */
    suspend fun apply(s: Settings, battery: Battery) = mutex.withLock {
        val held = prefs.chargingHeldByUs()
        if (!s.chargeLimitEnabled && !held && pixelApplied == null) {
            _state.value = LimiterState.OFF
            return@withLock
        }
        if (root.state.value == RootState.UNKNOWN) root.request()
        if (root.state.value != RootState.GRANTED) {
            _state.value = if (s.chargeLimitEnabled) LimiterState.NEEDS_ROOT else LimiterState.OFF
            return@withLock
        }
        repairOldBatteryOverride()
        discover()
        if (pixelLevels == null) return@withLock // Root didn't answer. The next reading tries again.

        if (pixelLevels == true) {
            applyPixel(s, battery)
            return@withLock
        }
        when (chargeAction(battery.level, battery.plugged, held, s.chargeLimitEnabled, s.chargeStop, s.chargeResume)) {
            ChargeAction.HOLD -> if (failedAtLevel != battery.level) {
                val ok = hold()
                failedAtLevel = if (ok) null else battery.level
                _state.value = if (ok) LimiterState.HOLDING else LimiterState.UNSUPPORTED
            }
            ChargeAction.RELEASE -> {
                release()
                _state.value = if (s.chargeLimitEnabled) LimiterState.READY else LimiterState.OFF
            }
            ChargeAction.NONE -> _state.value = when {
                !s.chargeLimitEnabled -> LimiterState.OFF
                held -> LimiterState.HOLDING
                found.isNullOrEmpty() -> LimiterState.UNSUPPORTED
                else -> LimiterState.READY
            }
        }
    }

    /**
     * For when the app stops watching: nobody would switch charging back on later. Returns false if the app
     * paused charging and can't undo it right now.
     */
    suspend fun standDown(): Boolean = mutex.withLock {
        if (prefs.chargingHeldByUs()) {
            if (root.state.value != RootState.GRANTED && !root.request()) return@withLock false
            discover()
            when (pixelLevels) {
                null -> return@withLock false
                true -> if (setPixel(100, 0)) prefs.setChargingHeldByUs(false)
                false -> release()
            }
            if (prefs.chargingHeldByUs()) return@withLock false
        }
        pixelApplied = null
        failedAtLevel = null
        _state.value = LimiterState.OFF
        true
    }

    /** Asks for root again after an earlier refusal. */
    suspend fun retryRoot(): Boolean {
        found = null
        pixelLevels = null
        failedAtLevel = null
        return root.request()
    }

    /** Pixels enforce both thresholds in the kernel, so this keeps working if the app is killed. */
    private suspend fun applyPixel(s: Settings, battery: Battery) {
        val wanted = if (s.chargeLimitEnabled) s.chargeStop to s.chargeResume else 100 to 0
        if (pixelApplied != wanted) {
            // Before the kernel is told, so that being stopped in between can't leave a limit nobody remembers.
            val before = prefs.chargingHeldByUs()
            if (s.chargeLimitEnabled) prefs.setChargingHeldByUs(true)
            if (!setPixel(wanted.first, wanted.second)) {
                if (!before) prefs.setChargingHeldByUs(false) // Never took effect.
                _state.value = LimiterState.UNSUPPORTED
                return
            }
            pixelApplied = wanted
        }
        if (!s.chargeLimitEnabled) {
            pixelApplied = null
            prefs.setChargingHeldByUs(false)
            _state.value = LimiterState.OFF
        } else {
            _state.value = if (battery.state == PowerState.HOLDING) LimiterState.HOLDING else LimiterState.READY
        }
    }

    private suspend fun setPixel(stop: Int, start: Int): Boolean {
        // Order matters: the kernel rejects start >= stop at any moment in between.
        root.run("echo 0 > $PIXEL/charge_start_level; echo $stop > $PIXEL/charge_stop_level; echo $start > $PIXEL/charge_start_level")
        return root.run("cat $PIXEL/charge_stop_level")?.trim() == stop.toString()
    }

    private suspend fun hold(): Boolean {
        val candidates = listOfNotNull(active) + found.orEmpty().filter { it != active }
        if (candidates.isEmpty()) return false
        // Written down first: whoever stops the app in between must know that charging may be off.
        prefs.setChargingHeldByUs(true)
        for (sw in candidates) {
            if (!write(sw, sw.off)) { write(sw, sw.on); continue }
            // A file accepting the value proves nothing: check that charging really stops.
            repeat(4) {
                delay(2_500)
                val now = monitor.refresh()
                if (now.plugged && now.state != PowerState.CHARGING) {
                    active = sw
                    Timber.i("Charging paused with ${sw.path}")
                    return true
                }
            }
            write(sw, sw.on)
        }
        prefs.setChargingHeldByUs(false)
        return false
    }

    private suspend fun release() {
        // After a restart we no longer know which switch was used, so turn all of them back on.
        val ok = (active?.let(::listOf) ?: found.orEmpty()).map { write(it, it.on) }.all { it }
        val now = monitor.refresh()
        // Some phones have a second switch that refuses. What counts is that it charges.
        if (ok || now.state == PowerState.CHARGING || now.state == PowerState.FULL) prefs.setChargingHeldByUs(false)
    }

    private suspend fun write(sw: Switch, value: String): Boolean {
        root.run("echo $value > ${sw.path}") ?: return false
        return root.run("cat ${sw.path}")?.trim().let { it == null || it.isEmpty() || it.startsWith(value) }
    }

    private suspend fun discover() {
        if (found != null) return
        val existing = root.run(
            (SWITCHES.map { it.path } + "$PIXEL/charge_stop_level")
                .joinToString(" ", "for f in ", "; do [ -e \$f ] && echo \$f; done; true"),
        )?.lines()?.map { it.trim() }?.toSet() ?: return // No answer isn't "no switches".
        pixelLevels = "$PIXEL/charge_stop_level" in existing
        found = SWITCHES.filter { it.path in existing }
        Timber.i("Charging switches: pixel=$pixelLevels, others=${found?.map { it.path }}")
    }

    /** Undoes the fake battery state that 1.x may have left behind. */
    private suspend fun repairOldBatteryOverride() {
        if (prefs.batteryStatsRepaired()) return
        root.run("cmd battery reset || dumpsys battery reset")
        prefs.setBatteryStatsRepaired()
        monitor.refresh()
    }

    private companion object {
        const val PIXEL = "/sys/devices/platform/google,charger"
        const val PS = "/sys/class/power_supply"

        /**
         * Huawei first. Paths and polarity follow the ACC project's list. Input-suspend switches are
         * left out on purpose: they make the phone look unplugged and drain the battery on the dock.
         */
        val SWITCHES = listOf(
            Switch("/sys/class/hw_power/charger/charge_data/enable_charger", on = "1", off = "0"),
            Switch("/sys/devices/platform/huawei_charger/enable_charger", on = "1", off = "0"),
            Switch("$PS/Battery/charging_enabled", on = "1", off = "0"),
            Switch("$PS/battery/charging_enabled", on = "1", off = "0"),
            Switch("$PS/battery/battery_charging_enabled", on = "1", off = "0"),
            Switch("$PS/battery/charge_enabled", on = "1", off = "0"),
            Switch("$PS/battery/charge_disable", on = "0", off = "1"),
            Switch("$PS/battery/store_mode", on = "0", off = "1"),
        )
    }
}
