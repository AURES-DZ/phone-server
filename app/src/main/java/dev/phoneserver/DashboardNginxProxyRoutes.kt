package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

// Nginx path-proxy API (REQ-20261230-021): status, settings, routes.
// Reached only through Dashboard.handle()'s authorized(r) gate. Never returns secrets.
// Process supervision (starting the nginx binary) is NOT wired yet — default off, and
// `running` reports false until an nginx binary is available on device (NOT VERIFIED).

internal fun Dashboard.dashboardNginxProxyRoutes(
    r: Request,
    seg: List<String>,
    peer: Peer?,
    phoneControl: PhoneControl,
): Response? {
    if (seg.firstOrNull() != "nginx-proxy") return null
    return when {
        r.method == "GET" && seg == listOf("nginx-proxy", "status") -> Response.json(nginxProxyStatus())
        r.method == "POST" && seg == listOf("nginx-proxy", "settings") -> nginxProxySettingsSave(r)
        r.method == "POST" && seg == listOf("nginx-proxy", "routes") -> nginxProxyRoutesSave(r)
        r.method == "DELETE" && seg.size == 3 && seg[1] == "nginx-proxy" && seg[2] == "routes" -> {
            // DELETE /api/nginx-proxy/routes?... not used; single delete via DELETE /api/nginx-proxy/routes/{id}
            null
        }
        r.method == "DELETE" && seg.size == 4 && seg[1] == "nginx-proxy" && seg[2] == "routes" -> nginxProxyRouteDelete(seg[3])
        else -> null
    }
}

// GET /api/nginx-proxy/status: settings, route table, health, generated config footprint.
internal fun Dashboard.nginxProxyStatus(): JSONObject {
    val s = cfg.nginxProxySettings()
    return JSONObject()
        .put("enabled", s.enabled)
        .put("port", s.port)
        .put("bindHost", s.bindHost)
        .put("maxBodyMb", s.maxBodyMb)
        .put("running", daemon("nginx-proxy") != null)
        .put("routeCount", s.routes.size)
        .put("routes", NginxProxyCore.routesJson(s.routes))
        .put("health", NginxProxyCore.HEALTH_PATH)
        .put("config", NginxProxyCore.generateConfig(s, nginxProxyPaths()).lines().take(3).joinToString("\n"))
}

// POST /api/nginx-proxy/settings: merge body over current, validate, persist, write config.
internal fun Dashboard.nginxProxySettingsSave(r: Request): Response {
    val body = r.json()
    val next = NginxProxyCore.settingsFrom(cfg.nginxProxySettings(), body)
    val check = NginxProxyCore.validate(next)
    if (!check.ok) return Response.error(400, check.error ?: "invalid nginx proxy settings")
    cfg.saveNginxProxySettings(next)
    writeNginxConfig(next)
    mcp.auditEvent(r.client, "dashboard", "nginx-proxy.settings",
        JSONObject().put("enabled", next.enabled).put("port", next.port), null)
    return Response.json(JSONObject().put("saved", true))
}

// POST /api/nginx-proxy/routes: replace the route table, validate, persist, write config.
internal fun Dashboard.nginxProxyRoutesSave(r: Request): Response {
    val body = r.json()
    val routes = NginxProxyCore.parseRoutes(body.optJSONArray("routes"))
    val s = cfg.nginxProxySettings().copy(routes = routes)
    val check = NginxProxyCore.validate(s)
    if (!check.ok) return Response.error(400, check.error ?: "invalid nginx proxy routes")
    cfg.saveNginxProxySettings(s)
    writeNginxConfig(s)
    mcp.auditEvent(r.client, "dashboard", "nginx-proxy.routes",
        JSONObject().put("routeCount", s.routes.size), null)
    return Response.json(JSONObject().put("ok", true).put("routes", NginxProxyCore.routesJson(s.routes)))
}

// DELETE /api/nginx-proxy/routes/{id}: remove one route, persist, write config.
internal fun Dashboard.nginxProxyRouteDelete(id: String): Response {
    val s = cfg.nginxProxySettings()
    val next = s.routes.filter { it.id.trim() != id.trim() }
    if (next.size == s.routes.size) return Response.error(404, "no such route")
    val updated = s.copy(routes = next)
    cfg.saveNginxProxySettings(updated)
    writeNginxConfig(updated)
    mcp.auditEvent(r.client, "dashboard", "nginx-proxy.route.delete", JSONObject().put("id", id), null)
    return Response.json(JSONObject().put("ok", true))
}

internal fun Dashboard.writeNginxConfig(s: NginxProxySettings) {
    val p = nginxProxyPaths()
    p.pidFile.parentFile.mkdirs()
    p.errorLog.parentFile.mkdirs()
    p.accessLog.parentFile.mkdirs()
    paths.nginxProxyConfig.parentFile.mkdirs()
    paths.nginxProxyConfig.writeText(NginxProxyCore.generateConfig(s, p))
}

// Paths injected for testability.
internal fun Dashboard.nginxProxyPaths(): NginxProxyPaths =
    NginxProxyPaths(
        paths.nginxProxyPid.path,
        paths.nginxProxyErrorLog.path,
        paths.nginxProxyAccessLog.path,
        "",
    )
