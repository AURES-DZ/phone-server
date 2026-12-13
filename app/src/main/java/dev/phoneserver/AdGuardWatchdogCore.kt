package dev.phoneserver

/**
 * Pure rules for the AdGuard Home watchdog. Phone Server owns the guarantee: whatever AdGuard's
 * package update, reinstall or web UI does to its runtime settings, the watchdog turns protection
 * back on, refreshes empty blocklists, puts per-device clients back on the global settings and
 * removes a `bind_hosts` restriction that would stop loopback DNS. Android-free so the rules are
 * unit-tested.
 */
object AdGuardWatchdogCore {
    /** What the watchdog saw in AdGuard's HTTP API and local listener. */
    data class Health(
        val running: Boolean,
        val protectionEnabled: Boolean,
        val filteringEnabled: Boolean,
        val enabledFilters: Int,
        val rulesTotal: Long,
        val nonGlobalClients: Int,
        val dnsPort: Int,
        val dnsListening: Boolean,
        val dnsAddresses: List<String>,
        val tlsWant: Boolean = false,
        val tlsListening: Boolean = true,
    )

    /** Every reason this health snapshot is not acceptable, in the order they are repaired. */
    fun problems(h: Health): List<String> = buildList {
        if (!h.running) add("adguard is not running")
        if (h.dnsPort in 1..65535 && !h.dnsListening) add("plain DNS is not listening on port ${h.dnsPort}")
        if (!h.protectionEnabled) add("DNS protection is disabled")
        if (!h.filteringEnabled) add("filtering is disabled")
        if (h.enabledFilters <= 0) add("no blocklist is enabled")
        if (h.rulesTotal <= 0) add("the enabled blocklists contain zero rules")
        if (h.nonGlobalClients > 0) add("$h.nonGlobalClients client(s) bypass the global settings")
        if (h.dnsAddresses.isNotEmpty() && loopbackDnsMissing(h.dnsAddresses)) add("loopback DNS is missing from the advertised addresses")
        if (h.tlsWant && !h.tlsListening) add("encrypted DNS (DoH/DoT) is not listening")
    }

    /** True when AdGuard's address list has neither IPv4 nor IPv6 loopback for plain DNS. */
    fun loopbackDnsMissing(addresses: List<String>): Boolean =
        addresses.none { it.startsWith("127.0.0.1:") || it.startsWith("[::1]:") }

    /** A `bind_hosts` list restricts listeners; removing it lets AdGuard bind every interface. */
    fun configNeedsRepair(bindHosts: List<String>?): Boolean = !bindHosts.isNullOrEmpty()

    /**
     * Whether a repair pass may run now: always when [force] or never repaired, otherwise only
     * after [cooldownMs] since [lastRepairMs]. Checking still runs every cycle; only repairs wait.
     */
    fun repairsDue(now: Long, lastRepairMs: Long, cooldownMs: Long, force: Boolean = false): Boolean =
        force || lastRepairMs <= 0L || now - lastRepairMs >= cooldownMs

    /** Same cooldown rule for restarting a daemon left FAILED or DEGRADED by an update. */
    fun restartDue(now: Long, lastRestartMs: Long, cooldownMs: Long): Boolean =
        lastRestartMs <= 0L || now - lastRestartMs >= cooldownMs

    /**
     * Markers of the fatal session-storage crash loop seen live on 13 Dec 2026: a corrupt or
     * locked `sessions.db` makes every fresh instance exit with `session_storage … err=timeout`
     * until the supervisor logs `gave up after N quick exits`.
     */
    fun crashLoopInLog(logTail: String): Boolean =
        logTail.contains("session_storage") && logTail.contains("gave up after")

    /**
     * Sets the top-level `protection_enabled` flag in an AdGuard YAML config. Returns the
     * repaired YAML, or null when the flag is absent or already on. Used when the HTTP API
     * refuses `/control/protection/enable` (404 on some v0.107.x builds).
     */
    fun enableProtection(yaml: String): String? {
        var found = false
        val out = yaml.split('\n').map { l ->
            if (!found && l.trim() == "protection_enabled: false" && l.takeWhile { it == ' ' || it == '\t' }.isEmpty()) {
                found = true
                l.replace("protection_enabled: false", "protection_enabled: true")
            } else l
        }
        return if (found) out.joinToString("\n") else null
    }

    /**
     * Moves `sessions.db*` aside (never deletes) so AdGuard recreates a clean session database;
     * the quarantined copy keeps the name plus `.ps-quarantine`. Returns the moved names.
     */
    fun quarantineSessionsDb(dataDir: java.io.File): List<String> {
        val moved = mutableListOf<String>()
        for (f in dataDir.listFiles()?.orEmpty()?.filter { it.name.startsWith("sessions.db") } ?: return moved) {
            val dest = java.io.File(f.parentFile, f.name + ".ps-quarantine")
            val ok = f.renameTo(dest) || runCatching { f.copyTo(dest, overwrite = true); f.delete() }.isSuccess
            if (ok) moved.add(f.name)
        }
        return moved
    }

    /**
     * Removes the `dns.bind_hosts` block (and only that block) from an AdGuard YAML config.
     * Returns the repaired YAML, or null when there is nothing to remove.
     */
    fun removeBindHosts(yaml: String): String? {
        val lines = yaml.split('\n')
        val dns = lines.indexOfFirst { it.trim() == "dns:" && it.takeWhile { c -> c == ' ' || c == '\t' }.isEmpty() }
        if (dns < 0) return null
        var i = dns + 1
        while (i < lines.size && (lines[i].isBlank() || lines[i].takeWhile { it == ' ' || it == '\t' }.isNotEmpty())) {
            if (lines[i].trim() == "bind_hosts:") {
                var end = i + 1
                while (end < lines.size && lines[end].takeWhile { it == ' ' || it == '\t' }.length >= 4 && lines[end].trim().startsWith("- ")) end++
                return (lines.subList(0, i) + lines.subList(end, lines.size)).joinToString("\n")
            }
            i++
        }
        return null
    }
}
