package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class IngressCoreTest {
    private val site = Site(
        "blog.example.com", "abc123", linkedMapOf("X-Frame-Options" to "DENY", "-Server" to ""),
        listOf(Triple("/api", true, Upstream.Proxy(4000)), Triple("/api/v2", false, Upstream.Proxy(4002)), Triple("/old", false, Upstream.Missing("gone"))),
        Upstream.Static("/data/files/home/www/blog"),
    )

    @Test fun caddyOutputIsByteCompatibleWithDomainsCore() {
        // DomainsCore.caddyConfig delegates to IngressCore; the equality pins the managed-file
        // output for the existing inputs DomainsCoreTest covers (its key-line assertions there
        // still run against the same strings).
        assertEquals(
            DomainsCore.caddyConfig(emptyList(), null, "/l"),
            IngressCore.caddyConfig(emptyList(), null, "/l"),
        )
        assertEquals(
            DomainsCore.caddyConfig(listOf(site), null, "/data/files/logs/caddy-access.log"),
            IngressCore.caddyConfig(listOf(site), null, "/data/files/logs/caddy-access.log"),
        )
        assertEquals(
            DomainsCore.caddyConfig(listOf(site), "\trespond @x 403\n", "/l"),
            IngressCore.caddyConfig(listOf(site), "\trespond @x 403\n", "/l"),
        )
        assertEquals(
            DomainsCore.caddyConfig(listOf(site), null, "/l", port = 9090),
            IngressCore.caddyConfig(listOf(site), null, "/l", port = 9090),
        )
    }

    @Test fun caddyKeyLinesCarryUpstreamHeadersAndTlsShape() {
        val c = IngressCore.caddyConfig(listOf(site), "\trespond @x 403\n", "/data/files/logs/caddy-access.log")
        assertTrue(c.contains("(ps-log) {\n\tlog {\n\t\toutput file \"/data/files/logs/caddy-access.log\" {"))
        assertTrue(c.contains("roll_size 5MiB"))
        assertTrue(c.contains("(ps-firewall) {\n\trespond @x 403\n}"))
        assertTrue(c.contains("http://blog.example.com:8080 {\n\timport ps-log\n\troute {\n"))
        assertTrue(c.contains("handle /.well-known/phoneserver-verify/abc123 {\n\t\t\trespond \"abc123\" 200"))
        assertTrue(c.contains("\t\theader {\n\t\t\tdefer\n\t\t\tX-Frame-Options \"DENY\"\n\t\t\t-Server\n"))
        assertTrue(c.contains("uri strip_prefix /api\n\t\t\treverse_proxy 127.0.0.1:4000"))
        assertTrue(c.contains("reverse_proxy 127.0.0.1:4002"))
        assertTrue(c.contains("respond \"gone\" 502"))
        assertTrue(c.contains("handle {\n\t\t\troot * \"/data/files/home/www/blog\"\n\t\t\tfile_server\n\t\t}"))
        assertTrue(c.indexOf("phoneserver-verify") < c.indexOf("header {"))
        assertEquals(c.count { it == '{' }, c.count { it == '}' })
        // Plain HTTP on the managed listener: TLS ends at the tunnel/Serve edge, never here.
        assertTrue(c.contains("http://blog.example.com:8080"))
        assertFalse(c.contains("https://blog.example.com"))
    }

    @Test fun registryRowsComeFromSitesAndServices() {
        val proxied = Site(
            "app.example.com", "tok", emptyMap(),
            listOf(
                Triple("/db", false, Upstream.Proxy(5432)),
                Triple("/files", false, Upstream.Static("/data/files/home/www/app")),
                Triple("/gone", false, Upstream.Missing("gone")),
            ),
            Upstream.Proxy(3000),
        )
        val rows = IngressCore.routesFromSites(listOf(proxied))
        assertEquals(2, rows.size)
        val root = rows.first { it.path.isEmpty() }
        assertEquals("app.example.com", root.host)
        assertEquals("127.0.0.1", root.upstreamHost)
        assertEquals(3000, root.upstreamPort)
        assertEquals(IngressCore.PROTOCOL_HTTP, root.protocol)
        assertEquals("private", root.exposure)
        assertEquals("off", root.tls)
        val db = rows.first { it.path == "/db" }
        assertEquals(5432, db.upstreamPort)
        assertEquals("app.example.com/db", db.id)
        // Static and missing upstreams are Caddy-served, not proxy routes.
        assertTrue(rows.none { it.path == "/files" || it.path == "/gone" })

        val services = IngressCore.routesFromServices(ServiceNamesCore.builtins(8800))
        val dashboard = services.first { it.id == "dashboard" }
        assertEquals("dashboard.home.arpa", dashboard.host)
        assertEquals(8800, dashboard.upstreamPort)
        assertEquals("private", dashboard.exposure)
        assertTrue(services.all { it.upstreamHost == "127.0.0.1" && it.protocol == IngressCore.PROTOCOL_HTTP })
    }

    private fun tcp(id: String, listen: Int, upstream: Int, exposure: String = "tailnet") =
        IngressCore.Route(id, "$id.home.arpa", "", "127.0.0.1", upstream, IngressCore.PROTOCOL_TCP, exposure, "off", listen)

    @Test fun nginxSnippetPublishesRawTcpOnly() {
        val http = IngressCore.Route("jellyfin", "jellyfin.home.arpa", "", "127.0.0.1", 8096, IngressCore.PROTOCOL_HTTP, "private", "off")
        val out = IngressCore.nginxTcpConfig(listOf(http, tcp("postgres", 15432, 5432), tcp("ssh", 8022, 8022)))
        assertTrue(out.contains("stream {"))
        assertTrue(out.contains("\tupstream ps_postgres {\n\t\tserver 127.0.0.1:5432;\n\t}"))
        assertTrue(out.contains("\tserver {\n\t\tlisten 15432;\n\t\tproxy_pass ps_postgres;\n\t}"))
        assertTrue(out.contains("listen 8022;"))
        assertTrue(out.endsWith("}\n"))
        // HTTP belongs in Caddy, never in the stream snippet.
        assertFalse(out.contains("8096"))
        assertFalse(out.contains("jellyfin"))
        assertFalse(out.contains("reverse_proxy"))
    }

    @Test fun nginxSnippetDeniesPublicAndUnbindableRoutes() {
        val out = IngressCore.nginxTcpConfig(listOf(
            tcp("db", 15432, 5432, exposure = "public"),
            tcp("low", 22, 22),
            tcp("bad", 9000, 70000),
            tcp("ok", 9001, 9001),
        ))
        assertTrue(out.contains("# omitted db: public exposure denied by default"))
        assertTrue(out.contains("# omitted low: listen port 22 cannot be bound unprivileged (1024-65535)"))
        assertTrue(out.contains("# omitted bad: upstream port 70000 is not valid"))
        assertTrue(out.contains("server 127.0.0.1:9001;"))
        assertFalse(out.contains("listen 22;"))
        assertFalse(out.contains("listen 15432;"))
        // Nothing to publish: header comments only, no stream block.
        val empty = IngressCore.nginxTcpConfig(listOf(tcp("db", 15432, 5432, exposure = "public")))
        assertFalse(empty.contains("stream {"))
        assertTrue(empty.contains("# No raw-TCP routes to publish."))
        assertFalse(IngressCore.nginxTcpConfig(emptyList()).contains("stream {"))
    }

    @Test fun nginxUpstreamNamesAreSanitized() {
        val out = IngressCore.nginxTcpConfig(listOf(tcp("my/db:1", 9002, 9002)))
        assertTrue(out.contains("upstream ps_my_db_1 {"))
        assertTrue(out.contains("proxy_pass ps_my_db_1;"))
    }
}
