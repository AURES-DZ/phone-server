package dev.phoneserver

import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Voice AI Gateway wrapper (TinyASR T2, VOICEAI-R1) — wires VoiceGatewayCore to Android.
 *
 * Responsibilities:
 * - Persistent storage for gateway state (service status, jobs, models, last-used timestamps)
 * - Model file management (download, verify SHA-256, install, remove) — uses TinyAsrCore packs
 * - HTTP endpoint for transcription: POST /api/ai/voice/transcribe
 * - Job queue processing (delegates to VoiceGatewayCore logic, executes ASR via NDK binding)
 * - MCP tool exposure: voice_transcribe, voice_gateway_status, voice_models
 * - OpenCode task routing integration for "asr" kind
 *
 * NOT VERIFIED on device: NDK libtinyasr.so binding, real model download, transcription execution.
 * All pure logic is in VoiceGatewayCore.kt and TinyAsrCore.kt with JVM tests.
 */
class VoiceGateway(internal val ctx: Context) {

    private val prefs: SharedPreferences = ctx.getSharedPreferences("voice_gateway", Context.MODE_PRIVATE)
    private val modelsDir: File = File(ctx.getFilesDir(), "voice_models").apply { mkdirs() }
    private val executor = Executors.newSingleThreadExecutor()
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val stateRef = AtomicReference<VoiceGatewayCore.Hardware>(detectHardware())
    private val runningRef = AtomicBoolean(false)

    // --- Persistence keys ---
    private companion object {
        const val KEY_STATE = "state"
        const val KEY_JOBS = "jobs"
        const val KEY_MODELS = "models"
        const val KEY_LAST_USED = "last_used"
        const val KEY_PROFILE = "profile"
    }

    // --- Public API (called from Dashboard / MCP / AI routes) ---

    /** Current gateway status for dashboard / MCP. */
    fun status(): JSONObject {
        val hw = stateRef.get()
        val profile = prefs.getString(KEY_PROFILE, null) ?: VoiceGatewayCore.profileFor(hw)
        val limits = VoiceGatewayCore.limitsFor(hw, profile)
        val jobs = loadJobs()
        val running = jobs.count { it.state == "running" }
        val models = loadModels()
        return JSONObject()
            .put("state", prefs.getString(KEY_STATE, "stopped"))
            .put("profile", profile)
            .put("hardware", JSONObject()
                .put("arch", hw.arch)
                .put("cores", hw.cores)
                .put("ramMb", hw.ramMb)
                .put("storageFreeMb", hw.storageFreeMb)
                .put("gpu", hw.gpu)
                .put("gpuMemMb", hw.gpuMemMb)
                .put("thermal", hw.thermal)
                .put("load", hw.load)
                .put("ramBudgetMb", hw.ramBudgetMb))
            .put("limits", JSONObject()
                .put("maxJobs", limits.maxJobs)
                .put("ramMb", limits.ramMb)
                .put("minFreeStorageMb", limits.minFreeStorageMb)
                .put("maxLoad", limits.maxLoad)
                .put("thermalCap", limits.thermalCap))
            .put("jobs", VoiceGatewayCore.toJson(jobs))
            .put("models", modelsJson(models))
            .put("stats", VoiceGatewayCore.stats(jobs))
    }

    /** Starts the gateway (initializes hardware detection, begins job processor). */
    fun start() {
        if (runningRef.getAndSet(true)) return
        val hw = detectHardware()
        stateRef.set(hw)
        val profile = prefs.getString(KEY_PROFILE, null) ?: VoiceGatewayCore.profileFor(hw)
        prefs.edit().putString(KEY_STATE, "starting").putString(KEY_PROFILE, profile).apply()
        scheduler.scheduleAtFixedRate({ processQueue() }, 0, 1, TimeUnit.SECONDS)
        prefs.edit().putString(KEY_STATE, "running").apply()
    }

    /** Stops the gateway (cancels running jobs, shuts down executors). */
    fun stop() {
        if (!runningRef.getAndSet(false)) return
        scheduler.shutdownNow()
        executor.shutdownNow()
        // Requeue running jobs as interrupted
        val jobs = loadJobs().map { if (it.state == "running") it.copy(state = "queued", error = "interrupted") else it }
        saveJobs(jobs)
        prefs.edit().putString(KEY_STATE, "stopped").apply()
    }

