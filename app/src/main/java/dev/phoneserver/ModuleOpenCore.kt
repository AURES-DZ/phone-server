package dev.phoneserver

/**
 * Builds the URL that opens a module's own web UI.
 *
 * The catalog used to carry one plain `port`, so every module was opened as
 * `http://<phone>:<port>`. AdGuard Home moves its admin UI to HTTPS on `tls.port_https`
 * (8443 by default) when TLS is enabled and closes the plain port, so its card opened a dead
 * address (IR-003 / FINDING-004). A catalog entry now declares an `open` block:
 *
 * ```json
 * "open": {"scheme": "auto", "port": 8443, "host": "tailnet",
 *          "config": "/var/lib/adguardhome/AdGuardHome.yaml"}
 * ```
 *
 * `scheme: "auto"` means "ask the module's own config": the YAML named by `config` is parsed by
 * [AdGuardEndpointCore], so a user without TLS keeps plain HTTP on the catalog port and a user
 * with TLS gets HTTPS on the real port. `host: "tailnet"` means the MagicDNS name, because the
 * certificate is issued for it.
 *
 * Pure and Android-free so the rules are unit-tested; callers read the config file and pass it in.
 */
object ModuleOpenCore {

    /** The `open` block of a catalog entry. Missing fields fall back to the plain port rule. */
    data class Open(
        val scheme: String = "http",
        val port: Int? = null,
        val host: String? = null,
        val config: String? = null,
        /** `"basic"` when the module answers HTTP Basic with the catalog `connection` account. */
        val auth: String? = null,
    )

    /**
     * The spec with `auto` resolved from [moduleConfig], or [open] unchanged when it already names
     * a scheme, or null when the entry declares no `open` block at all.
     */
    fun effective(open: Open?, moduleConfig: String?): Open? {
        if (open == null) return null
        if (!open.scheme.equals("auto", ignoreCase = true)) return open
        val ep = AdGuardEndpointCore.resolve(moduleConfig)
        return open.copy(scheme = ep.scheme, port = ep.port)
    }

    /**
     * The URL for [open], or the plain `http://host:fallbackPort` when the entry declares none.
     * [host] is the current host (the dashboard's own host or the phone's loopback). A declared
     * `host` wins; the sentinel `"tailnet"` means the MagicDNS name in [tailnet], so the TLS
     * certificate matches, and falls back to [host] when that name is unavailable.
     */
    fun url(open: Open?, fallbackPort: Int, host: String, tailnet: String? = null): String {
        val scheme = open?.scheme?.trim()?.lowercase().takeIf { it == "http" || it == "https" } ?: "http"
        val port = open?.port?.takeIf { it in 1..65535 } ?: fallbackPort
        val declared = open?.host?.trim().orEmpty()
        val name = when {
            declared.equals("tailnet", ignoreCase = true) ->
                tailnet?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() } ?: host
            declared.isNotEmpty() -> declared
            else -> host
        }
        return "$scheme://${bracket(name)}:$port"
    }

    /** A literal IPv6 host must be bracketed in a URL; IPv4 and names stay as they are. */
    fun bracket(host: String): String =
        if (host.contains(':') && !host.startsWith("[")) "[$host]" else host

    /**
     * [url] with [username] and [password] as URL userinfo, so the first request already carries
     * HTTP Basic and the module does not answer 401. These modules (IR-001) accept no query token or
     * Bearer credential, only Basic, so this is the one-tap link the dashboard and the app open.
     *
     * Only the unreserved URL characters stay literal; `:`, `@` and `%` in a credential are
     * percent-encoded, because they would otherwise change the authority.
     */
    fun withCredentials(url: String, username: String, password: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd <= 0) return url
        return url.substring(0, schemeEnd + 3) + encode(username) + ":" + encode(password) + "@" +
            url.substring(schemeEnd + 3)
    }

    private fun encode(value: String): String = buildString {
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt() and 0xff
            val unreserved = c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code ||
                c in '0'.code..'9'.code || c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code
            if (unreserved) append(c.toChar())
            else append('%').append(HEX[c shr 4]).append(HEX[c and 0x0f])
        }
    }

    private const val HEX = "0123456789ABCDEF"
}
