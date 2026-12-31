package com.mastercompanion.data.battery

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import com.mastercompanion.di.AppScope
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Reads the battery with standard Android APIs, so it works on every phone without root.
 * Level, status, temperature and voltage come from the system broadcast; current is polled,
 * because the broadcast only fires on level changes.
 */
@Singleton
class BatteryMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
) {
    private val manager = context.getSystemService(BatteryManager::class.java)
    private val scale = CurrentScale(
        vendorMilliamps = when {
            isHuawei -> true
            Build.MANUFACTURER.equals("Google", ignoreCase = true) -> false
            else -> null
        },
    )

    private val _battery = MutableStateFlow(Battery())
    val battery: StateFlow<Battery> = _battery.asStateFlow()

    private val _history = MutableStateFlow<List<BatterySample>>(emptyList())
    val history: StateFlow<List<BatterySample>> = _history.asStateFlow()

    /** True while a screen is visible: read often. */
    val visible = MutableStateFlow(false)
    /** How often the service needs a reading while nobody looks. Null when it doesn't run: then nothing is read. */
    val backgroundEvery = MutableStateFlow<Long?>(null)

    init {
        scope.launch {
            combine(visible, backgroundEvery) { v, b -> if (v) 2_000L else b }.distinctUntilChanged().collectLatest { every ->
                while (every != null) {
                    refresh()
                    delay(every)
                }
            }
        }
    }

    @Synchronized
    fun refresh(): Battery {
        val reading = read()
        _battery.value = reading
        record(reading)
        return reading
    }

    private fun read(): Battery {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.let {
            val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (l >= 0 && s > 0) l * 100 / s else null
        } ?: manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }

        val plug = i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val source = when {
            plug and BatteryManager.BATTERY_PLUGGED_AC != 0 -> PowerSource.AC
            plug and BatteryManager.BATTERY_PLUGGED_USB != 0 -> PowerSource.USB
            plug and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0 -> PowerSource.WIRELESS
            else -> PowerSource.NONE
        }
        val state = when (i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> PowerState.CHARGING
            BatteryManager.BATTERY_STATUS_FULL -> PowerState.FULL
            // Plugged in but not filling up: a charge limit (ours or the phone's own) is holding it.
            BatteryManager.BATTERY_STATUS_NOT_CHARGING ->
                if (source != PowerSource.NONE) PowerState.HOLDING else PowerState.DISCHARGING
            BatteryManager.BATTERY_STATUS_DISCHARGING ->
                if (source != PowerSource.NONE) PowerState.HOLDING else PowerState.DISCHARGING
            else -> PowerState.UNKNOWN
        }

        val magnitude = scale.toAmps(readCurrent())?.let(::abs)
        val amps = when (state) {
            PowerState.DISCHARGING -> magnitude?.unaryMinus()
            else -> magnitude // Vendors disagree on the sign, so direction comes from the status.
        }
        return Battery(
            level = level,
            state = state,
            source = source,
            volts = toVolts(i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)?.toLong()) ?: toVolts(node("voltage_now")),
            amps = amps,
            celsius = i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                ?.takeIf { it > -400 && it != 0 }?.div(10f),
            health = when (i?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheating"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Worn out"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
                BatteryManager.BATTERY_HEALTH_COLD -> "Too cold"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Fault"
                else -> null
            },
            technology = i?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() },
        )
    }

    private fun readCurrent(): Long? {
        fun prop(id: Int) = manager?.getLongProperty(id)
            ?.takeIf { it != Long.MIN_VALUE && it != Int.MIN_VALUE.toLong() && it != 0L }
        return prop(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            ?: node("current_now")?.takeIf { it != 0L }
            ?: prop(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
    }

    /** Some kernels leave these world-readable (Huawei capitalises "Battery"); the rest refuse. */
    private fun node(name: String): Long? = listOf("battery", "Battery").firstNotNullOfOrNull { dir ->
        runCatching { File("/sys/class/power_supply/$dir/$name").readText().trim().toLong() }.getOrNull()
    }

    private fun record(b: Battery) {
        val level = b.level ?: return
        val now = SystemClock.elapsedRealtime()
        val samples = _history.value
        if (samples.isNotEmpty() && now - samples.last().atMs < SAMPLE_EVERY_MS) return
        _history.value = (samples + BatterySample(now, level, b.watts)).filter { now - it.atMs <= KEEP_MS }
    }

    companion object {
        const val SAMPLE_EVERY_MS = 30_000L
        const val KEEP_MS = 6 * 60 * 60_000L
        val isHuawei: Boolean
            get() = listOf(Build.MANUFACTURER, Build.BRAND).any {
                it.equals("HUAWEI", ignoreCase = true) || it.equals("HONOR", ignoreCase = true)
            }
    }
}