    /** Sets the execution profile (ultra/balanced/quality/high/custom). */
    fun setProfile(profile: String): String {
        if (profile !in VoiceGatewayCore.PROFILES) return "unknown-profile"
        prefs.edit().putString(KEY_PROFILE, profile).apply()
        return ""
    }

    /** True when the model pack is installed (persisted in prefs). */
    fun isInstalled(modelId: String): Boolean = loadModels().any { it.id == modelId && it.installed }

    /** Transcribes audio (WAV/PCM 16kHz mono) using the installed TinyASR model. */
    fun transcribe(audioFile: File, language: String, modelId: String): VoiceGatewayCore.Job {
        val models = loadModels()
        val hw = stateRef.get()
        val profile = prefs.getString(KEY_PROFILE, null) ?: VoiceGatewayCore.profileFor(hw)
        val model = models.firstOrNull { it.id == modelId && it.installed }
            ?: throw IllegalStateException("Model $modelId not installed")
        val why = VoiceGatewayCore.incompatible(model, hw, profile)
        if (why.isNotEmpty()) throw IllegalStateException("Model $modelId not usable: $why")

        val job = VoiceGatewayCore.Job(
            id = "asr-${System.currentTimeMillis()}",
            kind = "asr",
            priority = 5,
            params = JSONObject().put("language", language).put("model", modelId).put("audio", audioFile.absolutePath),
            createdAt = System.currentTimeMillis()
        )
        var jobs = loadJobs()
        jobs = VoiceGatewayCore.enqueue(jobs, job)
        saveJobs(jobs)
        updateLastUsed(modelId)
        return job
    }

    /** Gets job status. */
    fun jobStatus(jobId: String): VoiceGatewayCore.Job? = loadJobs().firstOrNull { it.id == jobId }

    /** Cancels a job. */
    fun cancelJob(jobId: String): Boolean {
        val jobs = loadJobs()
        val job = jobs.firstOrNull { it.id == jobId } ?: return false
        if (job.terminal) return false
        val updated = VoiceGatewayCore.cancel(jobs, jobId, System.currentTimeMillis())
        saveJobs(updated)
        return true
    }

    /** Installs a TinyASR model pack (downloads, verifies SHA-256, marks installed). */
    fun installPack(packId: String, onProgress: ((Int) -> Unit)? = null): Pair<Boolean, String> {
        val pack = TinyAsrCore.pack(TinyAsrCore.PACKS, packId) ?: return false to "unknown-pack"
        if (pack.sha256.startsWith("placeholder")) return false to "placeholder-hash"

        // Download to temp file
        val tempFile = File(modelsDir, "${packId}.tmp")
        try {
            downloadWithProgress(pack.url, tempFile, pack.bytes, onProgress)
        } catch (e: IOException) {
            tempFile.delete()
            return false to "download-failed: ${e.message}"
        }

        // Verify SHA-256
        val observed = sha256(tempFile)
        val verifyResult = TinyAsrCore.verifySha256(pack, observed)
        if (verifyResult.isNotEmpty()) {
            tempFile.delete()
            return false to verifyResult
        }

        // Atomic rename to final location
        val finalFile = File(modelsDir, "${packId}.bin")
        if (!tempFile.renameTo(finalFile)) {
            tempFile.delete()
            return false to "install-failed"
        }

        // Update installed status in packs (persisted via TinyAsrCore logic)
        // Note: TinyAsrCore.PACKS is immutable; the wrapper manages its own model list
        val models = loadModels()
        val updated = models.map { if (it.id == packId) it.copy(installed = true) else it }
        saveModels(updated)
        return true to ""
    }

    /** Removes an installed model pack. */
    fun removePack(packId: String): Pair<Boolean, String> {
        val models = loadModels()
        val model = models.firstOrNull { it.id == packId } ?: return false to "unknown-model"
        if (!model.installed) return false to "not-installed"
        val jobs = loadJobs()
        val inUse = jobs.any { it.state == "running" && it.params.optString("model") == packId }
        if (inUse) return false to "in-use"

        val file = File(modelsDir, "${packId}.bin")
        file.delete()
        val updated = models.map { if (it.id == packId) it.copy(installed = false) else it }
        saveModels(updated)
        return true to ""
    }

