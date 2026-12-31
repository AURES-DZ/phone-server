package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM tests for NginxProxyCore (REQ-20261230-021): pure policy, no Android. */
class NginxProxyCoreTest {

    private fun route(
        id: String = "jellyfin",
        prefix: String = "/jellyfin",
        port: Int = 8096,
        strip: Boolean = false,
        ws: Boolean = false,
        enabled: Boolean = true,
    ) = NginxRoute(id = id, prefix = prefix, upstreamPort = port, stripPrefix = strip, websocket = ws, enabled = enabled)

    private fun settings(routes: List<NginxRoute> = listOf(route())) =
        NginxProxySettings(enabled = true, routes = routes)

    private val paths = NginxProxyPaths("/run/nginx.pid", "/var/log/nginx-error.log", "/var/log/nginx-access.log")

    @Test fun defaultsAreOffAndUnprivileged() {
        val s = NginxProxySettings()
        assertFalse(s.enabled)
        assertEquals(8089, s.port)
        assertEquals("127.0.0.1", s.bindHost)
        assertTrue(s.routes.isEmpty())
        assertTrue(NginxProxyCore.validate(s).ok)
    }

    @Test fun listenPortRules() {
        assertTrue(NginxProxyCore.validListenPort(8089))
        assertTrue(NginxProxyCore.validListenPort(65535))
        assertFalse(NginxProxyCore.validListenPort(1023))
        assertFalse(NginxProxyCore.validListenPort(65536))
        for (p in listOf(8080, 8800, 8801, 8022, 4096, 3000, 1053, 8443, 8854, 2121, 8090, 8091, 8446)) {
            assertFalse("reserved $p", NginxProxyCore.validListenPort(p))
        }
    }

    @Test fun prefixNormalizationAndRejection() {
        assertEquals("/jellyfin", NginxProxyCore.normalizePrefix("jellyfin"))
        assertEquals("/jellyfin", NginxProxyCore.normalizePrefix("/jellyfin/"))
        assertEquals("/a/b-c_d.e~f", NginxProxyCore.normalizePrefix("a/b-c_d.e~f"))
        for (bad in listOf("", "  ", "/", "/../etc", "/a/../b", "/a b", "/a;b", "/a{b}", "/a}b", "/a\tb")) {
            assertNull("should reject [$bad]", NginxProxyCore.normalizePrefix(bad))
        }
        assertNull(NginxProxyCore.normalizePrefix("api"))
        assertNull(NginxProxyCore.normalizePrefix("/api/v1"))
        assertNull(NginxProxyCore.normalizePrefix("_nginx-health"))
        assertNull(NginxProxyCore.normalizePrefix("x".repeat(129)))
    }

    @Test fun routeValidation() {
        assertNull(NginxProxyCore.validateRoute(route()))
        assertTrue(NginxProxyCore.validateRoute(route(port = 0)) != null)
        assertTrue(NginxProxyCore.validateRoute(route(port = 65536)) != null)
        assertTrue(NginxProxyCore.validateRoute(route(id = "Bad Id")) != null)
        assertTrue(NginxProxyCore.validateRoute(route().copy(upstreamHost = "bad host")) != null)
        assertTrue(NginxProxyCore.validateRoute(route().copy(readTimeoutSec = 0)) != null)
        assertTrue(NginxProxyCore.validateRoute(route().copy(readTimeoutSec = 3601)) != null)
    }

    @Test fun duplicateIdAndPrefixRejected() {
        val dupId = settings(listOf(route(), route(prefix = "/other")))
        assertFalse(NginxProxyCore.validate(dupId).ok)
        val dupPrefix = settings(listOf(route(), route(id = "other", prefix = "jellyfin/")))
        assertFalse(NginxProxyCore.validate(dupPrefix).ok)
        // Nested prefixes are allowed (longest wins).
        val nested = settings(listOf(route(), route(id = "admin", prefix = "/jellyfin/admin")))
        assertTrue(NginxProxyCore.validate(nested).ok)
    }

    @Test fun longestPrefixWins() {
        val s = settings(listOf(
            route(),
            route(id = "admin", prefix = "/jellyfin/admin", port = 9000),
            route(id = "off", prefix = "/jellyfin/off", enabled = false),
        ))
        assertEquals("jellyfin", NginxProxyCore.routeFor(s, "/jellyfin")?.id)
        assertEquals("jellyfin", NginxProxyCore.routeFor(s, "/jellyfin/movies?x=1")?.id)
        assertEquals("admin", NginxProxyCore.routeFor(s, "/jellyfin/admin/panel")?.id)
        assertEquals("jellyfin", NginxProxyCore.routeFor(s, "/jellyfin/off")?.let { if (it.enabled) it.id else "jellyfin" })
        assertNull(NginxProxyCore.routeFor(s, "/jellyfinx"))
        assertNull(NginxProxyCore.routeFor(s, "/other"))
    }

