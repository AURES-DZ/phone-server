package dev.phoneserver

/**
 * Resolves the AdGuard Home admin endpoint from AdGuard's own configuration.
 *
 * Phone Server used to assume `http://127.0.0.1:3000`, the factory plain-HTTP port. When TLS is
 * enabled AdGuard serves the admin UI on `https://…:<tls.port_https>` (8443 by default) and stops
 * listening on the http port, so every call silently failed: no client names were registered and
 * the statistics showed the synthetic `127.x.y.z` addresses instead of device names.
 *
 * Pure: no Android, no I/O, so the decision is unit-tested. Callers read the YAML and pass it in.
 */
object AdGuardEndpointCore {
    private const val DEFAULT_HTTP_PORT = 3000
    private const val DEFAULT_HTTPS_PORT = 8443

    /** Where the admin API answers, and the name the TLS certificate is issued for. */
    data class Endpoint(val scheme: String, val host: String, val port: Int, val serverName: String?) {
        val baseUrl: String get() = "$scheme://$host:$port"
        val tls: Boolean get() = scheme == "https"
    }

    /**
     * Reads `http.address` and the `tls:` section. Missing or unreadable values fall back to
     * AdGuard's own defaults, so a half-written file can never point the app at another host.
     */
    fun resolve(yaml: String?, host: String = "127.0.0.1"): Endpoint {
        val text = yaml.orEmpty()
        val plainPort = value(text, "http", "address")?.substringAfterLast(':')?.trim()?.toIntOrNull()
            ?.takeIf { it in 1..65535 } ?: DEFAULT_HTTP_PORT
        val tls = value(text, "tls", "enabled")?.equals("true", ignoreCase = true) == true
        val httpsPort = value(text, "tls", "port_https")?.trim()?.toIntOrNull()
            ?.takeIf { it in 1..65535 } ?: DEFAULT_HTTPS_PORT
        val serverName = value(text, "tls", "server_name")?.trim()?.trim('"')?.takeIf { it.isNotEmpty() }
        return if (tls) Endpoint("https", host, httpsPort, serverName) else Endpoint("http", host, plainPort, null)
    }

    /** The value of `key:` inside the top-level `section:` block (keys indented by two spaces). */
    private fun value(text: String, section: String, key: String): String? {
        var inSection = false
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore(" #").trimEnd()
            if (line.isBlank()) continue
            val indent = line.length - line.trimStart().length
            val trimmed = line.trim()
            if (indent == 0) {
                inSection = trimmed == "$section:"
                continue
            }
            if (!inSection) continue
            if (indent == 2 && trimmed.startsWith("$key:")) {
                return trimmed.substringAfter(':').trim().trim('"')
            }
        }
        return null
    }
}
