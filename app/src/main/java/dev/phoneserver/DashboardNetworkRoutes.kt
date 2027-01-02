package dev.phoneserver

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

// DASH-R2 structural split: moved verbatim from Dashboard.kt; behavior unchanged.
internal fun Dashboard.dnsForward(r: Request, seg: List<String>): Response = when {
    r.method == "GET" && seg == listOf("status") -> Response.json(DnsForwardBridge.status(ctx))
    r.method == "POST" && seg == listOf("enable") -> dnsForwardEnable(r)
    r.method == "POST" && seg == listOf("config") -> dnsForwardConfig(r)
    else -> Response.error(404, "No such DNS forwarding endpoint")
}

internal fun Dashboard.dnsForwardTier(): DnsForwardCore.PrivilegeTier =
    if (Root.available) DnsForwardCore.PrivilegeTier.ROOT else DnsForwardCore.PrivilegeTier.UNROOTED

internal fun Dashboard.dnsForwardStatusWithNote(status: JSONObject): JSONObject = status.put("note",
    "Listening state only: no DNS self-query was run, so whether LAN clients get " +
        "answers is not verified by this endpoint.")

internal fun Dashboard.dnsForwardEnable(r: Request): Response {
    val body = r.json()
    if (!body.has("enabled")) return Response.error(400, "enabled (true or false) is required")
    val on = body.optBoolean("enabled")
    val tier = dnsForwardTier()
    DnsForwardBridge.setEnabled(ctx, on, tier)
    val status = DnsForwardBridge.status(ctx)
    val running = status.optBoolean("running")
    mcp.auditEvent(r.client, "dashboard", "dns_forward.enable",
        JSONObject().put("enabled", on).put("tier", tier.wireName)
            .put("running", running).put("mode", status.optString("mode")),
        if (on && !running) status.optString("lastError").takeIf { it.isNotEmpty() } else null)
    return Response.json(dnsForwardStatusWithNote(status))
}

internal fun Dashboard.dnsForwardConfig(r: Request): Response {
    val body = r.json()
    val tier = dnsForwardTier()
    val port = if (body.has("port")) body.optInt("port", -1) else DnsForwardBridge.port(ctx)
    val loopbackOnly = if (body.has("loopbackOnly")) body.optBoolean("loopbackOnly")
        else DnsForwardBridge.loopbackOnly(ctx)
    val upstreamsCsv: String? = when {
        !body.has("upstreams") -> null
        body.opt("upstreams") is JSONArray -> {
            val list = body.optJSONArray("upstreams")!!
            val parts = mutableListOf<String>()
            for (i in 0 until list.length()) {
                val entry = list.opt(i) as? String
                    ?: return Response.error(400, "Each upstream must be a \"host:port\" string")
                parts += entry
            }
            parts.joinToString(",")
        }
        body.opt("upstreams") is String -> body.optString("upstreams")
        else -> return Response.error(400, "upstreams must be a \"host:port\" string or a list of \"host:port\" strings")
    }
    val plan = DnsForwardCore.bindPlan(port, tier, loopbackOnly)
    if (!plan.attemptBind) return Response.error(400, plan.reason)
    val parsed = DnsForwardCore.parseUpstreams(upstreamsCsv ?: DnsForwardBridge.upstreamsCsv(ctx))
    val validation = DnsForwardCore.validateChain(parsed, plan.bindAddress, plan.bindPort)
    if (!validation.ok) return Response.error(400,
        "DNS upstream chain refused (${validation.error}): it must be non-empty and must never " +
            "point back at this listener (${plan.bindAddress}:${plan.bindPort}).")
    val canonical = validation.upstreams.joinToString(",") { DnsForwardCore.wire(it) }
    DnsForwardBridge.setConfig(ctx, port, loopbackOnly, canonical)
    val status = DnsForwardBridge.status(ctx)
    val running = status.optBoolean("running")
    val shown = JSONArray()
    for (u in validation.upstreams) shown.put(DnsForwardCore.wire(u))
    mcp.auditEvent(r.client, "dashboard", "dns_forward.config",
        JSONObject().put("port", port).put("loopbackOnly", loopbackOnly)
            .put("upstreams", shown).put("tier", tier.wireName)
            .put("running", running).put("mode", status.optString("mode")),
        if (status.optBoolean("enabled") && !running)
            status.optString("lastError").takeIf { it.isNotEmpty() } else null)
    return Response.json(dnsForwardStatusWithNote(status))
}

