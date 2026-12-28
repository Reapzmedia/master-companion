package com.mastercompanion.data.battery

import kotlin.math.abs

enum class PowerState { CHARGING, HOLDING, FULL, DISCHARGING, UNKNOWN }
enum class PowerSource { NONE, AC, USB, WIRELESS }

/** A null field means the phone does not report it. Nothing here is ever estimated or made up. */
data class Battery(
    val level: Int? = null,
    val state: PowerState = PowerState.UNKNOWN,
    val source: PowerSource = PowerSource.NONE,
    val volts: Float? = null,
    /** Positive into the battery, negative out of it. */
    val amps: Float? = null,
    val celsius: Float? = null,
    val health: String? = null,
    val technology: String? = null,
) {
    val plugged get() = source != PowerSource.NONE
    val watts: Float? get() = if (volts != null && amps != null) volts * amps else null
}

data class BatterySample(val atMs: Long, val level: Int, val watts: Float?)

/**
 * Android documents CURRENT_NOW as microamps, but Huawei/Honor (including the P20 Lite) and some
 * other vendors report milliamps. Read as microamps, a real 1.4 A charge shows up as 0.001 A.
 * [vendorMilliamps] is what we know about this vendor; null means judge by the size of the number.
 */
class CurrentScale(private val vendorMilliamps: Boolean?) {
    private var provenMicroamps = vendorMilliamps == false

    fun toAmps(raw: Long?): Float? {
        if (raw == null || raw == Long.MIN_VALUE || raw == Int.MIN_VALUE.toLong()) return null
        val size = abs(raw)
        // No phone battery moves 15 A, so a number this big can only be microamps.
        if (size >= 15_000) provenMicroamps = true
        val milliamps = !provenMicroamps && (vendorMilliamps == true || size in 100 until 15_000)
        return if (milliamps) raw / 1_000f else raw / 1_000_000f
    }
}

/** sysfs voltage is µV on most kernels and mV on a few; the broadcast is mV, or V on odd ROMs. */
fun toVolts(raw: Long?): Float? = when {
    raw == null || raw <= 0 -> null
    raw > 1_000_000 -> raw / 1_000_000f
    raw > 1_000 -> raw / 1_000f
    else -> raw.toFloat()
}.takeIf { it != null && it in 2.5f..15f }

enum class ChargeAction { NONE, HOLD, RELEASE }

/** Decides when charging should be paused. Between the two thresholds it keeps doing what it was doing. */
fun chargeAction(
    level: Int?,
    plugged: Boolean,
    held: Boolean,
    enabled: Boolean,
    stop: Int,
    resume: Int,
): ChargeAction = when {
    held && (!enabled || !plugged) -> ChargeAction.RELEASE
    level == null || !enabled || !plugged -> ChargeAction.NONE
    held && level <= resume -> ChargeAction.RELEASE
    !held && level >= stop -> ChargeAction.HOLD
    else -> ChargeAction.NONE
}
