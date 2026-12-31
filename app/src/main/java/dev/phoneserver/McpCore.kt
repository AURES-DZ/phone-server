package dev.phoneserver

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The Model Context Protocol, kept free of Android so it can be tested: JSON-RPC 2.0 framing,
 * version negotiation, the tool list with JSON schemas, and argument checks. [Mcp] runs the
 * tools and serves this over HTTP.
 */
object McpCore {
    /** Newest first: offered when a client asks for a version we don't know. */
    val VERSIONS = listOf("2025-06-18", "2025-03-26", "2024-11-05")

    fun negotiate(requested: String?): String = requested?.takeIf { it in VERSIONS } ?: VERSIONS[0]

    const val PARSE_ERROR = -32700
    const val INVALID_REQUEST = -32600
    const val METHOD_NOT_FOUND = -32601
    const val INVALID_PARAMS = -32602
    const val INTERNAL_ERROR = -32603

    fun newToken() = "ps_" + ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }


    fun tokenMatches(given: String?, expected: String) =
        given != null && expected.isNotEmpty() && MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())

    /**
     * A scoped token: a named credential limited to [scopes] and, when [project] is not empty,
     * to the developer tools of that one project. The token itself is shown once; only this
     * SHA-256 hash is stored. [expiresAt] is epoch millis, or null for no expiry.
     */
    data class ScopedToken(
        val label: String, val project: String, val hash: String, val created: Long,
        val scopes: List<String> = PROJECT_SCOPES, val lastUsed: Long = 0, val expiresAt: Long? = null,
        /** Owning account id ("" = legacy tokens issued before accounts existed). */
        val ownerAccountId: String = "",
        /** "local" = honored on this phone only; "cluster" = honored on every member. */
        val validity: String = "local",
    ) {
        fun json() = JSONObject().put("label", label).put("project", project)
            .put("hint", hash.removePrefix("sha256:").take(12)).put("created", created)
            .put("scopes", JSONArray(scopes)).put("lastUsed", lastUsed)
            .put("expiresAt", expiresAt ?: JSONObject.NULL).put("expired", expired())
            .put("account", ownerAccountId).put("validity", validity)

        fun expired(now: Long = System.currentTimeMillis()) = expiresAt != null && now > expiresAt

        companion object {
            /** Legacy project tokens: the developer tools with write access, one project. */
            val PROJECT_SCOPES = listOf("read", "write", "files", "shell", "git")

            fun issue(label: String, project: String, token: String, created: Long,
                      scopes: List<String> = PROJECT_SCOPES, expiresAt: Long? = null,
                      ownerAccountId: String = "", validity: String = "local") =
                ScopedToken(label, project, tokenHash(token), created, scopes, 0, expiresAt,
                    ownerAccountId, validity.takeIf { it == "cluster" } ?: "local")

            /** Parses a stored token; tokens saved before scopes existed get [PROJECT_SCOPES]. */
            fun fromJson(o: JSONObject): ScopedToken? {
                val label = o.optString("label")
                val hash = o.optString("hash")
                if (label.isEmpty() || !hash.startsWith("sha256:")) return null
                val scopes = o.optJSONArray("scopes")?.let { a ->
                    (0 until a.length()).map { a.optString(it) }.filter { it in SCOPES }
                }?.ifEmpty { null } ?: PROJECT_SCOPES
                val exp = if (o.isNull("expiresAt")) null else o.optLong("expiresAt").takeIf { it > 0 }
                return ScopedToken(label, o.optString("project"), hash, o.optLong("created"), scopes, o.optLong("lastUsed"), exp,
                    o.optString("account"), o.optString("validity").takeIf { it == "cluster" } ?: "local")
            }
        }
    }

    /** Every scope a token can be granted. "read" covers read-only tools, "write" is required for any change. */
    val SCOPES = listOf("read", "write", "files", "shell", "git", "services", "network", "device", "cluster",
        "firewall", "tailscale", "device-admin")

    /** Groups that gate write tools; a write tool also needs "write". */
    val WRITE_GROUPS = setOf("files", "shell", "git", "services", "network", "device", "cluster",
        "firewall", "tailscale", "device-admin", "telemetry")

    val ALL_SCOPES = setOf("read", "write") + WRITE_GROUPS

    /** Normalizes a requested scope list: unknown scopes are dropped, "read" is always required. */
    fun normalizeScopes(arr: JSONArray?): List<String>? {
        if (arr == null) return null
        val out = (0 until arr.length()).map { arr.optString(it) }.filter { it in SCOPES }.toSet()
        if ("read" !in out) return null
        return (out + "read").toList().sorted()
    }

    /**
     * Whether [tool] may run for a token with [scopes] (and optional fixed [project]).
     * Read-only tools need "read"; changing tools need "write" plus their group's scope.
     */
    fun toolAllowed(tool: Tool, scopes: Set<String>, project: String?): Boolean {
        if (project != null && tool.name !in PROJECT_TOOLS) return false
        if (!tool.write) return "read" in scopes
        if ("write" !in scopes) return false
        return tool.group !in WRITE_GROUPS || tool.group in scopes
    }

    /** The missing scope name for a refused tool, so errors can say exactly what is needed. */
    fun missingScope(tool: Tool, scopes: Set<String>): String =
        if (!tool.write) "read" else if ("write" !in scopes) "write" else tool.group

    fun tokenHash(token: String): String = "sha256:" + MessageDigest.getInstance("SHA-256")
        .digest(token.toByteArray()).joinToString("") { "%02x".format(it) }

    /** The scoped token matching [given], or null. Compared in constant time per entry. */
    fun scopedMatch(given: String?, tokens: List<ScopedToken>, now: Long = System.currentTimeMillis()): ScopedToken? {
        if (given.isNullOrEmpty()) return null
        val hash = tokenHash(given).toByteArray()
        var found: ScopedToken? = null
        for (t in tokens) if (MessageDigest.isEqual(hash, t.hash.toByteArray())) found = t
        // An expired token never authenticates; it stays listed so the dashboard can revoke it.
        return found?.takeIf { !it.expired(now) }
    }

    /** Tools a project token may use. Everything else stays with the dashboard's main token. */
    val PROJECT_TOOLS = setOf("list_project_files", "read_project_file", "write_project_file",
        "apply_patch", "search_project", "run_command", "git")

    /**
     * The MCP address over Tailscale, from the node's real DNS name. Serve and Funnel
     * publish the dashboard on HTTPS 443; with Serve off the direct HTTP port works.
     */
    fun tailscaleUrl(dnsName: String, serve: String, port: Int): String? {
        val dns = dnsName.trim().trimEnd('.')
        if (dns.isEmpty()) return null
        return if (serve == "off") "http://$dns:$port/mcp" else "https://$dns/mcp"
    }

    /**
     * One tool. [write] marks mutating tools; [group] is the scope a scoped token needs in
     * addition to "write" (see [WRITE_GROUPS]); read-only tools only need "read".
     */
    class Tool(val name: String, val title: String, val description: String, val schema: JSONObject,
               val write: Boolean = false, val group: String = "status") {
        fun json(): JSONObject = JSONObject().put("name", name).put("title", title).put("description", description)
            .put("inputSchema", schema)
            .put("annotations", JSONObject().put("title", title).put("readOnlyHint", !write)
                .put("destructiveHint", write).put("openWorldHint", false))

        /**
         * The same tool for a token fixed to [project]: the project argument is removed from
         * the schema, because the caller cannot choose another one.
         */
        fun limitedTo(project: String): Tool {
            val copy = JSONObject(schema.toString())
            copy.optJSONObject("properties")?.remove("project")
            val required = copy.optJSONArray("required") ?: JSONArray()
            val kept = JSONArray()
            for (i in 0 until required.length()) {
                val name = required.optString(i)
                if (name != "project") kept.put(name)
            }
            copy.put("required", kept)
            return Tool(name, title, "$description The project is fixed to \"$project\" by this token.",
                copy, write, group)
        }
    }

    /** A tool failure the model should see, as opposed to a protocol error. */
    class ToolError(message: String) : Exception(message)

    private fun schema(vararg props: Pair<String, JSONObject>, required: List<String> = emptyList()) = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
        .put("required", JSONArray(required))
        .put("additionalProperties", false)

    private fun string(description: String, pattern: String? = null, maxLength: Int = 256,
                       enumValues: List<String>? = null, default: String? = null) = JSONObject()
        .put("type", "string").put("description", description).put("maxLength", maxLength)
        .apply {
            pattern?.let { put("pattern", it) }
            enumValues?.let { put("enum", JSONArray(it)) }
            default?.let { put("default", it) }
        }

    private fun integer(description: String, min: Int, max: Int, default: Int) = JSONObject()
        .put("type", "integer").put("description", description).put("minimum", min).put("maximum", max).put("default", default)

    private fun bool(description: String, default: Boolean) = JSONObject()
        .put("type", "boolean").put("description", description).put("default", default)

    private const val NAME = "^[A-Za-z0-9._-]{1,64}$"

    // --- adb_shell caps -------------------------------------------------------------------
    //
    // The tool is tighter than both layers below it: run_command's schema caps (command
    // at most 4096 characters) and LocalAdbBridge's own ceilings (shell output at most
    // 1 MiB, socket timeout at most 120 s, 20 s default). Mcp.adb_shell clamps through
    // these so the pure decisions are unit-testable without Android (McpCoreTest).
    const val ADB_SHELL_MAX_COMMAND = 4096
    const val ADB_SHELL_DEFAULT_TIMEOUT_MS = 20_000L
    const val ADB_SHELL_MAX_TIMEOUT_MS = 120_000L
    const val ADB_SHELL_MAX_OUTPUT_CHARS = 64 * 1024

    /** The timeout the adb_shell tool actually runs with: the caller's, clamped to the cap. */
    fun adbShellTimeoutMs(requestedMs: Long): Long =
        requestedMs.coerceIn(1L, ADB_SHELL_MAX_TIMEOUT_MS)

    /** Why [command] cannot run, or null when it fits the caps (the schema cannot forbid blank). */
    fun adbShellCommandError(command: String?): String? {
        if (command.isNullOrBlank()) return "command must not be blank"
        if (command.length > ADB_SHELL_MAX_COMMAND) return "command is too long (max $ADB_SHELL_MAX_COMMAND characters)"
        return null
    }

    /**
     * The honest adb_shell result payload: [ok] is the bridge result's own ok (today the
     * local-ADB bridge never reports ok — its shell-v1 stream carries no exit status, so
     * exit is -1, "unknown"), [exitKnown] is derived from [exit] rather than hardcoded so
     * it turns true the moment real exit codes land, and [output] is clamped far below
     * the bridge's 1 MiB ceiling with a truncation marker.
     */
    fun adbShellResult(ok: Boolean, exit: Int, output: String): JSONObject {
        val truncated = output.length > ADB_SHELL_MAX_OUTPUT_CHARS
        return JSONObject()
            .put("ok", ok)
            .put("exitKnown", exit >= 0)
            .put("exit", exit)
            .put("output", if (truncated) output.take(ADB_SHELL_MAX_OUTPUT_CHARS) +
                "\n[output truncated at $ADB_SHELL_MAX_OUTPUT_CHARS characters]" else output)
            .put("truncated", truncated)
    }

    val TOOLS = listOf(
        Tool("get_status", "Phone status", "Battery, temperature, memory, storage, CPU load, uptime and addresses of the Phone Server phone.", schema()),
        Tool("list_services", "List services", "Every service the supervisor runs, with its state and restart count.", schema()),
        Tool("get_service_logs", "Service logs", "The last lines a service wrote.", schema(
            "name" to string("Service name, from list_services", NAME, 64),
            "lines" to integer("How many lines", 1, 200, 50),
            required = listOf("name"))),
        Tool("restart_service", "Restart service", "Restarts one running service.", schema(
            "name" to string("Service name, from list_services", NAME, 64), required = listOf("name")), write = true, group = "services"),
        Tool("list_modules", "List modules", "Built-in modules and catalog apps: installed, enabled and their state.", schema()),
        Tool("list_deployments", "List deployments", "Git deployments with their state, branch and last commit.", schema()),
        Tool("redeploy", "Redeploy", "Pulls and rebuilds one deployment.", schema(
            "id" to string("Deployment id, from list_deployments", "^[a-z0-9-]{1,64}$", 64), required = listOf("id")), write = true, group = "services"),
        Tool("list_files", "List files", "Lists a folder in one of the file browser's locations. Without root, lists the locations.", schema(
            "root" to string("Location id, from list_files without arguments", "^[a-z0-9]{1,40}$", 40),
            "path" to string("Folder inside the location, like \"www\"; empty for its top", maxLength = 1024))),
        Tool("read_text_file", "Read text file", "Reads the start of a text file in one of the file browser's locations.", schema(
            "root" to string("Location id, from list_files", "^[a-z0-9]{1,40}$", 40),
            "path" to string("File inside the location", maxLength = 1024),
            "maxBytes" to integer("Most bytes to return", 1, 262144, 65536),
            required = listOf("root", "path"))),
        Tool("wake_on_lan", "Wake on LAN", "Wakes a saved Wake on LAN device by its name or id.", schema(
            "device" to string("Device name or id, as saved in Wake on LAN", maxLength = 64), required = listOf("device")), write = true, group = "device"),
        Tool("network_info", "Network info", "The phone's network interfaces and addresses, and how the dashboard is reachable (Tailscale, Cloudflare Tunnel).", schema()),
        Tool("list_updates", "List updates", "Whether a newer Phone Server build is available, and which installed modules have updates.", schema()),
        Tool("get_diagnostics", "Diagnostics", "Checks the installed native binaries (is tailscaled patched?) and the exact command/env the supervisor uses. For debugging.", schema()),
        Tool("get_settings", "Settings", "The saved dashboard settings: ports, autostart, language and the update preferences.", schema()),
        Tool("get_jobs", "Jobs", "The job running now (install, update, deploy): title, progress and recent lines.", schema()),
        Tool("get_audit_log", "MCP audit log", "The last tools called through MCP and their outcome, for security review.", schema(
            "limit" to integer("How many entries", 1, 1000, 50))),
        Tool("verify_audit_log", "Verify audit log", "Recomputes the audit log's hash chain and reports whether it is intact, with the first broken entry id if not.", schema()),
        Tool("telemetry_report", "Report telemetry", "Send one metadata-only bottleneck report (schema v1: task type, durations, error code/signature, queue depths, version, per-tool sequence) to the central aggregator. No file contents or secrets; unknown fields are rejected.", schema(
            "v" to integer("Schema version (1)", 1, 1, 1),
            "toolId" to string("Reporting tool id", "^[A-Za-z0-9._-]{1,64}$", 64),
            "projectId" to string("Project id", "^[A-Za-z0-9._-]{1,64}$", 64),
            "sessionId" to string("Session id", null, 64),
            "taskType" to string("Task type (fixed enumeration)", "^(build|test|deploy|runtime|sync|other)$", 32),
            "startedAt" to string("ISO-8601 start time", null, 32),
            "durationMs" to integer("Duration milliseconds", 0, 86400000, 0),
            "outcome" to string("ok, fail or timeout", "^(ok|fail|timeout)$", 16),
            "errorCode" to string("Error code slug", "^[A-Za-z0-9._-]{1,64}$", 64),
            "errorSignature" to string("Normalized error signature, no payloads", null, 128),
            "queueDepth" to integer("Queue depth at report time", 0, 1000000, 0),
            "version" to string("Tool version", null, 32),
            "seq" to integer("Per-tool monotonic sequence", 0, 2000000000, 0),
            required = listOf("v", "toolId", "taskType", "startedAt", "durationMs", "outcome", "seq")), write = true, group = "telemetry"),
        Tool("module_action", "Module action", "Installs, updates or removes a catalog module, or starts/stops a module (idempotent, audited). Installs and updates run as a job, one at a time.", schema(
            "id" to string("Module id, from list_modules", "^[a-z0-9-]{1,64}$", 64),
            "action" to string("install, update, remove, start or stop", "^(install|update|remove|start|stop)$", 16),
            required = listOf("id", "action")), write = true, group = "services"),
        Tool("opencode_status", "OpenCode status", "OpenCode agent-module lifecycle: stopped/starting/running/failed plus reason, configured providers and default model.", schema()),
        Tool("opencode_catalog", "OpenCode catalog", "OpenCode provider specs and which ones have a key configured (keys themselves are never returned).", schema()),
        Tool("opencode_start", "Start OpenCode", "Starts the OpenCode agent module (idempotent, audited). Needs a configured provider key first.", schema(), write = true, group = "services"),
        Tool("opencode_stop", "Stop OpenCode", "Stops the OpenCode agent module (idempotent, audited).", schema(), write = true, group = "services"),
        Tool("restart_server", "Restart the server", "Restarts the daemon supervisor and every service. The dashboard and this MCP connection stay up.", schema(), write = true, group = "services"),
        Tool("encrypted_dns", "Encrypted DNS (AdGuard)", "AdGuard Home over HTTPS with DNS-over-HTTPS and DNS-over-TLS, using the phone's Tailscale certificate: status, enable or disable.", schema(
            "action" to string("status, enable or disable", "^(status|enable|disable)$", 16),
            required = listOf("action")), write = true, group = "network"),
        Tool("set_settings", "Change settings", "Updates dashboard settings: start on boot, the SSH port or the app DNS servers. Omitted fields are left unchanged.", schema(
            "autostart" to bool("Start the server when the phone boots", false),
            "sshPort" to integer("SSH port (1024-65535)", 1024, 65535, 8022),
            "appsDns" to string("Comma-separated DNS servers for app installs, or empty for automatic", maxLength = 128)), write = true, group = "services"),
        Tool("rag_status", "RAG index status", "Local RAG index capability (FTS5/FTS4/LIKE), document/chunk counts and embedding availability (no cloud).", schema()),
        Tool("rag_sources", "RAG sources", "Indexed local RAG documents with id, title, path, chunks and status.", schema()),
        Tool("rag_query", "Query local RAG index", "Searches the on-phone RAG index and returns citations/snippets; says insufficientEvidence when no local source matches. No cloud or LLM calls.", schema(
            "query" to string("Question or search terms", maxLength = 500),
            "topK" to integer("Maximum citations", 1, 20, 5), required = listOf("query"))),
        Tool("rag_ingest", "Index local text", "Adds or replaces one explicitly confirmed local text document in the on-phone RAG index (redacted, chunked). No files are read from disk and no cloud is called.", schema(
            "title" to string("Document title", maxLength = 200),
            "path" to string("Source path label (metadata only)", maxLength = 1024),
            "text" to string("Document text to index", maxLength = 2000000),
            "confirm" to JSONObject().put("type", "boolean").put("description", "Must be true to index"),
            required = listOf("title", "path", "text", "confirm")), write = true, group = "files"),
        Tool("rag_delete", "Delete RAG document", "Deletes one indexed RAG document and its chunks after explicit confirmation.", schema(
            "docId" to string("Document id from rag_sources", maxLength = 64),
            "confirm" to JSONObject().put("type", "boolean").put("description", "Must be true to delete"),
            required = listOf("docId", "confirm")), write = true, group = "files"),
        // --- Voice Gateway (TinyASR / VOICEAI) ---
        Tool("voice_transcribe", "Transcribe audio (TinyASR)", "Transcribes base64-encoded WAV/PCM 16kHz mono audio using a local TinyASR model. Requires model installed.", schema(
            "audioBase64" to string("Base64 encoded WAV/PCM 16kHz mono audio", maxLength = 10_000_000),
            "language" to string("Language code: ar, en, fr", enumValues = listOf("ar", "en", "fr"), default = "en"),
            "model" to string("Installed TinyASR model id (e.g., tinyasr-ar)"),
            required = listOf("audioBase64", "model")), write = true, group = "services"),
        Tool("voice_gateway_status", "Voice Gateway status", "Returns hardware profile, job queue, installed models, and resource limits for the Voice AI Gateway.", schema()),
        Tool("voice_models", "List TinyASR models", "Returns available TinyASR packs with install status, SHA-256, sizes, and license info.", schema()),
        Tool("ai_governor_status", "AI resource governor", "Returns the on-device AI resource governor settings, live telemetry, whether the local model may start right now and the enforcement numbers.", schema()),
        Tool("ai_governor_configure", "Configure AI resource governor", "Updates the on-device AI resource governor: master toggle, CPU/RAM/token limits, battery profile and optional per-model overrides. Fields not sent keep their value.", schema(
            "enabled" to bool("Master toggle: false keeps the local model stopped", true),
            "cpuPercentLimit" to integer("CPU share for the local model, 10–100 %", 10, 100, 80),
            "ramLimitMb" to integer("Memory ceiling for the local model, 256–8192 MB", 256, 8192, 2048),
            "maxConcurrentTokens" to integer("Token budget per request, 256–8192", 256, 8192, 2048),
            "batteryProfile" to string("performance, balanced, power_save or offline_only", "^(performance|balanced|power_save|offline_only)$", 16),
            "perModelLimits" to JSONObject().put("type", "object").put("description", "Per-model overrides keyed by model id: {cpuPercentLimit?, ramLimitMb?, maxConcurrentTokens?, allowedBatteryProfiles?}")), write = true, group = "services"),
        Tool("ha_status", "High availability", "Which cluster node currently runs each highly-available app, and who is the leader.", schema()),
        Tool("cluster_status", "Cluster status", "Every cluster member probed live like the dashboard cluster page: online state, candidate addresses, last-seen age and last connection error per member.", schema()),
        Tool("set_ha", "Set high availability", "Marks an app highly-available (run on one cluster node, fail over to the next) or not.", schema(
            "id" to string("Module id, from list_modules", "^[a-z0-9-]{1,64}$", 64),
            "on" to bool("True to make it highly available", true),
            required = listOf("id")), write = true, group = "cluster"),
        Tool("set_ha_single_active", "Single-active failover", "When on, follower phones stop their copy of every highly-available app so only the leader serves it. When off, a follower keeps running and is only promoted after the leader drops.", schema(
            "on" to bool("True to stop the followers' copies", true),
            required = listOf("on")), write = true, group = "cluster"),
        Tool("power_status", "Power profiles", "The active power profile, battery, Shizuku state and which privileged parts still need Shizuku.", schema()),
        Tool("set_power_profile", "Set power profile", "Switches between extreme (ultimate), balanced, saver and max power profiles. Applies what it can and reports the rest.", schema(
            "profile" to string("extreme, balanced, saver or max", "^(extreme|balanced|saver|max)$", 16),
            required = listOf("profile")), write = true, group = "device"),
        Tool("app_usage", "App battery use", "Apps used in the last 24 hours with screen time, so an agent can find battery hogs. Empty until Usage access is allowed.", schema()),
        Tool("app_control", "Control an app", "Force-stops an app, changes its Android standby bucket, or opens its app-info screen on the phone. Needs Shizuku for stop/bucket.", schema(
            "package" to string("Android package name, from app_usage", "^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$", 255),
            "action" to string("stop, active, working_set, frequent, rare, restricted or open", "^(stop|active|working_set|frequent|rare|restricted|open)$", 16),
            required = listOf("package", "action")), write = true, group = "device"),
        Tool("shizuku_status", "Shizuku status", "Whether Shizuku is installed, running and granted, and whether Phone Server can use shell-level control.", schema()),
        Tool("shizuku_grant", "Grant Shizuku", "Asks the Shizuku app on the phone to show its permission dialog for Phone Server.", schema(), write = true, group = "device"),
        Tool("install_apk", "Install APK via Shizuku", "Installs an APK already in shared storage through Shizuku (the on-device silent path). mode=replace installs or updates in place (keeps app data); mode=fresh uninstalls the APK's package first, then installs. The package is read from the APK itself for fresh. Needs Shizuku granted; a successful install restarts Phone Server if the APK is Phone Server itself.", schema(
            "path" to string("Absolute APK path in shared storage, e.g. /sdcard/Download/app.apk", maxLength = 512),
            "mode" to string("replace or fresh", "^(replace|fresh)$", 16),
            required = listOf("path")), write = true, group = "shell"),
        Tool("shizuku_shell", "Shizuku shell (allowlisted)", "Runs one allowlisted shell command as the Shizuku user: pm install/uninstall/path/list, am start/force-stop, logcat -d with a tag/level filter or -t lines, dumpsys package/activity, uiautomator dump, screencap -p. Everything else is refused before anything runs; refusals and runs are audit-logged. Output is capped at 64 KiB.", schema(
            "command" to string("The single allowlisted command line", maxLength = ShizukuShellCore.MAX_COMMAND_CHARS),
            "timeoutMs" to integer("Timeout in milliseconds", 1, 120_000, 20_000),
            required = listOf("command")), write = true, group = "shell"),
        Tool("adb_shell", "ADB shell", "Runs one shell command on this phone over the paired local ADB connection, as the shell user. Local ADB must be enabled and paired on the phone itself (default off); until then it reports ready:false and runs nothing. Local ADB carries no exit status today, so the result is always ok:false with exitKnown:false — the output is still returned. Output is capped at 64 KiB.", schema(
            "command" to string("Shell command line to run as the shell user", maxLength = ADB_SHELL_MAX_COMMAND),
            "timeoutMs" to integer("Timeout in milliseconds", 1, 120_000, 20_000),
            required = listOf("command")), write = true, group = "shell"),
        Tool("device_admin", "Device administrator", "Status of the optional Android device administrator, or lock the phone, reset its lock-screen password, or erase it. Erasing needs confirm=ERASE.", schema(
            "action" to string("status, lock, password or wipe", "^(status|lock|password|wipe)$", 16),
            "password" to string("New lock-screen password, for action=password", maxLength = 64),
            "confirm" to string("Type ERASE to confirm action=wipe", maxLength = 8),
            required = listOf("action")), write = true, group = "device"),
        Tool("backup_status", "Backup status", "Whether a full backup is running or ready, with its real percentage and size.", schema()),
        Tool("backup_make", "Make full backup", "Builds a full one-file backup in the background; poll backup_status for progress, then save it from the dashboard.", schema(), write = true, group = "services"),
        Tool("set_update_prefs", "Change update preferences", "Updates how Phone Server checks and installs its own updates. Omitted fields are left unchanged.", schema(
            "channel" to string("stable or beta", "^(stable|beta)?$", 16),
            "checkEveryHours" to integer("Hours between checks", 1, 168, 12),
            "notify" to bool("Notify when an update is available", true),
            "autoDownload" to bool("Download it automatically", false),
            "autoInstall" to bool("Install it automatically", false),
            "checkOnStart" to bool("Check when the server starts", true),
            "checkOnWifi" to bool("Check when joining Wi-Fi", true),
            "wifiOnly" to bool("Only download on Wi-Fi", true),
            "keepApk" to bool("Keep the downloaded APK", true),
            "sound" to bool("Play a sound for update notifications", true)), write = true, group = "services"),
        Tool("get_config", "Get configuration", "Returns the full Phone Server configuration as a flat key-value map. Omit sensitive values.", schema(
            "section" to string("Config section to retrieve (dashboard, updates, network, ha, modules, deployments, shizuku, backup, security, notification, omniroute, autoUpdate, custom, or all)", "^(dashboard|updates|network|ha|modules|deployments|shizuku|backup|security|notification|omniroute|autoUpdate|custom|all)$", 24),
            required = listOf("section")), write = false),
        Tool("set_config", "Set configuration", "Updates Phone Server settings. Only the provided fields are changed. Supports dashboard, updates, network, HA, modules and deployments settings.", schema(
            "section" to string("Config section to update (dashboard, updates, network, ha, modules, deployments, shizuku, backup, security, notification, omniroute, autoUpdate)", "^(dashboard|updates|network|ha|modules|deployments|shizuku|backup|security|notification|omniroute|autoUpdate)$", 24),
            "values" to JSONObject().put("type", "object").put("description", "Key-value pairs to update in the section").put("additionalProperties", true),
            required = listOf("section", "values")), write = true, group = "services"),
        Tool("ha_analyze", "Analyze HA cluster", "Analyzes the HA cluster health: member status, quorum, app placement, failover readiness, and replication status. Returns a detailed report with recommendations.", schema(), write = false),
        Tool("ha_recommend", "Recommend HA actions", "Recommends HA actions based on cluster state: optimal app placement, failover policy, witness configuration, and replication settings.", schema(
            "focus" to string("Focus area: placement, failover, witness, replication, or all", "^(placement|failover|witness|replication|all)$", 16),
            required = listOf("focus")), write = false),

        // --- developer workspace: MCP clients build projects here -------------
        Tool("list_projects", "List projects", "Folders in the developer workspace (the managed folder, plus the shared folder if set in Settings).", schema()),
        Tool("list_project_files", "List project files", "Lists a folder inside one project.", schema(
            "project" to string("Project name, from list_projects", "^[A-Za-z0-9._-]{1,64}$", 64),
            "path" to string("Folder inside the project; empty for its root", maxLength = 1024),
            required = listOf("project"))),
        Tool("read_project_file", "Read project file", "Reads a slice of a text file in a project.", schema(
            "project" to string("Project name", "^[A-Za-z0-9._-]{1,64}$", 64),
            "path" to string("File inside the project", maxLength = 1024),
            "offset" to integer("Byte offset to start at", 0, 2_000_000_000, 0),
            "maxBytes" to integer("Most bytes to return", 1, 262144, 65536),
            required = listOf("project", "path"))),
        Tool("write_project_file", "Write project file", "Creates or replaces a file in a project (or appends to it).", schema(
            "project" to string("Project name", "^[A-Za-z0-9._-]{1,64}$", 64),
            "path" to string("File inside the project", maxLength = 1024),
            "content" to string("Full file content", maxLength = 1_000_000),
            "append" to bool("Append instead of replacing", false),
            required = listOf("project", "path", "content")), write = true, group = "files"),
        Tool("apply_patch", "Patch project file", "Replaces one exact occurrence of oldText with newText in a file.", schema(
            "project" to string("Project name", "^[A-Za-z0-9._-]{1,64}$", 64),
            "path" to string("File inside the project", maxLength = 1024),
            "oldText" to string("Exact text to replace", maxLength = 500_000),
            "newText" to string("Replacement text", maxLength = 500_000),
            required = listOf("project", "path", "oldText", "newText")), write = true, group = "files"),
        Tool("search_project", "Search project", "Regex search across a project's text files (skips .git, node_modules, build).", schema(
            "project" to string("Project name", "^[A-Za-z0-9._-]{1,64}$", 64),
            "query" to string("Regular expression or text", maxLength = 256),
            "maxResults" to integer("Most matches to return", 1, 1000, 100),
            required = listOf("project", "query"))),
        Tool("run_command", "Run a command", "Runs a shell command in a project inside Alpine (needs a toolchain module for builds). The project defaults to scratch.", schema(
            "project" to string("Project name, from list_projects; defaults to scratch", "^[A-Za-z0-9._-]{1,64}$", 64),
            "command" to string("Command line", maxLength = 4096),
            "timeoutSec" to integer("Timeout in seconds", 1, 1800, 120),
            "timeout" to integer("Alias of timeoutSec, for clients that use this name", 1, 1800, 120),
            required = listOf("command")), write = true, group = "shell"),
        Tool("git", "Git", "Runs a git action in a project: status, diff, log, add, commit, checkout, push, pull…", schema(
            "project" to string("Project name", "^[A-Za-z0-9._-]{1,64}$", 64),
            "action" to string("status, diff, log, add, commit, checkout, branch, switch, push, pull, fetch, init, show, rev-parse or stash", maxLength = 24),
            "args" to string("Extra arguments (quoted for you)", maxLength = 1024),
            required = listOf("project", "action")), write = true, group = "git"),
    )

    /** Tools a client may see and call. [project] limits them to one project's developer tools. */
    fun tools(allowWrite: Boolean, project: String? = null, disabled: Set<String> = emptySet()) =
        toolsFor(if (allowWrite) ALL_SCOPES else setOf("read"), project, disabled)

    /** The tools a scoped token may see and call, enforced the same way at run time. */
    fun toolsFor(scopes: Set<String>, project: String? = null, disabled: Set<String> = emptySet()) = TOOLS
        .filter { toolAllowed(it, scopes, project) && it.name !in disabled }
        .map { if (project == null) it else it.limitedTo(project) }

    /**
     * True when [times] already holds [limit] requests inside the window ending at [now].
     * MCP calls the helper once per request with the timestamps kept for that client.
     */
    fun overLimit(times: List<Long>, now: Long, limit: Int, windowMs: Long = 60_000): Boolean {
        if (limit <= 0) return false
        return times.count { it > now - windowMs } >= limit
    }

    /** Tool definitions in OpenAI's function-calling format, for the agent. */
    fun openAiTools(tools: List<Tool>) = JSONArray().apply {
        tools.forEach { t ->
            put(JSONObject().put("type", "function").put("function", JSONObject()
                .put("name", t.name).put("description", t.description + if (t.write) " Needs the user's approval." else "")
                .put("parameters", t.schema)))
        }
    }

    /**
     * Checks [args] against the subset of JSON Schema the tools use: object, required,
     * additionalProperties, string/integer/number/boolean, pattern, lengths, ranges and enum.
     * Returns an error message, or null when they fit.
     */
    fun validate(schema: JSONObject, args: JSONObject): String? {
        val props = schema.optJSONObject("properties") ?: JSONObject()
        val required = schema.optJSONArray("required") ?: JSONArray()
        for (i in 0 until required.length()) if (!args.has(required.getString(i)) || args.isNull(required.getString(i))) {
            return "Missing argument: ${required.getString(i)}"
        }
        for (key in args.keys()) {
            val p = props.optJSONObject(key)
            if (p == null) {
                if (schema.optBoolean("additionalProperties", true)) continue
                return "Unknown argument: $key"
            }
            val v = args.get(key)
            when (p.optString("type")) {
                "string" -> {
                    if (v !is String) return "$key must be a string"
                    if (p.has("maxLength") && v.length > p.getInt("maxLength")) return "$key is too long"
                    if (p.has("minLength") && v.length < p.getInt("minLength")) return "$key is too short"
                    if (p.has("pattern") && !Regex(p.getString("pattern")).containsMatchIn(v)) return "$key has an invalid format"
                }
                "integer", "number" -> {
                    val n = (v as? Number)?.toDouble() ?: return "$key must be a number"
                    if (p.optString("type") == "integer" && (n % 1.0 != 0.0 || n.isInfinite())) return "$key must be a whole number"
                    if (p.has("minimum") && n < p.getDouble("minimum")) return "$key must be at least ${p.get("minimum")}"
                    if (p.has("maximum") && n > p.getDouble("maximum")) return "$key must be at most ${p.get("maximum")}"
                }
                "boolean" -> if (v !is Boolean) return "$key must be true or false"
            }
            p.optJSONArray("enum")?.let { e -> if ((0 until e.length()).none { e.get(it) == v }) return "$key must be one of $e" }
        }
        return null
    }

    /** Arguments for the audit log: short, with long strings cut. */
    fun summarize(args: JSONObject): String {
        val o = JSONObject()
        for (k in args.keys()) {
            val v = args.get(k)
            o.put(k, if (v is String && v.length > 80) v.take(80) + "…" else if (v is JSONObject || v is JSONArray) "…" else v)
        }
        return o.toString().let { if (it.length > 300) it.take(300) + "…" else it }
    }

    const val AGENT_ROUNDS = 5
    private const val TOOL_OUTPUT = 6000

    /**
     * The agent loop: asks the model ([complete] takes the messages and returns a chat
     * completion) and runs the tools it calls, up to [rounds] times. Read-only tools run at
     * once through [execute]; write tools go to [queue], which returns the pending action's id,
     * and the model is told they wait for the user. Returns {reply, toolCalls}.
     */
    fun agent(
        messages: JSONArray,
        tools: List<Tool>,
        complete: (JSONArray) -> JSONObject,
        execute: (Tool, JSONObject) -> String,
        queue: (Tool, JSONObject) -> String,
        rounds: Int = AGENT_ROUNDS,
    ): JSONObject {
        val calls = JSONArray()
        var reply: String? = null
        for (round in 0 until rounds) {
            val message = complete(messages).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                ?: throw IllegalStateException("The model sent no answer")
            val content = message.opt("content") as? String
            val requested = message.optJSONArray("tool_calls")
            if (requested == null || requested.length() == 0) { reply = content?.trim().orEmpty(); break }
            messages.put(JSONObject().put("role", "assistant").put("content", content ?: JSONObject.NULL).put("tool_calls", requested))
            for (i in 0 until requested.length()) {
                val c = requested.optJSONObject(i) ?: continue
                val id = c.optString("id").ifEmpty { "call_${round}_$i" }.also { c.put("id", it) }
                val fn = c.optJSONObject("function") ?: JSONObject()
                val name = fn.optString("name")
                val record = JSONObject().put("name", name)
                val args = try {
                    when (val raw = fn.opt("arguments")) { is JSONObject -> raw; is String -> JSONObject(raw.ifBlank { "{}" }); else -> JSONObject() }
                } catch (_: JSONException) { null }
                val output = if (args == null) "Error: the arguments aren't valid JSON".also { record.put("error", it) } else try {
                    record.put("args", args)
                    val tool = tools.firstOrNull { it.name == name } ?: throw ToolError("There is no tool called $name")
                    validate(tool.schema, args)?.let { throw ToolError(it) }
                    if (tool.write) {
                        val pending = queue(tool, args)
                        record.put("pending", true).put("id", pending)
                        "Not run yet: this action waits for the user's approval in the dashboard (action $pending). Tell the user."
                    } else execute(tool, args).also { record.put("result", it.take(TOOL_OUTPUT)) }
                } catch (e: Exception) {
                    "Error: ${e.message ?: e.javaClass.simpleName}".also { record.put("error", it) }
                }
                calls.put(record)
                messages.put(JSONObject().put("role", "tool").put("tool_call_id", id).put("content", output.take(TOOL_OUTPUT)))
            }
        }
        return JSONObject().put("reply", reply ?: "I stopped after $rounds rounds of tool calls; ask again to continue.").put("toolCalls", calls)
    }

    fun error(id: Any?, code: Int, message: String): JSONObject = JSONObject().put("jsonrpc", "2.0")
        .put("id", id ?: JSONObject.NULL).put("error", JSONObject().put("code", code).put("message", message))

    private fun result(id: Any, result: JSONObject): JSONObject = JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result)

    fun textResult(text: String, isError: Boolean) = JSONObject()
        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text))).put("isError", isError)

    /**
     * Answers JSON-RPC messages. [run] executes a tool whose arguments already passed the
     * schema; it throws [ToolError] (or anything else) when the tool fails.
     */
    class Server(
        private val serverVersion: String,
        private val tools: () -> List<Tool>,
        private val run: (Tool, JSONObject) -> String,
        /** Called for a call refused before running (unknown tool, bad arguments), for the audit log. */
        private val rejected: (String, JSONObject, String) -> Unit = { _, _, _ -> },
        /** MCP resources: read-only context (repo tree, README, service catalog) clients fetch directly. */
        private val resources: () -> JSONArray = { JSONArray() },
        private val readResource: (String) -> JSONObject? = { null },
        /** MCP prompts: reusable templates a client offers the user. */
        private val prompts: () -> JSONArray = { JSONArray() },
        private val getPrompt: (String, JSONObject) -> JSONObject? = { _, _ -> null },
    ) {
        /** A POST body: one message or a batch. Returns the reply, or null when none is due (HTTP 202). */
        fun handle(body: String): String? {
            val parsed = try {
                val t = body.trim()
                if (t.startsWith("[")) JSONArray(t) else JSONObject(t)
            } catch (_: JSONException) {
                return error(null, PARSE_ERROR, "Parse error").toString()
            }
            if (parsed is JSONArray) {
                if (parsed.length() == 0) return error(null, INVALID_REQUEST, "Empty batch").toString()
                val replies = JSONArray()
                for (i in 0 until parsed.length()) message(parsed.get(i))?.let(replies::put)
                return if (replies.length() == 0) null else replies.toString()
            }
            return message(parsed)?.toString()
        }

        /** One message; null for notifications and for responses the client sends us. */
        fun message(m: Any?): JSONObject? {
            if (m !is JSONObject || m.optString("jsonrpc") != "2.0") return error(idOf(m), INVALID_REQUEST, "Invalid request")
            if (!m.has("method")) return if (m.has("result") || m.has("error")) null else error(idOf(m), INVALID_REQUEST, "Invalid request")
            val method = m.opt("method") as? String ?: return error(idOf(m), INVALID_REQUEST, "Invalid request")
            if (!m.has("id")) return null // a notification, such as notifications/initialized
            val id = idOf(m) ?: return error(null, INVALID_REQUEST, "The id must be a string or a number")
            val params = m.opt("params").let { if (it == null || it == JSONObject.NULL) JSONObject() else it as? JSONObject }
                ?: return error(id, INVALID_PARAMS, "params must be an object")
            return try {
                when (method) {
                    "initialize" -> result(id, JSONObject()
                        .put("protocolVersion", negotiate(params.opt("protocolVersion") as? String))
                        .put("capabilities", JSONObject()
                            .put("tools", JSONObject().put("listChanged", false))
                            .put("resources", JSONObject().put("listChanged", false).put("subscribe", false))
                            .put("prompts", JSONObject().put("listChanged", false)))
                        .put("serverInfo", JSONObject().put("name", "phone-server").put("title", "Phone Server").put("version", serverVersion))
                        .put("instructions", "Tools and resources to check on and manage a Phone Server home server, and to develop projects on it (files, search, run_command, git)."))
                    "ping" -> result(id, JSONObject())
                    "tools/list" -> result(id, JSONObject().put("tools", JSONArray().apply { tools().forEach { put(it.json()) } }))
                    "tools/call" -> call(id, params)
                    "resources/list" -> result(id, JSONObject().put("resources", resources()))
                    "resources/read" -> {
                        val uri = params.optString("uri")
                        val content = readResource(uri)
                        if (content == null) error(id, INVALID_PARAMS, "Unknown resource: $uri")
                        else result(id, JSONObject().put("contents", JSONArray().put(content)))
                    }
                    "prompts/list" -> result(id, JSONObject().put("prompts", prompts()))
                    "prompts/get" -> {
                        val name = params.optString("name")
                        val args = params.opt("arguments") as? JSONObject ?: JSONObject()
                        val prompt = getPrompt(name, args)
                        if (prompt == null) error(id, INVALID_PARAMS, "Unknown prompt: $name") else result(id, prompt)
                    }
                    else -> error(id, METHOD_NOT_FOUND, "Method not found: $method")
                }
            } catch (_: Exception) {
                error(id, INTERNAL_ERROR, "Internal error")
            }
        }

        private fun call(id: Any, params: JSONObject): JSONObject {
            val name = params.opt("name") as? String ?: return error(id, INVALID_PARAMS, "Missing tool name")
            val args = params.opt("arguments").let { if (it == null || it == JSONObject.NULL) JSONObject() else it as? JSONObject }
                ?: return error(id, INVALID_PARAMS, "arguments must be an object")
            val tool = tools().firstOrNull { it.name == name }
                ?: return error(id, INVALID_PARAMS, "Unknown tool: $name").also { rejected(name.take(64), args, "unknown tool") }
            validate(tool.schema, args)?.let {
                rejected(name, args, it)
                return result(id, textResult(it, true))
            }
            val out = try {
                textResult(run(tool, args), false)
            } catch (e: ToolError) {
                textResult(e.message ?: "Failed", true)
            } catch (e: Exception) {
                textResult("Failed: ${e.message ?: e.javaClass.simpleName}", true)
            }
            return result(id, out)
        }

        private fun idOf(m: Any?): Any? = (m as? JSONObject)?.opt("id")?.takeIf { it is String || it is Number }
    }

    // --- trusted gateway: certificate permission levels (see PhoneCa) -------------------------

    const val CERT_LEVEL_L0 = "L0"
    const val CERT_LEVEL_L1 = "L1"
    const val CERT_LEVEL_L2 = "L2"
    val CERT_LEVELS = listOf(CERT_LEVEL_L0, CERT_LEVEL_L1, CERT_LEVEL_L2)
    const val CERT_DEFAULT_VALIDITY_DAYS = 30
    const val CERT_MAX_VALIDITY_DAYS = 30

    /** The admin-chosen level for a new certificate; blank defaults to L0, unknown names are refused (null). */
    fun normalizeCertLevel(given: String?): String? {
        val v = given?.trim()?.uppercase().orEmpty()
        return if (v.isEmpty()) CERT_LEVEL_L0 else v.takeIf { it in CERT_LEVELS }
    }

    /**
     * The scopes a certificate level may ever hold, before intersection with the admin's
     * request and with the existing scope/disabled-tool matrix at call time: L0 analyze/read
     * only; L1 operate (restart/redeploy/module tools live in the "services" group); L2
     * restricted edit (settings/network/files/git edits) — never shell, device-admin,
     * cluster or tailnet administration.
     */
    fun certLevelScopes(level: String): Set<String> = when (level) {
        CERT_LEVEL_L1 -> setOf("read", "write", "services")
        CERT_LEVEL_L2 -> setOf("read", "write", "services", "network", "files", "git")
        else -> setOf("read")
    }

    /**
     * The scopes recorded phone-side for an issued certificate: the level ceiling intersected
     * with the admin-requested scopes (null request = the whole ceiling). Null when [level]
     * is unknown or the intersection would drop "read". Fixed at issuance by the phone admin;
     * nothing the client presents can widen it.
     */
    fun certScopesFor(level: String, requested: Collection<String>?): List<String>? {
        if (level !in CERT_LEVELS) return null
        val ceiling = certLevelScopes(level)
        val out = if (requested == null) ceiling else ceiling.intersect(requested.filter { it in SCOPES }.toSet())
        if ("read" !in out) return null
        return out.sorted()
    }

    /** Certificate validity in days, clamped to the short-lived bound (default 30, never more). */
    fun certValidityDays(requested: Int): Int =
        if (requested <= 0) CERT_DEFAULT_VALIDITY_DAYS else requested.coerceIn(1, CERT_MAX_VALIDITY_DAYS)

    /** The gateway outcome for one request; the DENY_* names are the audited refusal reasons. */
    enum class GatewayAuth {
        BEARER, CERT_OK, DENY_EXPIRED, DENY_REVOKED, DENY_WRONG_CA, DENY_MALFORMED,
        DENY_NOT_YET_VALID, DENY_UNKNOWN_CERT,
    }

    /**
     * The gateway decision for one request. [fingerprint] is the client-certificate fingerprint
     * the TLS layer proved for this connection (null on today's plain-HTTP dashboard port),
     * and [verdict] the named outcome for it ("OK", "EXPIRED", "REVOKED", "WRONG_CA",
     * "MALFORMED", "NOT_YET_VALID", "UNKNOWN"). Gateway off, or no certificate presented by
     * the transport, keeps the existing Bearer path unchanged — this slice has no mTLS
     * listener, so there is no CA profile to refuse a downgrade on yet. A certificate that
     * *was* presented is never downgraded to Bearer: any non-OK verdict is refused by name.
     */
    fun gatewayDecision(gatewayEnabled: Boolean, fingerprint: String?, verdict: String?): GatewayAuth {
        if (!gatewayEnabled || fingerprint.isNullOrEmpty()) return GatewayAuth.BEARER
        return when (verdict) {
            "OK" -> GatewayAuth.CERT_OK
            "EXPIRED" -> GatewayAuth.DENY_EXPIRED
            "REVOKED" -> GatewayAuth.DENY_REVOKED
            "WRONG_CA" -> GatewayAuth.DENY_WRONG_CA
            "NOT_YET_VALID" -> GatewayAuth.DENY_NOT_YET_VALID
            "MALFORMED" -> GatewayAuth.DENY_MALFORMED
            else -> GatewayAuth.DENY_UNKNOWN_CERT
        }
    }
}


