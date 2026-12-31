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
internal fun Dashboard.hibStat(id: String) = hibStats.getOrPut(id) { HibStats() }

internal fun Dashboard.recordHibActivity(serviceName: String, atMs: Long = System.currentTimeMillis()) {
    hibLastActivity[serviceName] = atMs
}

internal fun Dashboard.recordHibActivityForApp(app: AppDef, atMs: Long = System.currentTimeMillis()) {
    app.serviceNames.forEach { recordHibActivity(it, atMs) }
}

internal fun Dashboard.seedHibActivity(d: Supervisor.Daemon, nowMs: Long) {
    if (d.state == Supervisor.State.RUNNING && hibObservedRunning.add(d.spec.name)) {
        hibLastActivity.putIfAbsent(d.spec.name, nowMs)
    } else if (d.state != Supervisor.State.RUNNING) {
        hibObservedRunning.remove(d.spec.name)
    }
}

internal fun Dashboard.hibElement(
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

internal fun Dashboard.hibernationJsonFor(app: AppDef): JSONObject? {
    val ds = app.serviceNames.mapNotNull { daemon(it) }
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

internal fun Dashboard.startHibernationEvaluator() {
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

internal fun Dashboard.stopHibernationEvaluator() {
    hibEvaluatorRunning = false
    hibEvaluatorThread?.interrupt()
    hibEvaluatorThread = null
}

internal fun Dashboard.evaluateHibernationOnce() {
    val now = System.currentTimeMillis()
    val blockers = IdlePolicyCore.Blockers(jobRunning = Jobs.running || BackupJob.running)
    for (app in apps.catalog) {
        if (!apps.isInstalled(app) || cfg.isDisabled(app.id)) continue
        val ds = app.serviceNames.mapNotNull { daemon(it) }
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

internal fun Dashboard.sleepApp(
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

internal fun Dashboard.gatewayWake(appId: String): ModuleWakeGateway.WakeResult {
    val app = apps.catalog.firstOrNull { it.id == appId }
        ?: return ModuleWakeGateway.WakeResult(false, "unknown-module", 0L)
    val outcome = wakeSleeping(app, "gateway")
    return ModuleWakeGateway.WakeResult(outcome.ok, outcome.reason, outcome.latencyMs)
}

internal fun Dashboard.registerWakeGateway(app: AppDef): Boolean {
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

internal fun Dashboard.sleepModuleNow(app: AppDef, client: String): Response {
    val ds = app.serviceNames.mapNotNull { daemon(it) }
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

internal fun Dashboard.hibWakeBlockers(): IdlePolicyCore.Blockers {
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

internal fun Dashboard.wakeSleeping(app: AppDef, client: String): WakeOutcome {
    val sleepingDs = app.serviceNames.mapNotNull { daemon(it) }.filter { it.sleeping }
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

internal fun Dashboard.wakeSleepingNow(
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

internal fun Dashboard.hibernationJson(): JSONObject {
    val elements = apps.catalog.filter { apps.isInstalled(it) }.map { app ->
        val ds = app.serviceNames.mapNotNull { daemon(it) }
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

internal fun Dashboard.saveHibernation(r: Request): Response {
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

internal fun Dashboard.logs(name: String): Response {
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

internal fun Dashboard.servicesProtectionJson() = JSONObject()
    .put("services", jsonArray(cfg.protectedServices.sorted()))
    .put("required", cfg.protectedServices.isNotEmpty())

internal fun Dashboard.saveServicesProtection(r: Request): Response {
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

internal fun Dashboard.notifyPoliciesJson(): JSONObject {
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

internal fun Dashboard.notifyPolicyServices(configured: Set<String>): List<Pair<String, String>> {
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

internal fun Dashboard.saveNotifyPolicies(r: Request): Response {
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

internal fun Dashboard.protectedServiceAction(r: Request, name: String, action: String, run: (String) -> Response): Response {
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

internal fun Dashboard.restart(name: String): Response {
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

internal fun Dashboard.startService(name: String): Response {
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

internal fun Dashboard.republishNames() {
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

internal fun Dashboard.stopService(name: String): Response {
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

internal fun Dashboard.checkModuleUpdates(): Response {
    if (Jobs.running) return Response.error(409, "another install is running")
    AppUpdates.maybeCheckAsync(ctx, force = true)
    return Response.json(modules())
}

internal fun Dashboard.updateAllModules(r: Request): Response {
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

internal fun Dashboard.openSpec(app: AppDef): ModuleOpenCore.Open? {
    val yaml = app.open?.config?.let { rel ->
        java.io.File(alpine.root, rel.trimStart('/'))
    }?.takeIf { it.isFile }?.readText()
    return ModuleOpenCore.effective(app.open, yaml)
}

internal fun Dashboard.moduleConnection(id: String): Response {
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

internal fun Dashboard.dbTest(id: String, r: Request): Response {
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

internal fun Dashboard.moduleOpen(id: String, r: Request): Response {
    val app = apps.catalog.firstOrNull { it.id == id && apps.isInstalled(it) }
        ?: return Response.error(404, "That module isn't installed")
    // Wake-on-first-request gate: this Open redirect is the one dashboard-visible
    // choke point for a module's own HTTP surface (basic-auth modules are opened
    // through here; plain modules are reached on their own port, which no
    // dashboard code can gate — see the hibernation report). A sleeping module
    // wakes single-flight first; failure is a named 502, never a hang. Dashboard,
    // status, settings and health paths never come through here.
    if (app.serviceNames.mapNotNull { daemon(it) }.any { it.sleeping }) {
        val outcome = wakeSleeping(app, r.client)
        if (!outcome.ok) {
            return Response.error(502, "${app.name} is sleeping and could not wake (${outcome.reason})")
        }
    }
    recordHibActivityForApp(app)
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

internal fun Dashboard.requestHost(r: Request): String {
    val raw = r.headers["host"]?.trim().orEmpty()
    if (raw.isEmpty()) return "127.0.0.1"
    val parsed = runCatching { java.net.URI("http://$raw").host }.getOrNull()
    return parsed?.trim('[', ']')?.takeIf { it.isNotEmpty() }
        ?: raw.substringBefore(':').trim('[', ']').ifEmpty { "127.0.0.1" }
}

/** REQ-20261223-089: Immich ML opt-in status from real installed apps + persisted switch. */
internal fun Dashboard.immichMlJson(): JSONObject {
    val mlDef = apps.catalog.firstOrNull { it.id == ImmichMlCore.ML_APP_ID }
    val mlInstalled = mlDef != null && apps.isInstalled(mlDef)
    val immichDef = apps.catalog.firstOrNull { it.id == ImmichMlCore.APP_ID }
    val immichInstalled = immichDef != null && apps.isInstalled(immichDef)
    val enabled = cfg.immichMlEnabled
    val d = ImmichMlCore.decide(enabled, mlInstalled, immichInstalled)
    val env = JSONObject()
    d.env.forEach { (k, v) -> env.put(k, v) }
    return JSONObject().put("enabled", enabled).put("effective", d.effective)
        .put("mlInstalled", mlInstalled).put("immichInstalled", immichInstalled)
        .put("blocked", d.blocked).put("reason", d.reason).put("port", ImmichMlCore.ML_PORT)
        .put("env", env)
}

/** Toggle Immich ML (default OFF): refuses without the immich-ml companion, audits and restarts Immich. */
internal fun Dashboard.immichMlSet(r: Request): Response {
    val body = runCatching { r.json() }.getOrNull() ?: return Response.error(400, "Expected a JSON object")
    val on = body.optBoolean("enabled", false)
    if (on) {
        val mlDef = apps.catalog.firstOrNull { it.id == ImmichMlCore.ML_APP_ID }
        if (mlDef == null || !apps.isInstalled(mlDef)) {
            return Response.error(409, "Install the Immich ML companion first (immich-ml)")
        }
    }
    cfg.immichMlEnabled = on
    mcp.auditEvent(r.client, "dashboard", "immich.ml.set", JSONObject().put("enabled", on))
    val immichDef = apps.catalog.firstOrNull { it.id == ImmichMlCore.APP_ID }
    if (ServerService.running && immichDef != null && apps.isInstalled(immichDef)) ServerService.restart(ctx)
    return Response.json(immichMlJson())
}

internal fun Dashboard.moduleAction(id: String, action: String, r: Request): Response {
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

internal fun Dashboard.importApp(id: String, r: Request): Response {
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

internal fun Dashboard.exportApp(id: String, r: Request, peer: Peer?): Response {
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

internal fun Dashboard.backup(r: Request): Response {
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

internal fun Dashboard.backupFile(): Response {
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

internal fun Dashboard.backupSave(): Response {
    val f = BackupJob.file(ctx)
    if (!f.isFile) return Response.error(409, "Make a backup first")
    val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
    val name = "phone-server-backup-$stamp.psbackup"
    val path = BackupTransfer.toDownloads(ctx, f, name) ?: return Response.error(500, "Couldn't write to Downloads")
    return Response.json(JSONObject().put("ok", true).put("path", path).put("name", name))
}

internal fun Dashboard.restore(r: Request): Response {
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

internal fun Dashboard.importSqlDumps(): Response {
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

internal fun Dashboard.startMove(kind: String, id: String, r: Request): Response {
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

internal fun Dashboard.createDeploy(r: Request): Response {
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

internal fun Dashboard.deployAction(id: String, action: String): Response {
    val d = deploys.get(id) ?: return Response.error(404, "no deployment $id")
    val name = Deploys.serviceName(id)
    when (action) {
        "redeploy" -> {
            // A redeploy brings a deployment back even if the owner stopped it before.
            cfg.servicesStopped = cfg.servicesStopped - name
            ServerService.deploy(ctx, id)
        }
        "stop" -> {
            val dm = daemon(name)
            if (dm == null && name !in cfg.servicesStopped) return Response.error(409, "${d.name} is not running")
            // Stays stopped across a server restart, like a stopped module service.
            cfg.servicesStopped = cfg.servicesStopped + name
            dm?.stopNow()
        }
        "start", "restart" -> {
            if (deploys.spec(d, alpine) == null) return Response.error(409, "${d.name} hasn't been deployed yet")
            cfg.servicesStopped = cfg.servicesStopped - name
            val dm = daemon(name)
            if (dm != null) {
                // A stopped daemon has no live loop: startNow is the only way back; restart() is for a running one.
                if (action == "start" || dm.state == Supervisor.State.STOPPED) dm.startNow() else dm.restart()
                recordHibActivity(name)
            } else {
                // Not in this supervisor's list (stopped before a restart): rebuild it from the saved config.
                ServerService.restart(ctx)
            }
        }
        else -> return Response.error(400, "unknown action $action")
    }
    return Response.ok()
}

internal fun Dashboard.deleteDeploy(id: String): Response {
    deploys.get(id) ?: return Response.error(404, "no deployment $id")
    ServerService.undeploy(ctx, id)
    return Response.ok()
}

internal fun Dashboard.dashboardModulesRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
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
        r.method == "POST" && seg == listOf("backup", "restore") -> restore(r)
        r.method == "POST" && seg == listOf("backup", "sql-import") -> importSqlDumps()
        r.method == "GET" && seg == listOf("modules", "immich", "ml") -> Response.json(immichMlJson())
        r.method == "POST" && seg == listOf("modules", "immich", "ml") -> immichMlSet(r)
        r.method == "GET" && seg.size == 3 && seg[0] == "modules" && seg[2] == "connection" -> moduleConnection(seg[1])
        r.method == "POST" && seg.size == 3 && seg[0] == "modules" && seg[2] == "db-test" -> dbTest(seg[1], r)
        // A top-level link: 302 to the module's real URL, with Basic credentials in the URL when
        // the catalog declares them (IR-001). A plain <a> works in every browser.
        r.method == "GET" && seg.size == 3 && seg[0] == "modules" && seg[2] == "open" -> moduleOpen(seg[1], r)
        r.method == "POST" && seg.size == 3 && seg[0] in setOf("modules", "deploys") && seg[2] == "move" -> startMove(seg[0], seg[1], r)
        seg[0] == "deploys" && seg.size >= 3 && seg[2] in DeployApi.ACTIONS -> deployApi.handle(r, seg[1], seg[2], seg.drop(3), peer)
        r.method == "GET" && seg.size == 3 && seg[0] == "deploys" && seg[2] == "config" -> {
            // The full config includes secrets (env, repo token): only for a phone taking it over.
            if (peer == null) return Response.error(403, "Only other phones in the cluster can read this")
            deploys.get(seg[1])?.let { Response.json(it.toStored()) } ?: Response.error(404, "no deployment ${seg[1]}")
        }
        r.method == "POST" && seg.size == 3 && seg[0] == "modules" -> moduleAction(seg[1], seg[2], r)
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
            mcp.auditEvent(r.client, "dashboard", "server.restart", JSONObject(), null)
            ServerService.restart(ctx)
            Response.ok()
        }
        r.method == "POST" && seg == listOf("deploys") -> createDeploy(r)
        r.method == "POST" && seg.size == 3 && seg[0] == "deploys" -> deployAction(seg[1], seg[2])
        r.method == "DELETE" && seg.size == 2 && seg[0] == "deploys" -> deleteDeploy(seg[1])
        else -> null
    }
}

/** Per-element savings counters for this session (wakes/latency/saved minutes). */
internal class HibStats {
    @Volatile var savedMinutes = 0L
    @Volatile var wakes = 0
    @Volatile var lastLatencyMs = 0L
}

internal data class WakeOutcome(val ok: Boolean, val reason: String, val latencyMs: Long)
