package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * Explicit resource governor for on-device AI models (docs/specs/SPEC-ai-resource-governor.md).
 * Pure data and rules, zero Android imports, so every limit can be unit-tested on the JVM.
 *
 * The governor decides three things:
 *  - whether a model may start at all (master toggle, battery profile, per-model profile allow list)
 *  - whether a running model must be throttled (battery thresholds, CPU/RAM above the effective limit)
 *  - the enforcement numbers handed to the supervisor: CPU affinity mask, memory limit, wake lock
 *    level and how many requests may run at once.
 *
 * A per-model [ModelLimit] overrides the global value only for the fields it sets; null means
 * "inherit the global limit" — never "unlimited".
 */
object AiResourceGovernorCore {
    const val CPU_MIN = 10
    const val CPU_MAX = 100
    const val RAM_MIN_MB = 256
    const val RAM_MAX_MB = 8192
    const val TOKENS_MIN = 256
    const val TOKENS_MAX = 8192

    const val WAKE_NONE = 0
    const val WAKE_PARTIAL = 1
    const val WAKE_FULL = 2

    const val DISABLED_BY_GOVERNOR = "AI disabled by governor"

    enum class BatteryProfile(val id: String) {
        PERFORMANCE("performance"),
        BALANCED("balanced"),
        POWER_SAVE("power_save"),
        OFFLINE_ONLY("offline_only");

        companion object {
            fun from(id: String?): BatteryProfile =
                values().firstOrNull { it.id == id } ?: BALANCED
        }
    }

    data class ModelLimit(
        val cpuPercentLimit: Int? = null,
        val ramLimitMb: Int? = null,
        val maxConcurrentTokens: Int? = null,
        val allowedBatteryProfiles: Set<BatteryProfile> = BatteryProfile.values().toSet(),
    )

    data class Settings(
        val enabled: Boolean = true,
        val cpuPercentLimit: Int = 80,
        val ramLimitMb: Int = 2048,
        val maxConcurrentTokens: Int = 2048,
        val batteryProfile: BatteryProfile = BatteryProfile.BALANCED,
        val perModelLimits: Map<String, ModelLimit> = emptyMap(),
        /** CPU temperature ceiling in °C during model runs (O-031 Part B); see [ThermalGovernorCore]. */
        val maxCpuTempC: Double = ThermalGovernorCore.DEFAULT_MAX_CPU_TEMP_C,
    )

    data class Telemetry(
        val tokensPerSecond: Double = 0.0,
        val cpuPercent: Double = 0.0,
        val ramUsedMb: Long = 0L,
        val batteryDrainMa: Double = 0.0,
        val activeModel: String? = null,
        val isThrottled: Boolean = false,
        val throttleReason: String? = null,
        val batteryPercent: Int = -1,
        val charging: Boolean = false,
        val timestamp: Long = 0L,
    )

    data class Check(val ok: Boolean, val error: String? = null, val wouldThrottle: Boolean = false)

    data class Enforcement(
        val cpuAffinityMask: Int?,
        val memoryLimitBytes: Long?,
        val wakeLockLevel: Int,
        val maxConcurrentRequests: Int,
    )

    /** Bounds check for a whole settings object, including every per-model override. */
    fun validate(s: Settings): Check {
        if (s.cpuPercentLimit !in CPU_MIN..CPU_MAX) return Check(false, "cpuPercentLimit must be $CPU_MIN–$CPU_MAX")
        if (s.ramLimitMb !in RAM_MIN_MB..RAM_MAX_MB) return Check(false, "ramLimitMb must be $RAM_MIN_MB–$RAM_MAX_MB")
        if (s.maxConcurrentTokens !in TOKENS_MIN..TOKENS_MAX) return Check(false, "maxConcurrentTokens must be $TOKENS_MIN–$TOKENS_MAX")
        ThermalGovernorCore.validate(ThermalGovernorCore.Settings(maxCpuTempC = s.maxCpuTempC)).let {
            if (!it.ok) return Check(false, it.error ?: "Invalid maxCpuTempC")
        }
        for ((model, limit) in s.perModelLimits) {
            if (model.isBlank()) return Check(false, "per-model limit needs a model id")
            limit.cpuPercentLimit?.let { if (it !in CPU_MIN..CPU_MAX) return Check(false, "cpuPercentLimit for $model must be $CPU_MIN–$CPU_MAX") }
            limit.ramLimitMb?.let { if (it !in RAM_MIN_MB..RAM_MAX_MB) return Check(false, "ramLimitMb for $model must be $RAM_MIN_MB–$RAM_MAX_MB") }
            limit.maxConcurrentTokens?.let { if (it !in TOKENS_MIN..TOKENS_MAX) return Check(false, "maxConcurrentTokens for $model must be $TOKENS_MIN–$TOKENS_MAX") }
            if (limit.allowedBatteryProfiles.isEmpty()) return Check(false, "$model allows no battery profile, so it could never start")
        }
        return Check(true)
    }

