package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure logic for the Voice AI Gateway (VOICEAI-R1, REQ-20261222-036).
 *
 * The gateway is one subsystem with four cooperating parts, all Android-free here so every
 * rule is unit-tested (`VoiceGatewayCoreTest`):
 *  - service lifecycle: one explicit state machine, never a silent "running";
 *  - job manager: persistent queue with priority, progress, cancel, retry and checkpoints;
 *  - model manager: engine capabilities, licenses, installation and idle unload;
 *  - resource governor: hardware profiles and admission limits that protect Phone Server.
 *
 * `VoiceGateway.kt` wires this core to the Android service, storage, dashboard and MCP tools.
 * Nothing here downloads a model or starts a process: those side effects stay in the wrapper.
 */
object VoiceGatewayCore {
    /** A queued job is small; the cap keeps a runaway client from filling the phone. */
    const val MAX_QUEUED = 200
    const val MAX_ATTEMPTS = 3

    val JOB_KINDS = listOf("tts", "asr", "clone", "design", "audiobook", "dubbing")
    val TERMINAL = setOf("done", "failed", "cancelled")
    val PROFILES = listOf("ultra", "balanced", "quality", "high", "custom")
    val STATES = listOf("stopped", "starting", "running", "stopping", "error")
    val THERMAL = listOf("nominal", "light", "moderate", "severe", "critical")

    // --- service lifecycle -------------------------------------------------

    /**
     * The next lifecycle state for [event], or [current] when the event does not apply.
     * Events: start, ready, stop, stopped, fail. A service in error can be started again.
     */
    fun transition(current: String, event: String): String = when (event) {
        "start" -> if (current == "stopped" || current == "error") "starting" else current
        "ready" -> if (current == "starting") "running" else current
        "stop" -> if (current == "running" || current == "starting") "stopping" else current
        "stopped" -> if (current == "stopping") "stopped" else current
        "fail" -> if (current == "stopped") current else "error"
        else -> current
    }

    /** Only a fully started gateway is healthy; starting/stopping are not. */
    fun healthy(state: String): Boolean = state == "running"

    // --- hardware detection ------------------------------------------------

    data class Hardware(
        val arch: String,
        val cores: Int,
        val ramMb: Long,
        val storageFreeMb: Long,
        val gpu: Boolean = false,
        val gpuMemMb: Long = 0,
        val thermal: String = "nominal",
        val load: Double = 0.0,
    ) {
        val arm64 get() = arch == "arm64" || arch == "aarch64"

        /** RAM the voice subsystem may use at all; Phone Server keeps the rest. */
        val ramBudgetMb get() = (ramMb * 6 / 10).coerceIn(256, 4096)
    }

    /** Builds a Hardware snapshot from raw readings, clamping anything a platform may report oddly. */
    fun detect(
        arch: String,
        cores: Int,
        ramMb: Long,
        storageFreeMb: Long,
        gpu: Boolean = false,
        gpuMemMb: Long = 0,
        thermal: String = "nominal",
        load: Double = 0.0,
    ): Hardware = Hardware(
        arch = arch.trim().lowercase(),
        cores = cores.coerceIn(1, 64),
        ramMb = ramMb.coerceAtLeast(0),
        storageFreeMb = storageFreeMb.coerceAtLeast(0),
        gpu = gpu,
        gpuMemMb = gpuMemMb.coerceAtLeast(0),
        thermal = thermal.takeIf { it in THERMAL } ?: "nominal",
        load = if (load.isNaN()) 0.0 else load.coerceIn(0.0, 1.0),
    )

    /** Execution profile for detected hardware; the owner may override it (custom). */
    fun profileFor(hw: Hardware): String = when {
        !hw.arm64 || hw.ramMb < 2_048 -> "ultra"
        hw.thermal in setOf("severe", "critical") -> "ultra"
        hw.gpu && hw.ramMb >= 12_000 -> "high"
        hw.ramMb >= 8_192 -> "quality"
        else -> "balanced"
    }

    /** Share of the RAM budget one profile may hand to a single job. */
    fun profileShare(profile: String): Double = when (profile) {
        "ultra" -> 0.35
        "balanced" -> 0.5
        "quality" -> 0.7
        "high" -> 0.9
        else -> 0.5
    }

    // --- resource governor -------------------------------------------------

    data class Limits(val maxJobs: Int, val ramMb: Long, val minFreeStorageMb: Long, val maxLoad: Double, val thermalCap: String)

    fun limitsFor(hw: Hardware, profile: String): Limits = Limits(
        maxJobs = when (profile) { "ultra" -> 1; "balanced" -> 1; "quality" -> 2; "high" -> 3; else -> 1 },
        ramMb = (hw.ramBudgetMb * profileShare(profile)).toLong().coerceAtLeast(128),
        minFreeStorageMb = 512,
        maxLoad = if (profile == "high") 0.9 else 0.75,
        thermalCap = if (profile == "high") "severe" else "moderate",
    )

