package dev.phoneserver

/**
 * Pure decision for the Tailscale DNS path (REQ-20261221-002).
 *
 * AdGuard Home serves filtered DNS on loopback 1053. tailscaled's userspace DNS proxy
 * (100.100.100.100) otherwise picks the tailnet/public upstreams and every app bypasses the
 * filter lists. The app can only influence tailscaled's upstream when AdGuard is installed and
 * enabled, so this core returns the exact loopback upstream (or no override) and the environment
 * value the native patch reads. It never claims filtering without the on-device proof.
 */
object TailscaleDnsCore {
    /** AdGuard Home's filtered plain-DNS listener (see Tailscale.DNS_PORT / apps.json). */
    const val FILTERING_UPSTREAM = "127.0.0.1:1053"

    data class Plan(val upstream: String?, val reason: String) {
        val enabled: Boolean get() = upstream != null
    }

    fun plan(
        adguardInstalled: Boolean,
        adguardEnabled: Boolean,
        tailscaleEnabled: Boolean,
        adguardRunning: Boolean = true,
    ): Plan = when {
        !tailscaleEnabled -> Plan(null, "tailscale-off")
        !adguardInstalled -> Plan(null, "adguard-not-installed")
        !adguardEnabled -> Plan(null, "adguard-off")
        // The module is installed and enabled but its daemon may still be starting when
        // tailscaled is built at boot: keep the override in the env (the native patch fails
        // open to the delayed original resolvers until AdGuard listens on 1053).
        !adguardRunning -> Plan(FILTERING_UPSTREAM, "adguard-starting")
        else -> Plan(FILTERING_UPSTREAM, "adguard-filtering")
    }

    /** Env entries a Spec adds to tailscaled; empty when AdGuard is not filtering. */
    fun environment(plan: Plan): Map<String, String> =
        plan.upstream?.let { mapOf("TS_LOCAL_DNS_UPSTREAM" to it) } ?: emptyMap()

    /** Honest status line for diagnostics: the upstream actually enforced, or why it is off. */
    fun describe(plan: Plan): String = when (plan.reason) {
        "adguard-filtering" -> "DNS 100.100.100.100 -> $FILTERING_UPSTREAM (AdGuard filtering)"
        "adguard-starting" -> "DNS 100.100.100.100 -> $FILTERING_UPSTREAM (AdGuard starting; fail-open until it listens)"
        "adguard-off" -> "AdGuard is disabled; the tailnet resolver uses its own upstreams"
        "adguard-not-installed" -> "AdGuard is not installed; the tailnet resolver uses its own upstreams"
        else -> "Tailscale is off"
    }
}
