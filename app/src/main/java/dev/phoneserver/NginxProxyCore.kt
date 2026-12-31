/**
 * Pure nginx path-proxy policy (REQ-20261230-021): route validation, longest-prefix
 * selection and deterministic nginx config generation.
 *
 * Zero Android imports — pure Kotlin/JDK + org.json, unit-tested in NginxProxyCoreTest.kt.
 * Default-off: the proxy starts disabled, the listen port is unprivileged (>= 1024) and
 * never collides with a reserved Phone Server port, prefixes cannot carry config
 * injection (`;`, braces, CRLF, `..`), upstreams default to loopback, and `/api` plus
 * `/_nginx-health` are reserved prefixes.
 */
package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/** One path route: `/<prefix>` forwards to `http://<upstreamHost>:<upstreamPort>`. */
data class NginxRoute(
    val id: String = "",
    val prefix: String = "",
    val upstreamHost: String = NginxProxyCore.DEFAULT_UPSTREAM_HOST,
    val upstreamPort: Int = 0,
    val stripPrefix: Boolean = false,
    val websocket: Boolean = false,
    val readTimeoutSec: Int = NginxProxyCore.DEFAULT_READ_TIMEOUT_SEC,
    val enabled: Boolean = true,
    val note: String = "",
)

/** Effective proxy settings (persisted as prefs; validated by [NginxProxyCore.validate]). */
data class NginxProxySettings(
    val enabled: Boolean = false,
    val port: Int = NginxProxyCore.DEFAULT_PORT,
    val bindHost: String = NginxProxyCore.DEFAULT_BIND_HOST,
    val routes: List<NginxRoute> = emptyList(),
    /** Request body cap in MiB (nginx `client_max_body_size`). */
    val maxBodyMb: Int = NginxProxyCore.DEFAULT_MAX_BODY_MB,
    /** Block page (AdGuard) settings. */
    val blockPageEnabled: Boolean = false,
    val blockPagePort: Int = NginxProxyCore.DEFAULT_BLOCK_PAGE_PORT,
    val blockPageBind: String = NginxProxyCore.DEFAULT_BIND_HOST,
)

data class NginxProxyCheck(val ok: Boolean, val error: String? = null)

/** File locations baked into the generated config (kept injectable for tests). */
data class NginxProxyPaths(
    val pidFile: String,
    val errorLog: String,
    val accessLog: String,
    /** Directory holding the static block-page asset (AdGuard block page, if any). */
    val blockPageRoot: String = "",
)

object NginxProxyCore {
    const val DEFAULT_PORT = 8089
    const val DEFAULT_BIND_HOST = "127.0.0.1"
    const val DEFAULT_UPSTREAM_HOST = "127.0.0.1"
    const val DEFAULT_READ_TIMEOUT_SEC = 60
    const val DEFAULT_MAX_BODY_MB = 1024
    const val DEFAULT_BLOCK_PAGE_PORT = 8088
    const val HEALTH_PATH = "/_nginx-health"

    /** Ports already owned by Phone Server services; the proxy may never take them. */
    val RESERVED_PORTS: Set<Int> = setOf(8080, 8800, 8801, 8022, 4096, 3000, 1053, 8443, 8854, 2121, 8090, 8091, 8446)

    /** Prefixes the proxy refuses: its own health route and the dashboard API namespace. */
    val RESERVED_PREFIXES: Set<String> = setOf("_nginx-health", "api")

    private val ROUTE_ID = Regex("^[a-z0-9][a-z0-9-]{0,31}$")
    private val SEGMENT = Regex("^[A-Za-z0-9][A-Za-z0-9._~-]*$")
    private val HOSTNAME = Regex("^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$")

    fun validListenPort(port: Int): Boolean = port in 1024..65535 && port !in RESERVED_PORTS