    /**
     * Whether one more job may start now. [reason] is a stable token for the UI:
     * phone-busy, thermal, storage, busy or ram; it is empty when the job is allowed.
     */
    fun admit(hw: Hardware, limits: Limits, running: Int, jobRamMb: Long): JSONObject {
        val thermal = THERMAL.indexOf(hw.thermal)
        val cap = THERMAL.indexOf(limits.thermalCap)
        val reason = when {
            hw.load > limits.maxLoad -> "phone-busy"
            thermal > cap -> "thermal"
            hw.storageFreeMb < limits.minFreeStorageMb -> "storage"
            running >= limits.maxJobs -> "busy"
            jobRamMb > limits.ramMb -> "ram"
            else -> ""
        }
        return JSONObject().put("allowed", reason.isEmpty()).put("reason", reason)
    }

    // --- job manager -------------------------------------------------------

    data class Job(
        val id: String,
        val kind: String,
        val priority: Int = 5,
        val state: String = "queued",
        val progress: Int = 0,
        val attempts: Int = 0,
        val maxAttempts: Int = VoiceGatewayCore.MAX_ATTEMPTS,
        val error: String? = null,
        val checkpoint: JSONObject? = null,
        val params: JSONObject = JSONObject(),
        val createdAt: Long = 0,
        val updatedAt: Long = 0,
    ) {
        val terminal get() = state in VoiceGatewayCore.TERMINAL

        fun json(): JSONObject = JSONObject()
            .put("id", id).put("kind", kind).put("priority", priority).put("state", state)
            .put("progress", progress).put("attempts", attempts).put("maxAttempts", maxAttempts)
            .put("error", error ?: JSONObject.NULL).put("checkpoint", checkpoint ?: JSONObject.NULL)
            .put("params", params).put("createdAt", createdAt).put("updatedAt", updatedAt)

        companion object {
            fun from(o: JSONObject) = Job(
                id = o.optString("id"),
                kind = o.optString("kind"),
                priority = o.optInt("priority", 5),
                state = o.optString("state", "queued"),
                progress = o.optInt("progress", 0),
                attempts = o.optInt("attempts", 0),
                maxAttempts = o.optInt("maxAttempts", VoiceGatewayCore.MAX_ATTEMPTS),
                error = o.optString("error").takeIf { it.isNotEmpty() && it != "null" },
                checkpoint = o.optJSONObject("checkpoint"),
                params = o.optJSONObject("params") ?: JSONObject(),
                createdAt = o.optLong("createdAt"),
                updatedAt = o.optLong("updatedAt"),
            )
        }
    }

    private fun mapJob(jobs: List<Job>, id: String, f: (Job) -> Job): List<Job> =
        jobs.map { if (it.id == id) f(it) else it }

    /** Adds [job] once; a duplicate id or a full queue leaves the list unchanged. */
    fun enqueue(jobs: List<Job>, job: Job): List<Job> {
        require(job.id.isNotBlank()) { "A job needs an id" }
        require(job.kind in JOB_KINDS) { "Unknown job kind ${job.kind}" }
        if (jobs.any { it.id == job.id }) return jobs
        if (jobs.count { !it.terminal } >= MAX_QUEUED) return jobs
        return jobs + job
    }

    /** The next job to run: highest priority (lowest number), then oldest, or null when full. */
    fun next(jobs: List<Job>, running: Int, maxJobs: Int): Job? =
        if (running >= maxJobs) null else jobs.filter { it.state == "queued" }
            .minWithOrNull(compareBy<Job> { it.priority }.thenBy { it.createdAt }.thenBy { it.id })

    fun find(jobs: List<Job>, id: String): Job? = jobs.firstOrNull { it.id == id }

    fun start(jobs: List<Job>, id: String, now: Long): List<Job> = mapJob(jobs, id) {
        if (it.state == "queued") it.copy(state = "running", progress = 0, error = null, updatedAt = now) else it
    }

    /** Records progress and an optional checkpoint; ignored unless the job is running. */
    fun progress(jobs: List<Job>, id: String, pct: Int, checkpoint: JSONObject? = null, now: Long = 0): List<Job> =
        mapJob(jobs, id) {
            if (it.state != "running") it
            else it.copy(progress = pct.coerceIn(0, 100), checkpoint = checkpoint ?: it.checkpoint, updatedAt = now)
        }

    fun succeed(jobs: List<Job>, id: String, now: Long): List<Job> = mapJob(jobs, id) {
        if (it.state == "running") it.copy(state = "done", progress = 100, error = null, updatedAt = now) else it
    }

