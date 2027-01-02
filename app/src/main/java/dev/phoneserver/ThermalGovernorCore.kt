package dev.phoneserver

import java.io.File

/**
 * CPU temperature ceiling for on-device AI model runs (O-031 Part B, REQ-20270102-001).
 * Pure logic, zero Android imports: [Ai] reads /sys/class/thermal and pauses/resumes the
 * llama.cpp daemon, while every decision is made and unit-tested here.
 *
 * The ceiling stops a model once the hottest CPU sensor reaches [Settings.maxCpuTempC]
 * (default [DEFAULT_MAX_CPU_TEMP_C], 80 °C). It resumes only after the sensor has cooled to
 * [resumeAtC] (`ceiling - hysteresis`, default 5 °C below the ceiling), so the model cannot
 * flap on and off around the threshold. A missing or broken sensor never stops or wakes a model.
 */
object ThermalGovernorCore {
    const val DEFAULT_MAX_CPU_TEMP_C = 80.0
    const val DEFAULT_HYSTERESIS_C = 5.0
    const val MIN_MAX_CPU_TEMP_C = 40.0
    const val MAX_MAX_CPU_TEMP_C = 100.0

    /** The sleep reason the governor gives the daemon; also the owner of the pause state. */
    const val REASON_THERMAL_CEILING = "thermal-ceiling"

    /** Where Android exposes thermal zones; tests pass a temporary directory. */
    const val THERMAL_ROOT = "/sys/class/thermal"
    const val POLL_INTERVAL_MS = 2000L

    enum class Action { NONE, PAUSE, RESUME }

    data class Settings(
        val maxCpuTempC: Double = DEFAULT_MAX_CPU_TEMP_C,
        val hysteresisC: Double = DEFAULT_HYSTERESIS_C,
    )

    data class Check(val ok: Boolean, val error: String? = null)

    data class Decision(
        val action: Action,
        val paused: Boolean,
        val ceilingC: Double,
        val resumeAtC: Double,
        val tempC: Double?,
    )

    fun validate(s: Settings): Check {
        if (!s.maxCpuTempC.isFinite() || s.maxCpuTempC < MIN_MAX_CPU_TEMP_C || s.maxCpuTempC > MAX_MAX_CPU_TEMP_C) {
            return Check(false, "maxCpuTempC must be ${MIN_MAX_CPU_TEMP_C.toInt()}-${MAX_MAX_CPU_TEMP_C.toInt()}")
        }
        if (!s.hysteresisC.isFinite() || s.hysteresisC < 0.0 || s.hysteresisC > 20.0) {
            return Check(false, "hysteresisC must be 0-20")
        }
        return Check(true)
    }

    /** Temperature at or below which a paused model may run again. */
    fun resumeAtC(s: Settings): Double = s.maxCpuTempC - s.hysteresisC

    fun resumeAt(s: Settings): Double = resumeAtC(s)

    /**
     * One reading of the temperature ceiling state machine.
     *  - below the ceiling, running: stay running ([Action.NONE])
     *  - at/above the ceiling, running: pause ([Action.PAUSE])
     *  - paused but still above `ceiling - hysteresis`: stay paused ([Action.NONE])
     *  - paused and at/below `ceiling - hysteresis`: resume ([Action.RESUME])
     *  - no usable reading: never change state ([Action.NONE])
     */
    fun decide(paused: Boolean, tempC: Double?, settings: Settings = Settings()): Decision {
        val resumeAt = resumeAtC(settings)
        if (tempC == null || !tempC.isFinite()) {
            return Decision(Action.NONE, paused, settings.maxCpuTempC, resumeAt, tempC)
        }
        if (!paused && tempC >= settings.maxCpuTempC) {
            return Decision(Action.PAUSE, true, settings.maxCpuTempC, resumeAt, tempC)
        }
        if (paused && tempC <= resumeAt) {
            return Decision(Action.RESUME, false, settings.maxCpuTempC, resumeAt, tempC)
        }
        return Decision(Action.NONE, paused, settings.maxCpuTempC, resumeAt, tempC)
    }

    fun step(paused: Boolean, tempC: Double?, settings: Settings = Settings()): Decision =
        decide(paused, tempC, settings)

    /** Hottest CPU sensor among raw (type, temp) pairs, reusing the same zone rules as [ThermalCore]. */
    fun parseZones(zones: List<Pair<String, String>>): Double? = ThermalCore.hottest(zones)

    fun hottest(zones: List<Pair<String, String>>): Double? = parseZones(zones)

    /**
     * Reads the hottest CPU sensor from `<root>/thermal_zone.../temp` (type filtered by
     * [ThermalCore.isCpuSensor]); unreadable/broken zones are skipped. Null when no CPU sensor is usable.
     */
    fun cpuTempC(root: File = File(THERMAL_ROOT)): Double? {
        val dirs = try {
            root.listFiles()?.filter { it.name.startsWith("thermal_zone") }
        } catch (_: Exception) {
            null
        } ?: return null
        val zones = dirs.mapNotNull { zone ->
            try {
                val type = File(zone, "type").readText().trim()
                if (!ThermalCore.isCpuSensor(type)) return@mapNotNull null
                type to File(zone, "temp").readText()
            } catch (_: Exception) {
                null
            }
        }
        return ThermalCore.hottest(zones)
    }

    fun read(root: File = File(THERMAL_ROOT)): Double? = cpuTempC(root)
}
