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

    /** Tokens issued before 1.0.34 said `hdm_`; the value is the same, only the prefix changed. */
    fun migrateToken(saved: String?): String? = saved?.replaceFirst(Regex("^hdm_"), "ps_")

    fun tokenMatches(given: String?, expected: String) =
        given != null && expected.isNotEmpty() && MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())

    /**
     * An access token for MCP clients. It can be limited to one project, to a set of tools, to a
     * read-only role, to a list of source addresses and to a lifetime. The token itself is shown
     * once; only this SHA-256 hash is stored. Usage counters are kept for the dashboard table.
     */
    data class ScopedToken(
        val label: String,
        val project: String,
        val hash: String,
        val created: Long,
        val expires: Long = 0,
        val ipAllow: String = "",
        val tools: String = "",
        val allowWrite: Boolean = true,
        val lastUsed: Long = 0,
        val uses: Long = 0,
        val revoked: Boolean = false,
    ) {
        /** The tools this token may use, or null for "the role decides". */
        fun toolSet(): Set<String>? = tools.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet().ifEmpty { null }

        fun json() = JSONObject().put("label", label).put("project", project)
            .put("hint", hash.removePrefix("sha256:").take(12)).put("created", created)
            .put("expires", expires).put("ipAllow", ipAllow).put("tools", tools)
            .put("allowWrite", allowWrite).put("lastUsed", lastUsed).put("uses", uses)
            .put("revoked", revoked).put("expired", expires > 0 && expires < System.currentTimeMillis())

        companion object {
            fun issue(label: String, project: String, token: String, created: Long,
                expires: Long = 0, ipAllow: String = "", tools: String = "", allowWrite: Boolean = true) =
                ScopedToken(label, project, tokenHash(token), created, expires, ipAllow, tools, allowWrite)
        }
    }

    fun tokenHash(token: String): String = "sha256:" + MessageDigest.getInstance("SHA-256")
        .digest(token.toByteArray()).joinToString("") { "%02x".format(it) }

    /** The scoped token matching [given], or null. Compared in constant time per entry. */
    fun scopedMatch(given: String?, tokens: List<ScopedToken>): ScopedToken? {
        if (given.isNullOrEmpty()) return null
        val hash = tokenHash(given).toByteArray()
        var found: ScopedToken? = null
        for (t in tokens) if (MessageDigest.isEqual(hash, t.hash.toByteArray())) found = t
        return found
    }

    /** Why [token] must be refused right now, or null when it may be used. */
    fun unusableReason(token: ScopedToken, clientIp: String?, now: Long = System.currentTimeMillis()): String? {
        if (token.revoked) return "revoked"
        if (token.expires > 0 && token.expires < now) return "expired"
        if (token.ipAllow.isNotBlank()) {
            val ip = clientIp?.let { FirewallCore.parseIp(it) } ?: return "not allowed from this address"
            val ranges = token.ipAllow.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                .mapNotNull { FirewallCore.parseCidr(it) }
            if (ranges.none { it.contains(ip) }) return "not allowed from this address"
        }
        return null
    }

    /** Whether [token] may call [tool] at all (its tool list and its write role). */
    fun toolAllowed(token: ScopedToken, tool: Tool): Boolean {
        if (!token.allowWrite && tool.write) return false
        val set = token.toolSet() ?: return true
        return tool.name in set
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

    class Tool(val name: String, val title: String, val description: String, val schema: JSONObject, val write: Boolean = false) {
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
                copy, write)
        }
    }

    /** A tool failure the model should see, as opposed to a protocol error. */
    class ToolError(message: String) : Exception(message)

    private fun schema(vararg props: Pair<String, JSONObject>, required: List<String> = emptyList()) = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
        .put("required", JSONArray(required))
        .put("additionalProperties", false)

    private fun string(description: String, pattern: String? = null, maxLength: Int = 256) = JSONObject()
        .put("type", "string").put("description", description).put("maxLength", maxLength)
        .apply { pattern?.let { put("pattern", it) } }

    private fun integer(description: String, min: Int, max: Int, default: Int) = JSONObject()
        .put("type", "integer").put("description", description).put("minimum", min).put("maximum", max).put("default", default)

    private fun bool(description: String, default: Boolean) = JSONObject()
        .put("type", "boolean").put("description", description).put("default", default)

    private const val NAME = "^[A-Za-z0-9._-]{1,64}$"

    val TOOLS = listOf(
        Tool("get_status", "Phone status", "Battery, temperature, memory, storage, CPU load, uptime and addresses of the Phone Server phone.", schema()),
        Tool("list_services", "List services", "Every service the supervisor runs, with its state and restart count.", schema()),
        Tool("get_service_logs", "Service logs", "The last lines a service wrote.", schema(
            "name" to string("Service name, from list_services", NAME, 64),
            "lines" to integer("How many lines", 1, 200, 50),
            required = listOf("name"))),
        Tool("restart_service", "Restart service", "Restarts one running service.", schema(
            "name" to string("Service name, from list_services", NAME, 64), required = listOf("name")), write = true),
        Tool("list_modules", "List modules", "Built-in modules and catalog apps: installed, enabled and their state.", schema()),
        Tool("list_deployments", "List deployments", "Git deployments with their state, branch and last commit.", schema()),
        Tool("redeploy", "Redeploy", "Pulls and rebuilds one deployment.", schema(
            "id" to string("Deployment id, from list_deployments", "^[a-z0-9-]{1,64}$", 64), required = listOf("id")), write = true),
        Tool("list_files", "List files", "Lists a folder in one of the file browser's locations. Without root, lists the locations.", schema(
            "root" to string("Location id, from list_files without arguments", "^[a-z0-9-]{1,40}$", 40),
            "path" to string("Folder inside the location, like \"www\"; empty for its top", maxLength = 1024))),
        Tool("read_text_file", "Read text file", "Reads the start of a text file in one of the file browser's locations.", schema(
            "root" to string("Location id, from list_files", "^[a-z0-9-]{1,40}$", 40),
            "path" to string("File inside the location", maxLength = 1024),
            "maxBytes" to integer("Most bytes to return", 1, 262144, 65536),
            required = listOf("root", "path"))),
        Tool("wake_on_lan", "Wake on LAN", "Wakes a saved Wake on LAN device by its name or id.", schema(
            "device" to string("Device name or id, as saved in Wake on LAN", maxLength = 64), required = listOf("device")), write = true),
        Tool("network_info", "Network info", "The phone's network interfaces and addresses, and how the dashboard is reachable (Tailscale, Cloudflare Tunnel).", schema()),
        Tool("list_updates", "List updates", "Whether a newer Phone Server build is available, and which installed modules have updates.", schema()),
        Tool("get_diagnostics", "Diagnostics", "Checks the installed native binaries (is tailscaled patched?) and the exact command/env the supervisor uses. For debugging.", schema()),
        Tool("get_settings", "Settings", "The saved dashboard settings: ports, autostart, language and the update preferences.", schema()),
        Tool("get_jobs", "Jobs", "The job running now (install, update, deploy): title, progress and recent lines.", schema()),
        Tool("get_audit_log", "MCP audit log", "The last tools called through MCP and their outcome, for security review.", schema(
            "limit" to integer("How many entries", 1, 1000, 50))),
        Tool("module_action", "Module action", "Installs, updates or removes a catalog module. Installs and updates run as a job, one at a time.", schema(
            "id" to string("Module id, from list_modules", "^[a-z0-9-]{1,64}$", 64),
            "action" to string("install, update or remove", "^(install|update|remove)$", 16),
            required = listOf("id", "action")), write = true),
        Tool("restart_server", "Restart the server", "Restarts the daemon supervisor and every service. The dashboard and this MCP connection stay up.", schema(), write = true),
        Tool("encrypted_dns", "Encrypted DNS (AdGuard)", "AdGuard Home over HTTPS with DNS-over-HTTPS and DNS-over-TLS, using the phone's Tailscale certificate: status, enable or disable.", schema(
            "action" to string("status, enable or disable", "^(status|enable|disable)$", 16),
            required = listOf("action")), write = true),
        Tool("adguard_watchdog", "AdGuard watchdog", "Phone Server's permanent AdGuard guarantee: checks protection, blocklists, per-device clients, encrypted DNS and bind hosts, and repairs what an AdGuard update or reset broke. action=status returns the last report, repair runs one pass now.", schema(
            "action" to string("status or repair", "^(status|repair)$", 16),
            "force" to bool("Repair even inside the cooldown window", false),
            required = listOf("action")), write = true),
        Tool("cleanup", "Smart cleanup", "Scans Phone Server's own leftovers — dead daemons, rotated and oversized logs, temp files, Alpine /tmp — grouped with sizes, and reclaims exactly the selected item ids. User data (projects, phone storage, module data) is never scanned or deleted. action=scan lists, action=apply reclaims the ids given.", schema(
            "action" to string("scan or apply", "^(scan|apply)$", 16),
            "ids" to JSONObject().put("type", "array").put("items", JSONObject().put("type", "string").put("maxLength", 128)).put("description", "Item ids from a scan, for action=apply"),
            required = listOf("action")), write = true),
        Tool("set_settings", "Change settings", "Updates dashboard settings: start on boot, the SSH port or the app DNS servers. Omitted fields are left unchanged.", schema(
            "autostart" to bool("Start the server when the phone boots", false),
            "sshPort" to integer("SSH port (1024-65535)", 1024, 65535, 8022),
            "appsDns" to string("Comma-separated DNS servers for app installs, or empty for automatic", maxLength = 128)), write = true),
        Tool("ha_status", "High availability", "Which cluster node currently runs each highly-available app, and who is the leader.", schema()),
        Tool("set_ha", "Set high availability", "Marks an app highly-available (run on one cluster node, fail over to the next) or not.", schema(
            "id" to string("Module id, from list_modules", "^[a-z0-9-]{1,64}$", 64),
            "on" to bool("True to make it highly available", true),
            required = listOf("id")), write = true),
        Tool("set_ha_single_active", "Single-active failover", "When on, follower phones stop their copy of every highly-available app so only the leader serves it. When off, a follower keeps running and is only promoted after the leader drops.", schema(
            "on" to bool("True to stop the followers' copies", true),
            required = listOf("on")), write = true),
        Tool("power_status", "Power profiles", "The active power profile, battery, Shizuku state and which privileged parts still need Shizuku.", schema()),
        Tool("set_power_profile", "Set power profile", "Switches between extreme (ultimate), balanced, saver and max power profiles. Applies what it can and reports the rest.", schema(
            "profile" to string("extreme, balanced, saver or max", "^(extreme|balanced|saver|max)$", 16),
            required = listOf("profile")), write = true),
        Tool("app_usage", "App battery use", "Apps used in the last 24 hours with screen time, so an agent can find battery hogs. Empty until Usage access is allowed.", schema()),
        Tool("app_control", "Control an app", "Force-stops an app, changes its Android standby bucket, or opens its app-info screen on the phone. Needs Shizuku for stop/bucket.", schema(
            "package" to string("Android package name, from app_usage", "^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$", 255),
            "action" to string("stop, active, working_set, frequent, rare, restricted or open", "^(stop|active|working_set|frequent|rare|restricted|open)$", 16),
            required = listOf("package", "action")), write = true),
        Tool("shizuku_status", "Shizuku status", "Whether Shizuku is installed, running and granted, and whether Phone Server can use shell-level control.", schema()),
        Tool("shizuku_grant", "Grant Shizuku", "Asks the Shizuku app on the phone to show its permission dialog for Phone Server.", schema(), write = true),
        Tool("mirrorcast_status", "MirrorCast status", "Whether the phone screen is streaming, with the quality, audio mode, chosen network path and any error.", schema()),
        Tool("mirrorcast_start", "Start MirrorCast", "Asks the phone for Android's one-time screen-capture consent. Android shows the prompt on the phone itself and always requires this per session.", schema(), write = true),
        Tool("mirrorcast_stop", "Stop MirrorCast", "Stops the screen stream and revokes its frame token immediately.", schema(), write = true),
        Tool("mirrorcast_settings", "Configure MirrorCast", "Sets the quality tier, frame rate, JPEG quality, audio source and notification mode. Omitted fields stay as saved.", schema(
            "tier" to string("480p, 720p or 1080p", "^(480p|720p|1080p)$", 8),
            "fps" to integer("Frames per second", 15, 30, 24),
            "jpeg" to integer("JPEG quality", 40, 95, 75),
            "audio" to string("off, mic or internal (the phone's own playback)", "^(off|mic|internal)$", 16),
            "sampleRate" to integer("Audio sample rate", 16000, 48000, 48000),
            "notification" to string("visible or quiet (quiet still shows Android's mandatory notification)", "^(visible|quiet)$", 8)), write = true),
        Tool("screenshot", "Take a screenshot", "Captures the phone screen once through Shizuku/root and returns the saved file path. For a scaled or downloadable image, use the MirrorCast card in the dashboard.", schema()),
        Tool("device_admin", "Device administrator", "Status of the optional Android device administrator, or lock the phone, reset its lock-screen password, or erase it. Erasing needs confirm=ERASE.", schema(
            "action" to string("status, lock, password or wipe", "^(status|lock|password|wipe)$", 16),
            "password" to string("New lock-screen password, for action=password", maxLength = 64),
            "confirm" to string("Type ERASE to confirm action=wipe", maxLength = 8),
            required = listOf("action")), write = true),
        Tool("backup_status", "Backup status", "Whether a full backup is running or ready, with its real percentage and size.", schema()),
        Tool("backup_make", "Make full backup", "Builds a full one-file backup in the background; poll backup_status for progress, then save it from the dashboard.", schema(), write = true),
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
            "sound" to bool("Play a sound for update notifications", true)), write = true),
        Tool("get_config", "Get configuration", "Returns the full Phone Server configuration as a flat key-value map. Omit sensitive values.", schema(
            "section" to string("Config section to retrieve (dashboard, updates, network, ha, modules, deployments, shizuku, backup, security, notification, omniroute, autoUpdate, custom, or all)", "^(dashboard|updates|network|ha|modules|deployments|shizuku|backup|security|notification|omniroute|autoUpdate|custom|all)$", 24),
            required = listOf("section")), write = false),
        Tool("set_config", "Set configuration", "Updates Phone Server settings. Only the provided fields are changed. Supports dashboard, updates, network, HA, modules and deployments settings.", schema(
            "section" to string("Config section to update (dashboard, updates, network, ha, modules, deployments, shizuku, backup, security, notification, omniroute, autoUpdate)", "^(dashboard|updates|network|ha|modules|deployments|shizuku|backup|security|notification|omniroute|autoUpdate)$", 24),
            "values" to JSONObject().put("type", "object").put("description", "Key-value pairs to update in the section").put("additionalProperties", true),
            required = listOf("section", "values")), write = true),
        Tool("ha_analyze", "Analyze HA cluster", "Analyzes the HA cluster health: member status, quorum, app placement, failover readiness, and replication status. Returns a detailed report with recommendations.", schema(), write = false),
        Tool("ha_recommend", "Recommend HA actions", "Recommends HA actions based on cluster state: optimal app placement, failover policy, witness configuration, and replication settings.", schema(
            "focus" to string("Focus area: placement, failover, witness, replication, or all", "^(placement|failover|witness|replication|all)$", 16),
            required = listOf("focus")), write = false),

        // --- developer workspace: OpenCode and other MCP clients build projects here -------------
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
            required = listOf("project", "path", "content")), write = true),
        Tool("apply_patch", "Patch project file", "Replaces one exact occurrence of oldText with newText in a file.", schema(
            "project" to string("Project name", "^[A-Za-z0-9._-]{1,64}$", 64),
            "path" to string("File inside the project", maxLength = 1024),
            "oldText" to string("Exact text to replace", maxLength = 500_000),
            "newText" to string("Replacement text", maxLength = 500_000),
            required = listOf("project", "path", "oldText", "newText")), write = true),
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
            required = listOf("command")), write = true),
        Tool("git", "Git", "Runs a git action in a project: status, diff, log, add, commit, checkout, push, pull…", schema(
            "project" to string("Project name", "^[A-Za-z0-9._-]{1,64}$", 64),
            "action" to string("status, diff, log, add, commit, checkout, branch, switch, push, pull, fetch, init, show, rev-parse or stash", maxLength = 24),
            "args" to string("Extra arguments (quoted for you)", maxLength = 1024),
            required = listOf("project", "action")), write = true),
    )

    /** Tools a client may see and call. [project] limits them to one project's developer tools. */
    fun tools(allowWrite: Boolean, project: String? = null, disabled: Set<String> = emptySet(),
        allowed: Set<String>? = null) = TOOLS
        .filter { (allowWrite || !it.write) && (project == null || it.name in PROJECT_TOOLS) &&
            (allowed == null || it.name in allowed) && it.name !in disabled }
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
}