    /**
     * A failed attempt: the job returns to the queue while attempts remain (keeping its
     * checkpoint so the retry can resume), otherwise it becomes failed with the last error.
     */
    fun fail(jobs: List<Job>, id: String, message: String, now: Long): List<Job> = mapJob(jobs, id) { j ->
        if (j.state != "running") j else {
            val attempts = j.attempts + 1
            if (attempts < j.maxAttempts) j.copy(state = "queued", attempts = attempts, error = message, updatedAt = now)
            else j.copy(state = "failed", attempts = attempts, error = message, updatedAt = now)
        }
    }

    fun cancel(jobs: List<Job>, id: String, now: Long): List<Job> = mapJob(jobs, id) {
        if (it.terminal) it else it.copy(state = "cancelled", updatedAt = now)
    }

    /** A failed or cancelled job goes back to the queue with a clean progress; a done one stays. */
    fun retry(jobs: List<Job>, id: String, now: Long): List<Job> = mapJob(jobs, id) {
        if (it.state == "failed" || it.state == "cancelled") it.copy(state = "queued", progress = 0, error = null, updatedAt = now) else it
    }

    /** After a restart every running job was interrupted: requeue it; its checkpoint is kept. */
    fun recover(jobs: List<Job>, now: Long): List<Job> = jobs.map {
        if (it.state == "running") it.copy(state = "queued", error = "interrupted", updatedAt = now) else it
    }

    fun stats(jobs: List<Job>): JSONObject {
        val out = JSONObject()
        for (state in listOf("queued", "running", "done", "failed", "cancelled")) out.put(state, jobs.count { it.state == state })
        return out.put("total", jobs.size)
    }

    fun toJson(jobs: List<Job>): JSONArray = JSONArray().apply { jobs.forEach { put(it.json()) } }

    fun fromJson(arr: JSONArray?): List<Job> =
        (0 until (arr?.length() ?: 0)).mapNotNull { i -> arr?.optJSONObject(i)?.let { o -> Job.from(o) } }

    // --- model manager -----------------------------------------------------

    /**
     * One installable voice model. [license] and [commercialUse] are shown before installing;
     * a model without a verified license is never offered as usable.
     */
    data class Model(
        val id: String,
        val kind: String,
        val engine: String,
        val bytes: Long,
        val ramMb: Long,
        val license: String = "",
        val commercialUse: Boolean = false,
        val version: String = "1",
        val sha256: String = "",
        val installed: Boolean = false,
    ) {
        fun json(): JSONObject = JSONObject().put("id", id).put("kind", kind).put("engine", engine)
            .put("bytes", bytes).put("ramMb", ramMb).put("license", license).put("commercialUse", commercialUse)
            .put("version", version).put("sha256", sha256).put("installed", installed)
    }

    /**
     * Why [m] cannot run here, or "" when it fits: arm64 only, known capability, enough
     * storage and RAM for the profile. It never assumes a desktop runtime works on Android.
     */
    fun incompatible(m: Model, hw: Hardware, profile: String): String = when {
        !hw.arm64 -> "arch"
        m.kind !in JOB_KINDS -> "kind"
        m.license.isBlank() -> "license"
        hw.storageFreeMb < m.bytes / 1_048_576 + 512 -> "storage"
        m.ramMb > (hw.ramBudgetMb * profileShare(profile)).toLong() -> "ram"
        else -> ""
    }

    /** The largest compatible model of [kind] (most capable that still fits), or null. */
    fun chooseModel(models: List<Model>, kind: String, hw: Hardware, profile: String): Model? =
        models.filter { it.kind == kind && incompatible(it, hw, profile).isEmpty() }
            .maxWithOrNull(compareBy<Model> { it.ramMb }.thenBy { it.version })

    /**
     * Installs [id] when it is compatible and no other model of the same engine is loaded
     * (concurrent model-loading conflicts are prevented). Returns the list and a reason.
     */
    fun install(models: List<Model>, id: String, hw: Hardware, profile: String): Pair<List<Model>, String> {
        val m = models.firstOrNull { it.id == id } ?: return models to "unknown-model"
        val why = incompatible(m, hw, profile)
        if (why.isNotEmpty()) return models to why
        if (models.any { it.installed && it.engine == m.engine && it.id != id }) return models to "engine-busy"
        return models.map { if (it.id == id) it.copy(installed = true) else it } to ""
    }

    /** Marks a model removed unless a running job still uses it; the wrapper deletes the files. */
    fun remove(models: List<Model>, id: String, inUse: Boolean): Pair<List<Model>, String> =
        if (inUse) models to "in-use"
        else models.map { if (it.id == id) it.copy(installed = false) else it } to ""

    /** Installed models idle for [idleMs] or more, so the gateway can unload them and free RAM. */
    fun idleToUnload(lastUsed: Map<String, Long>, now: Long, idleMs: Long): List<String> =
        lastUsed.filterValues { now - it >= idleMs }.keys.sorted()
}
