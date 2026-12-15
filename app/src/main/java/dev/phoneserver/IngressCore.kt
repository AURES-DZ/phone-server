package dev.phoneserver

/**
 * Unified ingress generation (docs/NETWORK-ARCHITECTURE.md section 3): ONE pure
 * route-generation from the registry data the phone already has — the managed [Site]s of the
 * Domains page and the stable service names of [ServiceNamesCore] — producing:
 *
 * - the Caddy managed file ([caddyConfig]), byte-compatible with the output
 *   [DomainsCore.caddyConfig] produced before this core existed (Domains delegates here), and
 * - an optional nginx stream snippet ([nginxTcpConfig]) for raw-TCP routes only, the one case
 *   Caddy does not cover. HTTP routes never appear in it.
 *
 * Exposure policy (MISSION-003, deny by default): a route whose exposure is [EXPOSURE_PUBLIC]
 * is never published by the nginx generator; Caddy site exposure is unchanged from Domains
 * (a site exists only because the user created it). Generation is pure string building —
 * nothing here binds a port or touches live routing.
 */
object IngressCore {
    const val PROTOCOL_HTTP = "http"
    const val PROTOCOL_TCP = "tcp"
    const val EXPOSURE_PUBLIC = "public"

    /**
     * One registry row: [host] (and [path] prefix) served from [upstreamHost]:[upstreamPort]
     * speaking [protocol], at [exposure] (private, loopback, tailnet or public), with TLS
     * terminating as [tls] (off, serve or acme). For TCP routes [listenPort] is the public
     * listen port the ingress binds; it is unused for HTTP routes.
     */
    data class Route(
        val id: String,
        val host: String,
        val path: String,
        val upstreamHost: String,
        val upstreamPort: Int,
        val protocol: String,
        val exposure: String,
        val tls: String,
        val listenPort: Int = 0,
    )

    /**
     * Weight for one pooled upstream port in [lbWeights]: the full emitted address
     * (`127.0.0.1:4000`) wins over the bare port (`4000`), and an unlisted upstream
     * defaults to 1 — so callers only name the upstreams they mean to weight or exclude.
     */
    private fun lbWeight(lbWeights: Map<String, Int>, port: Int): Int =
        lbWeights["127.0.0.1:$port"] ?: lbWeights[port.toString()] ?: 1

    private fun StringBuilder.upstream(u: Upstream, indent: String, lbWeights: Map<String, Int> = emptyMap()) {
        when (u) {
            is Upstream.Proxy -> append(indent).append("reverse_proxy 127.0.0.1:").append(u.port).append('\n')
            is Upstream.Pool -> {
                // Usable ports, in declared order, duplicates collapsed.
                val ports = u.ports.filter { it in 1..65535 }.distinct()
                // Weighted only when the caller actually weighted this pool: some listed
                // port has an explicit weight. Weights <= 0 exclude their upstream.
                val weighted = lbWeights.isNotEmpty() && ports.any {
                    "127.0.0.1:$it" in lbWeights || it.toString() in lbWeights
                }
                val kept = if (weighted) {
                    ports.mapNotNull { p -> lbWeight(lbWeights, p).takeIf { w -> w > 0 }?.let { w -> p to w } }
                } else {
                    ports.map { it to 1 }
                }
                when {
                    kept.isEmpty() ->
                        append(indent).append("respond ").append(DomainsCore.quote("no healthy upstream")).append(" 502\n")
                    kept.size == 1 ->
                        append(indent).append("reverse_proxy 127.0.0.1:").append(kept[0].first).append('\n')
                    weighted -> {
                        append(indent).append("reverse_proxy ")
                            .append(kept.joinToString(" ") { "127.0.0.1:${it.first}" }).append(" {\n")
                        append(indent).append("\tlb_policy weighted_round_robin ")
                            .append(kept.joinToString(" ") { it.second.toString() }).append('\n')
                        append(indent).append("}\n")
                    }
                    else ->
                        append(indent).append("reverse_proxy ")
                            .append(kept.joinToString(" ") { "127.0.0.1:${it.first}" }).append('\n')
                }
            }
            is Upstream.Static -> append(indent).append("root * ").append(DomainsCore.quote(u.dir)).append('\n')
                .append(indent).append("file_server\n")
            is Upstream.Missing -> append(indent).append("respond ").append(DomainsCore.quote(u.why)).append(" 502\n")
        }
    }

