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

/**
 * The web dashboard: a single-page UI (assets/dashboard.html) plus a JSON API to manage
 * modules, apps and deployments. Runs inside [ServerService], beside the supervisor, so
 * restarting services doesn't take it down.
 *
 * Auth: log in with the dashboard password (shown in the app) for a session cookie, or send
 * it as "Authorization: Bearer <password>" from scripts.
 */
class Dashboard(private val ctx: Context) {
    private val cfg = Config(ctx)
    private val paths = Paths(ctx)
    private val apps = Apps(ctx, paths)
    private val deploys = Deploys(ctx, paths)
    // Route-only subsystems are built on first touch (plain `by lazy`, the sharesApi/pages
    // precedent in this file): handle()/route() name every first use, and the default
    // SYNCHRONIZED lazy delegate keeps publication safe across the dashboard's HTTP threads.
    // This is use-based laziness, NOT edition stripping: lite and full run the same
    // dashboard, and the edition switches at runtime (clusterRoute "edition" ->
    // Cluster.setEdition over Config.editionMode), so skipping a subsystem for the boot
    // edition would break the moment the edition flips — deferring to first use cannot.
    // start() below touches the lazy few whose enabled/configured gate is on, so every
    // always-on duty the user turned on stays eager; a construction failure now surfaces
    // at that first request (the HTTP layer answers 500 and the next request retries the
    // initializer) instead of aborting service start. Kept eager on purpose: cfg/paths
    // (foundation), apps (catalog parse behind /api/modules), alpine/files (core routes;
    // files is never deferred), auth (the login gate), http (the listener itself),
    // firewall (allows() runs on every request), network/repeater (buildModules reads
    // them on every poll; the repeater also resumes a group the user enabled), notify
    // (enabling it in its settings saves prefs with no restart/start hook, so its
    // periodic ticks must already be scheduled), doh (its own loopback listener), and
    // directShare (trivial constructor, path-checked on every request).
    private val deployApi by lazy { DeployApi(ctx, paths) }
    private val alpine = Alpine(ctx, paths)
    private val files = FileBrowser(ctx, paths)
    private val ssh by lazy { SshAdmin(paths, alpine) }
    private val auth = AuthSecurity(cfg.dashboardAuth, persist = { cfg.dashboardAuth = it })
    // Room for live views and downloads forwarded to other phones, which hold a thread each.
    private val http = Http(cfg.dashboardPort, threads = 32, handler = ::handle)
    // The initializer starts the cluster listener (with the boot path's IOException logged,
    // not thrown, so a first touch from a route thread cannot fail differently); start()
    // touches it only when this phone is actually clustered (state file present or HA apps
    // configured), which is also what sets Cluster.instance for ServerService's HA duties.
    private val clusterLazy = lazy {
        Cluster(ctx) { r, peer -> route(r, peer) }.also { c ->
            try {
                c.start()
            } catch (e: java.io.IOException) {
                Jobs.line("cluster port could not open: ${e.message}")
            }
        }
    }
    private val cluster by clusterLazy
    private val network = NetworkTools(ctx, paths)
    // Ai.start() no-ops while AI is disabled, so build+start in the initializer keeps every
    // first touch (buildModules' enabled/running read, /api/ai, the routines/MCP
    // constructors, the enable action) behaving as the old eager start() did.
    private val aiLazy = lazy { Ai(ctx).also { it.start() } }
    private val ai by aiLazy
    // No auto-start here: buildModules reads solver.running on every poll while the solver
    // is disabled, and that must not open its listener; start() and the enable action do.
    private val solverLazy = lazy { Solver(ctx, cfg) }
    private val solver by solverLazy
    private val wol by lazy { WakeOnLan(ctx, cfg) }
    private val mail by lazy { Mail(cfg, apps, alpine) }
    private val repeater = WifiRepeater.get(ctx)
    // The initializer starts the routines clock. start() touches it only when AI is enabled
    // (the clock's own gate in Routines.tick); the AI enable action restarts the server, so
    // a runtime enable still gets its clock from the next boot's touch.
    private val routinesLazy = lazy { Routines(ctx, ai).also { it.start() } }
    private val routines by routinesLazy
    private val notify = Notify(ctx)
    private val alerts = Alerts(ctx, notify)
    private val databasesLazy = lazy { Databases(paths, files, apps, deploys, alpine) }
    private val databases by databasesLazy
    private val mcpLazy = lazy { Mcp(ctx, cfg, files, ai) { route(it) } }
    private val mcp by mcpLazy
    private val firewall: Firewall = Firewall(ctx, { domains.apply() }) { client, presetId, ruleCount ->
        mcp.auditEvent(client, "dashboard", "firewall.preset_apply",
            JSONObject().put("preset", presetId).put("rules", ruleCount))
    }
    // Plain construction: the boot-time Caddy apply stays in start() behind the same
    // configured files Domains.start() itself checks, and firewall preset saves reach
    // apply() through the lambda above whenever they happen.
    private val domainsLazy = lazy { Domains(ctx, paths, deploys, apps) { firewall.rules } }
    private val domains by domainsLazy
    // The initializer starts the 5-minute timer; start() touches it only when ddns.json
    // exists (entries configured — the tick's own gate). POST /api/ddns is the first touch
    // that creates the file, so the timer starts with the first entry either way.
    private val ddnsLazy = lazy { Ddns(ctx).also { it.start() } }
    private val ddns by ddnsLazy
    private val uiPrefs by lazy { UiPrefs(java.io.File(paths.root, "ui-prefs.json")) }
    private val directShare = DirectShare(lanNetworks = ::shareNetworks)
    private val vault by lazy { CredentialVault(ctx) }
    private val sharesApi by lazy { SharesApi(ctx, cluster, ::apiBase, ::authorized) }
    private val notificationInbox by lazy { NotificationInbox(ctx) }
    // DNS-over-HTTPS bound to loopback only: Tailscale Serve is the only way in, with its
    // .ts.net certificate terminating TLS in front of it.
    private val doh = Http(Doh.PORT, threads = 4, bindAddress = java.net.InetAddress.getLoopbackAddress(), handler = Doh::route)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var lastInterfaceRebindMs = 0L
    private val rolloutLock = Any()
    @Volatile private var clusterRolloutRunning = false

    fun start() {
        http.start()
        watchInterfaces()
        runCatching { doh.start() }
        phoneInstance = this
        // Enabled/configured duties stay eager; the rest stays unbuilt until first touch
        // (see the lazy fields above). Each gate reads the same flag/file the subsystem's
        // own start path gates on, and the enable paths that lack a restart (module
        // actions, the subsystems' own settings routes) touch the property themselves.
        val aiOn = AiConfig(ctx).enabled
        if (aiOn) aiLazy.value
        if (cfg.solverEnabled) solver.start()
        if (aiOn) routinesLazy.value
        notify.start()
        Jobs.onFinished = { title, error -> Notify.jobFinished(notify, title, error) }
        AppUpdates.onChecked = { count ->
            if (count > 0) notify.event(
                "updates.available",
                "Phone Server: updates are waiting",
                "$count installed app${if (count == 1) "" else "s"} can be updated from the dashboard.",
            )
        }
        notify.event("server.started", "Phone Server is online", "The dashboard and its modules are running.")
        startHibernationEvaluator()
        // Domains.start() itself no-ops unless a domains file exists; gating on the same
        // files here only avoids constructing Domains on phones that never configured one.
        if (java.io.File(paths.root, "domains.json").exists() ||
            java.io.File(paths.etc, "Caddyfile.d/ps-domains.caddy").exists()) domains.start()
        if (java.io.File(paths.root, "ddns.json").exists()) ddnsLazy.value
        repeater.resume()
        // Configured cluster (state present or HA apps set): build + listen now, as before.
        // An unconfigured phone builds its cluster identity/listener on first touch instead
        // (settings/status reads, a cluster route, an interface rebind) — never skipped.
        if (java.io.File(paths.root, "cluster/state.json").exists() || cfg.haApps.isNotEmpty()) {
            clusterLazy.value
        }
        // Building MCP here when enabled keeps Mcp.instance set for ServerService's
        // scheduled audit-checkpoint export; when disabled, Mcp.handle() 404s before use
        // and the first audit event builds it.
        if (cfg.mcpEnabled) mcpLazy.value
    }