    /** Lists installable packs with status. */
    fun listPacks(): JSONArray {
        val installedIds = loadModels().filter { it.installed }.map { it.id }.toSet()
        return TinyAsrCore.packsJson(TinyAsrCore.PACKS.map { p -> p.copy(installed = p.id in installedIds) })
    }

    // --- Private helpers ---

    private fun detectHardware(): VoiceGatewayCore.Hardware {
        val arch = System.getProperty("os.arch")
        val cores = Runtime.getRuntime().availableProcessors()
        val ramMb = totalRamMb()
        val storageFreeMb = try {
            val stat = Environment.getDataDirectory()
            val freeBytes = stat.freeSpace
            freeBytes / 1024 / 1024
        } catch (e: Exception) {
            0L
        }
        return VoiceGatewayCore.detect(arch, cores, ramMb, storageFreeMb)
    }

    /** Total device RAM in MiB, not the JVM heap cap (`maxMemory` is only ~256 MiB on Android). */
    private fun totalRamMb(): Long {
        val fallback = Runtime.getRuntime().maxMemory() / 1024 / 1024
        return try {
            val line = File("/proc/meminfo").useLines { ls -> ls.firstOrNull { it.startsWith("MemTotal:") } }
            val kb = line?.trim()?.split(Regex("\\s+"))?.getOrNull(1)?.toLongOrNull() ?: return fallback
            if (kb > 0) kb / 1024 else fallback
        } catch (e: Exception) {
            fallback
        }
    }

    private fun processQueue() {
        if (!runningRef.get()) return
        val hw = stateRef.get()
        val profile = prefs.getString(KEY_PROFILE, null) ?: VoiceGatewayCore.profileFor(hw)
        val limits = VoiceGatewayCore.limitsFor(hw, profile)
        var jobs = loadJobs()
        val running = jobs.count { it.state == "running" }
        val nextJob = VoiceGatewayCore.next(jobs, running, limits.maxJobs) ?: return

        // Check admission
        val model = loadModels().firstOrNull { it.id == nextJob.params.optString("model") }
        val jobRamMb = model?.ramMb ?: 0L
        val admit = VoiceGatewayCore.admit(hw, limits, running, jobRamMb)
        if (!admit.optBoolean("allowed")) {
            // Count the refused attempt: start-then-fail requeues with the reason (attempts stay
            // bounded by maxAttempts so a permanently blocked model fails instead of spinning).
            val now = System.currentTimeMillis()
            jobs = VoiceGatewayCore.start(jobs, nextJob.id, now)
            jobs = VoiceGatewayCore.fail(jobs, nextJob.id, "blocked: " + admit.optString("reason"), now)
            saveJobs(jobs)
            return
        }

        // Start job
        jobs = VoiceGatewayCore.start(jobs, nextJob.id, System.currentTimeMillis())
        saveJobs(jobs)

        // Execute asynchronously
        executor.execute {
            try {
                executeTranscription(nextJob)
                jobs = VoiceGatewayCore.succeed(loadJobs(), nextJob.id, System.currentTimeMillis())
            } catch (e: Exception) {
                jobs = VoiceGatewayCore.fail(loadJobs(), nextJob.id, e.message ?: "failed", System.currentTimeMillis())
            }
            saveJobs(jobs)
        }
    }

    private fun executeTranscription(job: VoiceGatewayCore.Job) {
        // NOT IMPLEMENTED: Actual transcription via NDK libtinyasr binding
        // This is the device-verification gap documented in ROADMAP T2/T5
        // Expected: load libtinyasr.so, feed PCM 16kHz mono, get text result
        val audioPath = job.params.optString("audio")
        val language = job.params.optString("language")
        val modelId = job.params.optString("model")

        // Simulate processing time for mock/testing
        Thread.sleep(500)

        // In real implementation:
        // val text = TinyAsrNative.transcribe(audioPath, language, modelFile)
        // For now, return a placeholder indicating NOT VERIFIED
        val result = JSONObject().put("text", "[NOT VERIFIED: real transcription requires libtinyasr.so on device]")
            .put("language", language)
            .put("durationSec", 0.0)
            .put("model", modelId)

        // Store result in job checkpoint
        var jobs = loadJobs()
        jobs = jobs.map {
            if (it.id == job.id) it.copy(checkpoint = result) else it
        }
        saveJobs(jobs)
    }