    /**
     * The managed file (Caddyfile.d/ps-domains.caddy): snippets for the access log and
     * the "web" firewall, then one site per domain on the existing :[port] listener, plain
     * HTTP since TLS ends at the tunnel or Tailscale. Everything sits in a `route` so it runs
     * in the order written: verification first, then the firewall, headers, longest path first.
     *
     * [lbWeights] (default empty, output byte-identical to before) weights the upstreams
     * of an [Upstream.Pool] route: keys are upstream addresses as emitted (`127.0.0.1:4000`,
     * bare `4000` also accepted), unlisted upstreams weigh 1, and a weight <= 0 excludes
     * its upstream. With more than one upstream left the pool gets
     * `lb_policy weighted_round_robin <w1> <w2>...` in upstream order; single-upstream
     * (stateful, single-owner) routes are always emitted exactly as before.
     */
    fun caddyConfig(
        sites: List<Site>,
        firewall: String?,
        logFile: String,
        port: Int = 8080,
        lbWeights: Map<String, Int> = emptyMap(),
    ): String = buildString {
        append("# Managed by Phone Server; changes here are overwritten. Edit domains in the dashboard.\n\n")
        append("(ps-log) {\n\tlog {\n\t\toutput file ").append(DomainsCore.quote(logFile)).append(" {\n")
        append("\t\t\troll_size 5MiB\n\t\t\troll_keep 3\n\t\t}\n\t\tformat json\n\t}\n}\n\n")
        if (firewall != null) append("(ps-firewall) {\n").append(firewall).append("}\n\n")
        // For the default :8080 site in the user's Caddyfile.
        append("(ps-site) {\n\timport ps-log\n")
        if (firewall != null) append("\troute {\n\t\timport ps-firewall\n\t}\n")
        append("}\n")
        for (s in sites.sortedBy { it.host }) {
            append("\nhttp://").append(s.host).append(':').append(port).append(" {\n\timport ps-log\n\troute {\n")
            append("\t\thandle ").append(DomainsCore.VERIFY_PATH).append(s.token).append(" {\n")
            append("\t\t\trespond ").append(DomainsCore.quote(s.token)).append(" 200\n\t\t}\n")
            if (firewall != null) append("\t\timport ps-firewall\n")
            if (s.headers.isNotEmpty()) {
                append("\t\theader {\n\t\t\tdefer\n")
                for ((k, v) in s.headers) {
                    append("\t\t\t").append(k)
                    if (!k.startsWith('-')) append(' ').append(DomainsCore.quote(v))
                    append('\n')
                }
                append("\t\t}\n")
            }
            s.routes.sortedByDescending { it.first.length }.forEachIndexed { i, (path, strip, u) ->
                append("\t\t@route").append(i).append(" path ").append(path).append(' ').append(path).append("/*\n")
                append("\t\thandle @route").append(i).append(" {\n")
                if (strip) append("\t\t\turi strip_prefix ").append(path).append('\n')
                upstream(u, "\t\t\t", lbWeights)
                append("\t\t}\n")
            }
            append("\t\thandle {\n")
            upstream(s.target, "\t\t\t", lbWeights)
            append("\t\t}\n\t}\n}\n")
        }
    }