    /** Normalized prefix error, or null when usable. Accepts `/jellyfin` or `jellyfin/`. */
    fun prefixError(raw: String): String? {
        val p = raw.trim().trim('/').trim()
        if (p.isEmpty()) return "route prefix is required"
        if (p.length > 128) return "route prefix is too long"
        if (p.any { it.isWhitespace() || it == ';' || it == '{' || it == '}' || it < ' ' }) {
            return "route prefix has invalid characters"
        }
        val segments = p.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." || !SEGMENT.matches(it) }) {
            return "route prefix segments must use letters, digits, . _ ~ -"
        }
        if (segments.first().lowercase() in RESERVED_PREFIXES) return "route prefix is reserved"
        return null
    }

    /** Canonical form: leading slash, no trailing slash (`/jellyfin`). Null when invalid. */
    fun normalizePrefix(raw: String): String? =
        if (prefixError(raw) != null) null else "/" + raw.trim().trim('/').trim()

    fun routeIdError(id: String): String? =
        if (ROUTE_ID.matches(id.trim())) null else "route id must be lowercase letters, digits and - (max 32)"

    fun bindHostError(host: String): String? {
        val h = host.trim()
        if (h.isEmpty() || h.length > 255) return "bind address is required"
        if (h == "0.0.0.0" || h == "127.0.0.1") return null
        if (!HOSTNAME.matches(h) || h.contains("..")) return "bind address must be an IP or hostname"
        return null
    }

    /** Upstream must be loopback unless an explicit LAN/Tailscale hostname was chosen. */
    fun upstreamHostError(host: String): String? {
        val h = host.trim()
        if (h.isEmpty() || h.length > 255) return "upstream host is required"
        if (!HOSTNAME.matches(h) || h.contains("..")) return "upstream host must be an IP or hostname"
        return null
    }

    fun validateRoute(route: NginxRoute): String? {
        prefixError(route.prefix)?.let { return it }
        routeIdError(route.id)?.let { return it }
        upstreamHostError(route.upstreamHost)?.let { return it }
        if (route.upstreamPort !in 1..65535) return "upstream port must be 1-65535"
        if (route.readTimeoutSec !in 1..3600) return "read timeout must be 1-3600 seconds"
        if (route.note.length > 200) return "route note is too long"
        return null
    }

    fun validate(s: NginxProxySettings): NginxProxyCheck {
        if (!validListenPort(s.port)) {
            return NginxProxyCheck(false, "listen port must be 1024-65535 and not a reserved Phone Server port")
        }
        bindHostError(s.bindHost)?.let { return NginxProxyCheck(false, it) }
        if (s.maxBodyMb !in 1..16384) return NginxProxyCheck(false, "max body size must be 1-16384 MiB")
        if (s.blockPageEnabled) {
            if (!validListenPort(s.blockPagePort)) {
                return NginxProxyCheck(false, "block page port must be 1024-65535 and not a reserved Phone Server port")
            }
            if (s.blockPagePort == s.port) {
                return NginxProxyCheck(false, "block page port must differ from the proxy listen port")
            }
            bindHostError(s.blockPageBind)?.let { return NginxProxyCheck(false, it) }
        }
        val ids = HashSet<String>()
        val prefixes = HashSet<String>()
        for (r in s.routes) {
            validateRoute(r)?.let { return NginxProxyCheck(false, it) }
            val prefix = normalizePrefix(r.prefix)!!
            if (!ids.add(r.id.trim())) return NginxProxyCheck(false, "duplicate route id: ${r.id}")
            if (!prefixes.add(prefix)) return NginxProxyCheck(false, "duplicate route prefix: $prefix")
        }
        return NginxProxyCheck(true)
    }

    /** Enabled routes, longest prefix first (nginx `^~` order; longest match wins). */
    fun enabledRoutes(s: NginxProxySettings): List<NginxRoute> =
        s.routes.filter { it.enabled }.sortedWith(
            compareByDescending<NginxRoute> { normalizePrefix(it.prefix)?.length ?: 0 }
                .thenBy { normalizePrefix(it.prefix) ?: it.prefix })

    /**
     * Longest-prefix lookup for a request path: `/jellyfin/x` matches route `/jellyfin`
     * (and a nested `/jellyfin/admin` route wins over it). Null when nothing matches.
     */
    fun routeFor(s: NginxProxySettings, path: String): NginxRoute? {
        val clean = path.substringBefore('?')
        return enabledRoutes(s).firstOrNull { r ->
            val prefix = normalizePrefix(r.prefix) ?: return@firstOrNull false
            clean == prefix || clean.startsWith("$prefix/")
        }
    }

    /** Deterministic generated nginx.conf. Pure: same settings + paths, same bytes. */
    fun generateConfig(s: NginxProxySettings, paths: NginxProxyPaths): String {
        val b = StringBuilder()
        b.append("# Managed by Phone Server - regenerated on every apply; do not edit.\n")
        b.append("worker_processes 1;\n")
        b.append("daemon off;\n")
        b.append("pid ${paths.pidFile};\n")
        b.append("error_log ${paths.errorLog} warn;\n")
        b.append("events { worker_connections 256; }\n")
        b.append("http {\n")
        b.append("  access_log ${paths.accessLog};\n")
        b.append("  server_tokens off;\n")
        b.append("  client_max_body_size ${s.maxBodyMb}m;\n")
        b.append("  map \$http_upgrade \$connection_upgrade { default upgrade; '' close; }\n")
        b.append("  server {\n")
        b.append("    listen ${s.bindHost}:${s.port};\n")
        b.append("    server_name _;\n")
        b.append("    location = $HEALTH_PATH {\n")
        b.append("      access_log off;\n")
        b.append("      default_type text/plain;\n")
        b.append("      return 200 \"ok\\n\";\n")
        b.append("    }\n")
        for (r in enabledRoutes(s)) {
            val prefix = normalizePrefix(r.prefix)!!
            val upstream = "http://${r.upstreamHost}:${r.upstreamPort}"
            val proxyPath = if (r.stripPrefix) "/" else ""
            if (r.stripPrefix) {
                b.append("    location = $prefix { return 301 $prefix/\$is_args\$args; }\n")
            } else {
                b.append("    location = $prefix {\n")
                appendProxy(b, upstream, proxyPath, r)
                b.append("    }\n")
            }
            b.append("    location ^~ $prefix/ {\n")
            appendProxy(b, upstream, proxyPath, r)
            b.append("    }\n")
        }
        b.append("  }\n")
        // Block page server (AdGuard): separate listen on blockPagePort, catch-all serves
        // the static block page asset for any path (required because AdGuard blocks on
        // the custom IP and browsers request the blocked domain's URL).
        if (s.blockPageEnabled) {
            b.append("  server {\n")
            b.append("    listen ${s.blockPageBind}:${s.blockPagePort};\n")
            b.append("    server_name _;\n")
            b.append("    root ${paths.blockPageRoot};\n")
            b.append("    index index.html;\n")
            b.append("    location / {\n")
            b.append("      try_files /index.html =404;\n")
            b.append("    }\n")
            b.append("  }\n")
        }
        b.append("}\n")
        return b.toString()
    }

    private fun appendProxy(b: StringBuilder, upstream: String, proxyPath: String, r: NginxRoute) {
        b.append("      proxy_pass $upstream$proxyPath;\n")
        b.append("      proxy_http_version 1.1;\n")
        b.append("      proxy_set_header Host \$host;\n")
        b.append("      proxy_set_header X-Real-IP \$remote_addr;\n")
        b.append("      proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;\n")
        b.append("      proxy_set_header X-Forwarded-Proto \$scheme;\n")
        if (r.websocket) b.append("      proxy_set_header Connection \$connection_upgrade;\n")
        b.append("      proxy_connect_timeout 5s;\n")
        b.append("      proxy_send_timeout ${r.readTimeoutSec}s;\n")
        b.append("      proxy_read_timeout ${r.readTimeoutSec}s;\n")
    }

    /** Route JSON for the API/dashboard (normalized prefix, plain fields only). */
    fun routeJson(r: NginxRoute): JSONObject = JSONObject()
        .put("id", r.id.trim())
        .put("prefix", normalizePrefix(r.prefix) ?: r.prefix.trim())
        .put("upstreamHost", r.upstreamHost.trim())
        .put("upstreamPort", r.upstreamPort)
        .put("stripPrefix", r.stripPrefix)
        .put("websocket", r.websocket)
        .put("readTimeoutSec", r.readTimeoutSec)
        .put("enabled", r.enabled)
        .put("note", r.note.trim())

    fun routesJson(routes: List<NginxRoute>): JSONArray {
        val arr = JSONArray()
        for (r in routes) arr.put(routeJson(r))
        return arr
    }

    /**
     * Parses a routes array leniently: non-JSON entries are skipped, wrong-typed fields
     * fall back to defaults, so one malformed field never loses the whole route table.
     * Validation happens separately via [validate].
     */
    fun parseRoutes(arr: JSONArray?): List<NginxRoute> {
        if (arr == null) return emptyList()
        val out = ArrayList<NginxRoute>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(NginxRoute(
                id = o.optString("id").trim(),
                prefix = o.optString("prefix").trim(),
                upstreamHost = o.optString("upstreamHost", DEFAULT_UPSTREAM_HOST).trim()
                    .ifEmpty { DEFAULT_UPSTREAM_HOST },
                upstreamPort = o.optInt("upstreamPort", 0),
                stripPrefix = o.optBoolean("stripPrefix", false),
                websocket = o.optBoolean("websocket", false),
                readTimeoutSec = o.optInt("readTimeoutSec", DEFAULT_READ_TIMEOUT_SEC),
                enabled = o.optBoolean("enabled", true),
                note = o.optString("note").trim(),
            ))
        }
        return out
    }

    /**
     * Settings merge for POST /api/nginx-proxy/settings: fields present with the right
     * type win; wrong types (or absent fields) keep the current value.
     */
    fun settingsFrom(current: NginxProxySettings, body: JSONObject): NginxProxySettings {
        var next = current
        if (body.has("enabled") && body.opt("enabled") is Boolean) next = next.copy(enabled = body.optBoolean("enabled"))
        if (body.has("port") && body.opt("port") is Number) next = next.copy(port = body.optInt("port"))
        if (body.has("bindHost") && body.opt("bindHost") is String) next = next.copy(bindHost = body.optString("bindHost").trim())
        if (body.has("maxBodyMb") && body.opt("maxBodyMb") is Number) next = next.copy(maxBodyMb = body.optInt("maxBodyMb"))
        if (body.has("blockPageEnabled") && body.opt("blockPageEnabled") is Boolean) next = next.copy(blockPageEnabled = body.optBoolean("blockPageEnabled"))
        if (body.has("blockPagePort") && body.opt("blockPagePort") is Number) next = next.copy(blockPagePort = body.optInt("blockPagePort"))
        if (body.has("blockPageBind") && body.opt("blockPageBind") is String) next = next.copy(blockPageBind = body.optString("blockPageBind").trim())
        if (body.has("routes") && body.opt("routes") is JSONArray) {
            next = next.copy(routes = parseRoutes(body.optJSONArray("routes")))
        }
        return next
    }
}