    private fun downloadWithProgress(url: String, dest: File, expectedBytes: Long, onProgress: ((Int) -> Unit)?): File {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.instanceFollowRedirects = true
        try {
            val length = conn.contentLengthLong
            if (length > 0 && length != expectedBytes) {
                // Log mismatch but continue
            }
            val input = conn.inputStream
            val output = FileOutputStream(dest)
            val buffer = ByteArray(8192)
            var downloaded = 0L
            var lastReported = -1
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                output.write(buffer, 0, read)
                downloaded += read
                if (length > 0) {
                    val pct = ((downloaded * 100) / length).toInt()
                    if (pct != lastReported) {
                        lastReported = pct
                        onProgress?.invoke(pct)
                    }
                }
            }
            output.flush()
            return dest
        } finally {
            conn.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val fis = FileInputStream(file)
        val channel = fis.channel
        val buffer = java.nio.ByteBuffer.allocateDirect(8192)
        while (channel.read(buffer) > 0) {
            buffer.flip()
            digest.update(buffer)
            buffer.clear()
        }
        fis.close()
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // --- Persistence ---

    private fun loadJobs(): List<VoiceGatewayCore.Job> {
        val json = prefs.getString(KEY_JOBS, "[]")
        return VoiceGatewayCore.fromJson(JSONArray(json))
    }

    private fun saveJobs(jobs: List<VoiceGatewayCore.Job>) {
        prefs.edit().putString(KEY_JOBS, VoiceGatewayCore.toJson(jobs).toString()).apply()
    }

    private fun loadModels(): List<VoiceGatewayCore.Model> {
        val json = prefs.getString(KEY_MODELS, "[]")
        val arr = JSONArray(json)
        if (arr.length() == 0) return TinyAsrCore.PACKS.map { p ->
            VoiceGatewayCore.Model(
                id = p.id, kind = "asr", engine = TinyAsrCore.ENGINE, bytes = p.bytes, ramMb = p.ramMb,
                license = TinyAsrCore.LICENSE, commercialUse = TinyAsrCore.COMMERCIAL_USE,
                version = p.version, sha256 = p.sha256, installed = p.installed
            )
        }
        return (0 until arr.length()).mapNotNull {
            val o = arr.optJSONObject(it) ?: return@mapNotNull null
            VoiceGatewayCore.Model(
                id = o.optString("id"),
                kind = o.optString("kind"),
                engine = o.optString("engine"),
                bytes = o.optLong("bytes"),
                ramMb = o.optLong("ramMb"),
                license = o.optString("license"),
                commercialUse = o.optBoolean("commercialUse"),
                version = o.optString("version"),
                sha256 = o.optString("sha256"),
                installed = o.optBoolean("installed")
            )
        }
    }

    private fun saveModels(models: List<VoiceGatewayCore.Model>) {
        val arr = JSONArray()
        models.forEach { arr.put(it.json()) }
        prefs.edit().putString(KEY_MODELS, arr.toString()).apply()
    }

    private fun modelsJson(models: List<VoiceGatewayCore.Model>): JSONArray {
        val arr = JSONArray()
        models.forEach { arr.put(it.json()) }
        return arr
    }

    private fun updateLastUsed(modelId: String) {
        val json = prefs.getString(KEY_LAST_USED, "{}")
        val obj = JSONObject(json)
        obj.put(modelId, System.currentTimeMillis())
        prefs.edit().putString(KEY_LAST_USED, obj.toString()).apply()
    }
}

/**
 * HTTP route handler for Voice Gateway endpoints.
 * Called from Dashboard.aiRoutes or Dashboard.dashboardAiRoutes.
 */
object VoiceGatewayRoutes {
    /** Handles /api/ai/voice/ routes. Returns null if not a voice route. */
    fun handle(r: Request, seg: List<String>, gateway: VoiceGateway, telegram: VoiceTelegram): Response? {
        // Voice Gateway is part of the AI subsystem: same gate as routines (409).
        if (seg.firstOrNull() == "voice" && !AiConfig(gateway.ctx).enabled)
            return Response.error(409, "Turn on AI first")
        return when {
            // Telegram voice bridge (TinyASR T4): /api/ai/voice/telegram[/settings]
            r.method == "GET" && seg == listOf("voice", "telegram") ->
                VoiceTelegramRoutes.handle(r, seg.drop(2), telegram)

            r.method == "POST" && seg == listOf("voice", "telegram", "settings") ->
                VoiceTelegramRoutes.handle(r, seg.drop(2), telegram)

            r.method == "GET" && seg == listOf("voice", "status") ->
                Response.json(gateway.status())

            r.method == "POST" && seg == listOf("voice", "transcribe") -> {
                val body = r.json()
                val language = body.optString("language", "en").takeIf { it in setOf("ar", "en", "fr") } ?: "en"
                val modelId = body.optString("model")
                if (modelId.isEmpty() || !gateway.isInstalled(modelId))
                    return Response.error(400, "Model not installed or not specified")
                val audioBase64 = body.optString("audioBase64")
                if (audioBase64.isEmpty()) return Response.error(400, "audioBase64 required (WAV/PCM 16kHz mono)")

                // Decode base64 audio to a cache file before creating the job
                val decoded = try {
                    android.util.Base64.decode(audioBase64, android.util.Base64.DEFAULT)
                } catch (e: Exception) {
                    return Response.error(400, "Invalid base64 audio")
                }
                val audioFile = File(gateway.ctx.cacheDir, "asr-${System.currentTimeMillis()}.wav")
                try {
                    FileOutputStream(audioFile).use { it.write(decoded) }
                } catch (e: IOException) {
                    return Response.error(500, "Could not store audio")
                }

                val job = try {
                    gateway.transcribe(audioFile, language, modelId)
                } catch (e: IllegalStateException) {
                    audioFile.delete()
                    return Response.error(409, e.message ?: "Model not usable")
                }
                Response.json(JSONObject().put("jobId", job.id).put("status", "queued"))
            }

            r.method == "GET" && seg.size == 3 && seg[0] == "voice" && seg[1] == "jobs" -> {
                val job = gateway.jobStatus(seg[2])
                if (job == null) Response.error(404, "not found") else Response.json(job.json())
            }

            r.method == "POST" && seg.size == 4 && seg[0] == "voice" && seg[1] == "jobs" && seg[3] == "cancel" ->
                Response.json(JSONObject().put("ok", gateway.cancelJob(seg[2])))

            r.method == "GET" && seg == listOf("voice", "packs") ->
                Response.json(gateway.listPacks())

            r.method == "POST" && seg == listOf("voice", "packs", "install") -> {
                val body = r.json()
                val packId = body.optString("packId")
                val (ok, reason) = gateway.installPack(packId)
                Response.json(JSONObject().put("ok", ok).put("reason", reason),
                    if (ok) 200 else 400)
            }

            r.method == "POST" && seg == listOf("voice", "packs", "remove") -> {
                val body = r.json()
                val packId = body.optString("packId")
                val (ok, reason) = gateway.removePack(packId)
                Response.json(JSONObject().put("ok", ok).put("reason", reason),
                    if (ok) 200 else 400)
            }

            r.method == "POST" && seg == listOf("voice", "profile") -> {
                val body = r.json()
                val profile = body.optString("profile")
                val reason = gateway.setProfile(profile)
                Response.json(JSONObject().put("ok", reason.isEmpty()).put("reason", reason),
                    if (reason.isEmpty()) 200 else 400)
            }

            else -> null
        }
    }
}

/**
 * OpenCode task routing integration for ASR.
 * Called from OpenCode routing logic when task kind is "asr".
 */
object VoiceGatewayOpenCode {
    /** Returns the transcription endpoint config for OpenCode. */
    fun transcribeEndpoint(): JSONObject = JSONObject()
        .put("endpoint", "/api/ai/voice/transcribe")
        .put("method", "POST")
        .put("contentType", "application/json")
        .put("schema", JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("audioBase64", JSONObject().put("type", "string").put("description", "Base64 WAV/PCM 16kHz mono"))
                .put("language", JSONObject().put("type", "string").put("enum", JSONArray(listOf("ar", "en", "fr"))).put("default", "en"))
                .put("model", JSONObject().put("type", "string").put("description", "Installed TinyASR model id"))
            )
            .put("required", JSONArray(listOf("audioBase64", "model")))
        )
}