    fun stop() {
        if (phoneInstance === this) phoneInstance = null
        Jobs.onFinished = null
        AppUpdates.onChecked = null
        notify.stop()
        stopHibernationEvaluator()
        // Wake gateways hold module ports: release them (and any spliced clients)
        // with the rest of the listeners instead of leaking bound ports.
        runCatching { ModuleWakeGateway.stopAll() }
        // Lazy subsystems are stopped only when built — touching them here would construct
        // them (threads, listeners) just to shut them down (DesktopLink.closeIfInitialized
        // precedent below).
        if (routinesLazy.isInitialized()) routines.stop()
        repeater.suspend()
        if (ddnsLazy.isInitialized()) ddns.stop()
        if (aiLazy.isInitialized()) ai.stop()
        if (solverLazy.isInitialized()) solver.stop()
        network.stop()
        if (databasesLazy.isInitialized()) databases.close()
        if (clusterLazy.isInitialized()) cluster.stop()
        networkCallback?.let { cb ->
            runCatching { ctx.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
            networkCallback = null
        }
        DesktopLink.closeIfInitialized()
        http.stop()
        doh.stop()
    }

    /**
     * Rebinds the wildcard dashboard/cluster listeners when interfaces come or go — notably
     * when the official Tailscale app's VPN (tun) interface appears, after which the dashboard
     * must answer on that address too (IR-005). A VPN-transport request is included so VPN
     * callbacks fire, not only the default network's. Auth is untouched: requests arriving on
     * a tun address still need the dashboard password/session like any other non-loopback
     * visitor; the loopback DoH listener is deliberately not rebound.
     */
    private fun watchInterfaces() {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = rebindHttpSoon()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = rebindHttpSoon()
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .build()
        runCatching {
            cm.registerNetworkCallback(request, cb)
            networkCallback = cb
        }
    }

    /** Debounced rebind off the callback thread; established connections are not dropped. */
    private fun rebindHttpSoon() {
        val now = System.currentTimeMillis()
        if (now - lastInterfaceRebindMs < 5_000) return
        lastInterfaceRebindMs = now
        Thread({
            runCatching { http.rebind() }
            runCatching { cluster.rebindHttp() }
        }, "http-rebind").apply { isDaemon = true; start() }
    }

    private fun shareNetworks(): List<Cidr> = runCatching {
        val connectivity = ctx.getSystemService(ConnectivityManager::class.java)
        connectivity.allNetworks.flatMap { network ->
            val capabilities = connectivity.getNetworkCapabilities(network)
            if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true &&
                capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) != true) return@flatMap emptyList()
            connectivity.getLinkProperties(network)?.linkAddresses.orEmpty().mapNotNull { link ->
                FirewallCore.parseCidr("${link.address.hostAddress}/${link.prefixLength}")?.takeIf { it.prefix > 0 }
            }
        }
    }.getOrDefault(emptyList())

    private fun handle(r: Request): Response {
        // Any non-GET entering over HTTP may write state this phone's status/overview
        // aggregates describe (including the branches below that bypass route(): login,
        // cluster, the nodes proxy, shares/desktop/mcp/hooks), so drop the 3s aggregate
        // cache first. route() repeats this for in-process calls that never reach handle().
        if (r.method != "GET") invalidateAggregates()
        // Loopback (the phone itself) is never blocked; see FirewallCore.allows.
        if (!firewall.allows(r)) return Response.error(403, "This address is blocked by the dashboard firewall")
        if (r.path == DirectShare.API || r.path.startsWith("${DirectShare.API}/")) {
            return directShare.handle(r) { authorized(r) }
        }
        if (r.path.startsWith("/api/shares/")) {
            return sharesApi.handle(r)
        }
        if (r.method == "GET") when (r.path) {
            "/share", "/share/" -> return Response(200, sharePage, "text/html; charset=utf-8", DirectShare.PAGE_HEADERS)
            "/share/app.js" -> return Response(200, shareScript, "text/javascript; charset=utf-8", DirectShare.PAGE_HEADERS)
        }
        if (r.method == "GET" && (r.path == "/" || r.path == "/index.html")) return page(r)
        if (r.method == "GET" && r.path == "/favicon.svg") {
            val svg = ctx.assets.open("favicon.svg").use { it.readBytes() }
            return Response(200, svg, "image/svg+xml", mapOf("Cache-Control" to "max-age=86400"))
        }
        if (r.method == "GET" && r.path == "/dashboard.css") {
            val css = ctx.assets.open("dashboard.css").use { it.readBytes() }
            return Response(200, css, "text/css; charset=utf-8", mapOf("Cache-Control" to "max-age=86400"))
        }
        // The dashboard head loads this deferred; it must exist in production too (a 404
        // round-trip used to block first paint before parsing continued).
        if (r.method == "GET" && r.path == "/dashboard-i18n.js") return i18nScriptResponse(r)
        if (r.method == "GET" && r.path.startsWith("/vendor/")) return vendor(r)
        if (r.method == "GET" && r.path.startsWith("/guides/")) return pngAsset(r, "guides", r.path.removePrefix("/guides/"))
        if (r.method == "GET" && r.path.startsWith("/module-icons/")) {
            return pngAsset(r, "module-icons", r.path.removePrefix("/module-icons/"))
        }
        if (r.path.startsWith("/desktop/v1/")) return DesktopLink.get(ctx).handle(r)
        // MCP clients use their own token, not a dashboard session.
        if (r.path == "/mcp" || r.path.startsWith("/mcp/")) return mcp.handle(r)
        // Deploy hooks for CI: authenticated by their own token or signature, not a session.
        if (r.path.startsWith("/hooks/")) return deployApi.hook(r)
        // Alerts ingest: signed sources authenticate by per-source HMAC, not a session
        // (management routes under /api/alerts/inbox|sources|test keep the session gate).
        if (r.method == "POST" && r.path == "/api/alerts") return alerts.ingest(r)
        if (!r.path.startsWith("/api/")) return Response.error(404, "not found")
        val terminal = r.path == "/api/terminal" || r.path.startsWith("/api/nodes/") && r.path.endsWith("/terminal")
        if (!AuthSecurity.browserAllowed(r.method, r.headers, terminal)) {
            return Response.error(403, "Use the dashboard from its own address")
        }
        if (r.path == "/api/login" && r.method == "POST") return login(r)
        authorized(r)?.let { return it }
        val seg = r.path.removePrefix("/api/").split('/')
        if (seg[0] == "nodes" && seg.size >= 3) return cluster.proxy(r, seg[1], seg.drop(2)) { sessionValid(r) }
        if (seg[0] == "cluster") return clusterRoute(r, seg.drop(1))
        return route(r)
    }

    /** Still logged in: rechecked while a forwarded terminal is open. */
    private fun sessionValid(r: Request) = synchronized(auth) {
        localRequest(r) || (auth.session(r.cookie(COOKIE)) || auth.session(r.cookie(LEGACY_COOKIE))) ||
            AuthSecurity.bearer(r.headers)?.let(::passwordMatches) == true
    }

    /**
     * In-process requests only (MCP dispatch, cluster quick actions), flagged at construction.
     * A loopback socket address is NOT trusted: any local process can connect to 127.0.0.1 and
     * tunnels can rewrite apparent clients, so every socket visitor — including the in-app
     * WebView on loopback — authenticates with a session or the dashboard password.
     */
    private fun localRequest(r: Request) = r.internal

    /**
     * Cluster status as the dashboard receives it: the peer list plus this phone's live
     * status/module snapshot, so the one devices list never needs a second data source.
     */
    private fun clusterJson(): JSONObject {
        val out = cluster.json()
        out.optJSONObject("self")?.let { self ->
            runCatching {
                self.put("online", true).put("lastSeen", System.currentTimeMillis())
                val st = status()
                self.put("status", st)
                self.put("modules", st.optJSONObject("modules") ?: JSONObject())
            }
        }
        return out
    }

    private fun clusterRoute(r: Request, seg: List<String>): Response {
        // Between phones only the control center is exposed (Cluster.handle gates the rest too):
        // the allowlisted catalog and its execution, and every run is written to the audit log here.
        if (r.peer != null && !((r.method == "GET" && seg == listOf("commands")) || (r.method == "POST" && seg == listOf("exec"))))
            return Response.error(403, "Not available between phones")
        val body = if (r.method == "POST") r.json() else JSONObject()
        return when {
            r.method == "GET" && seg.isEmpty() -> Response.json(clusterJson())
            r.method == "GET" && seg == listOf("edition") -> Response.json(JSONObject()
                .put("mode", cfg.editionMode)
                .put("buildLite", BuildConfig.LITE)
                .put("modes", JSONArray(EditionCore.MODES)))
            r.method == "GET" && seg == listOf("commands") -> Response.json(JSONObject()
                .put("actions", ClusterCommandsCore.json())
                .put("categories", JSONArray(ClusterCommandsCore.CATEGORIES)))
            r.method != "POST" -> Response.error(404, "No such cluster endpoint")
            seg == listOf("edition") -> {
                val mode = EditionCore.normalize(body.optString("mode"))
                if (mode !in EditionCore.MODES) Response.error(400, "Unknown edition: use full or lite")
                else Response.json(cluster.setEdition(mode))
            }
            seg == listOf("nearby") -> {
                // Privacy gates for nearby-device join (wave 18): each present boolean
                // updates its pref; absent keys leave the other gate untouched.
                if (body.has("discoverable")) cfg.clusterDiscoverable = body.optBoolean("discoverable")
                if (body.has("acceptJoins")) cfg.clusterAcceptJoins = body.optBoolean("acceptJoins")
                mcp.auditEvent(r.client, "dashboard", "cluster.nearby_set",
                    JSONObject().put("discoverable", cfg.clusterDiscoverable).put("acceptJoins", cfg.clusterAcceptJoins), null)
                Response.json(clusterJson())
            }
            seg == listOf("discover") -> { cluster.discovery.discover(); Response.ok() }
            seg == listOf("pair") -> {
                val target = body.optString("address").trim()
                // "host", "host:port" or "[v6]:port"
                val m = Regex("""^\[?([0-9A-Za-z.:%-]+?)]?(?::(\d{1,5}))?$""").matchEntire(target)
                    ?: return Response.error(400, "Enter the other phone's address, like 192.168.1.20")
                cluster.pair(m.groupValues[1], m.groupValues[2].toIntOrNull() ?: ClusterState.PORT)
            }
            seg == listOf("pair", "cancel") -> { cluster.cancelPairing(); Response.ok() }
            seg.size == 3 && seg[0] == "requests" && seg[2] in setOf("approve", "reject") ->
                if (if (seg[2] == "approve") cluster.approve(seg[1]) else cluster.reject(seg[1])) Response.ok()
                else Response.error(404, "That request expired; ask again from the other phone")
            seg.size == 3 && seg[0] == "members" && seg[2] == "remove" ->
                if (cluster.remove(seg[1])) Response.ok() else Response.error(404, "No such phone in the cluster")
            seg == listOf("leave") -> Response.json(cluster.leave())
            seg == listOf("name") -> {
                val name = Peer.cleanName(body.optString("name"))
                if (name.isEmpty()) return Response.error(400, "Enter a name")
                cluster.state.rename(name)
                Response.ok()
            }
            // Run one allowlisted quick action on this phone. Other phones reach it through
            // /api/nodes/<id>/cluster/exec, so every run is audited with actor and target.
            seg == listOf("exec") -> clusterExec(r, body)
            seg == listOf("update-rollout") -> clusterUpdateRollout(r, body)
            else -> Response.error(404, "No such cluster endpoint")
        }
    }

    /**
     * Executes one [ClusterCommandsCore] quick action locally: an internal call to the phone's own
     * API for endpoint actions, or the single fixed shell command through Shizuku/root for elevated
     * ones. The client can only pick an id from the catalog, never a command.
     */
    private fun clusterExec(r: Request, body: JSONObject): Response {
        val action = ClusterCommandsCore.find(body.optString("action").trim())
            ?: return Response.error(400, "Unknown quick action; see GET /api/cluster/commands")
        val target = body.optString("target").trim().ifEmpty { "self" }
        val args = JSONObject().put("action", action.id).put("risk", action.risk).put("target", target)
        return try {
            val out = if (action.shell != null) {
                if (!ShizukuBridge.granted())
                    throw IllegalStateException("Shizuku isn't granted on this phone; grant it under Phone control first")
                val res = ShizukuBridge.exec(action.shell, action.timeoutMs)
                    ?: throw IllegalStateException("Shizuku didn't answer")
                JSONObject().put("exit", res.exit).put("output", res.output.take(4000))
            } else {
                val bytes = action.body?.toString()?.toByteArray() ?: ByteArray(0)
                val req = Request(action.method, action.path, action.query,
                    mapOf("host" to "localhost", "content-type" to "application/json"),
                    java.io.ByteArrayInputStream(bytes), bytes.size.toLong(), "127.0.0.1", internal = true)
                val res = route(req)
                val text = res.stream?.let { s -> java.io.ByteArrayOutputStream().also(s).toString("UTF-8") }
                    ?: String(res.body, Charsets.UTF_8)
                if (res.status >= 400) throw IllegalStateException(
                    try { JSONObject(text).optString("error") } catch (_: Exception) { "" }.ifEmpty { "Failed (HTTP ${res.status})" })
                JSONObject(text)
            }
            mcp.auditEvent(r.client, "cluster", "quick:${action.id}", args, null)
            Response.json(JSONObject().put("ok", true).put("action", action.id).put("target", target).put("result", out))
        } catch (e: Exception) {
            mcp.auditEvent(r.client, "cluster", "quick:${action.id}", args, e.message ?: "failed")
            Response.json(JSONObject().put("ok", false).put("action", action.id).put("target", target)
                .put("error", (e.message ?: "failed").take(300)))
        }
    }

    /**
     * `POST /api/cluster/update-rollout`: updates every online cluster member one at a time —
     * followers first, the leader last ([UpdateTransportCore.rolloutOrder] over the online ids,
     * leader from [HaCore.leader]) — through the existing per-phone update endpoint
     * (`POST /api/update/install`, on a peer via [Cluster.peerJson], here for this phone).
     * The rollout runs on a background thread (progress via [Jobs.line]); a second rollout
     * while one runs is refused with 409. Offline members are reported as `skipped`.
     * An optional `{version}` pins the release each member installs (newest when omitted).
     */
    private fun clusterUpdateRollout(r: Request, body: JSONObject): Response {
        val version = body.optString("version").trim()
        val now = System.currentTimeMillis()
        val windowMs = cfg.haFailAfter * 1000L
        val selfId = cluster.state.id
        val peers = cluster.state.peers()
        val onlineIds = listOf(selfId) +
            peers.filter { it.lastSeen > 0 && now - it.lastSeen <= windowMs }.map { it.id }
        val offlineIds = peers.filter { it.id !in onlineIds }.map { it.id }
        val leaderId = HaCore.leader(onlineIds)
        val order = UpdateTransportCore.rolloutOrder(onlineIds, leaderId)
        synchronized(rolloutLock) {
            if (clusterRolloutRunning) {
                return Response.error(409, "A cluster update rollout is already running")
            }
            clusterRolloutRunning = true
        }
        val versionJson: Any = if (version.isEmpty()) JSONObject.NULL else version
        val args = JSONObject().put("order", jsonArray(order))
            .put("leader", leaderId ?: JSONObject.NULL).put("version", versionJson)
        mcp.auditEvent(r.client, "cluster", "update_rollout.start", args, null)
        val client = r.client
        Thread({ runClusterRollout(client, order, leaderId, version) }, "cluster-update-rollout")
            .apply { isDaemon = true; start() }
        return Response.json(JSONObject().put("ok", true).put("running", true)
            .put("order", jsonArray(order)).put("leader", leaderId ?: JSONObject.NULL)
            .put("version", versionJson).put("skipped", jsonArray(offlineIds)))
    }

    /**
     * The rollout worker: trigger one member's install, then poll its reported version every
     * [ROLLOUT_POLL_MS] for up to [ROLLOUT_MEMBER_TIMEOUT_MS] before moving on. A member whose
     * trigger is refused is marked failed and the rollout continues with the next member.
     * When this phone itself updates, installing replaces the process, so work after the self
     * step only continues while this process survives (the usual case when this phone is the
     * leader — last, by construction).
     */
    private fun runClusterRollout(client: String, order: List<String>, leaderId: String?, version: String) {
        val updated = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var stopReason: String? = null
        try {
            Jobs.line("Cluster update rollout: ${order.size} phone(s), leader ${leaderId ?: "-"} last")
            for ((index, id) in order.withIndex()) {
                val self = id == cluster.state.id
                val peer = cluster.state.peer(id)
                val name = peer?.name ?: cluster.name
                Jobs.line("Cluster update rollout (${index + 1}/${order.size}): updating $name")
                val before = rolloutVersion(self, peer)
                val triggerError = rolloutTrigger(self, peer, version)
                if (triggerError != null) {
                    failed += id
                    Jobs.line("Cluster update rollout: $name update trigger failed: $triggerError")
                    mcp.auditEvent(client, "cluster", "update_rollout.member", rolloutMemberArgs(
                        id, name, index, before, null), triggerError)
                    continue
                }
                val after = rolloutWaitVersion(self, peer, before)
                if (!after.isNullOrEmpty() && after != before) {
                    updated += id
                    Jobs.line("Cluster update rollout: $name is now $after")
                    mcp.auditEvent(client, "cluster", "update_rollout.member", rolloutMemberArgs(
                        id, name, index, before, after), null)
                } else {
                    failed += id
                    val msg = "$name did not report a new version within ${ROLLOUT_MEMBER_TIMEOUT_MS / 60_000} minutes"
                    Jobs.line("Cluster update rollout: $msg")
                    mcp.auditEvent(client, "cluster", "update_rollout.member", rolloutMemberArgs(
                        id, name, index, before, null), msg)
                }
            }
        } catch (e: Exception) {
            stopReason = e.message ?: e.javaClass.simpleName
            Jobs.line("Cluster update rollout stopped: $stopReason")
        } finally {
            synchronized(rolloutLock) { clusterRolloutRunning = false }
            val args = JSONObject().put("order", jsonArray(order))
                .put("leader", leaderId ?: JSONObject.NULL)
                .put("updated", jsonArray(updated)).put("failed", jsonArray(failed))
            val failedNote = if (failed.isEmpty()) null
                else "${failed.size} phone(s) did not update: ${failed.joinToString(",")}"
            val error = stopReason ?: failedNote
            mcp.auditEvent(client, "cluster", "update_rollout.finish", args, error)
            val failedSuffix = if (failed.isEmpty()) "" else ", ${failed.size} failed"
            Jobs.line("Cluster update rollout finished: ${updated.size} updated$failedSuffix")
        }
    }

    private fun rolloutMemberArgs(id: String, name: String, index: Int, before: String, after: String?) =
        JSONObject().put("id", id).put("name", name).put("index", index)
            .put("before", before).put("after", after ?: JSONObject.NULL)

    /** One member's reported version: this phone's package, or a peer's `/api/status`. */
    private fun rolloutVersion(self: Boolean, peer: Peer?): String {
        if (self) return runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
        if (peer == null) return ""
        return runCatching {
            cluster.peerJson(peer, "GET", "/api/status", readTimeoutMs = 15_000).second.optString("version")
        }.getOrDefault("")
    }

    /**
     * Triggers one member's install through the existing update endpoint. Null when the member
     * accepted it — or is already installing (409 there), in which case the version poll makes
     * the call. A non-null result is the failure to report for that member.
     */
    private fun rolloutTrigger(self: Boolean, peer: Peer?, version: String): String? {
        if (self) {
            val err = Updater.installVersion(ctx, version.ifEmpty { null }, installAfter = true)
            return if (err != null && err.contains("already in progress")) null else err
        }
        if (peer == null) return "phone is no longer in the cluster"
        val body = JSONObject()
        if (version.isNotEmpty()) body.put("version", version)
        return try {
            val (status, reply) = cluster.peerJson(peer, "POST", "/api/update/install", body,
                readTimeoutMs = 30_000)
            when {
                status in 200..299 -> null
                status == 409 -> null // already downloading/installing there; the version poll decides
                else -> reply.optString("error").ifEmpty { "HTTP $status" }
            }
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
    }

    /** Polls a member's version until it changes, bounded by [ROLLOUT_MEMBER_TIMEOUT_MS]. */
    private fun rolloutWaitVersion(self: Boolean, peer: Peer?, before: String): String? {
        val deadline = System.currentTimeMillis() + ROLLOUT_MEMBER_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(ROLLOUT_POLL_MS)
            val now = rolloutVersion(self, peer)
            if (now.isNotEmpty() && now != before) return now
        }
        return null
    }

    /**
     * The single-page UI, gzipped once and revalidated by ETag: it only changes when the app
     * is updated, so browsers usually get a 304 instead of the page.
     */
    private fun page(r: Request): Response {
        val etag = "\"${ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime}\""
        val headers = SECURITY_HEADERS + mapOf("ETag" to etag, "Cache-Control" to "no-cache", "Vary" to "Accept-Encoding")
        if (r.headers["if-none-match"] == etag) return Response(304, ByteArray(0), "text/html; charset=utf-8", headers)
        val gzip = r.headers["accept-encoding"].orEmpty().contains("gzip")
        return Response(
            200, if (gzip) pageGzip else pageRaw, "text/html; charset=utf-8",
            if (gzip) headers + ("Content-Encoding" to "gzip") else headers,
        )
    }

    /**
     * Conditional GET for the small, cfg-derived JSON documents (settings): the validator is
     * the SHA-256 of the exact body bytes served by this call, so it changes only when the
     * document changes. Weak (`W/`) because Http.write may gzip the same document
     * transparently. Node-scoped by URL, not by value: the dashboard keys its cache by the
     * per-node base URL, so two phones with identical settings sharing one opaque tag is
     * harmless. Callers must invoke this only downstream of [authorized] (see [handle]):
     * a 304 must never leak to an unauthenticated visitor.
     */
    private fun jsonWithEtag(r: Request, body: JSONObject): Response {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val etag = etagFor(bytes)
        val headers = mapOf("ETag" to etag, "Cache-Control" to "no-cache")
        if (r.method == "GET" && etagMatches(r.headers["if-none-match"], etag)) {
            return Response(304, ByteArray(0), "application/json", headers)
        }
        return Response(200, bytes, "application/json", headers)
    }

    /**
     * Conditional GET over already-serialized (frozen) bytes — same weak content-hash
     * contract as [jsonWithEtag]. For status/overview the bytes change every cache window
     * (uptime/metrics), so a 304 is only expected when polls land inside one freeze; the
     * tag is still correct because it is hashed from the exact bytes served this call.
     */
    private fun bytesWithEtag(r: Request, bytes: ByteArray): Response {
        val etag = etagFor(bytes)
        val headers = mapOf("ETag" to etag, "Cache-Control" to "no-cache")
        if (r.method == "GET" && etagMatches(r.headers["if-none-match"], etag)) {
            return Response(304, ByteArray(0), "application/json", headers)
        }
        return Response(200, bytes, "application/json", headers)
    }

    /** Third-party files (xterm.js), gzipped once; the page asks for them with a version, so cache them long. */
    private val vendorCache = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    private fun vendor(r: Request): Response {
        val name = r.path.removePrefix("/vendor/")
        if (name !in VENDOR) return Response.error(404, "not found")
        val gz = vendorCache.getOrPut(name) {
            java.io.ByteArrayOutputStream().also { out ->
                java.util.zip.GZIPOutputStream(out).use { z -> ctx.assets.open("vendor/$name").use { it.copyTo(z) } }
            }.toByteArray()
        }
        val type = when { name.endsWith(".woff2") -> "font/woff2"; name.endsWith(".css") -> "text/css"; else -> "text/javascript" }
        val headers = mapOf("Cache-Control" to "max-age=2592000, immutable", "Vary" to "Accept-Encoding")
        return if (r.headers["accept-encoding"].orEmpty().contains("gzip")) Response(200, gz, type, headers + ("Content-Encoding" to "gzip"))
        else Response(200, ctx.assets.open("vendor/$name").use { it.readBytes() }, type, headers)
    }

    /**
     * Bundled guide screenshots and module logos change only with the app, so each gets a
     * persistent content-hash ETag (cached per asset: the bytes are immutable inside one
     * APK, so the hash never needs recomputing) next to the day-long max-age. A matching
     * If-None-Match answers 304 without re-reading the asset. This route stays ahead of
     * the authorized() gate in handle(), exactly as before (like page()/vendor()): the
     * assets are public app content, so a 304 here leaks nothing a 200 would not.
     */
    private val pngEtagCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun pngAsset(r: Request, directory: String, name: String): Response {
        if (!Regex("[a-z0-9-]+\\.png").matches(name)) return Response.error(404, "not found")
        val key = "$directory/$name"
        val headers = mapOf("Cache-Control" to "max-age=86400")
        pngEtagCache[key]?.let { etag ->
            if (etagMatches(r.headers["if-none-match"], etag)) {
                return Response(304, ByteArray(0), "image/png", headers + ("ETag" to etag))
            }
        }
        val bytes = try {
            ctx.assets.open("$directory/$name").use { it.readBytes() }
        } catch (_: java.io.IOException) {
            return Response.error(404, "not found")
        }
        val etag = pngEtagCache.getOrPut(key) { etagFor(bytes) }
        if (etagMatches(r.headers["if-none-match"], etag)) {
            return Response(304, ByteArray(0), "image/png", headers + ("ETag" to etag))
        }
        return Response(200, bytes, "image/png", headers + ("ETag" to etag))
    }

    private val pageRaw by lazy { ctx.assets.open("dashboard.html").use { it.readBytes() } }
    private val sharePage by lazy { ctx.assets.open("shares.html").use { it.readBytes() } }
    private val shareScript by lazy { ctx.assets.open("shares.js").use { it.readBytes() } }
    private val i18nScript by lazy { ctx.assets.open("dashboard-i18n.js").use { it.readBytes() } }

    /** i18n catalogue bundle, revalidated by ETag like the page itself (changes with the app). */
    private fun i18nScriptResponse(r: Request): Response {
        val etag = "\"${ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime}\""
        val headers = mapOf("ETag" to etag, "Cache-Control" to "no-cache", "Vary" to "Accept-Encoding")
        if (r.headers["if-none-match"] == etag) return Response(304, ByteArray(0), "text/javascript; charset=utf-8", headers)
        val gzip = r.headers["accept-encoding"].orEmpty().contains("gzip")
        return Response(
            200, if (gzip) i18nGzip else i18nScript, "text/javascript; charset=utf-8",
            if (gzip) headers + ("Content-Encoding" to "gzip") else headers,
        )
    }

    /** Gzipped once like [pageGzip], so repeat requests serve the identical cached bytes. */
    private val i18nGzip by lazy {
        java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { it.write(i18nScript) } }.toByteArray()
    }
    private val pageGzip by lazy {
        java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { it.write(pageRaw) } }.toByteArray()
    }

    /**
     * LAN DNS forwarder endpoints (ROADMAP "LAN DNS forwarding on port 53"), delegated from
     * [route] like the ddns branch in it. Reachable only through route()'s existing gates
     * — `authorized()` in [handle] for dashboard callers (plus MCP's own token dispatch and
     * paired-peer mTLS in Cluster, exactly as for every sibling route) — so this adds no new
     * unauthenticated surface. The privilege tier is always server-side ([Root.available],
     * the cached `su` probe, as at the phone/shell route below), never taken from the
     * request body, so a caller cannot claim the root tier for a :53 bind. Config is
     * validated before anything is saved: [DnsForwardCore.bindPlan] refuses unusable ports
     * and [DnsForwardCore.validateChain] refuses an empty upstream chain or one pointing
     * back at this listener. The bridge binds sockets but runs no DNS self-query, so the
     * enable/config responses carry the bridge status verbatim plus a note saying answering
     * LAN clients is not verified — never a claim that DNS works beyond the bind.
     */
    private fun dnsForward(r: Request, seg: List<String>): Response = when {
        r.method == "GET" && seg == listOf("status") -> Response.json(DnsForwardBridge.status(ctx))
        r.method == "POST" && seg == listOf("enable") -> dnsForwardEnable(r)
        r.method == "POST" && seg == listOf("config") -> dnsForwardConfig(r)
        else -> Response.error(404, "No such DNS forwarding endpoint")
    }

    /** Server-side privilege tier for the forwarder; the request body can never pick this. */
    private fun dnsForwardTier(): DnsForwardCore.PrivilegeTier =
        if (Root.available) DnsForwardCore.PrivilegeTier.ROOT else DnsForwardCore.PrivilegeTier.UNROOTED

    /** Bridge status as-is, plus the honesty note (the bridge itself runs no self-query). */
    private fun dnsForwardStatusWithNote(status: JSONObject): JSONObject = status.put("note",
        "Listening state only: no DNS self-query was run, so whether LAN clients get " +
            "answers is not verified by this endpoint.")

    private fun dnsForwardEnable(r: Request): Response {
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

    private fun dnsForwardConfig(r: Request): Response {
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

    /** The API itself; [peer] is set when another phone in the cluster sent the request. */
    private fun route(r: Request, peer: Peer? = null): Response {
        // The write choke point for every caller that reaches the API without handle():
        // cluster peers (Cluster.handle -> route(r, peer)), MCP dispatch and cluster quick
        // actions (both ({ route(it) })). Clearing here, before any handler runs, means a
        // GET right after a writing POST rebuilds status/overview/modules instead of
        // serving the pre-write freeze. Clearing again when handle() already did is a no-op.
        if (r.method != "GET") invalidateAggregates()
        if (r.path.startsWith("/api/desktop/")) return DesktopLink.get(ctx).api(r)
        if (r.path == "/api/macropads" || r.path.startsWith("/api/macropads/")) return MacroPads.get(ctx).api(r)
        val seg = r.path.removePrefix("/api/").split('/')
        val phoneControl = PhoneControl(ctx)
        return when {
            r.method == "POST" && seg == listOf("logout") -> {
                auth.logout(r.cookie(COOKIE)); auth.logout(r.cookie(LEGACY_COOKIE))
                Response.json(JSONObject().put("ok", true), headers = mapOf("Set-Cookie" to "$COOKIE=; Max-Age=0; Path=/; HttpOnly; SameSite=Strict"))
            }
            seg.firstOrNull() == "camera" -> cameraRoute(r, seg.drop(1))
            seg.firstOrNull() == "ai" && seg.getOrNull(1) in setOf("routines", "briefs", "speak") -> routines.handle(r, seg.drop(1))
            seg.firstOrNull() == "ai" -> ai.handle(r, seg.drop(1))
            seg.firstOrNull() == "notify" -> notify.api(r, seg.drop(1))
            seg.firstOrNull() == "alerts" -> alerts.api(r, seg.drop(1))
            seg.firstOrNull() == "wol" -> wol.handle(r, seg.drop(1))
            seg.firstOrNull() == "mail" -> mail.handle(r, seg.drop(1))
            seg.firstOrNull() == "repeater" -> repeater.handle(r, seg.drop(1))
            seg.firstOrNull() == "mcp" -> mcp.api(r, seg.drop(1), peer != null)
            seg.firstOrNull() == "cluster" -> clusterRoute(r, seg.drop(1))
            seg.firstOrNull() == "network" -> network.handle(r, seg.drop(1))
            seg.firstOrNull() == "ddns" -> ddns.handle(r, seg.drop(1))
            seg.firstOrNull() == "dns-forward" -> dnsForward(r, seg.drop(1))
            seg.firstOrNull() == "notifications" -> notificationInbox.handle(r, seg.drop(1))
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
            seg.firstOrNull() == "vault" -> vaultRoute(r, seg.drop(1))
            // Status/overview bytes are frozen for AGGREGATE_CACHE_WINDOW_MS (see the cache
            // fields by modules()): overlapping polls collapse into one Device/package
            // rebuild per window, and any writing POST clears the freeze first. The frozen
            // bytes also carry a content-hash ETag (bytesWithEtag): a poll landing inside
            // the same freeze can 304; across windows volatile fields change the tag.
            r.method == "GET" && seg == listOf("status") -> bytesWithEtag(r, cachedStatusBytes())
            r.method == "GET" && seg == listOf("diagnostics") -> Response.json(diagnosticsJson())
            r.method == "GET" && seg == listOf("metrics") -> prometheusMetrics()
            // Everything the overview shows, in one request instead of four.
            r.method == "GET" && seg == listOf("overview") -> bytesWithEtag(r, cachedOverviewBytes())
            r.method == "GET" && seg == listOf("settings") -> jsonWithEtag(r, settings())
            r.method == "POST" && seg == listOf("settings") -> saveSettings(r)
            r.method == "GET" && seg == listOf("settings", "all") -> jsonWithEtag(r, allSettings())
            r.method == "POST" && seg == listOf("settings", "section") -> saveSection(r)
            r.method == "GET" && seg == listOf("modules") -> {
                if (r.query["check"] == "1") AppUpdates.maybeCheckAsync(ctx, force = false)
                Response.json(modules())
            }
            r.method == "POST" && seg == listOf("modules", "check-updates") -> checkModuleUpdates()
            r.method == "POST" && seg == listOf("modules", "update-all") -> updateAllModules(r)
            r.method == "GET" && seg.size == 3 && seg[0] == "modules" && seg[2] == "export" -> exportApp(seg[1], r, peer)
            r.method == "POST" && seg.size == 3 && seg[0] == "modules" && seg[2] == "import" -> importApp(seg[1], r)
            r.method == "GET" && seg == listOf("backup") -> backup(r)
            r.method == "POST" && seg == listOf("backup", "prepare") -> {
                val include = r.json().optJSONArray("include")?.let { a ->
                    (0 until a.length()).mapNotNull { i -> a.optString(i).takeIf { c -> c in BackupCore.ALL } }.toSet()
                }.orEmpty().ifEmpty { BackupCore.ALL }
                BackupJob.start(ctx, apps, cfg, alpine, paths, include)?.let { Response.error(409, it) } ?: Response.json(BackupJob.status())
            }
            r.method == "GET" && seg == listOf("backup", "status") -> Response.json(BackupJob.status())
            r.method == "GET" && seg == listOf("backup", "file") -> backupFile()
            r.method == "POST" && seg == listOf("backup", "save") -> backupSave()
            r.method == "GET" && seg == listOf("phone", "shell") -> Response.json(JSONObject()
                .put("via", phoneControl.shellVia()).put("root", Root.available).put("shizuku", ShizukuBridge.ready()))
            r.method == "POST" && seg == listOf("phone", "shell") -> {
                val (ok, out) = phoneControl.shell(r.json().optString("command"))
                if (ok) Response.json(JSONObject().put("ok", true).put("output", out)) else Response.error(409, out)
            }
            r.method == "GET" && seg == listOf("power") -> Response.json(Power.status(ctx))
            r.method == "POST" && seg == listOf("power", "apply") -> Response.json(Power.apply(ctx, r.json().optString("profile")))
            r.method == "GET" && seg == listOf("power", "apps") -> Response.json(Power.apps(ctx))
            r.method == "GET" && seg == listOf("phone", "apps") -> Response.json(Power.installedApps(ctx))
            r.method == "GET" && seg == listOf("phone", "battery") -> Response.json(JSONObject()
                .put("exempt", Power.batteryExempt(ctx))
                .put("manufacturer", android.os.Build.MANUFACTURER)
                .put("model", android.os.Build.MODEL)
                .put("autostart", cfg.autostart)
                .put("screens", Power.oemScreens(ctx)))
            r.method == "POST" && seg == listOf("phone", "battery") -> {
                val body = r.json()
                val message = when (body.optString("action")) {
                    "exempt" -> Power.askBatteryExemption(ctx)
                    "open" -> Power.openOemScreen(ctx, body.optString("id"))
                    else -> "Unknown action"
                }
                Response.json(JSONObject().put("message", message))
            }
            r.method == "POST" && seg == listOf("power", "usage") -> Response.json(JSONObject().put("ok", true).put("message", Power.askUsageAccess(ctx)))
            r.method == "POST" && seg == listOf("power", "app") ->
                r.json().let { b -> Power.act(ctx, b.optString("package"), b.optString("action"))?.let { Response.error(409, it) } ?: Response.ok() }
            r.method == "GET" && seg == listOf("databases", "presets") -> {
                // The registry (wave 21): an installed engine yields a preset whether or not
                // its password file is readable — readable spells the DSN secret in memory
                // (no-store, as before), unreadable names `password-unreadable` instead.
                // Linked records (forgejo/gitea) ride along under `linked`, and every
                // candidate the registry could not register is a named `skipped` entry.
                val reg = databases.registry(includePasswords = true)
                fun recordJson(rec: DbRegistryCore.Record, withDsn: Boolean): JSONObject {
                    val preset = if (withDsn && rec.passwordAvailable)
                        DatabasePresetCore.preset(rec.id, rec.name, rec.port, rec.password) else null
                    return JSONObject().put("id", rec.id).put("name", rec.name).put("port", rec.port)
                        .put("host", rec.host).put("user", rec.user)
                        .put("password", preset?.password ?: "").put("database", rec.database)
                        .put("dsn", preset?.dsn ?: "")
                        .put("engine", rec.engine).put("kind", rec.kind).put("owner", rec.owner)
                        .put("state", rec.state).put("running", rec.running).put("health", rec.health)
                        .put("source", rec.source).put("databases", JSONArray(rec.databases))
                        .put("passwordAvailable", rec.passwordAvailable)
                        .put("diagnostics", JSONArray(rec.diagnostics))
                        .put("passwordFile", rec.passwordFile ?: JSONObject.NULL)
                        .put("filePresent", rec.filePresent ?: JSONObject.NULL)
                        .put("path", rec.path ?: JSONObject.NULL)
                }
                val presets = JSONArray()
                val linked = JSONArray()
                for (rec in reg.records) {
                    if (rec.kind == DbRegistryCore.KIND_SERVER) presets.put(recordJson(rec, withDsn = true))
                    else linked.put(recordJson(rec, withDsn = false))
                }
                val skipped = JSONArray()
                for (s in reg.skipped) skipped.put(JSONObject().put("id", s.id).put("reason", s.reason))
                Response.json(JSONObject().put("presets", presets).put("linked", linked).put("skipped", skipped),
                    headers = mapOf("Cache-Control" to "no-store"))
            }
            r.method == "GET" && seg == listOf("telemetry", "fingerprints") ->
                Response.json(JSONObject().put("fingerprints", TelemetryService.summariesJson(ctx, r.query["status"])))
            r.method == "GET" && seg.size == 3 && seg[0] == "telemetry" && seg[1] == "fingerprint" ->
                TelemetryService.detailJson(ctx, seg[2])?.let { Response.json(it) } ?: Response.error(404, "unknown fingerprint")
            r.method == "GET" && seg == listOf("telemetry", "alerts") ->
                Response.json(JSONObject().put("alerts", TelemetryService.alertsJson(ctx, r.query["since"]?.toLongOrNull() ?: 0L)))
            r.method == "GET" && seg == listOf("wake-listener") ->
                Response.json(WakeListenerService.statusJson(ctx), headers = mapOf("Cache-Control" to "no-store"))
            r.method == "POST" && seg == listOf("wake-listener") -> {
                val on = r.json().optBoolean("enabled", true)
                mcp.auditEvent(r.client, "dashboard", "wake_listener.set", JSONObject().put("enabled", on))
                WakeListenerService.setEnabled(ctx, on)
                Response.json(WakeListenerService.statusJson(ctx))
            }
            r.method == "POST" && seg == listOf("wake", "send") -> {
                val peerId = r.json().optString("peerId")
                val result = WakeClient.send(ctx, peerId)
                val ok = result.optBoolean("ok")
                mcp.auditEvent(r.client, "dashboard", "wake.send",
                    JSONObject().put("peerId", peerId.take(16)).put("ok", ok),
                    if (ok) null else result.optString("reason"))
                Response.json(result)
            }
            r.method == "GET" && seg == listOf("phone", "admin") ->
                Response.json(PhoneAdmin.status(ctx).put("uninstallLock", cfg.uninstallLock))
            r.method == "GET" && seg == listOf("developer", "folder") -> {
                val agent = Storage.agentFolder(ctx, cfg)
                Response.json(JSONObject()
                    .put("path", cfg.sharedProjectsDir ?: JSONObject.NULL)
                    .put("access", Storage.hasAccess(ctx))
                    .put("default", Storage.primaryRoot(ctx)?.let { "${it.path}/${AgentFolderCore.PROJECTS}" } ?: JSONObject.NULL)
                    .put("resolved", agent?.path ?: JSONObject.NULL)
                    .put("exists", agent != null)
                    .put("guest", "${AgentFolderCore.GUEST_NAME}/"))
            }
            r.method == "POST" && seg == listOf("developer", "folder") -> {
                val path = r.json().optString("path").trim()
                val dir = Storage.ensureAgentFolderFor(ctx, cfg, path)
                    ?: return Response.error(400, "That folder could not be created. Grant file access on this phone first.")
                cfg.sharedProjectsDir = dir.path.ifEmpty { null }
                Response.json(JSONObject()
                    .put("path", dir.path).put("resolved", dir.path).put("exists", true)
                    .put("created", true).put("restart", true))
            }
            r.method == "POST" && seg == listOf("developer", "access") -> {
                if (!Storage.hasAccess(ctx)) runCatching {
                    ctx.startActivity(android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:${ctx.packageName}"),
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                Response.json(JSONObject().put("access", Storage.hasAccess(ctx)))
            }
            r.method == "POST" && seg == listOf("phone", "admin") -> {
                val body = r.json()
                when (body.optString("action")) {
                    "lock" -> if (!PhoneAdmin.lock(ctx)) Response.error(409, "Activate the device administrator first") else Response.json(PhoneAdmin.status(ctx))
                    "wipe" -> {
                        if (!PhoneAdminCore.wipeConfirmed(body.optString("confirm")))
                            Response.error(400, "Type ${PhoneAdminCore.WIPE_CONFIRMATION} to erase this phone")
                        else if (!PhoneAdmin.wipe(ctx)) Response.error(409, "Activate the device administrator first")
                        else Response.json(PhoneAdmin.status(ctx).put("message", "Erasing the phone"))
                    }
                    "password" -> {
                        val password = body.optString("password")
                        if (!PhoneAdminCore.validPassword(password))
                            Response.error(400, "The password must be 4 to 64 characters")
                        else if (!PhoneAdmin.resetPassword(ctx, password)) Response.error(409, "Activate the device administrator first")
                        else Response.json(PhoneAdmin.status(ctx).put("message", "Password changed"))
                    }
                    "uninstall" -> {
                        if (!passwordMatches(body.optString("password"))) Response.error(403, "The dashboard password is wrong")
                        else {
                            val on = body.optBoolean("on", true)
                            // Only a device owner can block the uninstall in the system; turning the
                            // lock off also turns the administrator off so the app can be removed.
                            PhoneAdmin.setUninstallBlocked(ctx, on)
                            if (!on) PhoneAdmin.deactivate(ctx)
                            cfg.uninstallLock = on
                            Response.json(PhoneAdmin.status(ctx).put("uninstallLock", on)
                                .put("message", if (on) "Uninstall protection on" else "Uninstall protection off; the administrator was turned off"))
                        }
                    }
                    else -> Response.error(400, "action must be lock, wipe, password or uninstall")
                }
            }
            r.method == "GET" && seg == listOf("shizuku") -> Response.json(ShizukuBridge.status(ctx))
            r.method == "POST" && seg == listOf("shizuku", "grant") ->
                ShizukuBridge.requestPermission()?.let { Response.error(409, it) } ?: Response.ok()
            r.method == "POST" && seg == listOf("shizuku", "open") -> Response.json(ShizukuBridge.open(ctx))

            // --- Phone Control Center ---
            r.method == "GET" && seg == listOf("phone", "overview") -> Response.json(phoneControl.overview())
            r.method == "GET" && seg == listOf("phone", "capabilities") -> Response.json(phoneControl.capabilities())
            r.method == "GET" && seg == listOf("phone", "telephony", "status") -> Response.json(PhoneTelephony(ctx).permissionStatus())
            r.method == "POST" && seg == listOf("phone", "telephony", "permissions") -> {
                val arr = r.json().optJSONArray("types")
                val types = arr?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
                Response.json(PhoneTelephony(ctx).requestPermissions(types))
            }
            r.method == "POST" && seg == listOf("phone", "telephony", "placement") -> {
                val on = r.json().optBoolean("enabled", false)
                PhoneTelephony(ctx).setCallPlacementEnabled(on)
                Response.json(JSONObject().put("ok", true).put("enabled", on))
            }
            r.method == "GET" && seg == listOf("phone", "calllog") -> {
                val q = r.query
                Response.json(PhoneTelephony(ctx).readCallLog(
                    actor = r.client,
                    type = q["type"],
                    limit = q["limit"]?.toIntOrNull(),
                    cursor = q["cursor"],
                    offset = q["offset"]?.toIntOrNull(),
                    windowDays = q["windowDays"]?.toIntOrNull(),
                    reveal = q["reveal"] == "1" || q["reveal"] == "true",
                ))
            }
            r.method == "GET" && seg == listOf("phone", "messages") -> {
                val q = r.query
                Response.json(PhoneTelephony(ctx).readSms(
                    actor = r.client,
                    tier = q["tier"],
                    query = q["q"],
                    limit = q["limit"]?.toIntOrNull(),
                    offset = q["offset"]?.toIntOrNull(),
                ))
            }
            r.method == "POST" && seg == listOf("phone", "call") -> {
                val b = r.json()
                Response.json(PhoneTelephony(ctx).requestCall(r.client, b.optString("number"), b.optBoolean("place", false)))
            }
            r.method == "POST" && seg == listOf("phone", "sms") -> {
                val b = r.json()
                Response.json(PhoneTelephony(ctx).requestSms(r.client, b.optString("address"), b.optString("body")))
            }
            r.method == "GET" && seg == listOf("phone", "telephony", "audit") -> {
                val limit = r.query["limit"]?.toIntOrNull()?.coerceIn(1, 500) ?: 100
                Response.json(JSONObject().put("entries", PhoneAudit.tail(ctx, limit)))
            }
            r.method == "GET" && seg == listOf("phone", "device") -> Response.json(phoneControl.deviceState())
            r.method == "POST" && seg == listOf("phone", "apps", "bulk") -> {
                val body = r.json()
                val action = body.optString("action")
                val raw = body.optJSONArray("packages")?.let { arr ->
                    (0 until arr.length()).map { arr.optString(it) }
                } ?: emptyList()
                val packages = PhoneControlCore.cleanPackages(raw)
                when {
                    !PhoneControlCore.validBulkAction(action) ->
                        Response.error(400, "action must be stop, limit, clear or disable")
                    packages.isEmpty() -> Response.error(400, "Select at least one valid package")
                    PhoneControlCore.bulkNeedsShizuku(action) && !ShizukuBridge.ready() && !Root.available ->
                        Response.error(409, "This bulk action needs Shizuku or root. Grant one in Permissions, or change the apps one at a time.")
                    else -> Response.json(phoneControl.bulk(action, packages))
                }
            }
            r.method == "POST" && seg == listOf("phone", "apps", "limit") -> {
                val body = r.json()
                val pkg = body.optString("package")
                if (!PhoneControlCore.validPackage(pkg)) Response.error(400, "That is not an Android package name")
                else ShizukuBridge.amStandby(ctx, pkg, body.optString("bucket", "restricted"))
                    .let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            // GET phone/apps is served once, by Power.installedApps above (the {access, apps} shape
            // the Apps tab reads); this block owns only the phone/apps/* actions.
            r.method == "POST" && seg == listOf("phone", "apps", "open") -> {
                val body = r.json()
                val ok = phoneControl.openApp(body.getString("package"))
                Response.json(JSONObject().put("ok", ok).put("message", if (ok) "Opened" else "No launch intent"))
            }
            r.method == "POST" && seg == listOf("phone", "apps", "stop") -> {
                val body = r.json()
                phoneControl.stopApp(body.getString("package")).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "apps", "clear-cache") -> {
                val body = r.json()
                phoneControl.clearCache(body.getString("package")).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "apps", "enable") -> {
                val body = r.json()
                phoneControl.setEnabled(body.getString("package"), true).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "apps", "disable") -> {
                val body = r.json()
                phoneControl.setEnabled(body.getString("package"), false).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "GET" && seg == listOf("phone", "apps", "permissions") -> {
                val pkg = r.query.getOrDefault("package", "")
                Response.json(phoneControl.getAppPermissions(pkg))
            }
            r.method == "POST" && seg == listOf("phone", "apps", "info") -> {
                val body = r.json()
                val ok = phoneControl.openAppInfo(body.getString("package"))
                Response.json(JSONObject().put("ok", ok).put("message", if (ok) "Opened" else "Failed"))
            }
            r.method == "POST" && seg == listOf("phone", "apps", "notifications") -> {
                val body = r.json()
                val ok = phoneControl.openAppNotifications(body.getString("package"))
                Response.json(JSONObject().put("ok", ok).put("message", if (ok) "Opened" else "Failed"))
            }
            r.method == "POST" && seg == listOf("phone", "apps", "battery") -> {
                val body = r.json()
                val ok = phoneControl.openAppBattery(body.getString("package"))
                Response.json(JSONObject().put("ok", ok).put("message", if (ok) "Opened" else "Failed"))
            }
            r.method == "POST" && seg == listOf("phone", "apps", "storage") -> {
                val body = r.json()
                val ok = phoneControl.openAppStorage(body.getString("package"))
                Response.json(JSONObject().put("ok", ok).put("message", if (ok) "Opened" else "Failed"))
            }
            r.method == "POST" && seg == listOf("phone", "apps", "uninstall") -> {
                val body = r.json()
                phoneControl.uninstallApp(body.getString("package")).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }

            // Permissions
            r.method == "GET" && seg == listOf("phone", "permissions") -> Response.json(JSONObject()
                .put("usageAccess", phoneControl.hasUsageAccess())
                .put("notificationAccess", phoneControl.hasNotificationAccess())
                .put("shizuku", ShizukuBridge.status(ctx))
                .put("deviceAdmin", PhoneAdmin.status(ctx))
                .put("cameraMic", phoneControl.getCameraMicStatus())
                .put("overlay", phoneControl.hasOverlayPermission())
                .put("exactAlarm", phoneControl.hasExactAlarmPermission())
                .put("batteryExemption", phoneControl.isIgnoringBatteryOptimizations())
                .put("tour", permissionsTour())
            )
            r.method == "POST" && seg == listOf("phone", "permissions", "request") -> {
                val body = r.json()
                val message = when (body.optString("type")) {
                    "usageAccess" -> if (phoneControl.requestUsageAccess()) "Opened usage access settings" else "Failed"
                    "notificationAccess" -> if (phoneControl.requestNotificationAccess()) "Opened notification access settings" else "Failed"
                    "overlay" -> if (phoneControl.requestOverlayPermission()) "Opened overlay permission settings" else "Failed"
                    "exactAlarm" -> if (phoneControl.requestExactAlarmPermission()) "Opened exact alarm settings" else "Failed"
                    "batteryExemption" -> if (phoneControl.requestBatteryExemption()) "Opened battery optimization settings" else "Failed"
                    "autostart" -> phoneControl.requestAutostart().second
                    else -> "Unknown permission type"
                }
                Response.json(JSONObject().put("message", message))
            }

            // Device Settings
            r.method == "POST" && seg == listOf("phone", "device", "wifi") -> {
                val body = r.json()
                phoneControl.setWifi(body.optBoolean("enabled", true)).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "mobile-data") -> {
                val body = r.json()
                phoneControl.setMobileData(body.optBoolean("enabled", true)).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "bluetooth") -> {
                val body = r.json()
                phoneControl.setBluetooth(body.optBoolean("enabled", true)).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "hotspot") -> {
                val body = r.json()
                phoneControl.setHotspot(body.optBoolean("enabled", true)).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "airplane") -> {
                val body = r.json()
                phoneControl.setAirplaneMode(body.optBoolean("enabled", true)).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "location") -> {
                val body = r.json()
                phoneControl.setLocation(body.optBoolean("enabled", true)).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "brightness") -> {
                val body = r.json()
                phoneControl.setBrightness(body.optInt("value", 128)).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "auto-brightness") -> {
                val body = r.json()
                phoneControl.setAutoBrightness(body.optBoolean("enabled", true)).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "rotation") -> {
                val body = r.json()
                phoneControl.setRotation(body.optBoolean("enabled", true)).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "volume") -> {
                val body = r.json()
                phoneControl.setVolume(body.optInt("stream", 3), body.optInt("level", 50)).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "dnd") -> {
                val body = r.json()
                phoneControl.setDnd(body.optInt("mode", 0)).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "screen-timeout") -> {
                val body = r.json()
                phoneControl.setScreenTimeout(body.optLong("ms", 30000)).let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "lock") -> {
                phoneControl.lockNow().let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }
            r.method == "POST" && seg == listOf("phone", "device", "screenshot") -> {
                phoneControl.takeScreenshot().let { (ok, msg) -> Response.json(JSONObject().put("ok", ok).put("message", msg)) }
            }

            r.method == "POST" && seg == listOf("backup", "restore") -> restore(r)
            r.method == "POST" && seg == listOf("backup", "sql-import") -> importSqlDumps()
            r.method == "GET" && seg.size == 3 && seg[0] == "modules" && seg[2] == "connection" -> moduleConnection(seg[1])
            r.method == "POST" && seg.size == 3 && seg[0] == "modules" && seg[2] == "db-test" -> dbTest(seg[1], r)
            // A top-level link: 302 to the module's real URL, with Basic credentials in the URL when
            // the catalog declares them (OpenCode; IR-001). A plain <a> works in every browser.
            r.method == "GET" && (seg == listOf("opencode") || seg == listOf("opencode", "status")) -> Response.json(OpenCode.status(ctx, paths, cfg))
            r.method == "POST" && seg == listOf("opencode", "provider") -> {
                val b = r.json()
                val res = OpenCode.configureProvider(ctx, paths, cfg, b.optString("provider"), b.optString("apiKey"), b.optString("baseUrl"), b.optString("models"))
                Response.json(res, if (res.optBoolean("ok")) 200 else 400)
            }
            r.method == "POST" && seg == listOf("opencode", "check") -> Response.json(OpenCode.status(ctx, paths, cfg))
            r.method == "GET" && seg.size == 3 && seg[0] == "modules" && seg[2] == "open" -> moduleOpen(seg[1], r)
            r.method == "POST" && seg.size == 3 && seg[0] in setOf("modules", "deploys") && seg[2] == "move" -> startMove(seg[0], seg[1], r)
            seg[0] == "deploys" && seg.size >= 3 && seg[2] in DeployApi.ACTIONS -> deployApi.handle(r, seg[1], seg[2], seg.drop(3), peer)
            r.method == "GET" && seg.size == 3 && seg[0] == "deploys" && seg[2] == "config" -> {
                // The full config includes secrets (env, repo token): only for a phone taking it over.
                if (peer == null) return Response.error(403, "Only other phones in the cluster can read this")
                deploys.get(seg[1])?.let { Response.json(it.toStored()) } ?: Response.error(404, "no deployment ${seg[1]}")
            }
            r.method == "POST" && seg.size == 3 && seg[0] == "modules" -> moduleAction(seg[1], seg[2], r)
            r.method == "GET" && seg == listOf("services-protection") -> Response.json(servicesProtectionJson())
            r.method == "PUT" && seg == listOf("services-protection") -> saveServicesProtection(r)
            r.method == "GET" && seg == listOf("notify-policies") -> Response.json(notifyPoliciesJson())
            r.method == "PUT" && seg == listOf("notify-policies") -> saveNotifyPolicies(r)
            r.method == "GET" && seg == listOf("hibernation") -> Response.json(hibernationJson())
            r.method == "PUT" && seg == listOf("hibernation") -> saveHibernation(r)
            r.method == "GET" && seg.size == 3 && seg[0] == "services" && seg[2] == "logs" -> logs(seg[1])
            r.method == "POST" && seg.size == 3 && seg[0] == "services" && seg[2] == "restart" ->
                protectedServiceAction(r, seg[1], "restart") { restart(it) }
            r.method == "POST" && seg.size == 3 && seg[0] == "services" && seg[2] == "start" ->
                protectedServiceAction(r, seg[1], "start") { startService(it) }
            r.method == "POST" && seg.size == 3 && seg[0] == "services" && seg[2] == "stop" ->
                protectedServiceAction(r, seg[1], "stop") { stopService(it) }
            r.method == "POST" && seg == listOf("server", "restart") -> {
                ServerService.restart(ctx)
                Response.ok()
            }
            r.method == "GET" && seg == listOf("job") -> Response.json(job())
            r.method == "GET" && seg == listOf("services") -> Response.json(servicesJson())
            r.method == "GET" && seg == listOf("deploys") -> Response.json(deploysJson())
            r.method == "POST" && seg == listOf("deploys") -> createDeploy(r)
            r.method == "POST" && seg.size == 3 && seg[0] == "deploys" -> deployAction(seg[1], seg[2])
            r.method == "DELETE" && seg.size == 2 && seg[0] == "deploys" -> deleteDeploy(seg[1])
            seg.firstOrNull() == "db" -> databases.handle(r, seg.drop(1).filter { it.isNotEmpty() })
            seg.firstOrNull() == "docs" -> databases.handleDocs(r, seg.drop(1).filter { it.isNotEmpty() })
            seg[0] == "files" -> files.handle(r, seg.drop(1).filter { it.isNotEmpty() })
            r.method == "GET" && seg == listOf("terminal") ->
                if (peer != null) Terminal.open(r, ServerService.running, fromPeer = true) { cluster.state.byFingerprint(r.peer) != null }
                else Terminal.open(r, ServerService.running) { sessionValid(r) }
            seg[0] == "ssh" -> ssh.handle(r, seg.drop(1))
            seg[0] == "tailscale" -> tailscaleRoute(r, seg.drop(1))
            r.method == "GET" && seg == listOf("update") -> Response.json(Updater.json(ctx, r.query["refresh"] == "1"))
            r.method == "POST" && seg == listOf("update", "install") ->
                Updater.installVersion(ctx, r.query["version"] ?: r.json().optString("version").ifBlank { null })
                    ?.let { Response.error(409, it) } ?: Response.ok()
            r.method == "POST" && seg == listOf("update", "install", "shizuku") ->
                if (!ShizukuBridge.ready()) Response.error(409, "Shizuku not ready")
                else {
                    val version = r.query["version"] ?: r.json().optString("version").ifBlank { null }
                    Updater.installVersion(ctx, version, installAfter = true)
                        ?.let { Response.error(409, it) } ?: Response.ok()
                }
            r.method == "POST" && seg == listOf("update", "apply") ->
                Updater.applyDownloaded(ctx)?.let { Response.error(409, it) } ?: Response.ok()
            r.method == "POST" && seg == listOf("update", "upload") ->
                Updater.installUpload(ctx, r)?.let { Response.error(409, it) }
                    ?: Updater.error?.let { Response.error(400, it) } ?: Response.ok()
            r.method == "GET" && seg == listOf("update", "prefs") -> Response.json(updatePrefsJson(cfg))
            r.method == "POST" && seg == listOf("update", "prefs") -> {
                saveUpdatePrefs(cfg, r.json())
                Response.json(updatePrefsJson(cfg))
            }
            seg.firstOrNull() == "emergency" -> emergencyRoute(r, seg.drop(1))
            r.method == "GET" && seg == listOf("ha") -> Response.json(Ha(ctx, cfg, apps).status())
            r.method == "GET" && seg == listOf("ha", "endpoint") -> Response.json(HaEndpoint.status(ctx, cfg))
            r.method == "GET" && seg == listOf("ha", "replication") -> {
                val id = r.query["app"].orEmpty()
                if (id.isEmpty()) Response.json(JSONObject().put("apps", JSONArray().apply {
                    for (app in cfg.haApps.sorted()) put(HaReplication.state(ctx, app))
                }))
                else Response.json(HaReplication.state(ctx, id))
            }
            r.method == "POST" && seg == listOf("ha") -> {
                val body = r.json()
                if (body.has("reconnect")) {
                    return Response.json(HaEndpoint.reconnect(ctx, cfg, body.optString("reconnect")))
                }
                if (body.has("endpointSync")) {
                    return Response.json(HaEndpoint.publish(ctx, cfg))
                }
                // Mode changes arrive as a string ("auto"/"manual"/"witness"); a per-app forced
                // failover sends the number 1 and must not overwrite the global mode.
                if (body.has("failover") && body.opt("failover") is String) {
                    cfg.haFailover = body.optString("failover")
                    if (r.peer == null) broadcastHa(JSONObject().put("failover", cfg.haFailover))
                }
                if (body.has("failAfter")) {
                    cfg.haFailAfter = body.optInt("failAfter", cfg.haFailAfter)
                    if (r.peer == null) broadcastHa(JSONObject().put("failAfter", cfg.haFailAfter))
                }
                if (body.has("singleActive")) {
                    cfg.haSingleActive = body.getBoolean("singleActive")
                    if (r.peer == null) broadcastHa(JSONObject().put("singleActive", cfg.haSingleActive))
                }
                // Witness policy: a chosen phone's reported terms can grant promotion.
                if (body.has("witness")) {
                    val on = body.getBoolean("witness")
                    cfg.haWitness = on
                    cfg.haFailover = if (on) "witness" else "auto"
                    if (r.peer == null) broadcastHa(JSONObject().put("witness", on).put("failover", cfg.haFailover))
                }
                if (body.has("witnessPhone")) {
                    cfg.haWitnessPhone = body.optString("witnessPhone").ifEmpty { null }
                    if (r.peer == null) broadcastHa(JSONObject().put("witnessPhone", cfg.haWitnessPhone ?: ""))
                }
                val id = body.optString("id")
                if (id.isEmpty()) Response.json(Ha(ctx, cfg, apps).status())
                else if (apps.catalog.none { it.id == id }) Response.error(404, "no module $id")
                else if (body.has("primary")) {
                    // One phone owns each HA app; every member stores the same choice.
                    cfg.setHaPrimary(id, body.optString("primary").ifEmpty { null })
                    // A move or a promotion carries a newer term; adopting it fences the old owner.
                    val term = body.optLong("term", 0)
                    if (term > cfg.haTerm(id)) cfg.setHaTerm(id, term)
                    if (r.peer == null) broadcastHa(JSONObject().put("id", id)
                        .put("primary", cfg.haPrimary[id] ?: "").put("term", term))
                    runCatching { Ha(ctx, cfg, apps).watch() }
                    Response.json(Ha(ctx, cfg, apps).status())
                } else if (body.has("sync")) {
                    // Sync: just run the HA watch to recompute owners from the latest heartbeat data.
                    Ha(ctx, cfg, apps).watch()
                    Ha.recordEvent(System.currentTimeMillis(), id, apps.catalog.firstOrNull { it.id == id }?.name,
                        "sync", cfg.haOwner(id), cfg.haOwner(id), cfg.haTerm(id), "manual sync")
                    if (r.peer == null) broadcastHa(JSONObject().put("sync", 1).put("id", id))
                    Response.json(Ha(ctx, cfg, apps).status())
                } else if (body.has("replicate")) {
                    // Snapshot locally (or resume a killed one) for this app on this phone.
                    val result = HaReplication.snapshotWithHooks(ctx, id, body.optBoolean("force", false))
                    if (result.ok) Ha.recordEvent(System.currentTimeMillis(), id,
                        apps.catalog.firstOrNull { it.id == id }?.name, "sync",
                        cfg.haOwner(id), cfg.haOwner(id), cfg.haTerm(id), "snapshot ${result.files} file(s)")
                    Response.json(HaReplication.state(ctx, id)
                        .put("ok", result.ok).put("message", result.message)
                        .put("resumed", result.resumed).put("snapshot", result.snapshot?.name ?: JSONObject.NULL))
                } else if (body.has("pin")) {
                    val snapshotId = body.optString("pin")
                    val ok = HaReplication.pin(ctx, id, snapshotId, body.optBoolean("pinned", true))
                    Response.json(HaReplication.state(ctx, id).put("ok", ok))
                } else if (body.has("rollback")) {
                    // Real rollback: restore this app's newest local snapshot (verified chunks),
                    // instead of silently turning HA off.
                    val result = HaReplication.restoreLatest(ctx, id)
                    mcp.auditEvent(r.client, "dashboard", "ha.rollback", JSONObject().put("id", id),
                        if (result.ok) null else result.message)
                    Ha.recordEvent(System.currentTimeMillis(), id, apps.catalog.firstOrNull { it.id == id }?.name,
                        "rollback", cfg.haOwner(id), cfg.haOwner(id), cfg.haTerm(id),
                        if (result.ok) "restored ${result.files} file(s) from ${result.snapshot}" else result.message)
                    if (r.peer == null) broadcastHa(JSONObject().put("rollback", 1).put("id", id))
                    Response.json(HaReplication.state(ctx, id).put("ok", result.ok).put("message", result.message)
                        .put("snapshot", result.snapshot ?: JSONObject.NULL))
                } else if (body.has("failover")) {
                    // Force a failover: the primary phone is forced to stop, the next healthy one takes over.
                    val c = Cluster.instance ?: return Response.error(503, "No cluster")
                    val primary = cfg.haPrimary[id] ?: return Response.error(409, "No primary set")
                    if (primary == c.state.id) {
                        // This phone is the primary: stop it here and move the term forward.
                        cfg.setDisabled(id, true)
                        cfg.setHaTerm(id, cfg.haTerm(id) + 1)
                        cfg.setHaOwner(id, null)
                    } else {
                        // Another phone is primary: tell it to stop.
                        val peer = c.state.peer(primary)
                        if (peer == null) return Response.error(409, "Primary phone not in cluster")
                        runCatching { c.peerJson(peer, "POST", "/api/ha", JSONObject().put("id", id).put("on", false)) }
                    }
                    if (r.peer == null) broadcastHa(JSONObject().put("failover", 1).put("id", id))
                    Ha.recordEvent(System.currentTimeMillis(), id, apps.catalog.firstOrNull { it.id == id }?.name,
                        "failover", primary, null, cfg.haTerm(id), "forced failover")
                    Ha(ctx, cfg, apps).watch()
                    Response.json(Ha(ctx, cfg, apps).status())
                } else {
                    val on = body.optBoolean("on")
                    cfg.setHa(id, on)
                    // Turning HA off must not leave an app stopped because this phone was a follower.
                    if (!on && id in cfg.haStopped) { cfg.setDisabled(id, false); cfg.markHaStopped(id, false) }
                    if (r.peer == null) broadcastHa(JSONObject().put("id", id).put("on", on))
                    if (!cfg.haSingleActive) Ha(ctx, cfg, apps).watch()
                    Response.json(Ha(ctx, cfg, apps).status())
                }
            }
            r.method == "GET" && seg == listOf("ha", "analyze") -> Response.json(Ha(ctx, cfg, apps).analyze())
            r.method == "GET" && seg == listOf("ha", "recommend") -> Response.json(Ha(ctx, cfg, apps).recommend(r.query["focus"] ?: "all"))
            seg.firstOrNull() == "adguard" && seg.getOrNull(1) == "tls" -> when {
                r.method == "GET" -> Response.json(AdGuardTls.status(ctx))
                r.method == "POST" && seg.getOrNull(2) == "enable" -> AdGuardTls.enable(ctx)?.let { Response.error(409, it) } ?: Response.ok()
                r.method == "POST" && seg.getOrNull(2) == "disable" -> AdGuardTls.disable(ctx)?.let { Response.error(409, it) } ?: Response.ok()
                else -> Response.error(404, "unknown encrypted-DNS action")
            }
            else -> Response.error(404, "no such endpoint")
        }
    }

    // --- auth ---------------------------------------------------------------------------

    private fun login(r: Request): Response = synchronized(auth) {
        val body = r.json()
        val password = body.optString("password")
        val result = auth.password(r.client) { passwordMatches(password) }
        if (!result.accepted) return@synchronized authError(result)
        // "Keep me signed in": persistent cookie for the chosen duration (Settings default,
        // clamped 1h–30d); without it the cookie dies with the browser session while the
        // server-side expiry still follows the same chosen/default duration.
        val remember = body.optBoolean("remember", false)
        val hours = body.optInt("durationHours", cfg.sessionTimeoutHours).coerceIn(1, 720)
        newSession(r, ttlMs = hours * 3600_000L, persistent = remember)
    }

    private fun newSession(r: Request, ttlMs: Long = cfg.sessionTimeoutHours * 3600_000L, persistent: Boolean = true): Response {
        val token = auth.newSession(ttlMs)
        val maxAge = if (persistent) "; Max-Age=${ttlMs.coerceIn(1L, AuthSecurity.MAX_SESSION_MS) / 1000}" else ""
        return Response.json(
            JSONObject().put("ok", true),
            headers = mapOf("Set-Cookie" to "$COOKIE=$token$maxAge; Path=/; HttpOnly; SameSite=Strict" +
                if (AuthSecurity.secureCookie(r.headers)) "; Secure" else ""),
        )
    }

    private fun authorized(r: Request): Response? = synchronized(auth) {
        if (localRequest(r)) return null
        if (auth.session(r.cookie(COOKIE)) || auth.session(r.cookie(LEGACY_COOKIE))) return null
        val bearer = AuthSecurity.bearer(r.headers) ?: return Response.error(401, "log in first")
        val result = auth.password(r.client) { passwordMatches(bearer) }
        if (result.accepted) null else authError(result)
    }

    private fun authError(result: AuthSecurity.Result, status: Int = 401): Response = if (result.retrySeconds > 0) {
        Response.json(JSONObject().put("error", "Too many password attempts. Try again in ${result.retrySeconds} seconds.")
            .put("retryAfter", result.retrySeconds), 429, mapOf("Retry-After" to result.retrySeconds.toString()))
    } else Response.error(status, "Incorrect password")

    private fun passwordMatches(given: String) = cfg.dashboardPassword.let { pw ->
        pw.isNotEmpty() && MessageDigest.isEqual(given.toByteArray(), pw.toByteArray())
    }

    private fun apiBase(r: Request): String {
        val scheme = if (r.headers["x-forwarded-proto"]?.startsWith("https") == true) "https" else "http"
        val host = r.headers["host"] ?: "localhost:8800"
        return "$scheme://$host"
    }

    // --- views --------------------------------------------------------------------------

    /**
     * Live permissions-tour snapshot (PermissionsTourCore): each step's DONE/PENDING comes
     * from its real detection input today — notifications, battery exemption, all-files
     * access, Shizuku readiness, accessibility service, device owner. Steps the guided
     * shell will own (OEM autostart, local ADB pairing, auto-grant sweep, Tailscale/DDNS
     * prompt) stay PENDING until their detection exists; nothing is marked done on a tap.
     */
    private fun permissionsTour(): JSONObject {
        val notifications = runCatching {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager)
                ?.areNotificationsEnabled() == true
        }.getOrDefault(false)
        val allFiles = runCatching {
            android.os.Build.VERSION.SDK_INT >= 30 && android.os.Environment.isExternalStorageManager()
        }.getOrDefault(false)
        val accessibility = runCatching {
            val enabled = android.provider.Settings.Secure.getString(
                ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            enabled != null && enabled.contains(ctx.packageName)
        }.getOrDefault(false)
        val granted = mapOf(
            PermissionsTourCore.Step.NOTIFICATIONS to notifications,
            PermissionsTourCore.Step.BATTERY_OPTIMIZATION to PhoneControl(ctx).isIgnoringBatteryOptimizations(),
            PermissionsTourCore.Step.ALL_FILES_ACCESS to allFiles,
            PermissionsTourCore.Step.SHIZUKU to ShizukuBridge.ready(),
            PermissionsTourCore.Step.ACCESSIBILITY to accessibility,
            PermissionsTourCore.Step.DEVICE_OWNER to PhoneAdmin.status(ctx).optBoolean("owner"),
        )
        val state = PermissionsTourCore.ORDER.map { step ->
            PermissionsTourCore.StepState(
                step,
                if (granted[step] == true) PermissionsTourCore.Status.DONE else PermissionsTourCore.Status.PENDING,
            )
        }
        return JSONObject()
            .put("steps", JSONArray().apply {
                state.forEach { put(JSONObject().put("step", it.step.name).put("status", it.status.name.lowercase())) }
            })
            .put("next", PermissionsTourCore.nextPending(state)?.name ?: JSONObject.NULL)
            .put("complete", PermissionsTourCore.isComplete(state))
            .put("autoGrantable", JSONArray(PermissionsTourCore.autoGrantable(state)))
            .put("verificationPlan", JSONArray(PermissionsTourCore.verificationPlan(state)))
    }

    /**
     * `GET /api/diagnostics`: live in-app health checks. Each section reads the source the
     * phone already owns (supervisor services, Tailscale local API, Device storage, Updater,
     * permissions tour); a failing source becomes a warning with its error, never a 500 or a
     * placeholder. Tones come from [DiagnosticsCore].
     */
    private fun diagnosticsJson(): JSONObject {
        val sections = JSONArray()
        val tones = mutableListOf<String>()
        fun add(id: String, tone: String, fields: JSONObject) {
            tones += tone
            sections.put(JSONObject().put("id", id).put("tone", tone).put("fields", fields))
        }

        // Services
        runCatching {
            val list = servicesJson()
            val states = (0 until list.length()).map { list.getJSONObject(it).optString("state", "stopped") }
            val names = (0 until list.length()).map { list.getJSONObject(it).optString("name") }
            val running = states.count { it == "running" }
            add("services", DiagnosticsCore.servicesTone(states), JSONObject()
                .put("total", states.size).put("running", running)
                .put("serverRunning", ServerService.running)
                .put("daemons", JSONArray(states.indices.map { i ->
                    JSONObject().put("name", names[i]).put("state", states[i])
                })))
        }.onFailure {
            add("services", DiagnosticsCore.WARN, JSONObject().put("error", it.message ?: "unavailable"))
        }

        // Network / Tailscale
        runCatching {
            val ts = if (cfg.tailscaleEnabled) tailscale.status()
                else JSONObject().put("state", "Stopped").put("enabled", false)
            val warnings = ts.optJSONArray("warnings")?.length() ?: 0
            val state = ts.optString("state", "Stopped")
            add("network", DiagnosticsCore.networkTone(state, warnings), JSONObject()
                .put("enabled", cfg.tailscaleEnabled)
                .put("state", state)
                .put("dnsName", ts.optString("dnsName", ""))
                .put("peers", ts.optInt("peers", 0))
                .put("peersOnline", ts.optInt("peersOnline", 0))
                .put("dnsPort", Tailscale.DNS_PORT)
                .put("warnings", warnings)
                .put("error", ts.optString("error", "")))
        }.onFailure {
            add("network", DiagnosticsCore.WARN, JSONObject().put("error", it.message ?: "unavailable"))
        }

        // Storage
        runCatching {
            val d = Device(ctx)
            val dataBytes = runCatching { paths.root.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)
            add("storage", DiagnosticsCore.storageTone(d.storageFreeMb, d.storageTotalMb), JSONObject()
                .put("freeMb", d.storageFreeMb).put("totalMb", d.storageTotalMb)
                .put("freePercent", if (d.storageTotalMb > 0) (d.storageFreeMb * 100.0 / d.storageTotalMb) else 0.0)
                .put("dataDirMb", dataBytes / (1024 * 1024)))
        }.onFailure {
            add("storage", DiagnosticsCore.WARN, JSONObject().put("error", it.message ?: "unavailable"))
        }

        // Updates (no network refresh here; reads the cached check state)
        runCatching {
            val u = Updater.json(ctx, refresh = false)
            val available = u.optBoolean("available")
            val clean = u.optBoolean("cleanInstallRequired")
            val err = u.optString("checkError", "")
            add("updates", DiagnosticsCore.updatesTone(available, clean, err), JSONObject()
                .put("version", u.optString("version", ""))
                .put("latest", u.optJSONObject("latest")?.optString("version", "") ?: "")
                .put("available", available)
                .put("cleanInstallRequired", clean)
                .put("state", u.optString("state", "idle"))
                .put("checkError", err)
                .put("checkedAt", u.optLong("checkedAt", 0L)))
        }.onFailure {
            add("updates", DiagnosticsCore.WARN, JSONObject().put("error", it.message ?: "unavailable"))
        }

        // Permissions
        runCatching {
            val p = permissionsTour()
            val steps = p.optJSONArray("steps") ?: JSONArray()
            val done = (0 until steps.length()).count { steps.getJSONObject(it).optString("status") == "done" }
            add("permissions", DiagnosticsCore.permissionsTone(p.optBoolean("complete")), JSONObject()
                .put("done", done).put("total", steps.length())
                .put("complete", p.optBoolean("complete"))
                .put("next", p.optString("next", ""))
                .put("steps", steps))
        }.onFailure {
            add("permissions", DiagnosticsCore.WARN, JSONObject().put("error", it.message ?: "unavailable"))
        }

        val d = runCatching { Device(ctx) }.getOrNull()
        return JSONObject()
            .put("status", DiagnosticsCore.worst(tones))
            .put("generatedAt", System.currentTimeMillis())
            .put("version", runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "")
            .put("model", d?.model ?: "")
            .put("android", d?.android ?: "")
            .put("sections", sections)
    }

    private fun status(): JSONObject {
        val d = Device(ctx)
        return JSONObject()
            .put("model", d.model)
            .put("android", d.android)
            .put("root", Root.available)
            .put("rootSu", Root.binaryPath() ?: JSONObject.NULL)
            .put("battery", d.batteryPercent)
            .put("batteryTemp", d.batteryTempC.toDouble())
            .put("charging", d.charging)
            .put("hot", d.hot)
            .put("ramFreeMb", d.ramFreeMb)
            .put("ramTotalMb", d.ramTotalMb)
            .put("storageFreeMb", d.storageFreeMb)
            .put("storageTotalMb", d.storageTotalMb)
            .put("ips", jsonArray(d.ips))
            .put("uptime", d.uptimeS)
            .put("running", ServerService.running)
            .put("version", ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName)
            .put("metrics", Metrics.sample(ctx))
            .put("modules", moduleSummary())
            .put("job", JSONObject().put("title", Jobs.title ?: JSONObject.NULL)
                .put("running", Jobs.running).put("error", Jobs.error ?: JSONObject.NULL))
            .put("notifications", runCatching {
                val entries = NotificationInbox.load(ctx)
                val latest = entries.maxOfOrNull { it.time } ?: 0L
                JSONObject().put("count", entries.size)
                    .put("latestAgeMs", if (latest > 0) System.currentTimeMillis() - latest else JSONObject.NULL)
            }.getOrDefault(JSONObject().put("count", 0)))
            .put("node", JSONObject().put("id", cluster.state.id).put("name", cluster.name))
    }

    /**
     * Compact module counts for the unified devices card (REQ-20261220-004). The full list
     * stays on GET /api/modules; this is the small snapshot `/api/status` carries to peers so
     * every device card can show "running / installed" without a second round trip.
     */
    private fun moduleSummary(): JSONObject {
        val built = modules()
        var total = 0; var installed = 0; var enabled = 0; var running = 0
        for (key in listOf("core", "apps")) {
            val arr = built.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                total++
                if (m.optBoolean("installed", true)) installed++
                if (m.optBoolean("enabled", true)) enabled++
                if (m.optString("state") in setOf("running", "ready")) running++
            }
        }
        return JSONObject().put("total", total).put("installed", installed)
            .put("enabled", enabled).put("running", running)
    }

    /**
     * `GET /api/metrics`: the Prometheus exposition document ([MetricsCore.format]). The build
     * info and job gauge always render; services, cluster members and the last-backup age are
     * added best-effort so one unavailable source never breaks a scrape.
     */
    private fun prometheusMetrics(): Response {
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }
            .getOrNull().orEmpty().ifEmpty { "unknown" }
        val families = mutableListOf(
            MetricsCore.Family("phoneserver_build_info", "Phone Server build information.",
                samples = listOf(MetricsCore.Sample("phoneserver_build_info", mapOf("version" to version), 1.0))),
        )
        runCatching {
            val services = ServerService.supervisor?.daemons.orEmpty().map { d ->
                MetricsCore.Sample("phoneserver_service_up", mapOf("service" to d.spec.name),
                    MetricsCore.serviceUpValue(d.state.name))
            }
            if (services.isNotEmpty()) families += MetricsCore.Family("phoneserver_service_up",
                "1 when the service is running, 0.5 while it is starting, 0 otherwise.", samples = services)
        }
        // Members online: this phone plus peers seen within the HA fail-after window.
        runCatching {
            val windowMs = cfg.haFailAfter * 1000L
            val now = System.currentTimeMillis()
            val online = 1 + cluster.state.peers().count { it.lastSeen > 0 && now - it.lastSeen <= windowMs }
            families += MetricsCore.Family("phoneserver_cluster_members_online",
                "Cluster members online now, including this phone.",
                samples = listOf(MetricsCore.Sample("phoneserver_cluster_members_online", value = online.toDouble())))
        }
        runCatching {
            val backupAt = BackupJob.finishedAt.takeIf { it > 0 }
                ?: BackupJob.file(ctx).takeIf { it.isFile }?.lastModified()?.takeIf { it > 0 }
            if (backupAt != null) {
                val ageSeconds = (System.currentTimeMillis() - backupAt).coerceAtLeast(0L) / 1000.0
                families += MetricsCore.Family("phoneserver_backup_last_run_age_seconds",
                    "Seconds since the last finished backup.",
                    samples = listOf(MetricsCore.Sample("phoneserver_backup_last_run_age_seconds", value = ageSeconds)))
            }
        }
        families += MetricsCore.Family("phoneserver_job_running", "1 while a background job is running.",
            samples = listOf(MetricsCore.Sample("phoneserver_job_running", value = if (Jobs.running) 1.0 else 0.0)))
        runCatching {
            val sleeping = ServerService.supervisor?.daemons?.count { it.sleeping } ?: 0
            families += MetricsCore.Family("phoneserver_hibernation_sleeping_elements",
                "Supervisor elements currently hibernation-sleeping.",
                samples = listOf(MetricsCore.Sample("phoneserver_hibernation_sleeping_elements", value = sleeping.toDouble())))
            val saved = hibStats.values.sumOf { it.savedMinutes }
            families += MetricsCore.Family("phoneserver_hibernation_saved_minutes_total",
                "Whole minutes hibernation-sleeping elements have spent asleep this session (always-on counterfactual).",
                samples = listOf(MetricsCore.Sample("phoneserver_hibernation_saved_minutes_total", value = saved.toDouble())))
        }
        // RED metrics for the HTTP layer (all Http servers share HttpMetrics; see MetricsCore
        // for the cardinality budget). Pure rendering of a snapshot, so it cannot fail a scrape.
        families += MetricsCore.histogramFamilies(HttpMetrics.snapshot())
        return Response(200, MetricsCore.format(families).toByteArray(Charsets.UTF_8), MetricsCore.CONTENT_TYPE)
    }

    private fun servicesJson(): JSONArray {
        val daemons = ServerService.supervisor?.daemons.orEmpty()
        val supervised = daemons.map { d ->
            JSONObject().put("name", d.spec.name).put("state", d.wireState).put("restarts", d.restarts)
                .put("sleeping", d.sleeping).put("installed", true).put("daemonPresent", true)
        }
        // Installed catalog services with no supervised daemon (module off, user-stopped
        // via cfg.servicesStopped, or server not running) must stay visible as stopped —
        // a missing daemon is NOT "uninstalled" (state contract, audit Phase B).
        val supervisedNames = daemons.map { it.spec.name }.toSet()
        val unsupervised = apps.installed().flatMap { a ->
            a.serviceNames.filter { it !in supervisedNames }.map { name ->
                JSONObject().put("name", name).put("state", "stopped").put("restarts", 0)
                    .put("sleeping", false).put("installed", true).put("daemonPresent", false)
            }
        }
        return jsonArray(
            StateOrderCore.sort(
                supervised + unsupervised,
                state = { it.getString("state") },
                name = { it.getString("name") },
            )
        )
    }

    private fun deploysJson() = jsonArray(deploys.all().map { it.toJson(daemon(it.service), deploys.state(it, alpine)) })

    private fun daemon(name: String) = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == name }

    private fun serviceJson(o: JSONObject, name: String): JSONObject {
        val d = daemon(name) ?: return o.put("state", "stopped").put("daemonPresent", false)
        return o.put("state", d.wireState).put("restarts", d.restarts).put("daemonPresent", true)
    }

    /** Aggregate state of an app's processes: the least healthy one wins. */
    private fun appState(o: JSONObject, a: AppDef): JSONObject {
        // Not-installed is its own state (the catalog UI offers Install, never
        // Start/Stop) — never conflated with an installed app whose daemon is
        // merely absent right now.
        if (!o.optBoolean("installed", true)) return o.put("state", "not-installed")
        val ds = a.serviceNames.map(::daemon)
        if (ds.any { it == null }) return o.put("state", "stopped").put("daemonPresent", false)
        // "sleeping" sits between starting and stopped (healthy idle, item text): a
        // sleeping process is worse than a starting one, better than stopped/backoff.
        // "degraded" (up but not answering) and "failed" (gave up after a crash loop) are
        // wireState-only health substates; without them here indexOf would rank them best.
        val order = listOf("running", "starting", "sleeping", "degraded", "stopped", "backoff", "error", "failed")
        val worst = ds.filterNotNull().maxByOrNull { order.indexOf(it.wireState) }!!
        return o.put("state", worst.wireState).put("restarts", ds.sumOf { it!!.restarts }).put("daemonPresent", true)
            .also { o -> hibernationJsonFor(a)?.let { o.put("hibernation", it) } }
    }

    // --- Module hibernation (ROADMAP "Module hibernation: idle sleep with
    // wake-on-first-request") ---------------------------------------------------------
    // Policy lives in IdlePolicyCore; this block is the shell: last-activity tracking, a
    // periodic evaluator that sleeps idle opted-in elements, and the single-flight
    // wake-on-first-request gate. Sleeping is a Supervisor.Daemon substate surfaced as
    // the wire state "sleeping" — never STOPPED, which stays explicit-stop-only.

    /** Per-element savings counters for this session (wakes/latency/saved minutes). */
    private class HibStats {
        @Volatile var savedMinutes = 0L
        @Volatile var wakes = 0
        @Volatile var lastLatencyMs = 0L
    }

    private data class WakeOutcome(val ok: Boolean, val reason: String, val latencyMs: Long)

    /** Last dashboard-visible activity per daemon spec name (epoch ms). */
    private val hibLastActivity = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val hibStats = java.util.concurrent.ConcurrentHashMap<String, HibStats>()

    /** Daemons the evaluator has already seeded a baseline for while running. */
    private val hibObservedRunning = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Single-flight wake futures per app id: concurrent first requests join one wake. */
    private val hibWakeInFlight = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CompletableFuture<WakeOutcome>>()
    private val hibWakeFailures = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val hibWakeRetryAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    @Volatile private var hibEvaluatorRunning = false
    private var hibEvaluatorThread: Thread? = null

    private fun hibStat(id: String) = hibStats.getOrPut(id) { HibStats() }

    private fun recordHibActivity(serviceName: String, atMs: Long = System.currentTimeMillis()) {
        hibLastActivity[serviceName] = atMs
    }

    private fun recordHibActivityForApp(app: AppDef, atMs: Long = System.currentTimeMillis()) {
        app.serviceNames.forEach { recordHibActivity(it, atMs) }
    }

    /**
     * Seeds the conservative unknown-activity baseline: the first evaluation pass that
     * observes a daemon RUNNING records that observation as its last activity, so an
     * element that has never been seen running stays unknown (and therefore awake).
     */
    private fun seedHibActivity(d: Supervisor.Daemon, nowMs: Long) {
        if (d.state == Supervisor.State.RUNNING && hibObservedRunning.add(d.spec.name)) {
            hibLastActivity.putIfAbsent(d.spec.name, nowMs)
        } else if (d.state != Supervisor.State.RUNNING) {
            hibObservedRunning.remove(d.spec.name)
        }
    }

    private fun hibElement(
        app: AppDef,
        lastActivityAtMs: Long?,
        enabled: Boolean = cfg.hibernationEnabled && app.id in cfg.hibernationElements,
    ) = IdlePolicyCore.Element(
        id = app.id,
        kind = if (app.port > 0) IdlePolicyCore.ElementKind.NETWORK_DAEMON else IdlePolicyCore.ElementKind.BACKGROUND_JOB,
        lastActivityAtMs = lastActivityAtMs,
        lastActivityKind = IdlePolicyCore.ActivityKind.HEALTH_SUCCESS.takeIf { lastActivityAtMs != null },
        thresholdMs = cfg.hibernationThresholds[app.id] ?: IdlePolicyCore.DEFAULT_THRESHOLD_MS,
        enabled = enabled,
        // No catalog field declares safe-stop support yet, so the explicit per-element
        // opt-in is the only sleep path today (stateful DBs included).
        safeStopDeclared = false,
        optIn = app.id in cfg.hibernationElements,
        haCritical = app.id in cfg.haApps,
        pinned = app.id in cfg.hibernationPinned,
        // Catalog network daemons are reachable by direct port URL outside the wake
        // gate, so they sleep only behind the wake gateway (wave 18):
        // ModuleWakeGateway.holds is true while a gateway fronts the port live, and
        // stays true once a gateway has fronted it successfully in this process
        // (the proven mark — the next sleepApp re-registers before direct clients
        // can be stranded). A never-manually-slept direct module therefore stays
        // auto-sleep ineligible (bootstrap: the manual sleep in sleepModuleNow is
        // the explicit first step, see there). Background jobs (no port) unaffected.
        directPortUngated = app.port > 0 && !ModuleWakeGateway.holds(app.port),
    )

    /** The `hibernation:{...}` module field, or null when there is nothing to show. */
    private fun hibernationJsonFor(app: AppDef): JSONObject? {
        val ds = app.serviceNames.mapNotNull(::daemon)
        val sleeping = ds.filter { it.sleeping }
        val stats = hibStats[app.id]
        if (sleeping.isEmpty() && (stats == null || stats.wakes == 0)) return null
        val o = JSONObject()
            .put("sleeping", sleeping.isNotEmpty())
            .put("savedMinutes", stats?.savedMinutes ?: 0L)
            .put("wakes", stats?.wakes ?: 0)
            .put("lastWakeLatencyMs", stats?.lastLatencyMs ?: 0L)
        if (sleeping.isNotEmpty()) {
            val first = sleeping.minByOrNull { it.sleepStartedAtMs } ?: sleeping.first()
            o.put("sinceMs", first.sleepStartedAtMs)
                .put("reason", first.sleepReason)
                .put("wakeError", sleeping.firstOrNull { it.wakeFailureReason.isNotEmpty() }
                    ?.wakeFailureReason?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
        }
        return o
    }

    private fun startHibernationEvaluator() {
        hibEvaluatorRunning = true
        hibEvaluatorThread = Thread({
            while (hibEvaluatorRunning) {
                runCatching { evaluateHibernationOnce() }
                try {
                    Thread.sleep(HIBERNATION_EVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "hibernation").apply { isDaemon = true; start() }
    }

    private fun stopHibernationEvaluator() {
        hibEvaluatorRunning = false
        hibEvaluatorThread?.interrupt()
        hibEvaluatorThread = null
    }

    /**
     * One sleep-evaluation pass over installed catalog apps (built-in core daemons are
     * never slept this wave: the dashboard/MCP line is hard-exempt in the core, and the
     * rest have no per-element opt-in surface). Runs on the evaluator thread only —
     * never inside the polled status endpoints, which must stay network-I/O free.
     */
    private fun evaluateHibernationOnce() {
        val now = System.currentTimeMillis()
        val blockers = IdlePolicyCore.Blockers(jobRunning = Jobs.running || BackupJob.running)
        for (app in apps.catalog) {
            if (!apps.isInstalled(app) || cfg.isDisabled(app.id)) continue
            val ds = app.serviceNames.mapNotNull(::daemon)
            if (ds.isEmpty()) continue
            ds.forEach { seedHibActivity(it, now) }
            if (ds.any { it.sleeping } || ds.any { it.state != Supervisor.State.RUNNING }) continue
            val stamps = ds.map { hibLastActivity[it.spec.name] }
            val last = if (stamps.any { it == null }) null else stamps.filterNotNull().maxOrNull()
            val decision = IdlePolicyCore.decide(hibElement(app, last), now, blockers)
            if (decision.kind == IdlePolicyCore.Decision.Kind.SLEEP) {
                sleepApp(app, ds, decision, "system")
            }
        }
    }

    /**
     * Sleeps every daemon of [app] gracefully (Supervisor.sleepNow), verifies the
     * module port was released, fronts the freed port with the wake gateway, audits,
     * and meters nothing yet (savings land on wake, from the recorded sleep start).
     * Returns false when a daemon would not die, the port stayed held, or the
     * gateway could not take the port (in which case the daemons are woken straight
     * back up — a sleeping direct module must never sit unfronted).
     */
    private fun sleepApp(
        app: AppDef,
        ds: List<Supervisor.Daemon>,
        decision: IdlePolicyCore.Decision,
        client: String,
    ): Boolean {
        var allDead = true
        for (d in ds) {
            if (!d.sleepNow(decision.reason)) allDead = false
        }
        val portReleased = app.port <= 0 || !ServiceNames.reachable(app.port, 300)
        // Gateway registration comes only after sleep + release are verified, so the
        // listener can bind the exact port direct clients (and Caddy on loopback)
        // already use. No-port elements need no gateway.
        var gatewayFronted = app.port <= 0
        var gatewayError: String? = null
        if (allDead && portReleased && app.port > 0) {
            if (registerWakeGateway(app)) {
                gatewayFronted = true
            } else {
                gatewayError = "wake gateway could not take port ${app.port}"
                ds.forEach { runCatching { it.startNow() } }
            }
        }
        val args = JSONObject().put("module", app.id).put("reason", decision.reason)
            .put("idleMs", decision.idleMs).put("portReleased", portReleased).put("sleeping", allDead)
            .put("gateway", gatewayFronted)
        val error = when {
            !allDead -> "a process did not stop"
            !portReleased -> "port ${app.port} is still listening after sleep"
            gatewayError != null -> gatewayError
            else -> null
        }
        mcp.auditEvent(client, "dashboard", "hibernation.sleep", args, error)
        Jobs.line("${app.name} sleeping after ${decision.idleMs / 60_000} min idle" + (error?.let { " ($it)" } ?: ""))
        return allDead && gatewayFronted
    }

    /**
     * Adapter from the gateway's wake flight to this shell's existing single-flight
     * wake gate: the gateway dedupes direct clients per episode, `wakeSleeping`
     * dedupes across every path (direct, Open click, explicit wake action), and
     * `IdlePolicyCore.wakeDecision` (backoff/battery/thermal) inside `wakeSleepingNow`
     * owns all deferral — the gateway never retries past a `!ok` here.
     */
    private fun gatewayWake(appId: String): ModuleWakeGateway.WakeResult {
        val app = apps.catalog.firstOrNull { it.id == appId }
            ?: return ModuleWakeGateway.WakeResult(false, "unknown-module", 0L)
        val outcome = wakeSleeping(app, "gateway")
        return ModuleWakeGateway.WakeResult(outcome.ok, outcome.reason, outcome.latencyMs)
    }

    /**
     * Puts a wake gateway on [app]'s (just verified free) port. A live gateway for
     * this same module (re-sleep race) is re-listened; one held for another module
     * refuses. Gateway-detected failures (the port never came up after an ok wake)
     * are audited here under the existing `hibernation.wake_failed` action; callback
     * failures are already audited by `wakeSleepingNow` itself.
     */
    private fun registerWakeGateway(app: AppDef): Boolean {
        if (app.port !in 1..65535) return true
        ModuleWakeGateway.gatewayFor(app.port)?.let { existing ->
            return existing.appId == app.id && existing.startListening()
        }
        val gateway = ModuleWakeGateway(
            appId = app.id,
            port = app.port,
            wakeCallback = { gatewayWake(it) },
            onWakeFailure = { id, reason ->
                mcp.auditEvent("gateway", "dashboard", "hibernation.wake_failed",
                    JSONObject().put("module", id).put("reason", reason)
                        .put("via", "gateway").put("port", app.port), reason)
            },
            portReadyTimeoutMs = IdlePolicyCore.WAKE_HARD_CAP_MS,
        )
        return ModuleWakeGateway.register(gateway) == ModuleWakeGateway.RegisterResult.REGISTERED
    }

    /**
     * Manual "sleep now" (module action): reuses the policy by evaluating the element
     * as if it had been idle exactly its threshold, so permanent exceptions, opt-in
     * and the active-job guard still apply — only the idle wait is waived.
     *
     * This is also the gateway bootstrap (wave 18): a direct-port module that was
     * never manually slept is auto-sleep ineligible because no gateway fronts it
     * yet, and a gateway cannot pre-bind a port the running module owns. The user
     * explicitly sleeping it now is the first step: only the direct-port guard is
     * waived here, sleepApp registers the gateway on the verified-freed port (or
     * rolls back awake), and from then on the module is gateway-proven and the auto
     * evaluator may sleep it again. Every other guard (exempt/pinned/disabled/
     * never/no-safe-stop/job) still decides exactly as before.
     */
    private fun sleepModuleNow(app: AppDef, client: String): Response {
        val ds = app.serviceNames.mapNotNull(::daemon)
        if (ds.isEmpty()) return Response.error(404, "no module ${app.id}")
        if (ds.any { it.sleeping }) return Response.ok()
        val threshold = (cfg.hibernationThresholds[app.id] ?: IdlePolicyCore.DEFAULT_THRESHOLD_MS)
            .let(IdlePolicyCore::normalizeThresholdMs)
            .takeIf { it > 0 } ?: IdlePolicyCore.DEFAULT_THRESHOLD_MS
        val now = System.currentTimeMillis()
        // Manual sleep waives only the direct-port guard (the gateway bootstrap
        // above); hibElement's holds()-based flag would otherwise block the very
        // first sleep that registers the gateway.
        val element = hibElement(app, now - threshold).copy(directPortUngated = false)
        val decision = IdlePolicyCore.decide(element, now, IdlePolicyCore.Blockers(Jobs.running || BackupJob.running))
        if (decision.kind != IdlePolicyCore.Decision.Kind.SLEEP) {
            return Response.error(409, "Cannot sleep ${app.name} now: ${decision.reason}")
        }
        val ok = sleepApp(app, ds, decision.copy(reason = "manual"), client)
        return if (ok) Response.ok() else Response.error(502, "Sleeping ${app.name} failed: a process did not stop, the port stayed held, or the wake gateway could not take the port (see the job log)")
    }

    /** Battery/thermal inputs for a wake decision, read once per wake attempt. */
    private fun hibWakeBlockers(): IdlePolicyCore.Blockers {
        val device = runCatching { Device(ctx) }.getOrNull()
        val saver = runCatching {
            ctx.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true
        }.getOrDefault(false)
        val low = device != null && !device.charging && device.batteryPercent in 0..20
        return IdlePolicyCore.Blockers(
            batterySaverOrLow = saver || low,
            thermalThrottled = device?.hot == true,
        )
    }

    /**
     * Wake-on-first-request gate, single-flight per app: the first caller starts the
     * wake, concurrent callers join the same future inside the core's 15 s hard cap —
     * no thundering herd, and no request hangs past the cap. Called for a module's
     * own HTTP surface (the dashboard Open redirect / explicit wake action) and, via
     * `gatewayWake`, by the direct-port wake gateway — both join this one flight.
     * Dashboard, status, settings and health paths never pass through here.
     */
    private fun wakeSleeping(app: AppDef, client: String): WakeOutcome {
        val sleepingDs = app.serviceNames.mapNotNull(::daemon).filter { it.sleeping }
        if (sleepingDs.isEmpty()) return WakeOutcome(true, IdlePolicyCore.REASON_WAKE, 0L)
        val flight = java.util.concurrent.CompletableFuture<WakeOutcome>()
        hibWakeInFlight[app.id]?.let { existing ->
            return try {
                existing.get(IdlePolicyCore.WAKE_HARD_CAP_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: Exception) {
                WakeOutcome(false, "timeout", IdlePolicyCore.WAKE_HARD_CAP_MS)
            }
        }
        val raced = hibWakeInFlight.putIfAbsent(app.id, flight)
        if (raced != null) {
            return try {
                raced.get(IdlePolicyCore.WAKE_HARD_CAP_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: Exception) {
                WakeOutcome(false, "timeout", IdlePolicyCore.WAKE_HARD_CAP_MS)
            }
        }
        try {
            val outcome = wakeSleepingNow(app, sleepingDs, client)
            flight.complete(outcome)
            return outcome
        } catch (e: Exception) {
            val outcome = WakeOutcome(false, e.message ?: e.javaClass.simpleName, 0L)
            flight.complete(outcome)
            return outcome
        } finally {
            hibWakeInFlight.remove(app.id, flight)
        }
    }

    private fun wakeSleepingNow(
        app: AppDef,
        sleepingDs: List<Supervisor.Daemon>,
        client: String,
    ): WakeOutcome {
        val now = System.currentTimeMillis()
        val element = hibElement(app, lastActivityAtMs = null, enabled = true)
        val decision = IdlePolicyCore.wakeDecision(
            element, now,
            nextRetryAtMs = hibWakeRetryAt[app.id] ?: 0L,
            blockers = hibWakeBlockers(),
        )
        if (!decision.wake) {
            sleepingDs.forEach { it.noteWakeFailure(decision.reason) }
            mcp.auditEvent(client, "dashboard", "hibernation.wake_deferred",
                JSONObject().put("module", app.id).put("reason", decision.reason), decision.reason)
            Jobs.line("${app.name} wake deferred (${decision.reason})")
            return WakeOutcome(false, decision.reason, 0L)
        }
        val sleptFrom = sleepingDs.minOf { it.sleepStartedAtMs }
        val started = System.currentTimeMillis()
        // Free the module port before the daemon binds it, whichever path woke the
        // module: a gateway-initiated wake closes its listener again in the
        // coordinator (idempotent), and an Open/explicit wake must not leave the
        // gateway holding the port the starting daemon needs.
        if (app.port > 0) runCatching { ModuleWakeGateway.gatewayFor(app.port)?.closeListener() }
        sleepingDs.forEach { it.startNow() }
        val deadline = started + IdlePolicyCore.WAKE_HARD_CAP_MS
        var awake = false
        while (System.currentTimeMillis() < deadline) {
            if (sleepingDs.all { it.state == Supervisor.State.RUNNING }) {
                awake = true
                break
            }
            try {
                Thread.sleep(HIBERNATION_WAKE_POLL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
        val latency = System.currentTimeMillis() - started
        if (awake) {
            val stats = hibStat(app.id)
            stats.savedMinutes += IdlePolicyCore.minutesBetween(sleptFrom, started)
            stats.wakes += 1
            stats.lastLatencyMs = latency
            hibWakeFailures.remove(app.id)
            hibWakeRetryAt.remove(app.id)
            sleepingDs.forEach { recordHibActivity(it.spec.name) }
            // The module owns its port again: drop the gateway's live fronting
            // (splices already accepted by a gateway episode keep their sockets and
            // finish through the coordinator's port-ready poll).
            if (app.port > 0) runCatching { ModuleWakeGateway.completeWake(app.port) }
            mcp.auditEvent(client, "dashboard", "hibernation.wake",
                JSONObject().put("module", app.id).put("latencyMs", latency)
                    .put("sleptMinutes", IdlePolicyCore.minutesBetween(sleptFrom, started)), null)
            Jobs.line("${app.name} woke in ${latency} ms")
            return WakeOutcome(true, IdlePolicyCore.REASON_WAKE, latency)
        }
        // Named failure, never a Failing loop: back off, record the reason on the
        // daemon, and put the still-down daemons back to sleep.
        val failures = (hibWakeFailures[app.id] ?: 0) + 1
        hibWakeFailures[app.id] = failures
        hibWakeRetryAt[app.id] = System.currentTimeMillis() + IdlePolicyCore.retryBackoffMs(failures)
        sleepingDs.filter { it.state != Supervisor.State.RUNNING }.forEach { d ->
            d.noteWakeFailure("timeout")
            runCatching { d.sleepNow("wake-failed") }
        }
        mcp.auditEvent(client, "dashboard", "hibernation.wake_failed",
            JSONObject().put("module", app.id).put("reason", "timeout").put("failures", failures), "timeout")
        Jobs.line("${app.name} did not wake within ${IdlePolicyCore.WAKE_HARD_CAP_MS / 1000} s")
        return WakeOutcome(false, "timeout", latency)
    }

    /** `GET /api/hibernation`: master switch + per-element settings for installed catalog apps. */
    private fun hibernationJson(): JSONObject {
        val elements = apps.catalog.filter { apps.isInstalled(it) }.map { app ->
            val ds = app.serviceNames.mapNotNull(::daemon)
            val pinned = app.id in cfg.hibernationPinned
            JSONObject()
                .put("id", app.id)
                .put("name", app.name)
                .put("on", app.id in cfg.hibernationElements)
                .put("thresholdMs", cfg.hibernationThresholds[app.id] ?: IdlePolicyCore.DEFAULT_THRESHOLD_MS)
                .put("pinned", pinned)
                .put("exempt", IdlePolicyCore.isHardExempt(app.id) || app.id in cfg.haApps || pinned)
                .put("sleeping", ds.any { it.sleeping })
                .put("savedMinutes", hibStats[app.id]?.savedMinutes ?: 0L)
                .put("wakes", hibStats[app.id]?.wakes ?: 0)
        }
        return JSONObject()
            .put("enabled", cfg.hibernationEnabled)
            .put("defaultThresholdMs", IdlePolicyCore.DEFAULT_THRESHOLD_MS)
            .put("minThresholdMs", IdlePolicyCore.MIN_THRESHOLD_MS)
            .put("maxThresholdMs", IdlePolicyCore.MAX_THRESHOLD_MS)
            .put("elements", jsonArray(elements))
    }

    /**
     * `PUT /api/hibernation {enabled?, elements: {id: {on, thresholdMs, pinned}}}`:
     * every id is validated against the catalog and every threshold normalized by the
     * core before anything is persisted; the change is audit-logged.
     */
    private fun saveHibernation(r: Request): Response {
        val body = r.json()
        val rawElements = body.optJSONObject("elements")
        val parsed = LinkedHashMap<String, Triple<Boolean?, Long?, Boolean?>>()
        if (rawElements != null) {
            for (key in rawElements.keys()) {
                val app = apps.catalog.firstOrNull { it.id == key }
                    ?: return Response.error(400, "Unknown module id: $key")
                val entry = rawElements.optJSONObject(key)
                    ?: return Response.error(400, "Hibernation settings for $key must be an object")
                val threshold = if (entry.has("thresholdMs")) {
                    IdlePolicyCore.normalizeThresholdMs(entry.optLong("thresholdMs", -1L))
                } else null
                parsed[key] = Triple(
                    if (entry.has("on")) entry.optBoolean("on") else null,
                    threshold,
                    if (entry.has("pinned")) entry.optBoolean("pinned") else null,
                )
            }
        }
        if (body.has("enabled")) cfg.hibernationEnabled = body.optBoolean("enabled")
        if (rawElements != null) {
            val elements = cfg.hibernationElements.toMutableSet()
            val pinned = cfg.hibernationPinned.toMutableSet()
            val thresholds = cfg.hibernationThresholds.toMutableMap()
            for ((id, change) in parsed) {
                change.first?.let { if (it) elements.add(id) else elements.remove(id) }
                change.second?.let { thresholds[id] = it }
                change.third?.let { if (it) pinned.add(id) else pinned.remove(id) }
            }
            cfg.hibernationElements = elements
            cfg.hibernationThresholds = thresholds
            cfg.hibernationPinned = pinned
        }
        mcp.auditEvent(r.client, "dashboard", "hibernation.settings_set",
            JSONObject().put("enabled", cfg.hibernationEnabled)
                .put("elements", jsonArray(parsed.keys.sorted())), null)
        return Response.json(hibernationJson())
    }

    // /api/status and /api/overview are polled every few seconds (often several overlapping
    // polls: overview page, dock strip, cluster peers). status() rebuilds Device and
    // package info per call, so the assembled bytes are frozen for the same 3s window as
    // modules() below (like Metrics). The cache is this phone process's own: a write on
    // another phone reaches this phone, when it matters, as a request through route()/
    // handle() here, which clears it — no cross-phone invalidation is needed or attempted.
    private val statusCache = AggregateCache<ByteArray>(AGGREGATE_CACHE_WINDOW_MS)
    private val overviewCache = AggregateCache<ByteArray>(AGGREGATE_CACHE_WINDOW_MS)

    /** Drop every aggregate freeze (status, overview and the modules JSONObject below). */
    private fun invalidateAggregates() {
        statusCache.invalidate()
        overviewCache.invalidate()
        synchronized(modulesLock) {
            modulesCache = null
            modulesCacheAt = 0L
        }
    }

    private fun cachedStatusBytes(): ByteArray =
        statusCache.getOrBuild { status().toString().toByteArray(Charsets.UTF_8) }

    private fun cachedOverviewBytes(): ByteArray = overviewCache.getOrBuild {
        JSONObject()
            .put("status", status()).put("modules", modules()).put("deploys", deploysJson()).put("services", servicesJson())
            .toString().toByteArray(Charsets.UTF_8)
    }

    // /api/modules is polled every few seconds by overview, modules, dock strip and HA
    // renders; building it scans the catalog, version files and daemon logs. A 3s cache
    // (like Metrics) collapses those overlapping polls without hiding state changes.
    @Volatile private var modulesCache: JSONObject? = null
    @Volatile private var modulesCacheAt = 0L
    private val modulesLock = Any()

    private fun modules(): JSONObject {
        val now = System.currentTimeMillis()
        modulesCache?.let { if (now - modulesCacheAt < 3_000) return it }
        synchronized(modulesLock) {
            val again = System.currentTimeMillis()
            modulesCache?.let { if (again - modulesCacheAt < 3_000) return it }
            val built = buildModules()
            modulesCache = built; modulesCacheAt = again
            return built
        }
    }

    /** Every module the user can add or remove: built-ins and catalog apps. */
    private fun buildModules(): JSONObject {
        val core = jsonArray(CORE.map { m ->
            serviceJson(
                JSONObject()
                    .put("id", m.id)
                    .put("name", m.name)
                    .put("description", m.description)
                    .put("port", if (m.id == "ssh") cfg.sshPort else m.port)
                    .put("kind", "core")
                    .put("installed", true)
                    .put("enabled", coreEnabled(m.id))
                    .apply { if (m.id == "tailscale") put("tailscale", tailscaleJson()) },
                m.service,
            )
        })
        // Catalog readiness (ModuleReadinessCore): live signals read once per rebuild; the
        // 3s modules() cache above bounds how stale they can be. Requirements come from
        // the declared catalog fields (AppDef.arches plus the wave-17 minPrivilege /
        // prerequisites / needsPhoneStorage fields, mapped through the core parsers
        // below). No entry declares the new fields today — the wave-17 audit found no
        // entry whose install/run path provably needs a privilege tier, a prerequisite
        // module or hard phone-storage access — so those conditions carry their
        // defaults (Privilege.NONE / empty / false) until an entry is audited to need one.
        val readinessCaps = ModuleReadinessCore.Capabilities(
            rootAvailable = Root.available,
            shizukuReady = ShizukuBridge.ready(),
            deviceOwner = PhoneAdmin.owner(ctx),
            abiList = android.os.Build.SUPPORTED_ABIS.toList(),
            installedIds = apps.installed().map { it.id }.toSet(),
            storageGranted = Storage.hasAccess(ctx),
        )
        val catalog = jsonArray(apps.catalogFor(cfg.editionMode).map { a ->
            val installed = apps.isInstalled(a)
            val o = JSONObject()
                .put("id", a.id)
                .put("name", a.name)
                .put("description", a.description)
                .put("category", a.category)
                .put("port", a.port)
                .put("openable", a.openable)
                .put("open", openSpec(a)?.let { spec ->
                    JSONObject().put("scheme", spec.scheme)
                        .put("port", spec.port ?: JSONObject.NULL)
                        .put("host", spec.host ?: JSONObject.NULL)
                        .put("auth", spec.auth ?: JSONObject.NULL)
                } ?: JSONObject.NULL)
                .put("hasConnection", installed && a.connection != null)
                .put("size", a.size)
                .put("kind", "app")
                .put("installed", installed)
                .put("enabled", !cfg.isDisabled(a.id))
                .put("storageLabel", a.storageLabel ?: JSONObject.NULL)
                .put("storageDir", cfg.storageDir(a) ?: JSONObject.NULL)
                .put("sharedWith", jsonArray(apps.sharing(a).map { it.name }))
                .apply {
                    if (a.i18n.isNotEmpty()) put("i18n", JSONObject(a.i18n.mapValues { JSONObject(it.value) }))
                }
            val readiness = ModuleReadinessCore.evaluate(
                ModuleReadinessCore.Requirements(
                    arches = a.arches,
                    prerequisites = ModuleReadinessCore.parsePrerequisites(a.prerequisites),
                    privilege = ModuleReadinessCore.parsePrivilege(a.minPrivilege),
                    needsPhoneStorage = ModuleReadinessCore.parseNeedsPhoneStorage(a.needsPhoneStorage),
                ),
                readinessCaps,
            )
            o.put("readiness", JSONObject().put("blocked", readiness.blocked).put("reason", readiness.reason))
            if (installed) {
                AppUpdates.statusFor(ctx, apps, alpine, a)?.let { o.put("update", it.toJson()) }
            }
            a.serviceNames.mapNotNull(::daemon).lastOrNull()?.let { d ->
                a.noticePattern?.let { p ->
                    d.log.tail(400).asReversed().firstNotNullOfOrNull { l -> p.find(l) }?.let { m ->
                        o.put("notice", SensitiveDataCore.redactLog(a.noticeText.orEmpty().replace("$1", m.groupValues.getOrElse(1) { "" })))
                    }
                }
            }
            o.put("services", jsonArray(a.serviceNames))
            appState(o, a)
        })
        val cameraAllowed = cameraPermission()
        val microphoneAllowed = microphonePermission()
        core.put(JSONObject().put("id", "camera").put("name", "IPCam")
            .put("description", "Remote photos, video, flash, microphone and speaker announcements. Enable access in the phone app.")
            .put("port", 0).put("kind", "core").put("installed", true).put("enabled", cfg.cameraEnabled)
            .put("cameraPermission", cameraAllowed).put("microphonePermission", microphoneAllowed)
            .put("state", when {
                !cfg.cameraEnabled -> "stopped"
                !cameraAllowed -> "error"
                CameraService.instance == null -> "stopped"
                else -> "ready"
            })
            .apply {
                when {
                    !cameraAllowed -> put("notice", "Camera permission is missing. On the phone open Settings → Apps → Phone Server → Permissions and allow Camera.")
                    cfg.cameraEnabled && CameraService.instance == null ->
                        put("notice", "IPCam is on but the camera service is not armed. Turn IPCam off and on here, or open Phone Server on the phone.")
                }
            })
        core.put(JSONObject().put("id", "ai").put("name", "AI")
            .put("description", "Chat and an OpenAI-compatible API for your other apps, with models on this phone or cloud services you connect.")
            .put("port", AiCore.PORT).put("kind", "core").put("installed", true).put("enabled", ai.cfg.enabled)
            .put("state", if (ai.running) "running" else "stopped"))
        core.put(JSONObject().put("id", "wol").put("name", "Wake on LAN")
            .put("description", "Wake computers at home from anywhere: the phone sends the magic packet on your network.")
            .put("port", 0).put("kind", "core").put("installed", true).put("enabled", cfg.wolEnabled)
            .put("state", if (cfg.wolEnabled) "ready" else "stopped"))
        core.put(JSONObject().put("id", "solver").put("name", "Cloudflare solver")
            .put("description", "Passes Cloudflare's browser checks for Prowlarr with this phone's own WebView, so indexers behind them work. A FlareSolverr stand-in that only this phone can reach; Prowlarr and its indexers are connected to it for you.")
            .put("port", 0).put("kind", "core").put("installed", true).put("enabled", cfg.solverEnabled)
            .put("state", if (solver.running) "running" else "stopped")
            .put("notice", solver.lastError?.let { "The last check failed: $it" }))
        core.put(JSONObject().put("id", "repeater").put("name", "Wi-Fi repeater")
            .put("description", "Share this phone's internet over its own Wi-Fi network (Wi-Fi Direct) through built-in HTTP and SOCKS5 proxies. No root; devices set a proxy.")
            .put("port", RepeaterCore.HTTP_PORT).put("kind", "core").put("installed", true).put("enabled", cfg.repeaterEnabled)
            .put("state", repeater.json().getString("state")))
        core.put(network.module())
        // Typical memory and CPU use, shown on each module card.
        val resources = ModuleResources.all(ctx)
        for (list in listOf(core, catalog)) for (i in 0 until list.length()) {
            val m = list.getJSONObject(i)
            resources[m.getString("id")]?.let { m.put("resources", it.json()) }
        }
        return JSONObject().put("core", sortedModules(core)).put("apps", sortedModules(catalog))
            .put("job", job())
            .put("hibernation", hibernationJson())
            .put("updateChecking", AppUpdates.checking)
    }

    /** Running first, then starting, failing, stopped and never-installed (StateOrderCore). */
    private fun sortedModules(arr: JSONArray): JSONArray {
        val list = (0 until arr.length()).map { arr.getJSONObject(it) }
        return jsonArray(StateOrderCore.sort(
            list,
            state = { it.optString("state") },
            name = { it.optString("name") },
            installed = { it.optBoolean("installed", true) },
            enabled = { it.optBoolean("enabled", true) },
        ))
    }

    private fun job() = JSONObject()
        .put("title", Jobs.title ?: JSONObject.NULL)
        .put("running", Jobs.running)
        .put("error", Jobs.error ?: JSONObject.NULL)
        .put("log", jsonArray(Jobs.log.tail(200)))

    private fun logs(name: String): Response {
        if (name == "solver") return Response.json(JSONObject().put("name", name).put("lines", jsonArray(solver.log.tail(200))))
        val d = daemon(name)
        if (d != null)
            return Response.json(JSONObject().put("name", name).put("lines", jsonArray(d.log.tail(200).map(SensitiveDataCore::redactLog))))
        // A stopped or switched-off module still has its last log on disk; reading it is what lets
        // the cause be found ("is not running" alone says nothing).
        val file = java.io.File(paths.logs, "$name.log")
        val lines = runCatching { file.takeIf { it.isFile }?.readLines()?.takeLast(200) }.getOrNull()
        return if (lines != null)
            Response.json(JSONObject().put("name", name).put("lines", jsonArray(lines.map(SensitiveDataCore::redactLog))))
        else Response.error(404, "$name is not running")
    }

    // --- actions ------------------------------------------------------------------------

    /**
     * The designated protected-service set: `GET/PUT /api/services-protection` returns
     * `{services: [...], required: bool}` where `required` says a service password is needed
     * before those services may be started, stopped or restarted through the dashboard API.
     * Names are daemon (supervisor spec) names, like the rest of the services API.
     */
    private fun servicesProtectionJson() = JSONObject()
        .put("services", jsonArray(cfg.protectedServices.sorted()))
        .put("required", cfg.protectedServices.isNotEmpty())

    /**
     * Sets the designated set and its password. `{services: [...], password: "..."}` replaces
     * both; an empty list clears protection and the password. While a service password is
     * already set, any change (set, rotation or clear) must prove it with `currentPassword`,
     * mirroring the dashboard password change in [saveSettings]. Only the PBKDF2 hash is
     * stored (see [Config.setProtectedServicePassword]); the audit args never hold a password.
     */
    private fun saveServicesProtection(r: Request): Response {
        val body = r.json()
        val raw = body.optJSONArray("services")
            ?: return Response.error(400, "services must be a list of service names")
        val names = mutableListOf<String>()
        for (i in 0 until raw.length()) {
            val entry = raw.opt(i)
            val name = (entry as? String)?.trim().orEmpty()
            if (name.isEmpty() || !Regex("^[A-Za-z0-9._-]{1,64}$").matches(name)) {
                return Response.error(400,
                    "Each protected service must be a non-empty service name (letters, digits, '.', '_' or '-')")
            }
            if (name !in names) names += name
        }
        val args = JSONObject().put("services", jsonArray(names.sorted()))
        if (cfg.protectedServicePasswordHash.isNotEmpty() &&
            !cfg.protectedServicePasswordMatches(body.optString("currentPassword"))
        ) {
            val msg = "Current service password is incorrect"
            mcp.auditEvent(r.client, "dashboard", "services.protection_set", args, msg)
            return Response.error(403, msg)
        }
        if (names.isEmpty()) {
            cfg.clearProtectedServices()
            mcp.auditEvent(r.client, "dashboard", "services.protection_set", args.put("cleared", true), null)
            return Response.json(servicesProtectionJson())
        }
        val password = body.optString("password")
        if (password.length !in 12..128 || password.any { it.isISOControl() }) {
            return Response.error(400, "Use 12–128 characters without control characters")
        }
        cfg.protectedServices = names.toSet()
        cfg.setProtectedServicePassword(password)
        mcp.auditEvent(r.client, "dashboard", "services.protection_set", args, null)
        return Response.json(servicesProtectionJson())
    }

    /**
     * Per-service notification policies: `GET /api/notify-policies` returns
     * `{policies: {service: wire}, services: [{key, label}], valid: [all, errors, never]}`.
     * Behind the same session gate as every `/api` route here (see [handle]), so dashboard
     * scripts with the password bearer token work exactly as for services-protection.
     * Known services are the policy families in use (updates, backup, cluster, power,
     * battery, camera, service, job, test), then running daemon names from the supervisor,
     * then any service already configured in the store, so a custom key never vanishes.
     */
    private fun notifyPoliciesJson(): JSONObject {
        val snapshot = Notify.policiesSnapshot(ctx)
        val policies = JSONObject()
        for ((service, policy) in snapshot.toSortedMap()) {
            policies.put(service.trim().lowercase(), policy.wireName)
        }
        val services = JSONArray()
        for ((key, label) in notifyPolicyServices(snapshot.keys)) {
            services.put(JSONObject().put("key", key).put("label", label))
        }
        return JSONObject()
            .put("policies", policies)
            .put("services", services)
            .put("valid", jsonArray(NotifyPolicyCore.Policy.entries.map { it.wireName }))
    }

    private fun notifyPolicyServices(configured: Set<String>): List<Pair<String, String>> {
        val known = LinkedHashMap<String, String>()
        for (key in listOf("updates", "backup", "cluster", "power", "battery", "camera", "service", "job", "test")) {
            known[key] = key
        }
        val nameRule = Regex("^[A-Za-z0-9._-]{1,64}$")
        for (name in ServerService.supervisor?.daemons.orEmpty().map { it.spec.name }.sorted()) {
            val key = name.trim().lowercase()
            if (nameRule.matches(key) && key !in known) known[key] = name.trim()
        }
        for (key in configured.map { it.trim().lowercase() }.sorted()) {
            if (key.isNotEmpty() && key !in known) known[key] = key
        }
        return known.entries.map { it.key to it.value }
    }

    /**
     * `PUT /api/notify-policies {policies: {service: wire}}` replaces the named entries.
     * Stricter at the edge than the tolerant core parser: only the exact wire names
     * all/errors/never are accepted (case/space-insensitive), anything else is a 400
     * naming the valid values, and every entry is validated before any is persisted.
     * Service keys follow the scoped-token label rule, lowercased. `all` clears the
     * stored entry (via [Notify.setServicePolicy], which removes ALL policies).
     */
    private fun saveNotifyPolicies(r: Request): Response {
        val body = r.json()
        val raw = body.optJSONObject("policies")
            ?: return Response.error(400, "policies must be an object mapping service names to all, errors or never")
        val validWires = NotifyPolicyCore.Policy.entries.map { it.wireName }.toSet()
        val parsed = LinkedHashMap<String, NotifyPolicyCore.Policy>()
        for (key in raw.keys()) {
            val service = key.trim().lowercase()
            if (!Regex("^[A-Za-z0-9._-]{1,64}$").matches(service)) {
                return Response.error(400,
                    "Each notification policy service must be a non-empty service name (letters, digits, '.', '_' or '-')")
            }
            val wire = (raw.opt(key) as? String)?.trim()?.lowercase().orEmpty()
            if (wire !in validWires) {
                return Response.error(400, "Policy for $service must be one of: all, errors, never")
            }
            parsed[service] = NotifyPolicyCore.parsePolicy(wire)
        }
        for ((service, policy) in parsed) Notify.setServicePolicy(ctx, service, policy)
        mcp.auditEvent(r.client, "dashboard", "notify.policies_set",
            JSONObject().put("services", jsonArray(parsed.keys.sorted())), null)
        return Response.json(notifyPoliciesJson())
    }

    /**
     * Runs a start/stop/restart through the protection gate: undesignated services pass
     * straight through; a designated one needs the service password in `X-Service-Password`
     * (checked constant-time against the stored hash by [Config.protectedServicePasswordMatches]).
     * Every protected attempt, allowed or denied, lands in the MCP audit log.
     *
     * [ServiceControlCore] decides first (WEBVIEW surface; this phone's own store is
     * authoritative, so protection is always known). Compat: its denies for
     * already-running/stopped, restart-of-stopped and unknown/not-installed services fall
     * through to the executions, which answer exactly as before (idempotent 200s, today's
     * 404/409 for unknown services); the legacy gate below still runs for protected
     * services, so unauthenticated (401) and wrong-password (403) precedence is unchanged
     * even where the core checks installed-ness before the password.
     */
    private fun protectedServiceAction(r: Request, name: String, action: String, run: (String) -> Response): Response {
        val protectedService = name in cfg.protectedServices
        val given = r.headers["x-service-password"]
        val serviceDaemon = daemon(name)
        // Read-only mirror of the executions' own existence checks (the catalog lookup in
        // startService; daemon presence for stop/restart), so the core sees the same set.
        val installed = when {
            serviceDaemon != null -> true
            action == "start" -> {
                val app = apps.catalog.firstOrNull { it.id == name }
                    ?: apps.catalog.firstOrNull { name in it.serviceNames }
                app != null && apps.isInstalled(app)
            }
            else -> false
        }
        val decision = ServiceControlCore.decideRaw(
            service = name,
            rawState = serviceDaemon?.state?.name?.lowercase(),
            rawAction = action,
            rawSurface = ServiceControlCore.Surface.WEBVIEW.wireName,
            protectedService = protectedService,
            hasPassword = !given.isNullOrEmpty(),
            protectionKnown = true,
            daemonPresent = serviceDaemon != null,
            installed = installed,
        )
        if (decision.needsPassword) {
            val args = JSONObject().put("service", name).put("action", action).put("protected", true)
            val msg = "Service $name is protected; send its password in the X-Service-Password header"
            mcp.auditEvent(r.client, "dashboard", "service.$action", args, msg)
            return Response.error(401, msg)
        }
        val compatDeny = decision.reason in setOf(
            ServiceControlCore.REASON_INVALID_SERVICE,
            ServiceControlCore.REASON_NOT_INSTALLED,
            ServiceControlCore.REASON_UNKNOWN_STATE,
            ServiceControlCore.REASON_ALREADY_RUNNING,
            ServiceControlCore.REASON_ALREADY_STOPPED,
            ServiceControlCore.REASON_NOT_RUNNING,
        )
        if (decision.kind == ServiceControlCore.Kind.DENY && !compatDeny) {
            // Unreachable with the inputs above (protection known, plain tier, this server
            // answering, literal route actions); fail closed rather than guess a transport.
            val msg = "Service $name: ${decision.reason}"
            if (protectedService) {
                mcp.auditEvent(r.client, "dashboard", "service.$action",
                    JSONObject().put("service", name).put("action", action).put("protected", true), msg)
            }
            return Response.error(409, msg)
        }
        if (!protectedService) return run(name)
        val args = JSONObject().put("service", name).put("action", action).put("protected", true)
        if (given.isNullOrEmpty()) {
            val msg = "Service $name is protected; send its password in the X-Service-Password header"
            mcp.auditEvent(r.client, "dashboard", "service.$action", args, msg)
            return Response.error(401, msg)
        }
        if (!cfg.protectedServicePasswordMatches(given)) {
            val msg = "Incorrect service password for $name"
            mcp.auditEvent(r.client, "dashboard", "service.$action", args, msg)
            return Response.error(403, msg)
        }
        val out = run(name)
        mcp.auditEvent(r.client, "dashboard", "service.$action", args,
            if (out.status >= 400) "HTTP ${out.status}" else null)
        return out
    }

    private fun restart(name: String): Response {
        val d = daemon(name) ?: return Response.error(404, "$name is not running")
        // Repair AdGuard's filtering config before the daemon comes back (idempotent; no restart).
        if (name == "adguard") runCatching { AdGuardTls.repairConfig(ctx, restart = false) }
        d.restart()
        recordHibActivity(name)
        // A restart can follow a delete and reinstall, which wipes AdGuard's client list; register
        // the names again instead of waiting for the periodic reconciliation.
        if (name == "adguard") republishNames()
        return Response.ok()
    }

    /** Starts a service the user had stopped; keeps it across server restarts. */
    private fun startService(name: String): Response {
        cfg.servicesStopped = cfg.servicesStopped - name
        val d = daemon(name)
        if (d == null) {
            // Installed but switched off (by the user, safe mode, or an HA failover): a "start" here
            // must bring it back instead of answering "is not running" for ever.
            val app = apps.catalog.firstOrNull { it.id == name }
                ?: apps.catalog.firstOrNull { name in it.serviceNames }
                ?: return Response.error(404, "no module $name")
            if (!apps.isInstalled(app)) return Response.error(409, "${app.name} isn't installed")
            cfg.setDisabled(app.id, false)
            ServerService.restart(ctx)
            return Response.json(JSONObject().put("ok", true).put("enabled", true))
        }
        if (name == "adguard") runCatching { AdGuardTls.repairConfig(ctx, restart = false) }
        d.startNow()
        recordHibActivity(name)
        if (name == "adguard") republishNames()
        return Response.ok()
    }

    /**
     * After AdGuard Home (re)starts — including after a delete and reinstall, which makes a new
     * admin password and an empty config — re-register every Tailscale device name and republish
     * every `<name>.home.arpa` rewrite in the background, so names come back without waiting for
     * the periodic reconciliation.
     */
    private fun republishNames() {
        Thread {
            // AdGuard Home takes a while to answer after a start (proot), so retry a few times
            // instead of once: the first attempts may get "connection refused".
            repeat(6) { attempt ->
                Thread.sleep(if (attempt == 0) 5_000 else 15_000)
                val synced = runCatching { AdGuardClients.sync(paths, cfg, NetworkDiscovery(ctx).savedNames()) }.getOrDefault(false)
                runCatching { ServiceNames.publish(ctx, paths, Apps(ctx, paths), cfg, Deploys(ctx, paths)) }
                if (synced) return@Thread
            }
        }.apply { isDaemon = true; start() }
    }

    /** Stops a service and remembers it, so the supervisor does not bring it back. */
    private fun stopService(name: String): Response {
        val d = daemon(name) ?: return Response.error(404, "$name is not running")
        cfg.servicesStopped = cfg.servicesStopped + name
        // Explicit stop (stopNow clears the sleeping substate): any wake gateway
        // fronting this daemon's module must go too, or the next direct connection
        // would try to wake a service the user stopped on purpose.
        apps.catalog.firstOrNull { name in it.serviceNames }?.let { app ->
            if (app.port > 0) ModuleWakeGateway.unregister(app.port)
        }
        d.stopNow()
        return Response.ok()
    }

    private fun checkModuleUpdates(): Response {
        if (Jobs.running) return Response.error(409, "another install is running")
        AppUpdates.maybeCheckAsync(ctx, force = true)
        return Response.json(modules())
    }

    private fun updateAllModules(r: Request): Response {
        if (Jobs.running) return Response.error(409, "another install is running")
        val requested = r.json().optJSONArray("ids")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }.toSet()
        }?.takeIf { it.isNotEmpty() }
        val ids = AppUpdatesCore.selectUpdateAllIds(
            AppUpdates.eligibleApps(ctx, apps, alpine).map { it.id },
            requested,
        )
        if (ids.isEmpty()) return Response.error(409, "No apps have updates available")
        ServerService.updateAll(ctx, ids)
        return Response.json(JSONObject().put("ok", true).put("ids", jsonArray(ids)))
    }

    /**
     * The catalog `open` spec with `auto` resolved from the module's own config file (AdGuard's
     * `tls.enabled` moves its admin UI to HTTPS 8443). The file is read here, the decision stays
     * in the pure [ModuleOpenCore]/[AdGuardEndpointCore].
     */
    private fun openSpec(app: AppDef): ModuleOpenCore.Open? {
        val yaml = app.open?.config?.let { rel ->
            java.io.File(alpine.root, rel.trimStart('/'))
        }?.takeIf { it.isFile }?.readText()
        return ModuleOpenCore.effective(app.open, yaml)
    }

    private fun moduleConnection(id: String): Response {
        val app = apps.catalog.firstOrNull { it.id == id && it.connection != null && apps.isInstalled(it) }
            ?: return Response.error(404, "No module connection details")
        val connection = checkNotNull(app.connection)
        val password = connection.password(alpine.root) ?: return Response.error(404, "Default credentials are unavailable")
        val open = openSpec(app)
        return Response.json(JSONObject().put("port", app.port)
            .put("scheme", open?.scheme ?: "http")
            .put("openPort", open?.port ?: app.port)
            .put("openHost", open?.host ?: JSONObject.NULL)
            .put("username", connection.resolveUsername(alpine.root))
            .put("password", password).put("label", connection.label),
            headers = mapOf("Cache-Control" to "no-store"))
    }

    /**
     * `POST /api/modules/<id>/db-test`: tests a database module's connection values without ever
     * taking a password — one sent in the body is rejected, never read into a plan, log or
     * response. With the module's own stored superuser credential (read inside Alpine by the
     * client command itself, see [DbTestCore]/[Databases.testDb]) the check is a real login;
     * otherwise it is an honest TCP-only probe of the loopback endpoint. Auth is the same as
     * every /api route: [handle] calls [authorized] before [route], and this handler audits
     * like the other module actions. Body: `{host?, port?, username? (or user), database?}` —
     * omitted values fall back to the installed module's preset.
     */
    private fun dbTest(id: String, r: Request): Response {
        val app = apps.catalog.firstOrNull { it.id == id && apps.isInstalled(it) }
            ?: return Response.error(404, "That module isn't installed")
        if (DatabasePresetCore.preset(id, app.name, app.port, "") == null)
            return Response.error(404, "No database connection to test for ${app.name}")
        val body = r.json()
        if (body.has("password"))
            return Response.error(400, "Passwords are never accepted here. Test with the values saved on this phone, or check the TCP endpoint only.")
        val stored = app.connection?.password(alpine.root)
        val plan = try {
            DbTestCore.plan(
                engine = id,
                host = body.optString("host").ifBlank { null },
                port = if (body.has("port")) body.optInt("port", -1) else 0,
                user = body.optString("username").ifBlank { body.optString("user") }.ifBlank { null },
                database = body.optString("database").ifBlank { null },
                defaultPort = app.port,
                storedCredentialAvailable = stored != null,
            )
        } catch (e: IllegalArgumentException) {
            return Response.error(400, e.message ?: "invalid request")
        }
        val result = databases.testDb(plan, stored)
        mcp.auditEvent(r.client, "dashboard", "db.test", JSONObject()
            .put("module", id).put("engine", plan.engine).put("kind", result.kind).put("ok", result.ok)
            .put("port", plan.port).put("detail", result.detailCode), if (result.ok) null else result.detailCode)
        return Response.json(JSONObject()
            .put("ok", result.ok).put("kind", result.kind).put("engine", plan.engine)
            .put("host", plan.host).put("port", plan.port).put("user", plan.user).put("database", plan.database)
            .put("latencyMs", result.latencyMs).put("detailCode", result.detailCode).put("detail", result.detail),
            headers = mapOf("Cache-Control" to "no-store"))
    }

    /**
     * The one-tap "Open" link: the module's real URL, taken from the same `open` spec as the card.
     * When the catalog declares `"auth": "basic"`, the URL carries the connection account as
     * userinfo, so the browser's first request already has HTTP Basic and no sign-in dialog or
     * 401 loop appears (IR-001). The response is a redirect: no JavaScript, no popup blocker.
     */
    private fun moduleOpen(id: String, r: Request): Response {
        val app = apps.catalog.firstOrNull { it.id == id && apps.isInstalled(it) }
            ?: return Response.error(404, "That module isn't installed")
        // Wake-on-first-request gate: this Open redirect is the one dashboard-visible
        // choke point for a module's own HTTP surface (basic-auth modules are opened
        // through here; plain modules are reached on their own port, which no
        // dashboard code can gate — see the hibernation report). A sleeping module
        // wakes single-flight first; failure is a named 502, never a hang. Dashboard,
        // status, settings and health paths never come through here.
        if (app.serviceNames.mapNotNull(::daemon).any { it.sleeping }) {
            val outcome = wakeSleeping(app, r.client)
            if (!outcome.ok) {
                return Response.error(502, "${app.name} is sleeping and could not wake (${outcome.reason})")
            }
        }
        recordHibActivityForApp(app)
        // OpenCode: never open the third-party UI silently when no working provider/model is
        // verified (it would show New session and no output). Surface the exact state here.
        if (id == "opencode") {
            val oc = OpenCode.status(ctx, paths, cfg)
            if (oc.optString("state") != "ready") {
                return Response(503, OpenCode.blockedPage(oc).toByteArray(), "text/html; charset=utf-8",
                    headers = mapOf("Cache-Control" to "no-store"))
            }
        }
        val spec = openSpec(app)
        val host = requestHost(r)
        val tailnet = if (spec?.host.equals("tailnet", ignoreCase = true))
            runCatching { tailscale.status().optString("dnsName") }.getOrNull() else null
        var url = ModuleOpenCore.url(spec, app.port, host, tailnet)
        if (spec?.auth.equals("basic", ignoreCase = true)) {
            val connection = app.connection ?: return Response.error(404, "This module has no account")
            val password = connection.password(alpine.root)
                ?: return Response.error(404, "Default credentials are unavailable")
            url = ModuleOpenCore.withCredentials(url, connection.resolveUsername(alpine.root), password)
        }
        return Response(
            302, ByteArray(0), "text/plain; charset=utf-8",
            headers = mapOf("Location" to url, "Cache-Control" to "no-store"),
        )
    }

    /** The host the dashboard was reached on, without its port (IPv6 brackets stripped). */
    private fun requestHost(r: Request): String {
        val raw = r.headers["host"]?.trim().orEmpty()
        if (raw.isEmpty()) return "127.0.0.1"
        val parsed = runCatching { java.net.URI("http://$raw").host }.getOrNull()
        return parsed?.trim('[', ']')?.takeIf { it.isNotEmpty() }
            ?: raw.substringBefore(':').trim('[', ']').ifEmpty { "127.0.0.1" }
    }

    private fun moduleAction(id: String, action: String, r: Request): Response {
        if (id == "network") {
            if (action !in setOf("enable", "disable")) return Response.error(400, "Network tools can only be turned on or off")
            return network.enable(action == "enable")
        }
        if (id == "camera") {
            if (action !in setOf("enable", "disable")) return Response.error(400, "IPCam can only be enabled or disabled")
            if (action == "disable") {
                cfg.cameraEnabled = false
                CameraService.stop(ctx)
                return Response.ok()
            }
            if (!cameraPermission()) return Response.error(409,
                "Camera permission is missing. Allow Camera for Phone Server in Android Settings → Apps → Phone Server → Permissions.")
            cfg.cameraEnabled = true
            // The dashboard runs inside the foreground server, so it may arm the camera service.
            // Before 1.0.15 enabling only wrote the flag and nothing ever started the camera.
            return try {
                CameraService.arm(ctx)
                Response.ok()
            } catch (e: Exception) {
                cfg.cameraEnabled = false
                Response.error(409, "The camera service could not start: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        if (id == "wol") {
            if (action !in setOf("enable", "disable")) return Response.error(400, "Wake on LAN can only be turned on or off")
            cfg.wolEnabled = action == "enable"
            return Response.ok()
        }
        if (id == "repeater") {
            if (action !in setOf("enable", "disable")) return Response.error(400, "The Wi-Fi repeater can only be turned on or off")
            return repeater.setEnabled(action == "enable")?.let { Response.error(409, it) } ?: Response.ok()
        }
        if (id == "solver") {
            if (action !in setOf("enable", "disable")) return Response.error(400, "The Cloudflare solver can only be turned on or off")
            cfg.solverEnabled = action == "enable"
            if (cfg.solverEnabled) solver.start() else solver.stop()
            return Response.ok()
        }
        if (id == "ai") {
            if (action !in setOf("enable", "disable")) return Response.error(400, "AI can only be turned on or off")
            ai.cfg.enabled = action == "enable"
            if (ai.cfg.enabled) ai.start() else ai.stop()
            // Starts or stops the on-phone model with the other services.
            ServerService.restart(ctx)
            return Response.ok()
        }
        CORE.firstOrNull { it.id == id }?.let { m ->
            when (action) {
                "enable", "disable" -> setCoreEnabled(m.id, action == "enable", r)?.let { return it }
                else -> return Response.error(400, "built-in modules can only be enabled or disabled")
            }
            ServerService.restart(ctx)
            return Response.ok()
        }
        val app = apps.catalog.firstOrNull { it.id == id } ?: return Response.error(404, "no module $id")
        if (Jobs.running && action in setOf("install", "update", "remove", "clear")) return Response.error(409, "another install is running")
        when (action) {
            "install" -> {
                cfg.setDisabled(app.id, false)
                cfg.servicesStopped = cfg.servicesStopped - app.id
                ServerService.install(ctx, app)
            }
            "update" -> {
                if (!apps.isInstalled(app)) return Response.error(409, "${app.name} isn't installed")
                ServerService.update(ctx, app)
            }
            "remove" -> r.json().let {
                val library = it.optBoolean("deleteLibrary")
                if (library && !LibraryDeleteCore.confirmed(it.optString(LibraryDeleteCore.FIELD))) return Response.error(400, LibraryDeleteCore.REFUSED)
                // A sleeping module's wake gateway must go with it, not hold the
                // port for a removed app (proven mark forgotten: a reinstall
                // bootstraps through manual sleep again).
                if (app.port > 0) ModuleWakeGateway.unregister(app.port)
                ServerService.uninstall(ctx, app, it.optBoolean("deleteData") || library, library)
            }
            "clear" -> {
                if (!apps.isInstalled(app)) return Response.error(409, "${app.name} isn't installed")
                val body = r.json()
                val library = body.optBoolean("deleteLibrary")
                if (library && !LibraryDeleteCore.confirmed(body.optString(LibraryDeleteCore.FIELD))) return Response.error(400, LibraryDeleteCore.REFUSED)
                if (app.port > 0) ModuleWakeGateway.unregister(app.port)
                ServerService.clearData(ctx, app, library)
            }
            "enable", "disable" -> {
                // Disabling is the manual stop: drop any wake gateway so nothing
                // fronts (or can wake) a module the user just turned off.
                if (action == "disable" && app.port > 0) ModuleWakeGateway.unregister(app.port)
                cfg.setDisabled(app.id, action == "disable")
                ServerService.restart(ctx)
            }
            "sleep" -> {
                if (!apps.isInstalled(app)) return Response.error(409, "${app.name} isn't installed")
                return sleepModuleNow(app, r.client)
            }
            "wake" -> {
                if (!apps.isInstalled(app)) return Response.error(409, "${app.name} isn't installed")
                val outcome = wakeSleeping(app, r.client)
                if (!outcome.ok) {
                    return Response.error(502, "${app.name} is sleeping and could not wake (${outcome.reason})")
                }
                return Response.json(modules())
            }
            else -> return Response.error(400, "unknown action $action")
        }
        return Response.ok()
    }

    // --- moving apps between phones ----------------------------------------------------------

    /**
     * An app's data for the phone taking it over (see [ServerService.move]); ?size=1 only
     * measures it. The app must be off, so its database isn't copied mid-write.
     */
    /** Restores one module's data from an archive uploaded from the dashboard. */
    private fun importApp(id: String, r: Request): Response {
        val app = apps.catalog.firstOrNull { it.id == id } ?: return Response.error(404, "no module $id")
        if (!apps.isInstalled(app)) return Response.error(409, "${app.name} isn't installed on this phone")
        val roots = apps.archiveRoots(app, cfg, alpine, library = false)
        val tmp = java.io.File.createTempFile("import", ".bin", ctx.cacheDir)
        val written = try {
            tmp.outputStream().use { if (!r.bodyTo(it)) throw java.io.IOException("upload interrupted") }
            AppArchive.read(roots, tmp.inputStream())
        } finally {
            tmp.delete()
        }
        return Response.json(JSONObject().put("ok", true).put("bytes", written))
    }

    private fun exportApp(id: String, r: Request, peer: Peer?): Response {
        if (peer == null) return Response.error(403, "Only other phones in the cluster can copy an app's data")
        val app = apps.catalog.firstOrNull { it.id == id } ?: return Response.error(404, "no module $id")
        if (!apps.isInstalled(app)) return Response.error(409, "${app.name} isn't installed on ${cluster.name}")
        val library = r.query["library"] == "1"
        val roots = apps.archiveRoots(app, cfg, alpine, library)
        if (r.query["size"] == "1") {
            val lib = roots.firstOrNull { it.name == "library" }
            return Response.json(JSONObject()
                .put("bytes", AppArchive.size(roots.filter { it !== lib }))
                .put("libraryBytes", lib?.let { AppArchive.size(listOf(it)) } ?: 0)
                .put("sharedWith", jsonArray(apps.sharing(app).map { it.name })))
        }
        if (!cfg.isDisabled(app.id) || app.serviceNames.any { daemon(it) != null }) {
            return Response.error(409, "Turn ${app.name} off on ${cluster.name} first")
        }
        return Response(200, ByteArray(0), "application/octet-stream", stream = { AppArchive.write(roots, it) })
    }

    /** Recovery actions that work from the dashboard and MCP even when a module is misbehaving. */
    private fun emergencyRoute(r: Request, seg: List<String>): Response = when {
        r.method == "GET" && seg.isEmpty() -> Response.json(Emergency.status(ctx))
        r.method == "POST" && seg == listOf("safe-mode") ->
            Response.json(JSONObject().put("ok", true).put("disabled", org.json.JSONArray(Emergency.enterSafeMode(ctx))))
        r.method == "POST" && seg == listOf("safe-mode", "exit") ->
            Response.json(JSONObject().put("ok", true).put("enabled", Emergency.exitSafeMode(ctx)))
        r.method == "POST" && seg == listOf("reset-ui") ->
            Response.json(JSONObject().put("ok", Emergency.resetDashboardLayout(paths)))
        r.method == "POST" && seg == listOf("snapshot") ->
            Response.json(JSONObject().put("ok", Backup.snapshotSettings(ctx, paths)))
        r.method == "POST" && seg == listOf("restore-settings") ->
            Response.json(JSONObject().put("ok", Emergency.restoreSettings(ctx)))
        r.method == "POST" && seg == listOf("update-latest") ->
            Updater.installLatest(ctx)?.let { Response.error(409, it) }
                ?: Response.json(JSONObject().put("ok", true).put("queued", true))
        else -> Response.error(404, "unknown emergency action")
    }

    /** Streams one archive: every installed app's data, the Tailscale state, the app prefs and a manifest. */
    private fun backup(r: Request): Response {
        // ?include=settings,modules,media,databases picks what goes in; absent means everything.
        val include = r.query["include"]?.split(',')?.map { it.trim() }?.filter { it in BackupCore.ALL }?.toSet()
            ?.takeIf { it.isNotEmpty() } ?: BackupCore.ALL
        if ("databases" in include) DatabaseDump.before(alpine, apps)
        if ("settings" in include) Backup.writeVaultExport(ctx, paths)
        val roots = Backup.roots(apps, cfg, alpine, paths, include)
        val manifest = Backup.manifest(apps, cfg, include)
        return Response(200, ByteArray(0), "application/octet-stream", stream = { out ->
            try { AppArchive.write(roots, out, manifest) } finally { runCatching { Backup.vaultExportFile(paths).delete() } }
        })
    }

    /** The finished background backup, with a length so the browser can show download progress. */
    private fun backupFile(): Response {
        val f = BackupJob.file(ctx)
        if (!f.isFile) return Response.error(409, "Make a backup first")
        val name = "phone-server-backup.psbackup"
        return Response(
            200, ByteArray(0), "application/octet-stream",
            headers = mapOf("Content-Disposition" to "attachment; filename=\"$name\"", "Cache-Control" to "no-store"),
            stream = { out -> f.inputStream().use { it.copyTo(out) } },
            length = f.length(),
        )
    }

    /** Copies the finished backup to Downloads/PhoneServer so the user can move it anywhere. */
    private fun backupSave(): Response {
        val f = BackupJob.file(ctx)
        if (!f.isFile) return Response.error(409, "Make a backup first")
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        val name = "phone-server-backup-$stamp.psbackup"
        val path = BackupTransfer.toDownloads(ctx, f, name) ?: return Response.error(500, "Couldn't write to Downloads")
        return Response.json(JSONObject().put("ok", true).put("path", path).put("name", name))
    }

    /**
     * Accepts a whole-server backup and restores it in the background: missing modules are
     * installed, data is unpacked, each module's on/off state is applied and the server restarts.
     * Progress is on `GET /api/job`.
     */
    private fun restore(r: Request): Response {
        val tmp = java.io.File.createTempFile("restore", ".psbackup", ctx.cacheDir)
        val complete = tmp.outputStream().buffered(1 shl 16).use { r.bodyTo(it) }
        if (!complete) { tmp.delete(); return Response.error(400, "upload interrupted") }
        var manifestBytes: ByteArray? = null
        val isArchive = try {
            manifestBytes = tmp.inputStream().use { AppArchive.peekManifest(it) }
            true
        } catch (_: Exception) {
            false
        }
        if (!isArchive) { tmp.delete(); return Response.error(400, "This file is not a Phone Server backup") }
        ServerService.restoreBackup(ctx, tmp)
        // Categories this backup did not carry: the dashboard names what to redo
        // (sign in again, re-create module connections) instead of implying a
        // full restore happened.
        val missing = listOf("settings", "modules").filter { it !in BackupCore.selection(manifestBytes) }
        val body = JSONObject().put("ok", true).put("queued", true)
        if (missing.isNotEmpty()) body.put("missing", JSONArray(missing))
        return Response.json(body)
    }

    /**
     * Loads the SQL dumps a restored backup carried (`dbdump/<module>.sql`) back into the database
     * modules. Explicit, not automatic: importing on top of a restored data folder would duplicate
     * rows, so the dashboard offers it as its own step. Waits for the module to be running first.
     */
    private fun importSqlDumps(): Response {
        if (Jobs.running) return Response.error(409, "another job is running")
        val present = apps.installed().filter { DatabaseDumpCore.dumpScript(it.id) != null }
            .filter { java.io.File(java.io.File(paths.home, "dbdump"), "${it.id}.sql").isFile }
        if (present.isEmpty()) return Response.error(409, "This backup carried no SQL dump for an installed database module")
        val ids = jsonArray(present.map { it.id })
        Thread {
            Jobs.begin("Importing database dumps")
            var error: String? = null
            try {
                val deadline = System.currentTimeMillis() + 90_000
                while (System.currentTimeMillis() < deadline && present.any { a ->
                        ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == a.id }?.state != Supervisor.State.RUNNING
                    }) Thread.sleep(1_000)
                for (app in present) {
                    Jobs.step("Importing ${app.name}")
                    val out = StringBuilder()
                    alpine.run(DatabaseDumpCore.restoreScript(app.id) ?: continue, { line ->
                        if (out.length < 8_000) out.append(line).append('\n')
                    })
                    Jobs.line(out.toString().trim().ifEmpty { "${app.name}: imported" })
                }
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally {
                Jobs.finish(error)
            }
        }.apply { isDaemon = true; name = "sql-import" }.start()
        return Response.json(JSONObject().put("ok", true).put("databases", ids))
    }

    /** The update preferences, plus the recommended values so the UI can offer a reset. */
    private fun updatePrefsJson(cfg: Config): JSONObject {
        val p = cfg.updatePrefs
        val r = UpdatePrefsCore.RECOMMENDED
        return JSONObject()
            .put("channel", p.channel)
            .put("checkEveryHours", p.checkEveryHours)
            .put("notify", p.notify)
            .put("autoDownload", p.autoDownload)
            .put("autoInstall", p.autoInstall)
            .put("checkOnStart", p.checkOnStart)
            .put("checkOnWifi", p.checkOnWifi)
            .put("wifiOnly", p.wifiOnly)
            .put("allowMeteredDownload", p.allowMeteredDownload)
            .put("keepApk", p.keepApk)
            .put("sound", p.sound)
            .put("intervals", org.json.JSONArray(UpdatePrefsCore.INTERVALS))
            .put(
                "recommended",
                JSONObject().put("channel", r.channel).put("checkEveryHours", r.checkEveryHours)
                    .put("notify", r.notify).put("autoDownload", r.autoDownload).put("autoInstall", r.autoInstall)
                    .put("checkOnStart", r.checkOnStart).put("checkOnWifi", r.checkOnWifi)
                    .put("wifiOnly", r.wifiOnly).put("allowMeteredDownload", r.allowMeteredDownload)
                    .put("keepApk", r.keepApk).put("sound", r.sound),
            )
    }

    /** Applies a partial update; `{ "reset": true }` restores the recommended values. */
    private fun saveUpdatePrefs(cfg: Config, body: JSONObject) {
        if (body.optBoolean("reset")) {
            cfg.updatePrefs = UpdatePrefsCore.RECOMMENDED
            return
        }
        val cur = cfg.updatePrefs
        cfg.updatePrefs = UpdatePrefsCore.normalize(
            UpdatePrefs(
                channel = body.optString("channel", cur.channel),
                checkEveryHours = body.optInt("checkEveryHours", cur.checkEveryHours),
                notify = body.optBoolean("notify", cur.notify),
                autoDownload = body.optBoolean("autoDownload", cur.autoDownload),
                autoInstall = body.optBoolean("autoInstall", cur.autoInstall),
                checkOnStart = body.optBoolean("checkOnStart", cur.checkOnStart),
                checkOnWifi = body.optBoolean("checkOnWifi", cur.checkOnWifi),
                wifiOnly = body.optBoolean("wifiOnly", cur.wifiOnly),
                allowMeteredDownload = body.optBoolean("allowMeteredDownload", cur.allowMeteredDownload),
                keepApk = body.optBoolean("keepApk", cur.keepApk),
                sound = body.optBoolean("sound", cur.sound),
            ),
        )
    }

    /** Takes over app or deployment [id] from another phone; runs as a job on this phone. */
    private fun startMove(kind: String, id: String, r: Request): Response {
        val body = r.json()
        val from = cluster.state.peer(body.optString("from")) ?: return Response.error(404, "Pick a phone in the cluster to move it from")
        if (Jobs.running) return Response.error(409, "Another job is running on ${cluster.name}; wait for it to finish")
        if (kind == "modules") {
            val app = apps.catalog.firstOrNull { it.id == id } ?: return Response.error(404, "no module $id")
            val arch = Oci.archFor(paths.libDir)
            if (app.arches.isNotEmpty() && arch !in app.arches) return Response.error(409, "${app.name} isn't available for ${cluster.name}'s CPU ($arch)")
        } else {
            if (!Regex("[a-z0-9-]{1,64}").matches(id)) return Response.error(400, "invalid deployment")
            if (deploys.get(id) != null) return Response.error(409, "${cluster.name} already has a deployment called $id")
        }
        ServerService.move(ctx, if (kind == "modules") "app" else "deploy", id, from.id, body.optBoolean("library"), body.optBoolean("removeSource"))
        return Response.ok()
    }

    private fun coreEnabled(id: String) = when (id) {
        "ssh" -> cfg.sshEnabled
        "web" -> cfg.webEnabled
        "tunnel" -> cfg.tunnelToken.isNotEmpty() && !cfg.isDisabled("tunnel")
        "tailscale" -> cfg.tailscaleEnabled
        else -> false
    }

    /** Returns an error response, or null on success. */
    private fun setCoreEnabled(id: String, on: Boolean, r: Request): Response? {
        when (id) {
            "ssh" -> cfg.sshEnabled = on
            "web" -> cfg.webEnabled = on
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

    // --- Tailscale ----------------------------------------------------------------------

    private val tailscale get() = Tailscale(paths, cfg)

    private fun tailscaleJson() = JSONObject()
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

    private fun tailscaleRoute(r: Request, seg: List<String>): Response {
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

    private fun background(block: () -> Unit) = Thread(block, "tailscale-up").apply { isDaemon = true; start() }

    /** Sends a real query through the DoH path (AdGuard Home) so the user can check it works. */
    private fun dohTest(): Response {
        val query = DohCore.query("example.com")
        val answer = Doh.forward(query, Doh.UPSTREAM_PORT)
            ?: return Response.error(502, "AdGuard Home didn't answer on 127.0.0.1:${Doh.UPSTREAM_PORT}")
        val rcode = DohCore.rcode(answer)
        if (rcode != 0) return Response.error(502, "The DNS server answered with error code $rcode")
        return Response.json(JSONObject().put("ok", true).put("bytes", answer.size).put("rcode", rcode).put("path", DohCore.PATH))
    }

    /** Validates and saves Tailscale settings present in [body]; returns an error, or null. */
    private fun saveTailscale(body: JSONObject): Response? {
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

    private fun settings() = JSONObject().put("autostart", cfg.autostart).put("sessionTimeoutHours", cfg.sessionTimeoutHours).put("cameraEnabled", cfg.cameraEnabled).put("wolEnabled", cfg.wolEnabled)
        .put("dashboardPort", cfg.dashboardPort).put("sshPort", cfg.sshPort).put("webPort", cfg.webPort)
        .put("appsDns", cfg.appsDns)
        // Status of the built-in connection services, for the Settings overview. No secrets.
        .put("sshEnabled", cfg.sshEnabled)
        .put("webEnabled", cfg.webEnabled)
        .put("tunnelEnabled", cfg.tunnelToken.isNotEmpty())
        .put("tailscaleEnabled", cfg.tailscaleEnabled)
        .put("mcpEnabled", cfg.mcpEnabled)
        .put("mcpAllowWrite", cfg.mcpAllowWrite)
        .put("clusterName", cluster.name)
        .put("nodeName", cluster.name)
        .put("edition", cfg.editionMode)

    private fun saveSettings(r: Request): Response = synchronized(auth) {
        val body = r.json()
        val password = body.optString("password")
        if (password.isNotEmpty()) {
            val result = auth.password(r.client) { passwordMatches(body.optString("currentPassword")) }
            if (!result.accepted) return authError(result, 403)
            if (password.length !in 12..128 || password.any { it.isISOControl() }) {
                return Response.error(400, "Use 12–128 characters without control characters")
            }
        }
        if (body.has("autostart") && body.opt("autostart") !is Boolean) return Response.error(400, "Invalid startup preference")
        if (body.has("autostart")) {
            cfg.autostart = body.getBoolean("autostart")
            if (cfg.autostart) BootWatchdog.schedule(ctx) else BootWatchdog.cancel(ctx)
        }
        if (body.has("sessionTimeoutHours")) {
            val hours = body.optInt("sessionTimeoutHours", -1)
            if (hours !in 1..720) return Response.error(400, "Session duration must be between 1 hour and 30 days")
            cfg.sessionTimeoutHours = hours
        }
        if (body.has("appsDns")) {
            val dns = DnsConfig.parseCustom(body.optString("appsDns"))
                ?: return Response.error(400, "Enter up to three IP addresses, like 1.1.1.1, 9.9.9.9")
            cfg.appsDns = dns.joinToString(", ")
            Thread({ runCatching { Alpine(ctx, paths).refresh() } }, "dns").start()
        }
        if (body.has("sshPort")) {
            val port = body.optInt("sshPort", -1)
            if (!Config.validPort(port)) return Response.error(400, "Choose a port between 1024 and 65535 that Phone Server doesn't use")
            if (port != cfg.sshPort) {
                if (!portFree(port) || deploys.usesPort(port)) return Response.error(409, "Another app on the phone is already using port $port")
                cfg.sshPort = port
                if (cfg.sshEnabled) ServerService.restart(ctx)
            }
        }
        if (password.isNotEmpty()) {
            synchronized(auth) {
                cfg.dashboardPassword = password
                auth.revokeSessions()
                return newSession(r)
            }
        }
        return Response.ok()
    }

    /** Returns all configuration sections for the MCP get_config tool. */
    private fun allSettings(): JSONObject = JSONObject()
        .put("dashboard", JSONObject()
            .put("autostart", cfg.autostart)
            .put("cameraEnabled", cfg.cameraEnabled)
            .put("wolEnabled", cfg.wolEnabled)
            .put("dashboardPort", cfg.dashboardPort)
            .put("sshPort", cfg.sshPort)
            .put("webPort", cfg.webPort)
            .put("appsDns", cfg.appsDns)
            .put("sshEnabled", cfg.sshEnabled)
            .put("webEnabled", cfg.webEnabled)
            .put("tunnelEnabled", cfg.tunnelToken.isNotEmpty())
            .put("tailscaleEnabled", cfg.tailscaleEnabled)
            .put("mcpEnabled", cfg.mcpEnabled)
            .put("mcpAllowWrite", cfg.mcpAllowWrite)
            .put("clusterName", cluster.name)
            .put("nodeName", cluster.name))
        .put("updates", JSONObject()
            .put("channel", cfg.updatePrefs.channel)
            .put("checkEveryHours", cfg.updatePrefs.checkEveryHours)
            .put("notify", cfg.updatePrefs.notify)
            .put("autoDownload", cfg.updatePrefs.autoDownload)
            .put("autoInstall", cfg.updatePrefs.autoInstall)
            .put("checkOnStart", cfg.updatePrefs.checkOnStart)
            .put("checkOnWifi", cfg.updatePrefs.checkOnWifi)
            .put("wifiOnly", cfg.updatePrefs.wifiOnly)
            .put("allowMeteredDownload", cfg.updatePrefs.allowMeteredDownload)
            .put("keepApk", cfg.updatePrefs.keepApk)
            .put("sound", cfg.updatePrefs.sound))
        .put("network", JSONObject()
            .put("appsDns", cfg.appsDns))
        .put("ha", JSONObject()
            .put("singleActive", cfg.haSingleActive)
            .put("failover", cfg.haFailover)
            .put("failAfter", cfg.haFailAfter))
        .put("modules", JSONObject()
            .put("autoDeploy", false))  // placeholder
        .put("deployments", JSONObject())
        .put("shizuku", JSONObject()
            .put("enabled", ShizukuBridge.ready()))
        .put("backup", JSONObject()
            .put("autoBackup", cfg.backupScheduleEnabled)
            .put("intervalHours", cfg.backupIntervalHours)
            .put("scopePreset", cfg.backupScopePreset)
            .put("peerCopy", cfg.backupPeerCopy)
            .put("lastRunAt", cfg.backupLastRunAt))
            .put("security", JSONObject()
                .put("sessionTimeoutHours", cfg.sessionTimeoutHours))
            .put("notification", JSONObject())
            .put("omniroute", JSONObject()
                .put("baseUrl", "")
                .put("apiKey", ""))
        .put("autoUpdate", JSONObject()
            .put("enabled", false)
            .put("channel", "stable")
            .put("autoInstall", false))

    /** Updates a specific configuration section. Expected body: {section: String, values: JSONObject} */
    private fun saveSection(r: Request): Response = synchronized(auth) {
        val body = r.json()
        val section = body.optString("section").takeIf { it.isNotBlank() } ?: return Response.error(400, "Missing section")
        val values = body.optJSONObject("values") ?: return Response.error(400, "Missing values object")

        return when (section) {
            "dashboard" -> saveDashboardSection(values)
            "updates" -> saveUpdatesSection(values)
            "network" -> saveNetworkSection(values)
            "ha" -> saveHaSection(values)
            "modules" -> saveModulesSection(values)
            "deployments" -> saveDeploymentsSection(values)
            "shizuku" -> saveShizukuSection(values)
            "backup" -> saveBackupSection(values)
            "security" -> saveSecuritySection(r, values)
            "notification" -> saveNotificationSection(values)
            "omniroute" -> saveOmnirouteSection(values)
            "autoUpdate" -> saveAutoUpdateSection(values)
            "custom" -> saveCustomSection(values)
            else -> Response.error(400, "Unknown section: $section")
        }
    }

    private fun saveDashboardSection(values: JSONObject): Response = synchronized(auth) {
        if (values.has("autostart")) {
            val autostart = values.getBoolean("autostart")
            cfg.autostart = autostart
            if (autostart) BootWatchdog.schedule(ctx) else BootWatchdog.cancel(ctx)
        }
        if (values.has("sshPort")) {
            val port = values.optInt("sshPort", -1)
            if (!Config.validPort(port)) return Response.error(400, "Choose a port between 1024 and 65535 that Phone Server doesn't use")
            if (port != cfg.sshPort) {
                if (!portFree(port) || deploys.usesPort(port)) return Response.error(409, "Another app on the phone is already using port $port")
                cfg.sshPort = port
                if (cfg.sshEnabled) ServerService.restart(ctx)
            }
        }
        if (values.has("appsDns")) {
            val dns = DnsConfig.parseCustom(values.optString("appsDns"))
                ?: return Response.error(400, "Enter up to three IP addresses, like 1.1.1.1, 9.9.9.9")
            cfg.appsDns = dns.joinToString(", ")
            Thread({ runCatching { Alpine(ctx, paths).refresh() } }, "dns").start()
        }
        Response.ok()
    }

    private fun saveUpdatesSection(values: JSONObject): Response = synchronized(auth) {
        cfg.updatePrefs = cfg.updatePrefs.copy(
            channel = values.optString("channel", cfg.updatePrefs.channel),
            checkEveryHours = values.optInt("checkEveryHours", cfg.updatePrefs.checkEveryHours),
            notify = values.optBoolean("notify", cfg.updatePrefs.notify),
            autoDownload = values.optBoolean("autoDownload", cfg.updatePrefs.autoDownload),
            autoInstall = values.optBoolean("autoInstall", cfg.updatePrefs.autoInstall),
            checkOnStart = values.optBoolean("checkOnStart", cfg.updatePrefs.checkOnStart),
            checkOnWifi = values.optBoolean("checkOnWifi", cfg.updatePrefs.checkOnWifi),
            wifiOnly = values.optBoolean("wifiOnly", cfg.updatePrefs.wifiOnly),
            allowMeteredDownload = values.optBoolean("allowMeteredDownload", cfg.updatePrefs.allowMeteredDownload),
            keepApk = values.optBoolean("keepApk", cfg.updatePrefs.keepApk),
            sound = values.optBoolean("sound", cfg.updatePrefs.sound)
        )
        Response.ok()
    }

    private fun saveNetworkSection(values: JSONObject): Response = synchronized(auth) {
        if (values.has("appsDns")) {
            val dns = DnsConfig.parseCustom(values.optString("appsDns"))
                ?: return Response.error(400, "Enter up to three IP addresses, like 1.1.1.1, 9.9.9.9")
            cfg.appsDns = dns.joinToString(", ")
            Thread({ runCatching { Alpine(ctx, paths).refresh() } }, "dns").start()
        }
        Response.ok()
    }

    private fun saveHaSection(values: JSONObject): Response = synchronized(auth) {
        if (values.has("singleActive")) cfg.haSingleActive = values.getBoolean("singleActive")
        if (values.has("failover")) cfg.haFailover = values.optString("failover")
        if (values.has("failAfter")) cfg.haFailAfter = values.getInt("failAfter")
        Response.ok()
    }

    private fun saveModulesSection(values: JSONObject): Response = synchronized(auth) {
        // placeholder
        Response.ok()
    }

    private fun saveDeploymentsSection(values: JSONObject): Response = synchronized(auth) {
        // placeholder
        Response.ok()
    }

    private fun saveShizukuSection(values: JSONObject): Response = synchronized(auth) {
        if (values.has("enabled")) {
            val enabled = values.getBoolean("enabled")
            // Shizuku is managed separately
        }
        Response.ok()
    }

    private fun saveBackupSection(values: JSONObject): Response = synchronized(auth) {
        // Scheduled backups (BackupScheduleCore): the hourly scheduler check in
        // ServerService picks these up; retention is the fixed GFS plan (7d/4w/3m).
        if (values.has("autoBackup")) cfg.backupScheduleEnabled = values.optBoolean("autoBackup")
        if (values.has("intervalHours")) {
            val hours = values.optInt("intervalHours", -1)
            if (hours !in 1..8760) return Response.error(400, "Backup interval must be 1–8760 hours")
            cfg.backupIntervalHours = hours
        }
        if (values.has("scopePreset")) {
            val preset = values.optString("scopePreset")
            if (preset !in BackupScheduleCore.PRESETS) return Response.error(400, "Unknown backup scope preset")
            cfg.backupScopePreset = preset
        }
        if (values.has("peerCopy")) cfg.backupPeerCopy = values.optBoolean("peerCopy")
        Response.ok()
    }

    private fun saveSecuritySection(r: Request, values: JSONObject): Response = synchronized(auth) {
        if (values.has("password")) {
            val password = values.getString("password")
            if (password.isNotEmpty()) {
                if (password.length !in 12..128 || password.any { it.isISOControl() }) {
                    return Response.error(400, "Use 12–128 characters without control characters")
                }
                val result = auth.password(r.client) { passwordMatches(values.optString("currentPassword")) }
                if (!result.accepted) return authError(result, 403)
                cfg.dashboardPassword = password
                auth.revokeSessions()
                return newSession(r)
            }
        }
        if (values.has("sessionTimeoutHours")) {
            cfg.sessionTimeoutHours = values.optInt("sessionTimeoutHours", cfg.sessionTimeoutHours)
        }
        Response.ok()
    }

    private fun saveNotificationSection(values: JSONObject): Response = synchronized(auth) {
        // placeholder
        Response.ok()
    }

    private fun saveOmnirouteSection(values: JSONObject): Response = synchronized(auth) {
        if (values.has("baseUrl")) {
            // placeholder
        }
        if (values.has("apiKey")) {
            // placeholder
        }
        Response.ok()
    }

    private fun saveAutoUpdateSection(values: JSONObject): Response = synchronized(auth) {
        if (values.has("enabled")) {
            // placeholder
        }
        if (values.has("channel")) {
            // placeholder
        }
        if (values.has("autoInstall")) {
            // placeholder
        }
        Response.ok()
    }

    private fun saveCustomSection(values: JSONObject): Response = synchronized(auth) {
        // placeholder
        Response.ok()
    }

    private fun portFree(port: Int) = try {
        java.net.ServerSocket(port).close()
        true
    } catch (_: java.io.IOException) {
        false
    }

    /** Sends an HA choice to every paired phone without blocking the dashboard request. */
    private fun broadcastHa(body: JSONObject) {
        val peers = cluster.state.peers()
        if (peers.isEmpty()) return
        Thread({
            for (p in peers) runCatching { cluster.peerJson(p, "POST", "/api/ha", body) }
        }, "ha-sync").apply { isDaemon = true }.start()
    }

    private fun cameraPermission() =
        ctx.checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun microphonePermission() =
        ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun cameraRoute(r: Request, seg: List<String>): Response {
        if (!cfg.cameraEnabled) return Response.error(409, "Enable the IPCam module first")
        val service = CameraService.instance
        val dir = CameraService.directory(ctx)
        if (r.method == "GET" && seg.isEmpty()) {
            val state = service?.request("status")?.let {
                if (it.status == 200) JSONObject(String(it.body)) else null
            } ?: JSONObject().put("armed", false)
            state.put("cameraPermission", cameraPermission())
            state.put("microphonePermission", microphonePermission())
            if (service == null) state.put("reason", if (!cameraPermission())
                "Camera permission is missing. Allow Camera for Phone Server in Android Settings → Apps → Phone Server → Permissions."
            else "IPCam is on but the camera service is not armed. Turn IPCam off and on, or open Phone Server on the phone.")
            state.put("cameras", jsonArray(CameraService.cameras(ctx)))
            val preferences = CameraPreferences(ctx)
            state.put("storage", JSONObject().put("quotaMb", preferences.quotaMb)
                .put("usedBytes", CaptureStore(dir) { preferences.quotaMb * 1024L * 1024 }.used())
                .put("freeBytes", dir.usableSpace))
            state.put("files", jsonArray(dir.listFiles().orEmpty()
                .filter { it.isFile && it.extension in setOf("jpg", "mp4", "wav") }
                .sortedByDescending { it.name }.take(100).map {
                    JSONObject().put("name", it.name).put("bytes", it.length())
                }))
            return Response.json(state)
        }
        if (r.method == "GET" && seg == listOf("audio")) {
            return service?.let { Response.json(it.audio(r.query["after"]?.toLongOrNull() ?: 0)) }
                ?: Response.error(409, "Enable IPCam access in the phone app")
        }
        if (r.method == "GET" && seg.size == 2 && seg[0] == "files") {
            val name = seg[1]
            if (!Regex("[0-9]+-[0-9a-f-]+\\.(jpg|mp4|wav)").matches(name)) return Response.error(404, "No such capture")
            val file = java.io.File(dir, name)
            if (!file.isFile) return Response.error(404, "No such capture")
            return files.download(r, file)
        }
        if (r.method == "DELETE" && seg.size == 2 && seg[0] == "files") {
            val name = seg[1]
            if (!Regex("[0-9]+-[0-9a-f-]+\\.(jpg|mp4|wav)").matches(name)) return Response.error(404, "No such capture")
            val file = java.io.File(dir, name)
            if (!file.isFile) return Response.error(404, "No such capture")
            if (file.delete()) {
                Jobs.line("Deleted camera capture $name")
                return Response.json(JSONObject().put("deleted", name))
            }
            return Response.error(500, "Could not delete $name")
        }
        if (r.method == "GET" && seg == listOf("live", "frame")) {
            val live = service ?: return Response.error(409, "Enable IPCam access in the phone app")
            val (seq, jpeg) = live.nextFrame(r.query["after"]?.toLongOrNull() ?: -1) ?: return Response(204, byteArrayOf())
            return Response(200, jpeg, "image/jpeg", mapOf("X-Frame" to seq.toString(), "Cache-Control" to "no-store"))
        }
        if (r.method == "POST" && seg == listOf("settings") && service == null) {
            return try {
                val body = r.json()
                val id = body.getString("id")
                require(id in ctx.getSystemService(android.hardware.camera2.CameraManager::class.java).cameraIdList) { "Unknown camera" }
                CameraPreferences(ctx).save(id, body)
                Response.json(JSONObject().put("saved", true))
            } catch (e: Exception) { Response.error(400, e.message ?: "Invalid camera settings") }
        }
        if (r.method == "POST" && seg == listOf("storage") && service == null) {
            return try {
                val preferences = CameraPreferences(ctx)
                val quota = r.json().getInt("quotaMb")
                require(quota in 128..102400) { "Storage must be between 128 and 102400 MB" }
                val store = CaptureStore(dir) { preferences.quotaMb * 1024L * 1024 }
                check(store.activeBytes() <= quota * 1024L * 1024) { "Incomplete captures occupy more than the requested quota" }
                preferences.quotaMb = quota
                check(store.reserve(0)) { "Could not free enough capture storage" }
                Response.json(JSONObject().put("saved", true))
            } catch (e: Exception) { Response.error(400, e.message ?: "Invalid storage settings") }
        }
        if (r.method == "POST" && seg.joinToString("/") in setOf("photo", "record", "stop", "torch", "live/start", "live/stop", "microphone/start", "microphone/stop", "announce", "settings", "storage", "monitor/start", "monitor/stop")) {
            return service?.request(seg.joinToString("/"), r.json())
                ?: Response.error(409, "Enable IPCam camera and microphone access in the phone app first")
        }
        return Response.error(404, "No such IPCam endpoint")
    }

    private fun vaultRoute(r: Request, seg: List<String>): Response = when {
        r.method == "GET" && seg.isEmpty() -> Response.json(JSONObject().put("entries", JSONArray(vault.entries())))
        r.method == "GET" && seg == listOf("count") -> Response.json(JSONObject().put("count", vault.count))
        r.method == "POST" && seg == listOf("entries") -> {
            val body = r.json()
            val id = body.optString("id").takeIf { it.isNotBlank() } ?: return Response.error(400, "Missing id")
            val module = body.optString("module")
            val label = body.optString("label")
            val username = body.optString("username")
            val password = body.optString("password").takeIf { it.isNotBlank() } ?: return Response.error(400, "Missing password")
            vault.set(id, module, label, username, password)
            Response.json(JSONObject().put("saved", true))
        }
        r.method == "DELETE" && seg.size == 1 && seg[0] == "entries" -> {
            val body = r.json()
            val id = body.optString("id").takeIf { it.isNotBlank() } ?: return Response.error(400, "Missing id")
            vault.delete(id)
            Response.json(JSONObject().put("deleted", true))
        }
        r.method == "POST" && seg == listOf("reveal") -> {
            val body = r.json()
            val id = body.optString("id").takeIf { it.isNotBlank() } ?: return Response.error(400, "Missing id")
            val password = vault.reveal(id) ?: return Response.error(404, "Entry not found")
            Response.json(JSONObject().put("password", password))
        }
        else -> Response.error(404, "No such vault endpoint")
    }

    private fun createDeploy(r: Request): Response {
        val d = try {
            deploys.create(r.json())
        } catch (e: IllegalArgumentException) {
            return Response.error(400, e.message ?: "invalid deployment")
        }
        // An uploaded project deploys once its archive arrives.
        if (d.source == "git") ServerService.deploy(ctx, d.id)
        // The hook secrets are shown this once; only the token's hash is kept.
        return Response.json(d.toJson(null).put("token", deploys.issueToken(d.id)).put("webhookSecret", d.webhookSecret))
    }

    private fun deployAction(id: String, action: String): Response {
        deploys.get(id) ?: return Response.error(404, "no deployment $id")
        when (action) {
            "redeploy" -> ServerService.deploy(ctx, id)
            "restart" -> return restart(Deploys.serviceName(id))
            else -> return Response.error(400, "unknown action $action")
        }
        return Response.ok()
    }

    private fun deleteDeploy(id: String): Response {
        deploys.get(id) ?: return Response.error(404, "no deployment $id")
        ServerService.undeploy(ctx, id)
        return Response.ok()
    }

    private class Core(val id: String, val name: String, val description: String, val port: Int, val service: String)
    /**
     * A 3s-freeze value cache mirroring the modulesCache pattern (volatile value +
     * timestamp, double-checked under one lock so concurrent callers build once),
     * with an injectable clock so the window edges are JVM-testable without Android
     * (the Cluster.attemptsToStart precedent). Kept nested in Dashboard, not a *Core
     * file, because only Dashboard's aggregate builders use it. A builder exception
     * propagates and caches nothing, so the next call retries the build.
     */
    class AggregateCache<T>(
        private val windowMs: Long,
        private val clock: () -> Long = { System.currentTimeMillis() },
    ) {
        @Volatile private var value: T? = null
        @Volatile private var builtAt = 0L
        private val lock = Any()

        fun getOrBuild(builder: () -> T): T {
            value?.let { if (clock() - builtAt in 0 until windowMs) return it }
            synchronized(lock) {
                val now = clock()
                value?.let { if (now - builtAt in 0 until windowMs) return it }
                val built = builder()
                value = built
                builtAt = now
                return built
            }
        }

        fun invalidate() {
            synchronized(lock) {
                value = null
                builtAt = 0L
            }
        }
    }


    companion object {
        @Volatile private var phoneInstance: Dashboard? = null

        /** Issue a normal session only after our own HTTP listener has started. */
        fun sessionForPhone(): String? {
            val live = phoneInstance ?: return null
            return synchronized(live.auth) {
                if (phoneInstance !== live) null else {
                    val ttlMs = live.cfg.sessionTimeoutHours * 3600_000L
                    val token = live.auth.newSession(ttlMs)
                    "$COOKIE=$token; Max-Age=${ttlMs.coerceIn(1L, AuthSecurity.MAX_SESSION_MS) / 1000}; Path=/; HttpOnly; SameSite=Strict"
                }
            }
        }

        /** The private, non-exported phone settings screen is already trusted. */
        fun changePasswordFromPhone(ctx: Context, password: String) {
            require(PhoneSettings.validPassword(password)) { "Use 12–128 characters without control characters" }
            val live = phoneInstance
            if (live != null) synchronized(live.auth) {
                live.cfg.dashboardPassword = password
                live.auth.revokeSessions()
            } else {
                val config = Config(ctx)
                config.dashboardPassword = password
                AuthSecurity(config.dashboardAuth, persist = { config.dashboardAuth = it }).revokeSessions()
            }
        }

        /** Cluster rollout: version poll interval and the per-member wait bound (see [clusterUpdateRollout]). */
        private const val ROLLOUT_POLL_MS = 10_000L
        private const val ROLLOUT_MEMBER_TIMEOUT_MS = 10 * 60_000L

        /** Freeze window for the status/overview aggregate caches (see cachedStatusBytes). */
        const val AGGREGATE_CACHE_WINDOW_MS = 3_000L

        /** Hibernation evaluator cadence: one idle pass per minute is plenty at a 5-minute minimum threshold. */
        private const val HIBERNATION_EVAL_MS = 60_000L

        /** Wake-gate poll interval while waiting for a sleeping daemon to reach RUNNING. */
        private const val HIBERNATION_WAKE_POLL_MS = 100L


        /** Weak validator for jsonWithEtag: quoted SHA-256 hex of the exact body bytes. */
        internal fun etagFor(body: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(body)
            val hex = StringBuilder(digest.size * 2)
            for (b in digest) {
                val v = b.toInt() and 0xff
                hex.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0xf])
            }
            return "W/\"" + hex + "\""
        }

        /** RFC 9110 If-None-Match weak comparison: comma list, `*`, optional W/ prefixes. */
        internal fun etagMatches(ifNoneMatch: String?, etag: String): Boolean {
            val current = normalizeEtag(etag) ?: return false
            return ifNoneMatch?.split(',')?.any { candidate ->
                val c = normalizeEtag(candidate)
                c == "*" || c == current
            } == true
        }

        private fun normalizeEtag(v: String): String? {
            var s = v.trim()
            if (s.startsWith("W/") || s.startsWith("w/")) s = s.substring(2).trim()
            return s.ifEmpty { null }
        }

        private const val COOKIE = "ps_session"
        /** Sessions set before 1.0.34; accepted so a dashboard tab is not logged out by the rename. */
        private const val LEGACY_COOKIE = "phoneserver_session"
        private val VENDOR = setOf("xterm.js", "xterm.css", "addon-fit.js", "JetBrainsMono-Regular.woff2")

        private val SECURITY_HEADERS = mapOf(
            "Content-Security-Policy" to "default-src 'self'; img-src 'self' blob:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; object-src 'none'; frame-src http: https:; base-uri 'none'; frame-ancestors 'none'; form-action 'self'",
            "X-Frame-Options" to "DENY",
            "Referrer-Policy" to "no-referrer",
        )

        private val CORE = listOf(
            Core("ssh", "SSH & SFTP", "Shell and file transfer, public-key login only.", Config.DEFAULT_SSH_PORT, "sshd"),
            Core("web", "Web hosting", "Caddy web server for ~/www and deployed sites.", 8080, "caddy"),
            Core("tunnel", "Cloudflare Tunnel", "Publishes services on the internet, no port forwarding.", 0, "cloudflared"),
            Core("tailscale", "Tailscale", "Private access from your own devices, anywhere. No VPN slot or root needed.", 0, "tailscaled"),
        )
    }
    /**
     * AdGuard Home filtering health check and monitoring.
     * GET /api/adguard/status -> filtering status, TLS ports and live DNS verification
     * POST /api/adguard/repair -> runs config repair + AdGuard restart if needed
     * GET /api/adguard/verify -> DNS-based filtering verification (queries doubleclick.net)
     */
    private fun adguardHandle(r: Request, seg: List<String>): Response = when {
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
