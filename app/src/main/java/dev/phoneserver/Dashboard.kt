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
class Dashboard(internal val ctx: Context) {
    internal val cfg = Config(ctx)
    internal val paths = Paths(ctx)
    internal val apps = Apps(ctx, paths)
    internal val deploys = Deploys(ctx, paths)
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
    internal val deployApi by lazy { DeployApi(ctx, paths) }
    internal val alpine = Alpine(ctx, paths)
    internal val files = FileBrowser(ctx, paths)
    internal val ssh by lazy { SshAdmin(paths, alpine) }
    internal val auth = AuthSecurity(cfg.dashboardAuth, persist = { cfg.dashboardAuth = it })
    // Room for live views and downloads forwarded to other phones, which hold a thread each.
    internal val http = Http(cfg.dashboardPort, threads = 32, handler = ::handle)
    // The initializer starts the cluster listener (with the boot path's IOException logged,
    // not thrown, so a first touch from a route thread cannot fail differently); start()
    // touches it only when this phone is actually clustered (state file present or HA apps
    // configured), which is also what sets Cluster.instance for ServerService's HA duties.
    internal val clusterLazy = lazy {
        Cluster(ctx) { r, peer -> route(r, peer) }.also { c ->
            try {
                c.start()
            } catch (e: java.io.IOException) {
                Jobs.line("cluster port could not open: ${e.message}")
            }
        }
    }
    internal val cluster by clusterLazy
    internal val network = NetworkTools(ctx, paths)
    // Ai.start() no-ops while AI is disabled, so build+start in the initializer keeps every
    // first touch (buildModules' enabled/running read, /api/ai, the routines/MCP
    // constructors, the enable action) behaving as the old eager start() did.
    internal val aiLazy = lazy { Ai(ctx).also { it.start() } }
    internal val ai by aiLazy
    // No auto-start here: buildModules reads solver.running on every poll while the solver
    // is disabled, and that must not open its listener; start() and the enable action do.
    internal val solverLazy = lazy { Solver(ctx, cfg) }
    internal val solver by solverLazy
    internal val wol by lazy { WakeOnLan(ctx, cfg) }
    internal val mail by lazy { Mail(cfg, apps, alpine) }
    internal val repeater = WifiRepeater.get(ctx)
    // The initializer starts the routines clock. start() touches it only when AI is enabled
    // (the clock's own gate in Routines.tick); the AI enable action restarts the server, so
    // a runtime enable still gets its clock from the next boot's touch.
    internal val routinesLazy = lazy { Routines(ctx, ai).also { it.start() } }
    internal val routines by routinesLazy
    internal val notify = Notify(ctx)
    internal val alerts = Alerts(ctx, notify)
    internal val databasesLazy = lazy { Databases(paths, files, apps, deploys, alpine) }
    internal val databases by databasesLazy
    internal val mcpLazy = lazy { Mcp(ctx, cfg, files, ai) { route(it) } }
    internal val mcp by mcpLazy
    /** OAuth 2.1 protected-resource discovery + token endpoints (public, no dashboard session). */
    internal val oauth by lazy { McpOAuthRoutes(ctx, cfg) }
    internal val firewall: Firewall = Firewall(ctx, { domains.apply() }) { client, presetId, ruleCount ->
        mcp.auditEvent(client, "dashboard", "firewall.preset_apply",
            JSONObject().put("preset", presetId).put("rules", ruleCount))
    }
    // Plain construction: the boot-time Caddy apply stays in start() behind the same
    // configured files Domains.start() itself checks, and firewall preset saves reach
    // apply() through the lambda above whenever they happen.
    internal val domainsLazy = lazy { Domains(ctx, paths, deploys, apps) { firewall.rules } }
    internal val domains by domainsLazy
    // The initializer starts the 5-minute timer; start() touches it only when ddns.json
    // exists (entries configured — the tick's own gate). POST /api/ddns is the first touch
    // that creates the file, so the timer starts with the first entry either way.
    internal val ddnsLazy = lazy { Ddns(ctx).also { it.start() } }
    internal val ddns by ddnsLazy
    internal val uiPrefs by lazy {
        UiPrefs(java.io.File(paths.root, "ui-prefs.json")) { text ->
            // Dashboard prefs are canonical: mirror the resolved look into Config.appearance
            // so the native side follows without waiting for the next MobileUi.look().
            runCatching {
                val mirror = AppearanceCore.syncMirror(text, cfg.appearance, false, cfg.dynamicColor)
                if (mirror.mirrorChanged && mirror.look.source == "dashboard") cfg.appearance = mirror.configAppearance
            }
        }
    }
    internal val directShare = DirectShare(lanNetworks = ::shareNetworks)
    internal val vault by lazy { CredentialVault(ctx) }
    internal val voiceGatewayLazy = lazy { VoiceGateway(ctx).also { it.start() } }
    internal val voiceGateway by voiceGatewayLazy
    internal val voiceTelegramLazy = lazy { VoiceTelegram(ctx, voiceGateway).also { it.start() } }
    internal val voiceTelegram by voiceTelegramLazy
    internal val sharesApi by lazy { SharesApi(ctx, cluster, { r -> apiBase(r) }, { r -> authorized(r) }) }
    internal val notificationInbox by lazy { NotificationInbox(ctx) }
    // DNS-over-HTTPS bound to loopback only: Tailscale Serve is the only way in, with its
    // .ts.net certificate terminating TLS in front of it.
    internal val doh = Http(Doh.PORT, threads = 4, bindAddress = java.net.InetAddress.getLoopbackAddress(), handler = Doh::route)
    internal var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile internal var lastInterfaceRebindMs = 0L
    internal val rolloutLock = Any()
    @Volatile internal var clusterRolloutRunning = false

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
        if (aiOn) voiceGatewayLazy.value
        if (aiOn) voiceTelegramLazy.value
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
        if (voiceTelegramLazy.isInitialized()) voiceTelegram.stop()
        if (voiceGatewayLazy.isInitialized()) voiceGateway.stop()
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
    internal fun watchInterfaces() {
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
    internal fun rebindHttpSoon() {
        val now = System.currentTimeMillis()
        if (now - lastInterfaceRebindMs < 5_000) return
        lastInterfaceRebindMs = now
        Thread({
            runCatching { http.rebind() }
            runCatching { cluster.rebindHttp() }
        }, "http-rebind").apply { isDaemon = true; start() }
    }

    internal fun shareNetworks(): List<Cidr> = runCatching {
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

    internal fun handle(r: Request): Response {
        // Any non-GET entering over HTTP may write state this phone's status/overview
        // aggregates describe (including the branches below that bypass route(): login,
        // cluster, the nodes proxy, shares/desktop/mcp/hooks), so drop the 3s aggregate
        // cache first. route() repeats this for in-process calls that never reach handle().
        if (r.method != "GET") invalidateAggregates()
        // Loopback (the phone itself) is never blocked; see FirewallCore.allows.
        if (!firewall.allows(r)) return Response.error(403, "This address is blocked by the dashboard firewall")
        // REQ-20261223-087: note knocks from outside loopback/LAN/CGNAT (alerts are deduped
        // and cooled down in Alerts; allowed sources never reach the inbox).
        runCatching { alerts.fileConnection(r.remote, cfg.dashboardPort) }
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
        if (r.method == "GET" && r.path == "/tokens.css") {
            val css = ctx.assets.open("tokens.css").use { it.readBytes() }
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
        // OAuth 2.1 protected-resource discovery and token endpoints: public, no dashboard session,
        // and reachable on the public path (Tailscale Funnel). Everything else needs a session below.
        if (r.path.startsWith("/.well-known/") || r.path == "/authorize" || r.path == "/token") return oauth.handle(r)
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

    /** Third-party files (xterm.js), gzipped once; the page asks for them with a version, so cache them long. */
    internal val vendorCache = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    /**
     * Bundled guide screenshots and module logos change only with the app, so each gets a
     * persistent content-hash ETag (cached per asset: the bytes are immutable inside one
     * APK, so the hash never needs recomputing) next to the day-long max-age. A matching
     * If-None-Match answers 304 without re-reading the asset. This route stays ahead of
     * the authorized() gate in handle(), exactly as before (like page()/vendor()): the
     * assets are public app content, so a 304 here leaks nothing a 200 would not.
     */
    internal val pngEtagCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    internal val pageRaw by lazy { ctx.assets.open("dashboard.html").use { it.readBytes() } }
    internal val sharePage by lazy { ctx.assets.open("shares.html").use { it.readBytes() } }
    internal val shareScript by lazy { ctx.assets.open("shares.js").use { it.readBytes() } }
    internal val i18nScript by lazy { ctx.assets.open("dashboard-i18n.js").use { it.readBytes() } }

    /** Gzipped once like [pageGzip], so repeat requests serve the identical cached bytes. */
    internal val i18nGzip by lazy {
        java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { it.write(i18nScript) } }.toByteArray()
    }
    internal val pageGzip by lazy {
        java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { it.write(pageRaw) } }.toByteArray()
    }

    /** The API itself; [peer] is set when another phone in the cluster sent the request. */

    internal fun route(r: Request, peer: Peer? = null): Response {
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
        dashboardAuthRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardFilesRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardAiRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardDelegateRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardNotifyRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardPhotoRecRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardRagRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardClusterRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardNetworkRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardFileTransferRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardNginxProxyRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardOverviewRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardDiagnosticsRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardModulesRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardUpdatesRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardSettingsRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardCallsMessagesRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardPrinterRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardSystemRoutes(r, seg, peer, phoneControl)?.let { return it }
        dashboardSmoothRoutes(r, seg, peer, phoneControl)?.let { return it }
        return Response.error(404, "no such endpoint")
    }

    // --- auth ---------------------------------------------------------------------------

    // --- views --------------------------------------------------------------------------

    /** Aggregate state of an app's processes: the least healthy one wins. */

    // --- Module hibernation (ROADMAP "Module hibernation: idle sleep with
    // wake-on-first-request") ---------------------------------------------------------
    // Policy lives in IdlePolicyCore; this block is the shell: last-activity tracking, a
    // periodic evaluator that sleeps idle opted-in elements, and the single-flight
    // wake-on-first-request gate. Sleeping is a Supervisor.Daemon substate surfaced as
    // the wire state "sleeping" — never STOPPED, which stays explicit-stop-only.

    /** Last dashboard-visible activity per daemon spec name (epoch ms). */
    internal val hibLastActivity = java.util.concurrent.ConcurrentHashMap<String, Long>()
    internal val hibStats = java.util.concurrent.ConcurrentHashMap<String, HibStats>()

    /** Daemons the evaluator has already seeded a baseline for while running. */
    internal val hibObservedRunning = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Single-flight wake futures per app id: concurrent first requests join one wake. */
    internal val hibWakeInFlight = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CompletableFuture<WakeOutcome>>()
    internal val hibWakeFailures = java.util.concurrent.ConcurrentHashMap<String, Int>()
    internal val hibWakeRetryAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    @Volatile internal var hibEvaluatorRunning = false
    internal var hibEvaluatorThread: Thread? = null

    /**
     * `PUT /api/hibernation {enabled?, elements: {id: {on, thresholdMs, pinned}}}`:
     * every id is validated against the catalog and every threshold normalized by the
     * core before anything is persisted; the change is audit-logged.
     */

    // /api/status and /api/overview are polled every few seconds (often several overlapping
    // polls: overview page, dock strip, cluster peers). status() rebuilds Device and
    // package info per call, so the assembled bytes are frozen for the same 3s window as
    // modules() below (like Metrics). The cache is this phone process's own: a write on
    // another phone reaches this phone, when it matters, as a request through route()/
    // handle() here, which clears it — no cross-phone invalidation is needed or attempted.
    internal val statusCache = AggregateCache<ByteArray>(AGGREGATE_CACHE_WINDOW_MS)
    internal val overviewCache = AggregateCache<ByteArray>(AGGREGATE_CACHE_WINDOW_MS)

    /** Drop every aggregate freeze (status, overview and the modules JSONObject below). */

    // /api/modules is polled every few seconds by overview, modules, dock strip and HA
    // renders; building it scans the catalog, version files and daemon logs. A 3s cache
    // (like Metrics) collapses those overlapping polls without hiding state changes.
    @Volatile internal var modulesCache: JSONObject? = null
    @Volatile internal var modulesCacheAt = 0L
    internal val modulesLock = Any()

    /** Running first, then starting, failing, stopped and never-installed (StateOrderCore). */

    // --- actions ------------------------------------------------------------------------

    /** The host the dashboard was reached on, without its port (IPv6 brackets stripped). */

    // --- moving apps between phones ----------------------------------------------------------

    /** Returns an error response, or null on success. */

    // --- Tailscale ----------------------------------------------------------------------

    internal val tailscale get() = Tailscale(paths, cfg)

    /**
     * A 3s-freeze value cache mirroring the modulesCache pattern (volatile value +
     * timestamp, double-checked under one lock so concurrent callers build once),
     * with an injectable clock so the window edges are JVM-testable without Android
     * (the Cluster.attemptsToStart precedent). Kept nested in Dashboard, not a *Core
     * file, because only Dashboard's aggregate builders use it. A builder exception
     * propagates and caches nothing, so the next call retries the build.
     */
    class AggregateCache<T>(
        internal val windowMs: Long,
        internal val clock: () -> Long = { System.currentTimeMillis() },
    ) {
        @Volatile internal var value: T? = null
        @Volatile internal var builtAt = 0L
        internal val lock = Any()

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
        @Volatile internal var phoneInstance: Dashboard? = null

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

        /** The internal, non-exported phone settings screen is already trusted. */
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

        /** Freeze window for the status/overview aggregate caches (see cachedStatusBytes). */
        const val AGGREGATE_CACHE_WINDOW_MS = 3_000L

    }
}
