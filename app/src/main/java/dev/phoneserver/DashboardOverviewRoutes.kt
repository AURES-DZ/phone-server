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
internal fun Dashboard.status(): JSONObject {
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
        .put("telephonyCallState", CallState.current())
        .put("node", JSONObject().put("id", cluster.state.id).put("name", cluster.name))
}

internal fun Dashboard.moduleSummary(): JSONObject {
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

internal fun Dashboard.prometheusMetrics(): Response {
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

internal fun Dashboard.servicesJson(): JSONArray {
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

internal fun Dashboard.deploysJson() = jsonArray(deploys.all().map { it.toJson(daemon(it.service), deploys.state(it, alpine)) })

internal fun Dashboard.daemon(name: String) = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == name }

internal fun Dashboard.serviceJson(o: JSONObject, name: String): JSONObject {
    val d = daemon(name) ?: return o.put("state", "stopped").put("daemonPresent", false)
    return o.put("state", d.wireState).put("restarts", d.restarts).put("daemonPresent", true)
}

internal fun Dashboard.appState(o: JSONObject, a: AppDef): JSONObject {
    // Not-installed is its own state (the catalog UI offers Install, never
    // Start/Stop) — never conflated with an installed app whose daemon is
    // merely absent right now.
    if (!o.optBoolean("installed", true)) return o.put("state", "not-installed")
    val ds = a.serviceNames.map { daemon(it) }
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

internal fun Dashboard.invalidateAggregates() {
    statusCache.invalidate()
    overviewCache.invalidate()
    synchronized(modulesLock) {
        modulesCache = null
        modulesCacheAt = 0L
    }
}

internal fun Dashboard.cachedStatusBytes(): ByteArray =
    statusCache.getOrBuild { status().toString().toByteArray(Charsets.UTF_8) }

internal fun Dashboard.cachedOverviewBytes(): ByteArray = overviewCache.getOrBuild {
    JSONObject()
        .put("status", status()).put("modules", modules()).put("deploys", deploysJson()).put("services", servicesJson())
        .toString().toByteArray(Charsets.UTF_8)
}

internal fun Dashboard.modules(): JSONObject {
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

internal fun Dashboard.buildModules(): JSONObject {
    val core = jsonArray(CORE.map { m ->
        serviceJson(
            JSONObject()
                .put("id", m.id)
                .put("name", m.name)
                .put("description", m.description)
                .put("port", when (m.id) {
                    "ssh" -> cfg.sshPort
                    "filetransfer" -> if (cfg.fileTransferFtpEnabled || cfg.fileTransferFtpPlainEnabled) cfg.fileTransferFtpPort else cfg.fileTransferWebdavPort
                    "nginx-proxy" -> cfg.nginxProxyPort
                    else -> m.port
                })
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
        a.serviceNames.mapNotNull { daemon(it) }.lastOrNull()?.let { d ->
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

internal fun Dashboard.sortedModules(arr: JSONArray): JSONArray {
    val list = (0 until arr.length()).map { arr.getJSONObject(it) }
    return jsonArray(StateOrderCore.sort(
        list,
        state = { it.optString("state") },
        name = { it.optString("name") },
        installed = { it.optBoolean("installed", true) },
        enabled = { it.optBoolean("enabled", true) },
    ))
}

internal fun Dashboard.job() = JSONObject()
    .put("title", Jobs.title ?: JSONObject.NULL)
    .put("running", Jobs.running)
    .put("error", Jobs.error ?: JSONObject.NULL)
    .put("log", jsonArray(Jobs.log.tail(200)))

internal fun Dashboard.dashboardOverviewRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        r.method == "GET" && seg == listOf("status") -> bytesWithEtag(r, cachedStatusBytes())
        r.method == "GET" && seg == listOf("metrics") -> prometheusMetrics()
        // Everything the overview shows, in one request instead of four.
        r.method == "GET" && seg == listOf("overview") -> bytesWithEtag(r, cachedOverviewBytes())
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
        r.method == "GET" && seg == listOf("job") -> Response.json(job())
        r.method == "GET" && seg == listOf("services") -> Response.json(servicesJson())
        r.method == "GET" && seg == listOf("deploys") -> Response.json(deploysJson())
        else -> null
    }
}
