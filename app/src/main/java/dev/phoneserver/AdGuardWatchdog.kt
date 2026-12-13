package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Phone Server's permanent AdGuard Home guarantee.
 *
 * AdGuard's own package update, a reinstall or a settings change can turn protection off, empty
 * the blocklists, put a per-device client on its own (unfiltered) settings, switch encrypted DNS
 * off or restrict DNS to specific bind hosts. This watchdog runs on the server's scheduler and
 * repairs all of that through AdGuard's HTTP API and config file, so the fix lives in Phone Server,
 * not in AdGuard's code. Repairs are cooldown-guarded so a stubborn problem is not re-POSTed every
 * minute; the check itself runs on every cycle and the last report is cached for the dashboard.
 */
object AdGuardWatchdog {
    /** The last report, so a polled dashboard endpoint never does I/O. */
    @Volatile var lastReport: JSONObject? = null

    private fun yaml(paths: Paths): File =
        File(paths.root, "alpine/var/lib/adguardhome/AdGuardHome.yaml")

    /**
     * Checks AdGuard Home and repairs anything that would make it stop filtering. [restartAdGuard]
     * is called only when the YAML config itself had to change. Repairs run only when
     * [AdGuardWatchdogCore.repairsDue] allows (or [force]); the check and report always run.
     * Returns a small report; never throws.
     */
    fun checkAndRepair(paths: Paths, cfg: Config, force: Boolean = false, restartAdGuard: () -> Unit = {}): JSONObject {
        val now = System.currentTimeMillis()
        val report = JSONObject()
            .put("available", ServiceNames.adguardReady(paths))
            .put("actions", JSONArray())
            .put("problems", JSONArray())
            .put("lastRun", now)
            .put("lastRepair", cfg.adguardWatchdogLastRepair)
        cfg.adguardWatchdogLastRun = now
        if (!cfg.adguardWatchdogEnabled) {
            report.put("ok", false).put("error", "watchdog is off in settings")
            lastReport = report
            return report
        }
        if (!ServiceNames.adguardReady(paths)) {
            report.put("ok", false).put("error", "AdGuard admin password is not on disk")
            lastReport = report
            return report
        }

        val status = AdGuardClients.authedGet(paths, "/control/status")
        val filtering = AdGuardClients.authedGet(paths, "/control/filtering/status")
        val clients = AdGuardClients.authedGet(paths, "/control/clients")
        if (status == null || filtering == null) {
            // A corrupt/locked sessions.db crash-loops AdGuard until the supervisor gives up
            // (live incident, 13 Dec 2026). Quarantine the db and restart instead of just reporting.
            val logTail = runCatching {
                File(paths.logs, "adguard.log").takeIf { it.isFile }?.readText()?.takeLast(4000).orEmpty()
            }.getOrDefault("")
            if (AdGuardWatchdogCore.crashLoopInLog(logTail)) {
                val dataDir = File(paths.root, "alpine/var/lib/adguardhome/data")
                val moved = runCatching { AdGuardWatchdogCore.quarantineSessionsDb(dataDir) }.getOrNull().orEmpty()
                if (moved.isNotEmpty()) {
                    report.optJSONArray("actions")!!.put("crash-loop: quarantined ${moved.joinToString(", ")}")
                    cfg.adguardWatchdogLastRepair = now
                    restartAdGuard()
                }
            }
            report.put("ok", false).put("error", "AdGuard Home did not answer on 127.0.0.1:3000")
            lastReport = report
            return report
        }

        val filters = filtering.optJSONArray("filters") ?: JSONArray()
        var enabledFilters = 0
        var rulesTotal = 0L
        for (i in 0 until filters.length()) {
            val f = filters.optJSONObject(i) ?: continue
            if (!f.optBoolean("enabled", false)) continue
            enabledFilters++
            rulesTotal += f.optLong("rules_count", 0L)
        }

        var nonGlobalClients = 0
        val clientList = clients?.optJSONArray("clients") ?: JSONArray()
        for (i in 0 until clientList.length()) {
            val c = clientList.optJSONObject(i) ?: continue
            val ids = c.optJSONArray("ids") ?: continue
            val synthetic = (0 until ids.length()).any { ids.optString(it).startsWith("127.") }
            if (synthetic && AdGuardClientsCore.needsGlobalSettings(
                    c.optBoolean("use_global_settings", false),
                    c.optBoolean("use_global_blocked_services", false)
                )) nonGlobalClients++
        }

        val addresses = JSONArray()
        status.optJSONArray("dns_addresses")?.let { a ->
            for (i in 0 until a.length()) addresses.put(a.optString(i))
        }
        // Encrypted DNS is part of the guarantee when the user turned it on: DoH/DoT must answer.
        val tlsWant = cfg.adguardTls
        val tlsListening = if (tlsWant) AdGuardTls.listening() else true
        val health = AdGuardWatchdogCore.Health(
            running = status.optBoolean("running", false),
            protectionEnabled = status.optBoolean("protection_enabled", false),
            filteringEnabled = filtering.optBoolean("enabled", false),
            enabledFilters = enabledFilters,
            rulesTotal = rulesTotal,
            nonGlobalClients = nonGlobalClients,
            dnsPort = status.optInt("dns_port", Tailscale.DNS_PORT),
            dnsListening = ServiceNames.reachable(Tailscale.DNS_PORT, 700),
            dnsAddresses = (0 until addresses.length()).map { addresses.optString(it) },
            tlsWant = tlsWant,
            tlsListening = tlsListening,
        )
        val problems = AdGuardWatchdogCore.problems(health)
        report.put("ok", problems.isEmpty())
            .put("problems", JSONArray(problems))
            .put("health", JSONObject()
                .put("running", health.running)
                .put("protectionEnabled", health.protectionEnabled)
                .put("filteringEnabled", health.filteringEnabled)
                .put("enabledFilters", health.enabledFilters)
                .put("rulesTotal", health.rulesTotal)
                .put("nonGlobalClients", health.nonGlobalClients)
                .put("dnsPort", health.dnsPort)
                .put("dnsListening", health.dnsListening)
                .put("tlsWant", health.tlsWant)
                .put("tlsListening", health.tlsListening))
        lastReport = report
        if (problems.isEmpty()) return report
        if (!AdGuardWatchdogCore.repairsDue(now, cfg.adguardWatchdogLastRepair, cfg.adguardWatchdogCooldownMin.toLong() * 60_000, force)) {
            report.put("cooldownActive", true)
            return report
        }

        val actions = report.optJSONArray("actions")!!
        fun act(label: String, code: Int) {
            if (code in 200..299) actions.put(label) else actions.put("$label (HTTP $code)")
        }
        if (!health.protectionEnabled) {
            val (code, _) = AdGuardClients.authedPost(paths, "/control/protection/enable")
            if (code in 200..299) {
                actions.put("protection/enable")
            } else {
                // Some v0.107.x builds 404 that endpoint; fix the YAML flag instead and restart,
                // the same repair that worked by hand on 13 Dec 2026.
                val file = yaml(paths)
                val repaired = if (file.isFile) runCatching { AdGuardWatchdogCore.enableProtection(file.readText()) }.getOrNull() else null
                if (repaired != null) {
                    runCatching { file.copyTo(File(file.path + ".ps-backup"), overwrite = true) }
                    if (runCatching { file.writeText(repaired) }.isSuccess) {
                        actions.put("config/protection-enabled")
                        restartAdGuard()
                    } else act("protection/enable", code)
                } else act("protection/enable", code)
            }
        }
        if (!health.filteringEnabled) act("filtering/enable", AdGuardClients.authedPost(paths, "/control/filtering/enable").first)
        if (health.enabledFilters <= 0 || health.rulesTotal <= 0) act("filter/update", AdGuardClients.authedPost(paths, "/control/filter/update", JSONObject()).first)
        if (health.nonGlobalClients > 0) {
            val fixed = AdGuardClients.ensureGlobalClients(paths)
            actions.put(if (fixed > 0) "clients/use-global-settings ($fixed)" else "clients/use-global-settings (no change accepted)")
        }
        if (health.tlsWant && !health.tlsListening) {
            // The TLS listeners come from the YAML; re-apply the saved TLS setting and restart.
            actions.put("tls/re-enable")
            cfg.adguardTls = false
            cfg.adguardTls = true
            restartAdGuard()
        }

        // A bind_hosts list can keep plain DNS off an interface the phone needs. Back up the file,
        // remove only that block and restart AdGuard so the repaired config is loaded.
        val file = yaml(paths)
        if (file.isFile) {
            val repaired = runCatching { AdGuardWatchdogCore.removeBindHosts(file.readText()) }.getOrNull()
            if (repaired != null) {
                runCatching { file.copyTo(File(file.path + ".ps-backup"), overwrite = true) }
                if (runCatching { file.writeText(repaired) }.isSuccess) {
                    actions.put("config/remove-bind-hosts")
                    restartAdGuard()
                }
            }
        }
        if (actions.length() > 0) cfg.adguardWatchdogLastRepair = now
        return report
    }
}