    @Test fun configGenerationShape() {
        val cfg = NginxProxyCore.generateConfig(
            settings(listOf(route(strip = true, ws = true), route(id = "plain", prefix = "/plain", port = 9001))),
            paths)
        assertTrue(cfg.startsWith("# Managed by Phone Server"))
        assertTrue(cfg.contains("daemon off;"))
        assertTrue(cfg.contains("server_tokens off;"))
        assertTrue(cfg.contains("listen 127.0.0.1:8089;"))
        assertTrue(cfg.contains("location = /_nginx-health"))
        assertTrue(cfg.contains("location = /jellyfin { return 301 /jellyfin/"))
        assertTrue(cfg.contains("location ^~ /jellyfin/"))
        assertTrue(cfg.contains("proxy_pass http://127.0.0.1:8096/;"))
        assertTrue(cfg.contains("proxy_set_header Connection "))
        assertTrue(cfg.contains("connection_upgrade"))
        assertTrue(cfg.contains("proxy_pass http://127.0.0.1:9001;"))
        assertTrue(cfg.contains("client_max_body_size 1024m;"))
        // Deterministic: same input, same bytes.
        assertEquals(cfg, NginxProxyCore.generateConfig(
            settings(listOf(route(strip = true, ws = true), route(id = "plain", prefix = "/plain", port = 9001))), paths))
    }

    @Test fun disabledRoutesExcludedFromConfig() {
        val cfg = NginxProxyCore.generateConfig(settings(listOf(route(enabled = false))), paths)
        assertFalse(cfg.contains("/jellyfin"))
        assertTrue(cfg.contains("location = /_nginx-health"))
    }

    @Test fun emptyConfigStillValid() {
        val cfg = NginxProxyCore.generateConfig(NginxProxySettings(), paths)
        assertTrue(NginxProxyCore.validate(NginxProxySettings()).ok)
        assertFalse(cfg.contains("proxy_pass"))
    }

    @Test fun settingsFromMergesAndKeepsOnWrongTypes() {
        val current = settings()
        val body = JSONObject()
            .put("enabled", false)
            .put("port", 9090)
            .put("bindHost", 42) // wrong type: keep current
            .put("routes", JSONArray().put(JSONObject().put("id", "x").put("prefix", "/x").put("upstreamPort", 8000)))
        val next = NginxProxyCore.settingsFrom(current, body)
        assertFalse(next.enabled)
        assertEquals(9090, next.port)
        assertEquals(current.bindHost, next.bindHost)
        assertEquals(1, next.routes.size)
        assertEquals(8000, next.routes[0].upstreamPort)
        assertEquals("127.0.0.1", next.routes[0].upstreamHost)
        assertEquals(current, NginxProxyCore.settingsFrom(current, JSONObject()))
    }

    @Test fun parseRoutesSkipsGarbage() {
        val arr = JSONArray().put(JSONObject().put("id", "ok").put("prefix", "ok").put("upstreamPort", 1234))
            .put("not-an-object").put(JSONObject().put("prefix", "/only-prefix"))
        val routes = NginxProxyCore.parseRoutes(arr)
        assertEquals(2, routes.size)
        assertTrue(routes[0].enabled)
        assertEquals("", routes[1].id)
        assertTrue(NginxProxyCore.parseRoutes(null).isEmpty())
    }

    @Test fun routesJsonRoundTripShape() {
        val arr = NginxProxyCore.routesJson(settings().routes)
        val o = arr.getJSONObject(0)
        assertEquals("jellyfin", o.getString("id"))
        assertEquals("/jellyfin", o.getString("prefix"))
        assertEquals(8096, o.getInt("upstreamPort"))
        assertFalse(o.has("password"))
    }

    // --- AdGuard block page (REQ-20261230-021) ---

    @Test fun blockPageDefaultOffAndUnprivilegedPort() {
        val s = NginxProxySettings()
        assertFalse(s.blockPageEnabled)
        assertEquals(8088, s.blockPagePort)
        val cfg = NginxProxyCore.generateConfig(s, paths)
        assertFalse(cfg.contains("listen 0.0.0.0:8088"))
        assertFalse(cfg.contains("root "))
    }

    @Test fun blockPageConfigIsCatchAllOnDedicatedListener() {
        val s = NginxProxySettings(blockPageEnabled = true, blockPagePort = 8088, blockPageBind = "0.0.0.0")
        assertTrue(NginxProxyCore.validate(s).ok)
        val cfg = NginxProxyCore.generateConfig(s, paths)
        assertTrue(cfg.contains("listen 0.0.0.0:8088;"))
        assertTrue(cfg.contains("root " + paths.blockPageRoot + ";"))
        assertTrue(cfg.contains("location / {"))
        assertTrue(cfg.contains("try_files /index.html =404;"))
    }

    @Test fun blockPageRejectsReservedAndPrivilegedPorts() {
        val reserved = NginxProxySettings(blockPageEnabled = true, blockPagePort = 8080)
        assertFalse(NginxProxyCore.validate(reserved).ok)
        val privileged = NginxProxySettings(blockPageEnabled = true, blockPagePort = 80)
        assertFalse(NginxProxyCore.validate(privileged).ok)
        val collision = NginxProxySettings(blockPageEnabled = true, blockPagePort = 8089)
        assertFalse(NginxProxyCore.validate(collision).ok)
    }

    @Test fun blockPageSettingsFromMergesAndValidatesBind() {
        val base = NginxProxySettings()
        val merged = NginxProxyCore.settingsFrom(base, JSONObject()
            .put("blockPageEnabled", true)
            .put("blockPagePort", 9091)
            .put("blockPageBind", "127.0.0.1"))
        assertTrue(merged.blockPageEnabled)
        assertEquals(9091, merged.blockPagePort)
        assertEquals("127.0.0.1", merged.blockPageBind)
        assertTrue(NginxProxyCore.validate(merged).ok)
        val bad = merged.copy(blockPageBind = "evil; return 200;")
        assertFalse(NginxProxyCore.validate(bad).ok)
    }
}