    /** The global limit with the model's own overrides applied. Unknown models just inherit. */
    fun effective(s: Settings, modelId: String): ModelLimit {
        val own = s.perModelLimits[modelId] ?: return ModelLimit(
            cpuPercentLimit = s.cpuPercentLimit,
            ramLimitMb = s.ramLimitMb,
            maxConcurrentTokens = s.maxConcurrentTokens,
        )
        return ModelLimit(
            cpuPercentLimit = own.cpuPercentLimit ?: s.cpuPercentLimit,
            ramLimitMb = own.ramLimitMb ?: s.ramLimitMb,
            maxConcurrentTokens = own.maxConcurrentTokens ?: s.maxConcurrentTokens,
            allowedBatteryProfiles = own.allowedBatteryProfiles,
        )
    }

    /**
     * May [modelId] start, and should it be throttled?
     * Fails closed: disabled governor, profile not allowed, or "charging only" on battery are errors.
     * Battery thresholds throttle (never stop): Power Save at 50 %, Balanced at 20 %.
     */
    fun checkModelStart(s: Settings, modelId: String, t: Telemetry): Check {
        if (!s.enabled) return Check(false, DISABLED_BY_GOVERNOR)
        val eff = effective(s, modelId)
        if (s.batteryProfile !in eff.allowedBatteryProfiles) {
            return Check(false, "battery profile ${s.batteryProfile.id} is not allowed for $modelId")
        }
        if (s.batteryProfile == BatteryProfile.OFFLINE_ONLY && !t.charging) {
            return Check(false, "charging only: the battery is not charging")
        }
        if (batteryReason(s.batteryProfile, t) != null) return Check(true, null, wouldThrottle = true)
        val cpuLimit = eff.cpuPercentLimit!!
        if (t.cpuPercent > cpuLimit) return Check(true, null, wouldThrottle = true)
        val ramLimit = eff.ramLimitMb!!.toLong()
        if (t.ramUsedMb > ramLimit) return Check(true, null, wouldThrottle = true)
        return Check(true)
    }

    /** Throttle reason from the battery profile alone, or null when the battery does not throttle. */
    fun batteryReason(profile: BatteryProfile, t: Telemetry): String? {
        if (t.batteryPercent < 0) return null
        return when (profile) {
            BatteryProfile.POWER_SAVE -> if (!t.charging && t.batteryPercent <= 50) "power save: battery at ${t.batteryPercent}%" else null
            BatteryProfile.BALANCED -> if (!t.charging && t.batteryPercent <= 20) "balanced: battery at ${t.batteryPercent}%" else null
            BatteryProfile.OFFLINE_ONLY -> null
            BatteryProfile.PERFORMANCE -> null
        }
    }

    /**
     * The numbers the supervisor enforces for [modelId].
     * CPU: the lowest `ceil(cores * percent / 100)` cores are allowed (bitmask). At 100 % the mask
     * is null, meaning no affinity restriction. Memory: the limit in bytes (callers use `ulimit -v`
     * or a cgroup when the kernel allows it). Wake lock: the battery profile chooses the level.
     * Requests: one per 256 tokens of budget, at least 1 and at most 16.
     */
    fun applyLimits(s: Settings, modelId: String, cores: Int = 8): Enforcement {
        val eff = effective(s, modelId)
        val pct = eff.cpuPercentLimit!!
        val usable = if (cores < 1) 1 else cores
        val affinity = if (pct >= CPU_MAX) null else {
            var n = (usable * pct + 99) / 100
            if (n < 1) n = 1
            (1 shl n) - 1
        }
        val wake = when (s.batteryProfile) {
            BatteryProfile.PERFORMANCE -> WAKE_FULL
            BatteryProfile.BALANCED -> WAKE_PARTIAL
            BatteryProfile.POWER_SAVE -> WAKE_NONE
            BatteryProfile.OFFLINE_ONLY -> WAKE_FULL
        }
        val requests = (eff.maxConcurrentTokens!! / 256).coerceIn(1, 16)
        return Enforcement(affinity, eff.ramLimitMb!!.toLong() * 1024L * 1024L, wake, requests)
    }