internal fun Dashboard.coreEnabled(id: String) = when (id) {
    "ssh" -> cfg.sshEnabled
    "web" -> cfg.webEnabled
    "tunnel" -> cfg.tunnelToken.isNotEmpty() && !cfg.isDisabled("tunnel")
    "tailscale" -> cfg.tailscaleEnabled
    "filetransfer" -> cfg.fileTransferEnabled
    "nginx-proxy" -> cfg.nginxProxyEnabled
    else -> false
}

internal fun Dashboard.setCoreEnabled(id: String, on: Boolean, r: Request): Response? {
    when (id) {
        "ssh" -> cfg.sshEnabled = on
        "web" -> cfg.webEnabled = on
        "filetransfer" -> cfg.fileTransferEnabled = on
        "nginx-proxy" -> cfg.nginxProxyEnabled = on
        "tunnel" -> {
            val token = r.json().optString("token").trim()
            if (token.isNotEmpty()) cfg.tunnelToken = token
            if (on && cfg.tunnelToken.isEmpty()) return Response.error(400, "a tunnel token is needed")
            cfg.setDisabled("tunnel", !on)
        }
        "tailscale" -> {
            // Turning the module off is network-fatal (IR-005): snapshot before, arm the
            // dead-man rollback after, exactly like a settings save. (When turning it on,
            // saveTailscale above already recorded any setting changes.)
            val before = tailscale.capture()
            if (on) saveTailscale(r.json())?.let { return it }
            cfg.tailscaleEnabled = on
            tailscale.onSaved(ctx, before)
        }
    }
    return null
}

internal fun Dashboard.tailscaleJson() = JSONObject()
    .put("enabled", cfg.tailscaleEnabled)
    .put("hostname", cfg.tailscaleHostname)
    .put("hasAuthKey", cfg.tailscaleAuthKey.isNotEmpty())
    .put("exitNode", cfg.tailscaleExitNode)
    .put("routes", cfg.tailscaleRoutes)
    .put("tags", cfg.tailscaleTags)
    .put("serve", cfg.tailscaleServe)
    .put("proxy", cfg.tailscaleProxy)
    .put("doh", cfg.tailscaleDoh)
    .put("dohPath", DohCore.PATH)
    .put("proxyPort", Tailscale.PROXY_PORT)
    // Last-known-good snapshot + armed dead-man rollback (IR-005); booleans only, no key value.
    .put("lastGood", tailscale.lastGoodJson() ?: JSONObject.NULL)
    .put("deadMan", tailscale.deadManJson() ?: JSONObject.NULL)
    .put("status", if (cfg.tailscaleEnabled) tailscale.status() else JSONObject().put("state", "Stopped"))

internal fun Dashboard.tailscaleRoute(r: Request, seg: List<String>): Response {
    if (r.method == "GET" && seg.isEmpty()) return Response.json(tailscaleJson())
    if (r.method != "POST") return Response.error(404, "No such Tailscale endpoint")
    // The DoH self-test only needs AdGuard Home, so it runs even before Tailscale is up.
    if (seg == listOf("doh-test")) return dohTest()
    // Confirming a network change and restoring the last-known-good settings must also
    // work when the change turned Tailscale off (that is exactly when they are needed);
    // reaching this authorized endpoint over a fresh connection is itself a confirmation.
    if (seg == listOf("confirm")) {
        tailscale.confirmDeadMan(ctx)
        return Response.ok()
    }
    if (seg == listOf("restore-last-good")) {
        val proxyBefore = cfg.tailscaleProxy
        tailscale.restoreLastGood(ctx)?.let { return Response.error(500, it) }
        // Same apply/restart split as an ordinary save: a proxy-flag change or turning
        // the module back on needs the daemon restarted, the rest is a plain re-apply.
        if (proxyBefore != cfg.tailscaleProxy || (cfg.tailscaleEnabled && daemon("tailscaled") == null)) {
            ServerService.restart(ctx)
        } else if (cfg.tailscaleEnabled) {
            background { tailscale.apply() }
        }
        return Response.ok()
    }
    if (!cfg.tailscaleEnabled || daemon("tailscaled") == null) return Response.error(409, "Turn on the Tailscale module first")
    when (seg) {
        emptyList<String>() -> {
            val proxy = cfg.tailscaleProxy
            saveTailscale(r.json())?.let { return it }
            // The proxy is a tailscaled flag, so it needs a new process (which then applies
            // everything); the rest is applied to the running one with `tailscale up`.
            if (proxy != cfg.tailscaleProxy) ServerService.restart(ctx) else background { tailscale.apply() }
        }
        listOf("login") -> background { tailscale.apply() }
        listOf("logout") -> tailscale.logout()?.let { return Response.error(500, it) }
        else -> return Response.error(404, "No such Tailscale endpoint")
    }
    return Response.ok()
}