    /**
     * Registry rows for the proxyable parts of [sites]: the site target and each path route
     * whose upstream is a local port, as plain-HTTP private routes (TLS ends at the tunnel,
     * Tailscale Serve or the user's own Caddyfile, as today). Static folders and missing
     * targets are served by Caddy itself and are not proxy routes, so they are left out.
     */
    fun routesFromSites(sites: List<Site>): List<Route> = sites.flatMap { s ->
        val out = mutableListOf<Route>()
        fun proxy(path: String, u: Upstream) {
            when (u) {
                is Upstream.Proxy -> out += Route(
                    id = s.host + path, host = s.host, path = path,
                    upstreamHost = "127.0.0.1", upstreamPort = u.port,
                    protocol = PROTOCOL_HTTP, exposure = "private", tls = "off",
                )
                // One registry row per pooled replica, in pool order.
                is Upstream.Pool -> u.ports.filter { it in 1..65535 }.distinct()
                    .forEachIndexed { i, port ->
                        out += Route(
                            id = if (i == 0) s.host + path else s.host + path + "#" + port,
                            host = s.host, path = path,
                            upstreamHost = "127.0.0.1", upstreamPort = port,
                            protocol = PROTOCOL_HTTP, exposure = "private", tls = "off",
                        )
                    }
                else -> Unit
            }
        }
        proxy("", s.target)
        s.routes.forEach { (path, _, u) -> proxy(path, u) }
        out
    }

    /** Registry rows for named services ([ServiceNamesCore.Service]): private plain-HTTP routes to their ports. */
    fun routesFromServices(services: List<ServiceNamesCore.Service>): List<Route> = services.map { s ->
        Route(
            id = s.id, host = s.host, path = "",
            upstreamHost = "127.0.0.1", upstreamPort = s.port,
            protocol = PROTOCOL_HTTP, exposure = "private", tls = "off",
        )
    }

    private fun upstreamName(id: String): String =
        "ps_" + id.replace(Regex("[^A-Za-z0-9_.-]"), "_")

    /**
     * The optional nginx stream snippet for raw-TCP routes only (SSH-style pass-through with
     * upstream groups). HTTP routes are skipped: they belong in [caddyConfig]. A TCP route is
     * published only when its exposure is not [EXPOSURE_PUBLIC] (public is denied by default),
     * its listen port can be bound unprivileged (1024-65535; Android cannot bind low ports),
     * and its upstream port is valid; every omitted route is named in a comment with the reason.
     * With nothing to publish the snippet is just the header comments.
     */
    fun nginxTcpConfig(routes: List<Route>): String {
        val kept = mutableListOf<Route>()
        val omitted = mutableListOf<Pair<Route, String>>()
        for (r in routes.filter { it.protocol == PROTOCOL_TCP }) {
            when {
                r.exposure == EXPOSURE_PUBLIC ->
                    omitted += r to "public exposure denied by default"
                r.listenPort !in 1024..65535 ->
                    omitted += r to "listen port ${r.listenPort} cannot be bound unprivileged (1024-65535)"
                r.upstreamPort !in 1..65535 ->
                    omitted += r to "upstream port ${r.upstreamPort} is not valid"
                else -> kept += r
            }
        }
        return buildString {
            append("# Optional raw-TCP ingress (generated by Phone Server; nginx stream module).\n")
            append("# HTTP routes belong in the Caddy config; only raw TCP passes through here.\n")
            for ((r, why) in omitted) {
                append("# omitted ").append(r.id).append(": ").append(why).append('\n')
            }
            if (kept.isEmpty()) {
                append("# No raw-TCP routes to publish.\n")
            } else {
                append("stream {\n")
                for (r in kept) {
                    append("\tupstream ").append(upstreamName(r.id)).append(" {\n")
                        .append("\t\tserver ").append(r.upstreamHost).append(':').append(r.upstreamPort).append(";\n\t}\n")
                    append("\tserver {\n\t\tlisten ").append(r.listenPort).append(";\n")
                        .append("\t\tproxy_pass ").append(upstreamName(r.id)).append(";\n\t}\n")
                }
                append("}\n")
            }
        }
    }
}
