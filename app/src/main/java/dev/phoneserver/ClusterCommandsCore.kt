package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * The cluster quick-action library: a fixed, allowlisted catalog of ready-made actions that the
 * control panel (or the native app) can run on any cluster phone. Kept free of Android so it is
 * unit-tested. Actions are data: an HTTP call to the phone's own API, or — only when [elevated] —
 * a single fixed shell command through Shizuku/root. Never a free-form command from the client.
 */
object ClusterCommandsCore {

    const val RISK_LOW = "low"
    const val RISK_MEDIUM = "medium"
    const val RISK_HIGH = "high"

    val CATEGORIES = listOf("system", "services", "network", "diagnostics", "security", "device", "cluster")

    /**
     * One ready-made action. [path] calls the phone's own REST API (exactly what the dashboard
     * would call); [shell] is a single fixed command run through Shizuku/root when [elevated].
     */
    data class QuickAction(
        val id: String,
        val category: String,
        val risk: String,
        val method: String = "GET",
        val path: String = "",
        val query: Map<String, String> = emptyMap(),
        val body: JSONObject? = null,
        val shell: String? = null,
        val timeoutMs: Long = 20_000,
    ) {
        val elevated: Boolean get() = shell != null

        /** The exact call a dry run would make, shown before executing. */
        fun preview(): String = if (shell != null) {
            "shizuku shell: $shell (timeout ${timeoutMs / 1000}s)"
        } else {
            val q = if (query.isEmpty()) "" else "?" + query.entries.joinToString("&") { "${it.key}=${it.value}" }
            "$method $path$q" + (body?.let { " ${it.toString().take(120)}" } ?: "")
        }

        fun json() = JSONObject()
            .put("id", id).put("category", category).put("risk", risk).put("elevated", elevated)
            .put("dryRun", preview()).put("method", method).put("path", path).put("shell", shell ?: JSONObject.NULL)
            .put("timeoutMs", timeoutMs)
    }

    val ACTIONS = listOf(
        QuickAction("restart-server", "system", RISK_MEDIUM, method = "POST", path = "/api/server/restart"),
        QuickAction("check-app-updates", "system", RISK_LOW, path = "/api/update", query = mapOf("refresh" to "1")),
        QuickAction("check-module-updates", "services", RISK_LOW, method = "POST", path = "/api/modules/check-updates"),
        QuickAction("update-all-modules", "services", RISK_MEDIUM, method = "POST", path = "/api/modules/update-all"),
        QuickAction("backup-now", "services", RISK_MEDIUM, method = "POST", path = "/api/backup/prepare"),
        QuickAction("adguard-dns", "network", RISK_LOW, path = "/api/adguard/tls"),
        QuickAction("status", "diagnostics", RISK_LOW, path = "/api/status"),
        QuickAction("services", "diagnostics", RISK_LOW, path = "/api/services"),
        QuickAction("job", "diagnostics", RISK_LOW, path = "/api/job"),
        QuickAction("audit-log", "security", RISK_LOW, path = "/api/mcp/audit", query = mapOf("limit" to "200")),
        QuickAction("shizuku-status", "device", RISK_LOW, path = "/api/shizuku"),
        QuickAction("power-saver", "device", RISK_MEDIUM, method = "POST", path = "/api/power/apply",
            body = JSONObject().put("profile", "saver")),
        // Fixed command only; reboot needs root (or a Shizuku rooted in the manager). Reported, never assumed.
        QuickAction("reboot", "device", RISK_HIGH, shell = "svc power reboot", timeoutMs = 15_000),
        QuickAction("ha-status", "cluster", RISK_LOW, path = "/api/ha"),
        QuickAction("discover", "cluster", RISK_LOW, method = "POST", path = "/api/cluster/discover"),
    )

    fun find(id: String) = ACTIONS.firstOrNull { it.id == id }

    /** The catalog as JSON for the dashboard and the native app. */
    fun json() = JSONArray().apply { ACTIONS.forEach { put(it.json()) } }

    fun categoriesWithActions(): List<Pair<String, List<QuickAction>>> =
        CATEGORIES.map { c -> c to ACTIONS.filter { it.category == c } }.filter { it.second.isNotEmpty() }

    /** Non-low-risk actions must be confirmed in the UI (and re-confirmed on the target). */
    fun requiresConfirm(a: QuickAction) = a.risk != RISK_LOW
}
