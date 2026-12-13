package dev.phoneserver

/**
 * The extra `tailscale serve` mounts published next to the dashboard. Tailscale only serves
 * HTTPS on ports 443, 8443 and 10000 of a ts.net name, so modules with their own ports cannot
 * be reached as `https://<name>:<their port>`; instead they get one of the remaining HTTPS
 * ports, and `/mcp` is mounted explicitly so the MCP endpoint is always there even if the root
 * mount changes. Pure and Android-free so it is unit-tested.
 */
object TailscaleServeCore {
    /** HTTPS ports Tailscale serves on a ts.net name. */
    val HTTPS_PORTS = listOf(443, 8443, 10000)

    const val ADGUARD_PORT = 3000
    const val OPENCODE_PORT = 4096
    const val ADGUARD_HTTPS_PORT = 8443
    const val OPENCODE_HTTPS_PORT = 10000

    /**
     * CLI argument lists for `tailscale serve` (without the leading `serve`), one per mount.
     * [dashboardPort] is the app server's port (443 already proxies to it as the root).
     */
    fun extraMounts(dashboardPort: Int, adguardInstalled: Boolean, opencodeInstalled: Boolean): List<List<String>> {
        val out = mutableListOf(
            // The MCP endpoint is the API surface of the phone; keep it explicit on 443.
            listOf("--bg", "--yes", "--set-path=/mcp", "http://127.0.0.1:$dashboardPort/mcp"),
        )
        if (adguardInstalled) out += listOf("--bg", "--yes", "--https=$ADGUARD_HTTPS_PORT", ADGUARD_PORT.toString())
        if (opencodeInstalled) out += listOf("--bg", "--yes", "--https=$OPENCODE_HTTPS_PORT", OPENCODE_PORT.toString())
        return out
    }
}