    /**
     * Combine the server-wide telemetry with one model's numbers: rates add up, CPU percentage
     * cannot exceed a single whole (max of the two), memory and drain add up, the model's own
     * active name and throttle reason win, and the newest reading supplies timestamp and battery.
     */
    fun mergeTelemetry(base: Telemetry, model: Telemetry): Telemetry = Telemetry(
        tokensPerSecond = base.tokensPerSecond + model.tokensPerSecond,
        cpuPercent = maxOf(base.cpuPercent, model.cpuPercent),
        ramUsedMb = base.ramUsedMb + model.ramUsedMb,
        batteryDrainMa = base.batteryDrainMa + model.batteryDrainMa,
        activeModel = model.activeModel ?: base.activeModel,
        isThrottled = base.isThrottled || model.isThrottled,
        throttleReason = model.throttleReason ?: base.throttleReason,
        batteryPercent = if (model.batteryPercent >= 0) model.batteryPercent else base.batteryPercent,
        charging = if (model.timestamp >= base.timestamp) model.charging else base.charging,
        timestamp = maxOf(base.timestamp, model.timestamp),
    )

    // --- JSON (dashboard, MCP, preferences) ----------------------------------------------

    fun settingsJson(s: Settings): JSONObject = JSONObject()
        .put("enabled", s.enabled)
        .put("cpuPercentLimit", s.cpuPercentLimit)
        .put("ramLimitMb", s.ramLimitMb)
        .put("maxConcurrentTokens", s.maxConcurrentTokens)
        .put("batteryProfile", s.batteryProfile.id)
        .put("maxCpuTempC", s.maxCpuTempC)
        .put("perModelLimits", JSONObject().apply {
            for ((model, l) in s.perModelLimits) put(model, JSONObject().apply {
                l.cpuPercentLimit?.let { put("cpuPercentLimit", it) }
                l.ramLimitMb?.let { put("ramLimitMb", it) }
                l.maxConcurrentTokens?.let { put("maxConcurrentTokens", it) }
                put("allowedBatteryProfiles", JSONArray(l.allowedBatteryProfiles.map { it.id }.sorted()))
            })
        })

    /** Parses settings, tolerating missing fields (they take their defaults). Unknown keys are ignored. */
    fun parseSettings(o: JSONObject?): Settings {
        if (o == null) return Settings()
        val profiles = BatteryProfile.values().toSet()
        val perModel = LinkedHashMap<String, ModelLimit>()
        o.optJSONObject("perModelLimits")?.let { m ->
            for (key in m.keys()) {
                val l = m.optJSONObject(key) ?: continue
                val allowed = l.optJSONArray("allowedBatteryProfiles")?.let { a ->
                    (0 until a.length()).map { BatteryProfile.from(a.optString(it)) }.toSet().ifEmpty { profiles }
                } ?: profiles
                perModel[key] = ModelLimit(
                    cpuPercentLimit = l.optInt("cpuPercentLimit", -1).takeIf { it >= 0 },
                    ramLimitMb = l.optInt("ramLimitMb", -1).takeIf { it >= 0 },
                    maxConcurrentTokens = l.optInt("maxConcurrentTokens", -1).takeIf { it >= 0 },
                    allowedBatteryProfiles = allowed,
                )
            }
        }
        return Settings(
            enabled = o.optBoolean("enabled", true),
            cpuPercentLimit = o.optInt("cpuPercentLimit", 80),
            ramLimitMb = o.optInt("ramLimitMb", 2048),
            maxConcurrentTokens = o.optInt("maxConcurrentTokens", 2048),
            batteryProfile = BatteryProfile.from(o.optString("batteryProfile", "balanced")),
            perModelLimits = perModel,
            maxCpuTempC = o.optDouble("maxCpuTempC", ThermalGovernorCore.DEFAULT_MAX_CPU_TEMP_C)
                .takeIf { it.isFinite() } ?: ThermalGovernorCore.DEFAULT_MAX_CPU_TEMP_C,
        )
    }

    fun telemetryJson(t: Telemetry): JSONObject = JSONObject()
        .put("tokensPerSecond", t.tokensPerSecond)
        .put("cpuPercent", t.cpuPercent)
        .put("ramUsedMb", t.ramUsedMb)
        .put("activeModel", t.activeModel ?: JSONObject.NULL)
        .put("isThrottled", t.isThrottled)
        .put("throttleReason", t.throttleReason ?: JSONObject.NULL)
        .put("batteryPercent", t.batteryPercent)
        .put("charging", t.charging)

    fun checkJson(c: Check): JSONObject = JSONObject()
        .put("ok", c.ok)
        .put("error", c.error ?: JSONObject.NULL)
        .put("wouldThrottle", c.wouldThrottle)

    fun enforcementJson(e: Enforcement): JSONObject = JSONObject()
        .put("cpuAffinityMask", e.cpuAffinityMask ?: JSONObject.NULL)
        .put("memoryLimitBytes", e.memoryLimitBytes ?: JSONObject.NULL)
        .put("wakeLockLevel", e.wakeLockLevel)
        .put("maxConcurrentRequests", e.maxConcurrentRequests)
}
