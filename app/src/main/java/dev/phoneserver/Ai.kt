package dev.phoneserver

import android.content.Context
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

/** The AI module's settings, in their own private preferences. Provider keys never leave the phone. */
class AiConfig(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("ai", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(v) = prefs.edit().putBoolean("enabled", v).apply()

    /** The key other apps use for the API on port 8090, made on first use. */
    var key: String
        get() = prefs.getString("key", null) ?: newKey().also { key = it }
        set(v) { prefs.edit().putString("key", v).commit() }

    var providers: List<Provider>
        get() = try {
            JSONArray(prefs.getString("providers", "[]")).let { a -> (0 until a.length()).map { Provider.from(a.getJSONObject(it)) } }
        } catch (_: Exception) { emptyList() }
        set(v) { prefs.edit().putString("providers", JSONArray().apply { v.forEach { put(it.toStored()) } }.toString()).commit() }

    /** The downloaded model file the phone runs, if any. */
    var localModel: String?
        get() = prefs.getString("local_model", null)
        set(v) = prefs.edit().putString("local_model", v).apply()

    var contextSize: Int
        get() = prefs.getInt("context", 4096)
        set(v) = prefs.edit().putInt("context", v).apply()

    /** CPU threads for the local model; 0 picks half the cores (the fast ones, usually). */
    var threads: Int
        get() = prefs.getInt("threads", 0)
        set(v) = prefs.edit().putInt("threads", v).apply()

    /** Idle minutes before llama.cpp lets go of the model; 0 keeps it loaded. */
    var hibernateMinutes: Int
        get() = prefs.getInt("hibernate_minutes", 10)
        set(v) = prefs.edit().putInt("hibernate_minutes", v).apply()

    /** A cloud model to use when the local one can't answer, or "". */
    var fallback: String
        get() = prefs.getString("fallback", "")!!
        set(v) = prefs.edit().putString("fallback", v).apply()

    /** Where models are kept; null is inside the app. */
    var modelsDir: String?
        get() = prefs.getString("models_dir", null)
        set(v) = prefs.edit().putString("models_dir", v).apply()

    /**
     * The routing chain per task: `{"default": ["provider/model", ...], "chat": [...], ...}`.
     * The dashboard edits it; an empty object means no chain.
     */
    var chain: String
        get() = prefs.getString("chain", "{}") ?: "{}"
        set(v) = prefs.edit().putString("chain", v).apply()

    /** Resource governor settings as JSON, see [AiResourceGovernorCore] (spec SPEC-ai-resource-governor). */
    var governor: String
        get() = prefs.getString("governor", "") ?: ""
        set(v) = prefs.edit().putString("governor", v).apply()

    fun governorSettings(): AiResourceGovernorCore.Settings = try {
        AiResourceGovernorCore.parseSettings(if (governor.isBlank()) null else JSONObject(governor))
    } catch (_: Exception) { AiResourceGovernorCore.Settings() }

    /**
     * Maximum CPU temperature (°C) allowed while an on-device AI model runs (O-031 Part B).
     * Default 80 °C; stored in the governor settings JSON so the AI settings UI edits one copy.
     */
    var aiMaxCpuTempC: Double
        get() = governorSettings().maxCpuTempC
        set(v) {
            val cur = governorSettings()
            governor = AiResourceGovernorCore.settingsJson(cur.copy(maxCpuTempC = v)).toString()
        }

    /** Usage counters and per-model rows, see [AiUsageCore]. */
    var usage: String
        get() = prefs.getString("usage", "") ?: ""
        set(v) = prefs.edit().putString("usage", v).apply()

    private val usageLock = Any()

    /** Adds one finished request to the usage store; safe to call from several chat threads. */
    fun record(provider: String, model: String, promptTokens: Long, completionTokens: Long, latencyMs: Long, ok: Boolean, cost: Double) {
        synchronized(usageLock) {
            usage = AiUsageCore.record(AiUsageCore.parse(usage), provider, model, promptTokens, completionTokens, latencyMs, ok, cost).toString()
        }
    }

    fun usageSummary(): JSONObject = synchronized(usageLock) { AiUsageCore.summary(AiUsageCore.parse(usage)) }

    fun resetUsage() = synchronized(usageLock) { usage = "" }

    /** The chain for [task], falling back to `default`; empty when none was saved. */
    fun chainFor(task: String): List<String> = try {
        AiUsageCore.chainFor(JSONObject(chain), task)
    } catch (_: Exception) { emptyList() }

    val effectiveThreads get() = threads.takeIf { it > 0 } ?: (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)

    companion object {
        fun newKey() = "PS-" + ByteArray(20).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    }
}

/**
 * The AI module: an OpenAI-compatible API on [AiCore.PORT] for other apps (with its own key),
 * the dashboard's chat, model downloads, and the cloud services the user connected. Models
 * on the phone run in llama.cpp built for Android (see [LlamaRuntime], [spec]); the API forwards to it or
 * to a cloud service by the model's id.
 */
class Ai(context: Context) {
    private val ctx: Context = context.applicationContext
    val cfg = AiConfig(ctx)
    private val paths = Paths(ctx)
    private val llama = LlamaRuntime(ctx)
    private var router: Http? = null
    // Wrong keys on the API count like wrong dashboard passwords: a cooldown per address.
    private val guard = AuthSecurity()

    class Download(val name: String, val file: String) {
        @Volatile var total = 0L
        @Volatile var done = 0L
        @Volatile var state = "running"
        @Volatile var error: String? = null
        @Volatile var cancelled = false
        fun json(): JSONObject = JSONObject().put("name", name).put("file", file).put("total", total).put("done", done)
            .put("state", state).put("error", error ?: JSONObject.NULL)
    }

    @Volatile private var download: Download? = null

    /** Thermal ceiling thread and its state (O-031 Part B); see [ThermalGovernorCore]. */
    @Volatile private var thermalThread: Thread? = null
    @Volatile private var thermalPaused = false
    @Volatile private var thermalTempC: Double? = null

    @Synchronized fun start() {
        if (!cfg.enabled) return
        if (router == null) {
            router = Http(AiCore.PORT, threads = 8, handler = ::handleApi).also {
                try { it.start() } catch (e: IOException) { Jobs.line("AI: port ${AiCore.PORT} could not open: ${e.message}"); router = null }
            }
        }
        startThermalGovernor()
    }

    @Synchronized fun stop() {
        stopThermalGovernor()
        router?.stop(); router = null
    }

    val running get() = router != null

    val modelsDir get() = dir(ctx)
    val localSupported get() = llama.supported
    val runtimeInstalled get() = llama.installed
    private val localAlias get() = cfg.localModel?.takeIf { File(modelsDir, it).isFile }?.let(::alias)

    /** The llama.cpp server daemon, when the supervisor has it (AI on, model and runtime in place). */
    private fun localDaemon() = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == SERVICE }

    /** Waits for llama.cpp to answer /health; loading a big model on a phone can take a while. */
    private fun waitLocalUp(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (localUp()) return true
            Thread.sleep(500)
        }
        return false
    }

    /**
     * Samples the CPU temperature while the AI module runs and pauses the local model at the
     * configured ceiling, resuming only after it cools below the hysteresis band (O-031 Part B).
     * The pause uses [Supervisor.Daemon.sleepNow] (the same hibernation path as the dashboard)
     * with [ThermalGovernorCore.REASON_THERMAL_CEILING]; an explicit user stop or manual hibernation
     * clears the sleep reason so the governor never wakes a model the owner stopped.
     */
    private fun startThermalGovernor() {
        if (thermalThread?.isAlive == true) return
        thermalThread = Thread({ thermalLoop() }, "ai-thermal-governor").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopThermalGovernor() {
        thermalThread?.interrupt()
        thermalThread = null
        thermalPaused = false
    }

    private fun thermalLoop() {
        while (!Thread.currentThread().isInterrupted) {
            try {
                thermalTick()
            } catch (e: Exception) {
                Jobs.line("AI thermal governor: ${e.message ?: e.javaClass.simpleName}")
            }
            try {
                Thread.sleep(ThermalGovernorCore.POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun thermalTick() {
        val d = localDaemon() ?: return
        val s = cfg.governorSettings()
        val settings = ThermalGovernorCore.Settings(maxCpuTempC = s.maxCpuTempC)
        val temp = ThermalGovernorCore.cpuTempC()
        thermalTempC = temp
        if (temp == null) return

        // A user Start/Stop/Hibernate clears our paused state (the sleep reason no longer matches).
        val wasPaused = thermalPaused
        if (wasPaused && (!d.sleeping || d.sleepReason != ThermalGovernorCore.REASON_THERMAL_CEILING)) {
            thermalPaused = false
        }
        val paused = thermalPaused
        val awake = !d.sleeping && d.state == Supervisor.State.RUNNING && !benchmarking && localAlias != null
        if (awake) {
            val decision = ThermalGovernorCore.step(paused, temp, settings)
            if (decision.action == ThermalGovernorCore.Action.PAUSE) {
                val stopped = d.sleepNow(ThermalGovernorCore.REASON_THERMAL_CEILING)
                if (stopped) {
                    thermalPaused = true
                    Jobs.line("AI thermal governor: CPU ${temp}°C reached ceiling ${settings.maxCpuTempC}°C; model paused until <= ${decision.resumeAtC}°C")
                } else {
                    Jobs.line("AI thermal governor: CPU ${temp}°C reached ceiling ${settings.maxCpuTempC}°C but the model did not stop in time")
                }
            }
            return
        }
        if (paused && d.sleeping && d.sleepReason == ThermalGovernorCore.REASON_THERMAL_CEILING) {
            val decision = ThermalGovernorCore.step(true, temp, settings)
            if (decision.action == ThermalGovernorCore.Action.RESUME) {
                thermalPaused = false
                Jobs.line("AI thermal governor: CPU ${temp}°C cooled to <= ${decision.resumeAtC}°C; resuming model")
                d.startNow()
            }
        }
    }

    /**
     * Explicit lifecycle of the on-device model server. Hibernate frees the process but keeps
     * wake-on-request; Stop is deliberate and stays stopped until Start.
     */
    private fun localControl(action: String): Response {
        val d = localDaemon() ?: return Response.error(409, "Turn on AI and pick a model first")
        when (action) {
            "start" -> {
                thermalPaused = false
                d.startNow()
                if (!waitLocalUp(60_000)) return Response.error(504, "The model did not answer in time; follow it in Modules → AI")
            }
            "stop" -> { thermalPaused = false; d.stopNow() }
            "hibernate" -> {
                thermalPaused = false
                if (!d.sleepNow("manual")) return Response.error(502, "The model did not stop in time")
            }
            else -> return Response.error(400, "Unknown action")
        }
        return Response.json(json())
    }

    /** The local server answers /health once the model is loaded. */
    private fun localUp(): Boolean = localAlias != null && try {
        (URL("http://127.0.0.1:${AiCore.LOCAL_PORT}/health").openConnection() as HttpURLConnection).run {
            connectTimeout = 500; readTimeout = 1000
            try { (responseCode == 200).also { healthError = if (it) null else "health check answered $responseCode" } } finally { disconnect() }
        }
    } catch (e: IOException) {
        // Expected while the model loads; shown in the dashboard if it stays that way.
        healthError = e.message ?: e.javaClass.simpleName
        false
    }

    /** Why the last health check of the local model failed, for the dashboard. */
    @Volatile private var healthError: String? = null

    private fun hot() = ctx.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE

    fun target(model: String) = AiCore.resolve(model, cfg.providers, localAlias, localUp(), hot(), cfg.fallback)

    /** Every model a chat can use, local first. */
    fun models(): JSONArray {
        class Row(val id: String, val name: String, val local: Boolean, val label: String, val free: Boolean, val rank: Int, val order: Int)
        val rows = ArrayList<Row>()
        var order = 0
        localAlias?.let { rows += Row("local/$it", it, true, "On this phone", true, 1000, order++) }
        for (p in cfg.providers) for (m in p.visibleModels) {
            val free = AiModelsCore.isFreeModel(p.id, m, p.priceIn, p.priceOut)
            val rank = if (free) AiModelsCore.rank(p.id, m) else 10000
            rows += Row("${p.id}/$m", m, false, p.name, free, rank, order++)
        }
        // Free models first (local first, then GAPGS free-route strength), paid models last.
        rows.sortWith(compareBy({ if (it.local) 0 else 1 }, { if (it.free) 0 else 1 }, { it.rank }, { it.order }))
        return JSONArray().apply {
            for (r in rows) put(JSONObject().put("id", r.id).put("name", r.name).put("local", r.local)
                .put("label", r.label).put("free", r.free).put("paid", !r.free))
        }
    }

    // --- chat -----------------------------------------------------------------------------

    private fun open(t: AiCore.Target, body: JSONObject): HttpURLConnection {
        val bytes = JSONObject(body.toString()).put("model", t.model).toString().toByteArray()
        return (URL(t.url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            // A phone may take minutes to answer a long prompt.
            readTimeout = if (t.local) 600_000 else 180_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (t.key.isNotEmpty()) setRequestProperty("Authorization", "Bearer ${t.key}")
            setFixedLengthStreamingMode(bytes.size)
            outputStream.use { it.write(bytes) }
        }
    }

    /** The cloud provider a target belongs to, or null for the model on this phone. */
    private fun providerFor(t: AiCore.Target): Provider? =
        if (t.local) null else cfg.providers.firstOrNull { t.id.startsWith(it.id + "/") }

    /** Adds one finished request to the usage store, with the provider's prices at this moment. */
    private fun record(t: AiCore.Target, prompt: Long, completion: Long, startedMs: Long, ok: Boolean) {
        val p = providerFor(t)
        val label = if (t.local) "On this phone" else p?.name ?: t.label
        val cost = AiUsageCore.cost(prompt, completion, p?.priceIn ?: 0.0, p?.priceOut ?: 0.0)
        cfg.record(label, t.model, prompt, completion, System.currentTimeMillis() - startedMs, ok, cost)
    }

    /** Collects the usage object a streamed answer reports in its last server-sent event. */
    private class UsageTap {
        private val line = java.io.ByteArrayOutputStream()
        var usage: Pair<Long, Long>? = null
            private set

        fun feed(buf: ByteArray, n: Int) {
            for (i in 0 until n) {
                if (buf[i] == '\n'.code.toByte()) { emit(); line.reset() }
                else if (line.size() < 262_144) line.write(buf[i].toInt())
            }
        }

        fun finish() { emit(); line.reset() }

        private fun emit() {
            if (line.size() == 0 || usage != null) return
            AiUsageCore.sseUsage(line.toString(Charsets.UTF_8.name()))?.let { usage = it }
        }
    }

    /**
     * Forwards an OpenAI chat request, streaming the answer. When the requested model is not
     * running, the phone is too hot, the provider is unreachable or it refuses, the routing chain
     * for [task] is tried in order; the answer says which model actually answered.
     */
    fun proxyChat(body: JSONObject, task: String = "chat"): Response {
        val requested = body.optString("model")
        val candidates = AiUsageCore.chainOrder(requested, cfg.chainFor(task), cfg.fallback)
        if (candidates.isEmpty()) return Response.error(400, "Pick a model")
        // A hibernated on-device model wakes for its first request; an explicit Stop stays stopped,
        // and a model paused by the thermal ceiling wakes only after it has cooled below hysteresis.
        if (candidates.first().startsWith("local/")) {
            val d = localDaemon()
            if (d?.sleeping == true && d.sleepReason != ThermalGovernorCore.REASON_THERMAL_CEILING) {
                d.startNow(); waitLocalUp(120_000)
            }
        }
        var last: Response? = null
        for ((i, model) in candidates.withIndex()) {
            val t = try { target(model) } catch (e: IllegalArgumentException) {
                if (i == 0) return Response.error(404, e.message ?: "Unknown model")
                last = Response.error(404, e.message ?: "Unknown model")
                continue
            } catch (e: IllegalStateException) {
                last = Response.error(503, e.message ?: "Not available")
                continue
            }
            val attempt = JSONObject(body.toString())
            // Ask compatible services for the token counts in the final event. Gemini's
            // compatibility layer and some gateways reject unknown fields, so only send it where
            // it is part of the OpenAI protocol the service already implements.
            if (attempt.optBoolean("stream") && providerFor(t)?.type != "gemini")
                attempt.put("stream_options", JSONObject().put("include_usage", true))
            val started = System.currentTimeMillis()
            val conn = try { open(t, attempt) } catch (e: IOException) {
                record(t, 0, 0, started, false)
                last = Response.error(502, "${t.label} isn't reachable: ${e.message ?: e.javaClass.simpleName}")
                continue
            }
            val status = try { conn.responseCode } catch (e: IOException) {
                conn.disconnect(); record(t, 0, 0, started, false)
                last = Response.error(502, "${t.label}: ${e.message}")
                continue
            }
            val input: InputStream? = if (status >= 400) conn.errorStream else conn.inputStream
            if (status >= 400) {
                val text = input?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                conn.disconnect()
                record(t, 0, 0, started, false)
                last = Response.error(status, "${t.label}: ${AiCore.errorMessage(text).ifEmpty { "error $status" }}")
                continue
            }
            val headers = buildMap {
                put("X-PhoneServer-Model", t.id)
                put("X-PhoneServer-Where", if (t.local) "local" else "cloud")
                put("X-PhoneServer-Task", task)
                if (i > 0) put("X-PhoneServer-Note", "Answered by ${t.label} · ${t.model} instead of $requested")
                t.note?.let { put("X-PhoneServer-Note", it) }
            }
            return Response(status, ByteArray(0), conn.contentType ?: "application/json", headers, stream = { out ->
                val tap = UsageTap()
                var ok = true
                try {
                    input?.use { s ->
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = s.read(buf)
                            if (n < 0) break
                            tap.feed(buf, n)
                            out.write(buf, 0, n)
                            out.flush() // each token as it comes
                        }
                    }
                    tap.finish()
                } catch (e: IOException) {
                    ok = false
                    throw e
                } finally {
                    conn.disconnect()
                    val (prompt, completion) = tap.usage ?: (0L to 0L)
                    record(t, prompt, completion, started, ok)
                }
            })
        }
        return last ?: Response.error(503, "No model could answer")
    }

    /** One complete answer, for routines. Returns the text and where it ran. */
    fun chat(model: String, messages: JSONArray, maxTokens: Int = 700): Pair<String, AiCore.Target> {
        val t = target(model)
        val body = JSONObject().put("messages", messages).put("stream", false).put("max_tokens", maxTokens).put("temperature", 0.3)
        return AiCore.content(complete(t, body)) to t
    }

    /** One non-streaming chat completion, whole: the MCP agent reads its tool calls. */
    fun complete(t: AiCore.Target, body: JSONObject): JSONObject {
        val started = System.currentTimeMillis()
        val conn = open(t, body)
        var recorded = false
        try {
            val status = conn.responseCode
            val text = (if (status >= 400) conn.errorStream else conn.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (status >= 400) {
                record(t, 0, 0, started, false); recorded = true
                throw IOException("${t.label}: ${AiCore.errorMessage(text)}")
            }
            val response = JSONObject(text)
            val (prompt, completion) = AiUsageCore.usage(response) ?: (0L to 0L)
            record(t, prompt, completion, started, true); recorded = true
            return response
        } finally {
            conn.disconnect()
            if (!recorded) record(t, 0, 0, started, false)
        }
    }

    // --- the API for other apps -------------------------------------------------------------

    private fun handleApi(r: Request): Response {
        if (r.method == "GET" && r.path == "/") return Response(200, "Phone Server AI: OpenAI-compatible API at /v1\n".toByteArray(), "text/plain")
        val given = AuthSecurity.bearer(r.headers) ?: return Response.error(401, "Send the Phone Server AI key as: Authorization: Bearer <key>")
        val result = guard.password(r.remote) { MessageDigest.isEqual(given.toByteArray(), cfg.key.toByteArray()) }
        if (!result.accepted) {
            return if (result.retrySeconds > 0) Response.json(JSONObject().put("error", "Too many wrong keys; try again in ${result.retrySeconds} seconds"), 429)
            else Response.error(401, "Wrong key")
        }
        return when {
            r.method == "GET" && r.path == "/v1/models" -> Response.json(JSONObject().put("object", "list").put("data", JSONArray().apply {
                val ms = models()
                for (i in 0 until ms.length()) put(JSONObject().put("id", ms.getJSONObject(i).getString("id")).put("object", "model")
                    .put("owned_by", ms.getJSONObject(i).getString("label")))
            }))
            r.method == "POST" && r.path == "/v1/chat/completions" -> proxyChat(r.json(), (r.headers["x-phoneserver-task"] ?: r.headers["x-phoneserver-task"])?.takeIf { it.isNotBlank() } ?: "default")
            else -> Response.error(404, "Supported: GET /v1/models, POST /v1/chat/completions")
        }
    }

    // --- the dashboard ----------------------------------------------------------------------

    fun json(): JSONObject {
        val dev = Device(ctx)
        val files = modelsDir.listFiles { f -> f.isFile && f.name.endsWith(".gguf") }.orEmpty().sortedBy { it.name }
        val daemon = localDaemon()
        val sleeping = daemon?.sleeping == true
        val modelBytes = cfg.localModel?.let { File(modelsDir, it) }?.takeIf { it.isFile }?.length() ?: 0L
        return JSONObject()
            .put("enabled", cfg.enabled)
            .put("running", running)
            .put("port", AiCore.PORT)
            .put("key", cfg.key)
            .put("ips", jsonArray(dev.ips))
            .put("ramTotalMb", dev.ramTotalMb)
            .put("cores", Runtime.getRuntime().availableProcessors())
            .put("localSupported", localSupported && !BuildConfig.LITE)
            .put("lite", BuildConfig.LITE)
            .put("runtimeInstalled", runtimeInstalled)
            .put("runtimeOutdated", llama.outdated)
            .put("runtimeBytes", llama.bundle?.optLong("bytes") ?: 0)
            .put("runtimeAbi", llama.abi)
            .put("device", llama.device)
            // Only once installed: listing devices runs the runtime.
            .put("devices", JSONArray().apply { if (llama.installed) llama.devices().forEach { put(JSONObject().put("id", it.first).put("name", it.second)) } })
            .put("benchmark", llama.benchmark ?: JSONObject.NULL)
            .put("localModel", cfg.localModel ?: JSONObject.NULL)
            .put("localState", when {
                cfg.localModel == null -> "none"
                benchmarking -> "benchmarking"
                sleeping -> "sleeping"
                daemon == null -> "stopped"
                daemon.state != Supervisor.State.RUNNING -> daemon.state.name.lowercase()
                localUp() -> "ready"
                else -> "loading"
            })
            .put("localSleeping", sleeping)
            .put("localSleepReason", daemon?.sleepReason.orEmpty())
            .put("localSleepSince", daemon?.sleepStartedAtMs ?: 0L)
            .put("localDaemonState", daemon?.wireState ?: "stopped")
            .put("localModelBytes", modelBytes)
            .put("hibernateMinutes", cfg.hibernateMinutes)
            .put("aiMaxCpuTempC", cfg.aiMaxCpuTempC)
            .put("thermalTempC", thermalTempC ?: JSONObject.NULL)
            .put("thermalPaused", thermalPaused)
            .put("localError", healthError ?: JSONObject.NULL)
            .put("contextSize", cfg.contextSize)
            .put("threads", cfg.threads)
            .put("effectiveThreads", cfg.effectiveThreads)
            .put("fallback", cfg.fallback)
            .put("modelsDir", modelsDir.path)
            .put("modelsFree", modelsDir.apply { mkdirs() }.usableSpace)
            .put("modelsDirs", JSONArray().apply {
                put(JSONObject().put("path", JSONObject.NULL).put("label", "Inside the app"))
                Storage.volumes(ctx).filter { it.removable }.forEach { v -> v.appDir?.let { put(JSONObject().put("path", File(it, "models").path).put("label", v.label)) } }
            })
            .put("files", JSONArray().apply { files.forEach { put(JSONObject().put("file", it.name).put("bytes", it.length())) } })
            .put("catalog", JSONArray().apply {
                val advice = AiCore.advise(AiCore.CATALOG, dev.ramTotalMb, modelsDir.usableSpace, Runtime.getRuntime().availableProcessors(),
                    llama.measuredSpeed(), llama.benchmark?.let { b ->
                        AiCore.CATALOG.firstOrNull { it.file == b.optString("model") }?.activeBytes ?: b.optLong("bytes")
                    }?.takeIf { it > 0 })
                AiCore.CATALOG.forEach { m ->
                    val a = advice.getValue(m.id)
                    put(JSONObject().put("id", m.id).put("name", m.name).put("bytes", m.bytes).put("ramMb", m.ramMb).put("note", m.note)
                        .put("file", m.file).put("license", m.license).put("optIn", m.optIn).put("downloaded", File(modelsDir, m.file).isFile)
                        .put("fit", a.fit).put("recommended", a.recommended).put("reason", a.reason)
                        .put("wordsPerSecond", a.wordsPerSecond ?: JSONObject.NULL))
                }
            })
            .put("download", download?.json() ?: JSONObject.NULL)
            .put("providers", JSONArray().apply { cfg.providers.forEach { put(it.toPublic()) } })
            .put("providerPresets", JSONArray().apply { AiCore.PRESETS.forEach { put(it.json()) } })
            .put("chain", cfg.chain)
            .put("tasks", JSONArray(AiUsageCore.TASKS))
            .put("models", models())
    }

    fun handle(r: Request, seg: List<String>): Response {
        // Read only by routes that take JSON: the runtime upload streams a 17 MB body instead.
        val body by lazy { if (r.method == "POST") r.json() else JSONObject() }
        return when {
            r.method == "GET" && seg.isEmpty() -> Response.json(json())
            // The Lite edition ships the cloud-AI core only; the on-device runtime, local models
            // and benchmarking are part of the Full edition.
            BuildConfig.LITE && (seg.firstOrNull() == "download" || seg.firstOrNull() == "benchmark" ||
                (seg.firstOrNull() == "runtime" && seg.getOrNull(1) in listOf("install", "upload"))) ->
                Response.error(403, "Local AI is part of the Full edition")
            r.method == "POST" && seg == listOf("chat") -> {
                val task = body.optString("task", "chat").takeIf { it in AiUsageCore.TASKS } ?: "chat"
                body.remove("task")
                proxyChat(body.put("stream", true), task)
            }
            r.method == "GET" && seg == listOf("usage") -> Response.json(cfg.usageSummary())
            r.method == "POST" && seg == listOf("usage", "reset") -> { cfg.resetUsage(); Response.ok() }
            r.method == "POST" && seg == listOf("chain") -> saveChain(body)
            r.method == "POST" && seg == listOf("settings") -> saveSettings(body)
            r.method == "POST" && seg == listOf("key") -> { cfg.key = AiConfig.newKey(); Response.ok() }
            r.method == "POST" && seg == listOf("providers") -> saveProvider(body)
            r.method == "POST" && seg.size == 3 && seg[0] == "providers" && seg[2] == "refresh" -> {
                val p = cfg.providers.firstOrNull { it.id == seg[1] } ?: return Response.error(404, "No such service")
                val h = checkProvider(p, saveModels = true)
                val updated = cfg.providers.firstOrNull { it.id == p.id }
                if (h.ok && updated != null) Response.json(updated.toPublic()) else Response.error(502, h.error ?: "Couldn't list models")
            }
            r.method == "POST" && seg.size == 3 && seg[0] == "providers" && seg[2] == "models" -> saveModelVisibility(seg[1], body)
            r.method == "POST" && seg.size == 3 && seg[0] == "providers" && seg[2] == "health" -> {
                val p = cfg.providers.firstOrNull { it.id == seg[1] } ?: return Response.error(404, "No such service")
                Response.json(checkProvider(p).json())
            }
            r.method == "POST" && seg.size == 3 && seg[0] == "providers" && seg[2] == "prices" -> savePrices(seg[1], body)
            r.method == "DELETE" && seg.size == 2 && seg[0] == "providers" -> {
                cfg.providers = cfg.providers.filter { it.id != seg[1] }
                if (cfg.fallback.startsWith(seg[1] + "/")) cfg.fallback = ""
                Response.ok()
            }
            r.method == "POST" && seg == listOf("download") -> startDownload(body)
            r.method == "POST" && seg == listOf("download", "cancel") -> { download?.cancelled = true; Response.ok() }
            r.method == "DELETE" && seg.size == 2 && seg[0] == "files" -> deleteModel(seg[1])
            r.method == "POST" && seg == listOf("runtime", "install") -> installRuntime()
            r.method == "POST" && seg == listOf("runtime", "upload") -> llama.upload(r)?.let { Response.error(400, it) } ?: Response.ok().also { if (cfg.enabled) ServerService.restart(ctx) }
            r.method == "GET" && seg == listOf("governor") -> Response.json(governorJson())
            r.method == "POST" && seg == listOf("governor", "settings") -> saveGovernor(body)
            r.method == "POST" && seg == listOf("governor", "toggle") -> toggleGovernor(body)
            r.method == "POST" && seg == listOf("benchmark") -> benchmark()
            r.method == "POST" && seg == listOf("local", "start") -> localControl("start")
            r.method == "POST" && seg == listOf("local", "stop") -> localControl("stop")
            r.method == "POST" && seg == listOf("local", "hibernate") -> localControl("hibernate")
            r.method == "POST" && seg == listOf("runtime", "remove") -> { llama.remove(); if (cfg.enabled) ServerService.restart(ctx); Response.ok() }
            else -> Response.error(404, "No such AI endpoint")
        }
    }

    /**
     * Saves the ordered routing chain per task. Only models that are offered right now are kept:
     * a removed provider or a hidden model would otherwise leave an entry that can never answer.
     */
    private fun saveChain(body: JSONObject): Response {
        val tasks = body.optJSONObject("tasks") ?: return Response.error(400, "Send the routing chain")
        val all = models()
        val known = (0 until all.length()).map { all.getJSONObject(it).getString("id") }.toSet()
        val saved = JSONObject()
        for (task in AiUsageCore.TASKS) {
            val arr = tasks.optJSONArray(task) ?: continue
            val clean = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotEmpty) }
                .filter { it in known }.distinct().take(8)
            if (clean.isNotEmpty()) saved.put(task, JSONArray(clean))
        }
        cfg.chain = saved.toString()
        return Response.json(JSONObject().put("chain", cfg.chain))
    }

    /** Stores the optional price per million tokens, used to estimate the cost of new requests. */
    private fun savePrices(id: String, body: JSONObject): Response {
        val p = cfg.providers.firstOrNull { it.id == id } ?: return Response.error(404, "No such service")
        val input = body.optDouble("priceIn", p.priceIn)
        val output = body.optDouble("priceOut", p.priceOut)
        if (!input.isFinite() || input < 0 || input > 10_000 || !output.isFinite() || output < 0 || output > 10_000) {
            return Response.error(400, "Prices are dollars per million tokens, between 0 and 10000")
        }
        val updated = p.withPrices(input, output)
        cfg.providers = cfg.providers.map { if (it.id == id) updated else it }
        return Response.json(updated.toPublic())
    }

    private fun saveSettings(body: JSONObject): Response {
        var restart = false
        if (body.has("localModel")) {
            val f = body.optString("localModel").ifEmpty { null }
            if (f != null && !File(modelsDir, f).isFile) return Response.error(400, "Download that model first")
            if (f != cfg.localModel) { cfg.localModel = f; restart = true }
        }
        if (body.has("contextSize")) {
            val c = body.getInt("contextSize")
            if (c !in 512..32768) return Response.error(400, "Context must be 512–32768 tokens")
            if (c != cfg.contextSize) { cfg.contextSize = c; restart = true }
        }
        if (body.has("threads")) {
            val t = body.getInt("threads")
            if (t !in 0..64) return Response.error(400, "Invalid thread count")
            if (t != cfg.threads) { cfg.threads = t; restart = true }
        }
        if (body.has("hibernateMinutes")) {
            val m = body.getInt("hibernateMinutes")
            if (m !in 0..1440) return Response.error(400, "Idle unload must be 0–1440 minutes")
            if (m != cfg.hibernateMinutes) { cfg.hibernateMinutes = m; restart = true }
        }
        if (body.has("aiMaxCpuTempC")) {
            val v = body.optDouble("aiMaxCpuTempC", Double.NaN)
            val check = ThermalGovernorCore.validate(ThermalGovernorCore.Settings(maxCpuTempC = v))
            if (!check.ok) return Response.error(400, check.error ?: "Invalid max CPU temperature")
            cfg.aiMaxCpuTempC = v
        }
        if (body.has("device")) {
            val d = body.optString("device")
            if (d !in setOf("auto", "cpu", "gpu")) return Response.error(400, "Pick Auto, CPU or GPU")
            if (d != llama.device) { llama.device = d; restart = true }
        }
        if (body.has("fallback")) {
            val f = body.optString("fallback")
            if (f.isNotEmpty() && (f.startsWith("local/") || cfg.providers.none { f.startsWith(it.id + "/") })) {
                return Response.error(400, "Pick a cloud model as the fallback")
            }
            cfg.fallback = f
        }
        if (body.has("modelsDir")) {
            val d = body.optString("modelsDir").ifEmpty { null }
            val allowed = listOf<String?>(null) + Storage.volumes(ctx).filter { it.removable }.mapNotNull { v -> v.appDir?.let { File(it, "models").path } }
            if (d !in allowed) return Response.error(400, "Pick one of the offered locations")
            if (d != cfg.modelsDir) {
                if (download?.state == "running") return Response.error(409, "Wait for the download to finish")
                cfg.modelsDir = d
                cfg.localModel = cfg.localModel?.takeIf { File(dir(ctx), it).isFile }
                restart = true
            }
        }
        if (restart && cfg.enabled) ServerService.restart(ctx)
        return Response.ok()
    }

    private fun saveProvider(body: JSONObject): Response {
        val type = body.optString("type")
        if (type !in setOf("openai", "gemini", "compatible")) return Response.error(400, "Pick a service type")
        val existing = cfg.providers.firstOrNull { it.id == body.optString("id") }
        val name = Peer.cleanName(body.optString("name")).ifEmpty { mapOf("openai" to "OpenAI", "gemini" to "Google Gemini")[type] ?: "AI service" }
        val base = AiCore.baseUrl(type, body.optString("baseUrl"))
        if (!AiCore.validBaseUrl(base)) return Response.error(400, "Enter the API address, like http://192.168.1.10:11434/v1")
        val key = body.optString("apiKey").trim().ifEmpty { existing?.apiKey.orEmpty() }
        if (type != "compatible" && key.isEmpty()) return Response.error(400, "Paste an API key")
        if (key.any { it.isISOControl() } || key.length > 512) return Response.error(400, "That key doesn't look right")
        val id = existing?.id ?: AiCore.slug(if (type == "compatible") name else type, cfg.providers.map { it.id })
        val p = Provider(id, type, name, base, key, existing?.models.orEmpty(), existing?.hidden.orEmpty(),
            existing?.priceIn ?: 0.0, existing?.priceOut ?: 0.0)
        // Check the key works before saving it: listing models is free on every service. A server
        // that does not answer /models (or exposes no discovery) can still be used by naming its model.
        val manual = body.optString("model").trim()
        val listed = refresh(p, save = false).getOrElse { err ->
            if (manual.isEmpty()) return Response.error(400, "Couldn't connect: ${err.message}. Name the model to add it anyway.")
            p.withModels(listOf(manual))
        }
        val saved = if (manual.isNotEmpty() && manual !in listed.models) listed.withModels(listed.models + manual) else listed
        cfg.providers = cfg.providers.filter { it.id != id } + saved
        return Response.json(saved.toPublic())
    }

    /**
     * Saves which of a service's models the dashboard should show. Unknown names are ignored so
     * a refresh that removes a model does not break the saved selection. The fallback model is
     * cleared when it becomes hidden, because it would no longer be offered.
     */
    private fun saveModelVisibility(id: String, body: JSONObject): Response {
        val p = cfg.providers.firstOrNull { it.id == id } ?: return Response.error(404, "No such service")
        val hidden = body.optJSONArray("hidden")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotEmpty) } }
            ?: return Response.error(400, "Send the models to hide")
        val updated = p.withHidden(hidden.toSet())
        cfg.providers = cfg.providers.map { if (it.id == id) updated else it }
        if (cfg.fallback.startsWith("$id/") && cfg.fallback.removePrefix("$id/") !in updated.visibleModels) cfg.fallback = ""
        return Response.json(updated.toPublic())
    }

    /** Lists [p]'s chat models from its /models endpoint. */
    private fun refresh(p: Provider, save: Boolean = true): Result<Provider> = runCatching {
        val conn = (URL("${p.baseUrl}/models").openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000; readTimeout = 15_000
            if (p.apiKey.isNotEmpty()) setRequestProperty("Authorization", "Bearer ${p.apiKey}")
        }
        try {
            val status = conn.responseCode
            val text = (if (status >= 400) conn.errorStream else conn.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (status >= 400) throw IOException(AiCore.errorMessage(text).ifEmpty { "HTTP $status" })
            val data = JSONObject(text).optJSONArray("data") ?: JSONArray()
            val ids = (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id")?.takeIf(String::isNotEmpty) }
            val models = AiCore.chatModels(p.type, ids)
            if (models.isEmpty()) throw IOException("it offers no chat models")
            p.withModels(models).also { updated -> if (save) cfg.providers = cfg.providers.map { if (it.id == p.id) updated else it } }
        } finally { conn.disconnect() }
    }

    /**
     * Probes [p] and stores the result as its last health check (the dashboard shows it green or
     * red, also after a reload). The stored error never carries the key or an Authorization
     * header. With [saveModels] a successful listing also refreshes the saved model list.
     */
    private fun checkProvider(p: Provider, saveModels: Boolean = false): Provider.Health {
        val started = System.currentTimeMillis()
        val result = refresh(p, save = saveModels)
        val checkedAt = System.currentTimeMillis()
        val h = Provider.Health(result.isSuccess, checkedAt - started, result.getOrNull()?.models?.size ?: 0,
            AiCore.safeHealthError(result.exceptionOrNull()?.message, p.apiKey), checkedAt)
        val updated = (result.getOrNull() ?: p).withHealth(h)
        cfg.providers = cfg.providers.map { if (it.id == p.id) updated else it }
        return h
    }

    private fun startDownload(body: JSONObject): Response {
        if (!localSupported) return Response.error(409, "Models can't run on this phone's CPU; connect a cloud service instead")
        if (download?.state == "running") return Response.error(409, "Another model is downloading")
        val entry = AiCore.CATALOG.firstOrNull { it.id == body.optString("id") }
        AiCore.downloadGate(entry, body.optBoolean("confirm", false))?.let { return Response.error(409, it) }
        val url = entry?.url ?: body.optString("url").trim()
        val name = Regex("[A-Za-z0-9._-]+\\.gguf").matchEntire(url.substringBefore('?').substringAfterLast('/'))?.value
        if (!url.startsWith("https://") || name == null) return Response.error(400, "Paste an https:// link to a .gguf file, like a Hugging Face \"resolve\" link")
        if (File(modelsDir, name).isFile) return Response.error(409, "$name is already downloaded")
        val d = Download(entry?.name ?: name, name)
        download = d
        Thread({ fetch(d, url, entry?.sha256) }, "ai-download").apply { isDaemon = true; start() }
        return Response.json(d.json())
    }

    /** Downloads into a .part file (resuming one left by an earlier attempt), checks it, then renames it. */
    private fun fetch(d: Download, url: String, sha256: String?) {
        val dir = modelsDir.apply { mkdirs() }
        val part = File(dir, d.file + ".part")
        try {
            var have = part.length()
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 60_000; instanceFollowRedirects = true
                if (have > 0) setRequestProperty("Range", "bytes=$have-")
            }
            try {
                val status = conn.responseCode
                if (status !in setOf(200, 206)) throw IOException("the server answered HTTP $status")
                if (status == 200) have = 0
                d.total = have + conn.contentLengthLong.coerceAtLeast(0)
                d.done = have
                if (d.total - have > dir.usableSpace - (512L shl 20)) throw IOException("not enough space: needs ${d.total shr 20} MB")
                conn.inputStream.use { input ->
                    java.io.FileOutputStream(part, status == 206).use { out ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            if (d.cancelled) throw IOException("cancelled")
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            d.done += n
                        }
                    }
                }
            } finally { conn.disconnect() }
            if (sha256 != null) {
                d.state = "checking"
                val md = MessageDigest.getInstance("SHA-256")
                part.inputStream().use { s -> val buf = ByteArray(1 shl 16); while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
                if (md.digest().joinToString("") { "%02x".format(it) } != sha256) {
                    part.delete()
                    throw IOException("the download was damaged; try again")
                }
            }
            if (!part.renameTo(File(dir, d.file))) throw IOException("could not save the model")
            // The first model is the one to run.
            if (cfg.localModel == null) { cfg.localModel = d.file; if (cfg.enabled && runtimeInstalled) ServerService.restart(ctx) }
            d.state = "done"
        } catch (e: Exception) {
            if (d.cancelled) part.delete()
            d.state = if (d.cancelled) "cancelled" else "failed"
            d.error = e.message ?: e.javaClass.simpleName
        }
    }

    private fun deleteModel(file: String): Response {
        if (!Regex("[A-Za-z0-9._-]+\\.gguf").matches(file)) return Response.error(400, "invalid file")
        val f = File(modelsDir, file)
        if (!f.isFile) return Response.error(404, "No such model")
        if (cfg.localModel == file) { cfg.localModel = null; if (cfg.enabled) ServerService.restart(ctx) }
        // Give the server a moment to let go of it.
        Thread({ Thread.sleep(1500); f.delete() }, "ai-delete").start()
        return Response.ok()
    }

    /** Runs [work] as the dashboard's job (one at a time with installs), then restarts the model. */
    private fun job(title: String, work: () -> String?): Response {
        if (Jobs.running) return Response.error(409, "Another job is running; wait for it to finish")
        Jobs.begin(title)
        Thread({
            val error = try { work() } catch (e: Exception) { e.message ?: e.toString() }
            Jobs.finish(error)
            if (cfg.enabled) ServerService.restart(ctx)
        }, "ai-runtime").apply { isDaemon = true; start() }
        return Response.ok()
    }

    /** Downloads llama.cpp for this phone from this version's release. */
    private fun installRuntime(): Response {
        if (!llama.supported) return Response.error(409, "llama.cpp isn't available for this phone's CPU (${llama.abi}) in this build")
        return job("Installing llama.cpp for this phone") {
            Jobs.line("Downloading ${llama.bundle?.optString("file")} (${(llama.bundle?.optLong("bytes") ?: 0) shr 20} MB)")
            llama.download()?.also { Jobs.line(it) } ?: run {
                val devices = llama.devices()
                Jobs.line(if (devices.isEmpty()) "Installed. No GPU that llama.cpp can use was found; models run on the CPU."
                    else "Installed. GPU: " + devices.joinToString { "${it.second} (${it.first})" })
                null
            }
        }
    }

    /** Live telemetry for the resource governor (battery, memory, benchmark speed). */
    private fun governorTelemetry(): AiResourceGovernorCore.Telemetry {
        val dev = Device(ctx)
        val daemon = localDaemon()
        val sleeping = daemon?.sleeping == true
        return AiResourceGovernorCore.Telemetry(
            tokensPerSecond = llama.measuredSpeed() ?: 0.0,
            cpuPercent = 0.0,
            ramUsedMb = (dev.ramTotalMb - dev.ramFreeMb).coerceAtLeast(0),
            activeModel = cfg.localModel,
            isThrottled = sleeping,
            throttleReason = if (sleeping) daemon?.sleepReason else null,
            batteryPercent = dev.batteryPercent,
            charging = dev.charging,
            timestamp = System.currentTimeMillis(),
        )
    }

    /** Governor settings, live telemetry, the start decision and the enforcement numbers. */
    fun governorJson(): JSONObject {
        val s = cfg.governorSettings()
        val t = governorTelemetry()
        val id = cfg.localModel?.removeSuffix(".gguf")?.lowercase() ?: "local"
        val cores = Runtime.getRuntime().availableProcessors()
        val thermalSettings = ThermalGovernorCore.Settings(maxCpuTempC = s.maxCpuTempC)
        val thermal = ThermalGovernorCore.decide(thermalPaused, thermalTempC, thermalSettings)
        return JSONObject()
            .put("settings", AiResourceGovernorCore.settingsJson(s))
            .put("telemetry", AiResourceGovernorCore.telemetryJson(t))
            .put("check", AiResourceGovernorCore.checkJson(AiResourceGovernorCore.checkModelStart(s, id, t)))
            .put("enforcement", AiResourceGovernorCore.enforcementJson(AiResourceGovernorCore.applyLimits(s, id, cores)))
            .put("thermal", JSONObject()
                .put("tempC", thermalTempC ?: JSONObject.NULL)
                .put("maxCpuTempC", s.maxCpuTempC)
                .put("hysteresisC", thermalSettings.hysteresisC)
                .put("resumeAtC", ThermalGovernorCore.resumeAtC(thermalSettings))
                .put("paused", thermalPaused)
                .put("action", thermal.action.name.lowercase()))
            .put("model", id)
    }

    /** Saves governor settings (fields not sent keep their value); invalid bounds are refused. */
    private fun saveGovernor(body: JSONObject): Response {
        val cur = cfg.governorSettings()
        val incoming = body.optJSONObject("settings") ?: body
        val mergedJson = AiResourceGovernorCore.settingsJson(cur)
        for (k in incoming.keys()) mergedJson.put(k, incoming.get(k))
        val merged = AiResourceGovernorCore.parseSettings(mergedJson)
        val check = AiResourceGovernorCore.validate(merged)
        if (!check.ok) return Response.error(400, check.error ?: "Invalid governor settings")
        val curJson = AiResourceGovernorCore.settingsJson(cur)
        if (curJson.toString() != AiResourceGovernorCore.settingsJson(merged).toString()) {
            cfg.governor = AiResourceGovernorCore.settingsJson(merged).toString()
            // Threads follow the CPU limit, so the model server is restarted when the governor changes.
            if (cfg.enabled) ServerService.restart(ctx)
        }
        return Response.json(governorJson())
    }

    private fun toggleGovernor(body: JSONObject): Response {
        val on = body.optBoolean("enabled", true)
        val cur = cfg.governorSettings()
        if (cur.enabled != on) {
            cfg.governor = AiResourceGovernorCore.settingsJson(cur.copy(enabled = on)).toString()
            if (cfg.enabled) ServerService.restart(ctx)
        }
        return Response.json(governorJson())
    }

    /**
     * Measures the chosen model on the CPU and the GPU and keeps the result; "Auto" then uses
     * the faster. The model server is stopped meanwhile: the phone has memory for one copy.
     */
    private fun benchmark(): Response {
        val file = cfg.localModel?.let { File(modelsDir, it) }?.takeIf { it.isFile } ?: return Response.error(409, "Pick a model to run first")
        if (!llama.installed) return Response.error(409, "Install llama.cpp first")
        return job("Benchmarking ${file.name}") {
            benchmarking = true
            try {
                ServerService.restart(ctx)
                val deadline = System.currentTimeMillis() + 30_000
                while (ServerService.supervisor?.daemons?.any { it.spec.name == SERVICE } != false && System.currentTimeMillis() < deadline) Thread.sleep(500)
                llama.benchmark = llama.bench(file, Jobs::line)
                null
            } finally { benchmarking = false }
        }
    }

    companion object {
        const val SERVICE = "ai-llama"

        /** Set while a benchmark runs, so the model server stays stopped. */
        @Volatile var benchmarking = false

        fun dir(ctx: Context) = AiConfig(ctx).modelsDir?.let(::File) ?: File(ctx.filesDir, "ai/models")

        /** The model's name in the API: its file name without the extension. */
        fun alias(file: String) = file.removeSuffix(".gguf").lowercase()

        /** The llama.cpp server for the chosen model, if the module is on and everything is in place. */
        fun spec(ctx: Context): Spec? {
            val c = AiConfig(ctx)
            val file = c.localModel ?: return null
            val model = File(dir(ctx), file)
            val llama = LlamaRuntime(ctx)
            if (!c.enabled || benchmarking || !model.isFile || !llama.installed) return null
            val modelId = alias(file)
            // The resource governor can keep the model stopped (disabled, profile not allowed) and
            // scales the thread count by the CPU limit (SPEC-ai-resource-governor).
            val gov = c.governorSettings()
            val dev = Device(ctx)
            val telemetry = AiResourceGovernorCore.Telemetry(
                ramUsedMb = (dev.ramTotalMb - dev.ramFreeMb).coerceAtLeast(0),
                batteryPercent = dev.batteryPercent,
                charging = dev.charging,
                timestamp = System.currentTimeMillis(),
            )
            if (!AiResourceGovernorCore.checkModelStart(gov, modelId, telemetry).ok) return null
            val cpuLimit = AiResourceGovernorCore.effective(gov, modelId).cpuPercentLimit ?: 100
            val threads = (c.effectiveThreads * cpuLimit / 100).coerceAtLeast(1)
            val args = listOf(
                "-m", model.path, "--alias", modelId,
                "--host", "127.0.0.1", "--port", AiCore.LOCAL_PORT.toString(),
                "-c", c.contextSize.toString(), "-t", threads.toString(),
                // llama.cpp's threads busy-wait for work by default (poll 50): on a phone that kept
                // ~7 cores spinning while idle and drained the battery (0.9.0). Sleep instead, and
                // let go of the model after the owner's idle window (it reloads when asked).
                "--poll", "0",
                // The model's own chat template, which the MCP agent's tool calls need.
                "--jinja",
            ) + (if (c.hibernateMinutes > 0) listOf("--sleep-idle-seconds", (c.hibernateMinutes * 60).toString()) else emptyList()) + llama.deviceArgs()
            return Spec(SERVICE, llama.command("llama-server", args), workdir = llama.dir)
        }
    }
}

