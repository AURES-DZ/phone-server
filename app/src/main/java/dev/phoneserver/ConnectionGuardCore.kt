package dev.phoneserver

/**
 * External-connection alerts (REQ-20261223-087, part of SECMON-R1): classify who is
 * knocking, and alert only for sources outside the allowed networks.
 *
 * Pure and Android-free. A verdict is data only - the caller decides whether to file
 * an alert, with an ip|port dedupe key and a cooldown so a scanner cannot spam.
 * Nothing here ever sees a token, a password or a payload.
 */
object ConnectionGuardCore {
    enum class Verdict(val wire: String) {
        LOOPBACK("loopback"),
        LAN("lan"),
        CGNAT("cgnat"),       // 100.64.0.0/10 - Tailscale and other overlay networks
        PUBLIC("public"),
        UNKNOWN("unknown"),
    }

    /** One hour between alerts for the same ip|port. */
    const val COOLDOWN_MS: Long = 60L * 60 * 1000

    fun classify(ip: String?): Verdict {
        val raw = ip?.trim()?.lowercase().orEmpty()
        if (raw.isEmpty()) return Verdict.UNKNOWN
        val host = raw.removePrefix("[").removeSuffix("]").substringBefore("%")
        if (host == "localhost") return Verdict.LOOPBACK
        if (host.contains(':')) {
            return when {
                host == "::1" || host.startsWith("::ffff:127.") -> Verdict.LOOPBACK
                host.startsWith("fe80:") -> Verdict.LAN
                host.startsWith("fc") || host.startsWith("fd") -> Verdict.LAN
                host.startsWith("::ffff:") -> classify(host.removePrefix("::ffff:"))
                else -> Verdict.PUBLIC
            }
        }
        val parts = host.split('.')
        if (parts.size != 4 || parts.any { it.isEmpty() || it.length > 3 || it.toIntOrNull() == null }) return Verdict.UNKNOWN
        val n = parts.map { it.toInt() }
        if (n.any { it < 0 || it > 255 }) return Verdict.UNKNOWN
        return when {
            n[0] == 127 -> Verdict.LOOPBACK
            n[0] == 10 || (n[0] == 192 && n[1] == 168) || (n[0] == 172 && n[1] in 16..31) ||
                (n[0] == 169 && n[1] == 254) -> Verdict.LAN
            n[0] == 100 && n[1] in 64..127 -> Verdict.CGNAT
            else -> Verdict.PUBLIC
        }
    }

    /**
     * Allowed without an alert: loopback, the configured LAN (private ranges) and
     * CGNAT overlays (Tailscale/CGNAT peers). Public and unclassifiable sources alert.
     */
    fun allowed(verdict: Verdict): Boolean =
        verdict == Verdict.LOOPBACK || verdict == Verdict.LAN || verdict == Verdict.CGNAT

    fun dedupKey(ip: String, port: Int): String = "${ip.trim().lowercase()}|$port"

    /** True when this ip|port may alert again at [nowMs] given the last alert time. */
    fun cooledDown(lastAlertMs: Long, nowMs: Long, cooldownMs: Long = COOLDOWN_MS): Boolean =
        lastAlertMs <= 0L || nowMs - lastAlertMs >= cooldownMs

    /** The alert to file, or null when the source is allowed or still cooling down. */
    fun shouldAlert(ip: String?, port: Int, lastAlertMs: Long, nowMs: Long, enabled: Boolean): Boolean {
        if (!enabled) return false
        val verdict = classify(ip)
        if (allowed(verdict)) return false
        return cooledDown(lastAlertMs, nowMs)
    }
}