internal fun Dashboard.background(block: () -> Unit) = Thread(block, "tailscale-up").apply { isDaemon = true; start() }

internal fun Dashboard.dohTest(): Response {
    val query = DohCore.query("example.com")
    val answer = Doh.forward(query, Doh.UPSTREAM_PORT)
        ?: return Response.error(502, "AdGuard Home didn't answer on 127.0.0.1:${Doh.UPSTREAM_PORT}")
    val rcode = DohCore.rcode(answer)
    if (rcode != 0) return Response.error(502, "The DNS server answered with error code $rcode")
    return Response.json(JSONObject().put("ok", true).put("bytes", answer.size).put("rcode", rcode).put("path", DohCore.PATH))
}

internal fun Dashboard.saveTailscale(body: JSONObject): Response? {
    // Snapshot the prior effective config before mutating anything (IR-005 last-known-good
    // + dead-man rollback); only a fully validated save below records it via onSaved.
    val before = tailscale.capture()
    val host = body.optString("hostname", cfg.tailscaleHostname).trim().lowercase()
    if (!Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?").matches(host)) {
        return Response.error(400, "Use letters, digits and dashes for the device name")
    }
    val cidr = Regex("[0-9a-fA-F:.]+/[0-9]{1,3}")
    val routes = body.optString("routes", cfg.tailscaleRoutes).split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    routes.firstOrNull { !cidr.matches(it) }?.let { return Response.error(400, "$it isn't a subnet like 192.168.1.0/24") }
    val tags = body.optString("tags", cfg.tailscaleTags).split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
        .map { if (it.startsWith("tag:")) it else "tag:$it" }
    val serve = body.optString("serve", cfg.tailscaleServe)
    if (serve !in setOf("off", "tailnet", "funnel")) return Response.error(400, "Unknown Serve mode")
    cfg.tailscaleHostname = host
    cfg.tailscaleRoutes = routes.joinToString(",")
    cfg.tailscaleTags = tags.joinToString(",")
    cfg.tailscaleServe = serve
    if (body.has("exitNode")) cfg.tailscaleExitNode = body.optBoolean("exitNode")
    if (body.has("proxy")) cfg.tailscaleProxy = body.optBoolean("proxy")
    if (body.has("doh")) cfg.tailscaleDoh = body.optBoolean("doh")
    // An empty key keeps the saved one; "clearAuthKey" forgets it.
    body.optString("authKey").trim().takeIf { it.isNotEmpty() }?.let { cfg.tailscaleAuthKey = it }
    if (body.optBoolean("clearAuthKey")) cfg.tailscaleAuthKey = ""
    tailscale.onSaved(ctx, before)
    return null
}

internal fun Dashboard.portFree(port: Int) = try {
    java.net.ServerSocket(port).close()
    true
} catch (_: java.io.IOException) {
    false
}

internal fun Dashboard.broadcastHa(body: JSONObject) {
    val peers = cluster.state.peers()
    if (peers.isEmpty()) return
    Thread({
        for (p in peers) runCatching { cluster.peerJson(p, "POST", "/api/ha", body) }
    }, "ha-sync").apply { isDaemon = true }.start()
}

internal fun Dashboard.adguardHandle(r: Request, seg: List<String>): Response {
    adguardDashboardHandle(r, seg)?.let { return it }
    return when {
    r.method == "GET" && seg == listOf("status") -> {
        val text = AdGuardTls.configText(ctx)
        val st = AdGuardFilteringCore.status(text)
        val verify = AdGuardTls.verifyFiltering(ctx)
        val tlsStatus = AdGuardTls.status(ctx)
        // Self-check through the running daemon: config text alone cannot prove the
        // instance actually accepted filtering_enabled, so ask /control/filtering/status.
        val api = AdGuardTls.apiFilteringStatus(ctx)
        val apiAvailable = api.optBoolean("available", false)
        val apiHealthy = apiAvailable && api.optBoolean("healthy", false)
        val tlsPortsCorrect = (st.dotPort ?: AdGuardFilteringCore.DOT_PORT) == AdGuardFilteringCore.DOT_PORT &&
            (st.doqPort ?: AdGuardFilteringCore.DOQ_PORT) == AdGuardFilteringCore.DOQ_PORT
        Response.json(JSONObject()
            .put("enabled", st.filteringEnabled && st.protectionEnabled)
            .put("tls", AdGuardTlsCore.enabled(text))
            .put("listening", tlsStatus.optBoolean("listening"))
            .put("certs", tlsStatus.optBoolean("certs"))
            .put("upstream", "127.0.0.1:${Doh.UPSTREAM_PORT}")
            .put("httpsPort", tlsStatus.optInt("httpsPort", AdGuardTls.HTTPS_PORT))
            .put("dotPort", tlsStatus.optInt("dotPort", AdGuardTls.DOT_PORT))
            .put("filteringBlock", st.filteringBlock)
            .put("filteringEnabled", st.filteringEnabled)
            .put("protectionEnabled", st.protectionEnabled)
            .put("filtersPresent", st.enabledFilters > 0)
            .put("enabledFilters", st.enabledFilters)
            .put("tlsPortsCorrect", tlsPortsCorrect)
            .put("lastRepair", AdGuardTls.lastRepairKeys().joinToString(", "))
            .put("apiAvailable", apiAvailable)
            .put("apiFilteringEnabled", if (apiAvailable) api.optBoolean("enabled", false) else JSONObject.NULL)
            .put("apiEnabledFilters", api.optInt("enabledFilters", 0))
            .put("apiRulesTotal", api.optLong("rulesTotal", 0))
            .put("apiError", api.optString("error").takeIf { it.isNotEmpty() && it != "null" } ?: JSONObject.NULL)
            .put("healthy", st.healthy && tlsPortsCorrect && apiHealthy)
            .put("filteringVerified", verify.optBoolean("filteringVerified", false))
            .put("domain", verify.optString("domain", "doubleclick.net"))
            .put("result", verify.optString("result", ""))
        )
    }
    r.method == "POST" && seg == listOf("repair") -> {
        val result = AdGuardTls.repairConfig(ctx)
        if (result == null) {
            Response.error(500, AdGuardTls.error() ?: "repair failed")
        } else {
            Response.json(JSONObject()
                .put("changed", result.changed)
                .put("changedKeys", JSONArray(result.changedKeys))
                .put("healthy", AdGuardFilteringCore.status(result.text).healthy)
            )
        }
    }
    r.method == "GET" && seg == listOf("verify") -> Response.json(AdGuardTls.verifyFiltering(ctx))
    else -> Response.error(404, "No such adguard endpoint")
    }
}

internal fun Dashboard.dashboardNetworkRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        seg.firstOrNull() == "network" -> network.handle(r, seg.drop(1))
        seg.firstOrNull() == "ddns" -> ddns.handle(r, seg.drop(1))
        seg.firstOrNull() == "dns-forward" -> dnsForward(r, seg.drop(1))
        seg.firstOrNull() == "adguard" && seg.getOrNull(1) != "tls" -> adguardHandle(r, seg.drop(1))
        r.method == "GET" && seg == listOf("domains", "services") ->
            Response.json(ServiceNames.json(ctx, paths, apps, cfg, deploys, check = r.query["check"] == "1"))
        r.method == "POST" && seg == listOf("domains", "services") ->
            Response.json(ServiceNames.json(ctx, paths, apps, cfg, deploys)
                .put("added", ServiceNames.publish(ctx, paths, apps, cfg, deploys)))
        r.method == "POST" && seg == listOf("domains", "services", "every") -> {
            val minutes = r.json().optInt("minutes", 60)
            if (minutes !in 0..1440) Response.error(400, "Choose 0 (off) or 1–1440 minutes")
            else {
                cfg.adguardNameSyncMinutes = minutes
                Response.json(ServiceNames.json(ctx, paths, apps, cfg, deploys))
            }
        }
        seg.firstOrNull() == "domains" -> domains.handle(r, seg.drop(1))
        seg.firstOrNull() == "firewall" -> firewall.handle(r, seg.drop(1))
        seg.firstOrNull() == "ui" && seg.getOrNull(1) == "prefs" -> uiPrefs.handle(r, seg.drop(2))
        seg[0] == "tailscale" -> tailscaleRoute(r, seg.drop(1))
        seg.firstOrNull() == "adguard" && seg.getOrNull(1) == "tls" -> when {
            r.method == "GET" -> Response.json(AdGuardTls.status(ctx))
            r.method == "POST" && seg.getOrNull(2) == "enable" -> AdGuardTls.enable(ctx)?.let { Response.error(409, it) } ?: Response.ok()
            r.method == "POST" && seg.getOrNull(2) == "disable" -> AdGuardTls.disable(ctx)?.let { Response.error(409, it) } ?: Response.ok()
            else -> Response.error(404, "unknown encrypted-DNS action")
        }
        else -> null
    }
}
