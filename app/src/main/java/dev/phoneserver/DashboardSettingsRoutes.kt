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
internal fun Dashboard.settings() = JSONObject().put("autostart", cfg.autostart).put("sessionTimeoutHours", cfg.sessionTimeoutHours).put("cameraEnabled", cfg.cameraEnabled).put("wolEnabled", cfg.wolEnabled)
    .put("dashboardPort", cfg.dashboardPort).put("sshPort", cfg.sshPort).put("webPort", cfg.webPort)
    .put("appsDns", cfg.appsDns)
    .put("sensitiveApproval", cfg.sensitiveApproval)
    .put("connAlertsEnabled", cfg.connAlertsEnabled)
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
    .put("timedStop", TimedStop.status(ctx))

internal fun Dashboard.saveSettings(r: Request): Response = synchronized(auth) {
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
    if (body.has("connAlertsEnabled")) {
        if (body.opt("connAlertsEnabled") !is Boolean) return Response.error(400, "Invalid connection-alerts preference")
        cfg.connAlertsEnabled = body.getBoolean("connAlertsEnabled")
    }
    if (body.has("sensitiveApproval")) {
        val mode = body.optString("sensitiveApproval").trim().lowercase()
        if (mode != ApprovalCore.ASK && mode != ApprovalCore.APPROVED) return Response.error(400, "sensitiveApproval must be ask or approved")
        cfg.sensitiveApproval = mode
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
    if (body.has("timedStop")) {
        val ts = body.optJSONObject("timedStop") ?: return Response.error(400, "Invalid timed-stop settings")
        val r = applyTimedStop(ts, body.optBoolean("confirm", false))
        if (r.status != 200) return r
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

internal fun Dashboard.allSettings(): JSONObject = JSONObject()
    .put("dashboard", JSONObject()
        .put("autostart", cfg.autostart)
        .put("cameraEnabled", cfg.cameraEnabled)
        .put("wolEnabled", cfg.wolEnabled)
        .put("dashboardPort", cfg.dashboardPort)
        .put("sshPort", cfg.sshPort)
        .put("webPort", cfg.webPort)
        .put("appsDns", cfg.appsDns)
        .put("sensitiveApproval", cfg.sensitiveApproval)
    .put("connAlertsEnabled", cfg.connAlertsEnabled)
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
    .put("timedStop", TimedStop.status(ctx))

internal fun Dashboard.saveSection(r: Request): Response = synchronized(auth) {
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
        "timedStop" -> applyTimedStop(values, body.optBoolean("confirm", false))
        "custom" -> saveCustomSection(values)
        else -> Response.error(400, "Unknown section: $section")
    }
}

internal fun Dashboard.saveDashboardSection(values: JSONObject): Response = synchronized(auth) {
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

internal fun Dashboard.saveUpdatesSection(values: JSONObject): Response = synchronized(auth) {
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

internal fun Dashboard.saveNetworkSection(values: JSONObject): Response = synchronized(auth) {
    if (values.has("appsDns")) {
        val dns = DnsConfig.parseCustom(values.optString("appsDns"))
            ?: return Response.error(400, "Enter up to three IP addresses, like 1.1.1.1, 9.9.9.9")
        cfg.appsDns = dns.joinToString(", ")
        Thread({ runCatching { Alpine(ctx, paths).refresh() } }, "dns").start()
    }
    Response.ok()
}

internal fun Dashboard.saveHaSection(values: JSONObject): Response = synchronized(auth) {
    if (values.has("singleActive")) cfg.haSingleActive = values.getBoolean("singleActive")
    if (values.has("failover")) cfg.haFailover = values.optString("failover")
    if (values.has("failAfter")) cfg.haFailAfter = values.getInt("failAfter")
    Response.ok()
}

internal fun Dashboard.saveModulesSection(values: JSONObject): Response = synchronized(auth) {
    // placeholder
    Response.ok()
}

internal fun Dashboard.saveDeploymentsSection(values: JSONObject): Response = synchronized(auth) {
    // placeholder
    Response.ok()
}

internal fun Dashboard.saveShizukuSection(values: JSONObject): Response = synchronized(auth) {
    if (values.has("enabled")) {
        val enabled = values.getBoolean("enabled")
        // Shizuku is managed separately
    }
    Response.ok()
}

internal fun Dashboard.saveBackupSection(values: JSONObject): Response = synchronized(auth) {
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

/**
 * Real persisted timed-stop section (REQ-20261223-120), replacing the missing/placeholder
 * wiring: validates with [TimedStopCore.build], requires explicit `confirm: true` to enable,
 * persists Config prefs, arms/cancels the single [TimedStop] executor and audits the change.
 */
internal fun Dashboard.applyTimedStop(values: JSONObject, confirm: Boolean): Response {
    if (values.has("enabled") && values.opt("enabled") !is Boolean) return Response.error(400, "Invalid timed-stop switch")
    val enabled = values.optBoolean("enabled", cfg.timedStopEnabled)
    if (!enabled) {
        cfg.timedStopEnabled = false
        cfg.timedStopAtMs = 0L
        cfg.timedStopResumeAtMs = 0L
        cfg.timedStopLastAction = "cancelled"
        TimedStop.cancel(ctx)
        runCatching { mcp.auditEvent("dashboard", "settings", "server.timed_stop.set", JSONObject().put("enabled", false)) }
        return Response.ok()
    }
    if (!confirm) return Response.error(400, "Confirm to enable timed stop")
    val mode = values.optString("mode", cfg.timedStopMode)
    val time = values.optString("time", cfg.timedStopTime)
    val resume = values.optInt("resumeMinutes", cfg.timedStopResumeMinutes)
    val countdown = values.optInt("countdownMinutes", 0)
    val stopAt = values.optLong("stopAt", 0L)
    val plan = try {
        TimedStopCore.build(mode, time, stopAt, countdown, resume, System.currentTimeMillis(), java.time.ZoneId.systemDefault())
    } catch (e: IllegalArgumentException) {
        return Response.error(400, e.message ?: "Invalid timed-stop plan")
    }
    cfg.timedStopMode = plan.mode
    if (plan.time.isNotEmpty()) cfg.timedStopTime = plan.time
    cfg.timedStopAtMs = plan.stopAtMs
    cfg.timedStopResumeMinutes = plan.resumeMinutes
    cfg.timedStopEnabled = true
    cfg.timedStopResumeAtMs = 0L
    cfg.timedStopLastAction = "armed"
    TimedStop.cancel(ctx)
    TimedStop.arm(ctx)
    runCatching {
        mcp.auditEvent("dashboard", "settings", "server.timed_stop.set",
            JSONObject().put("enabled", true).put("mode", plan.mode)
                .put("stopAt", plan.stopAtMs).put("resumeMinutes", plan.resumeMinutes))
    }
    return Response.ok()
}

internal fun Dashboard.saveSecuritySection(r: Request, values: JSONObject): Response = synchronized(auth) {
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

internal fun Dashboard.saveNotificationSection(values: JSONObject): Response = synchronized(auth) {
    // placeholder
    Response.ok()
}

internal fun Dashboard.saveOmnirouteSection(values: JSONObject): Response = synchronized(auth) {
    if (values.has("baseUrl")) {
        // placeholder
    }
    if (values.has("apiKey")) {
        // placeholder
    }
    Response.ok()
}

internal fun Dashboard.saveAutoUpdateSection(values: JSONObject): Response = synchronized(auth) {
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

internal fun Dashboard.saveCustomSection(values: JSONObject): Response = synchronized(auth) {
    // placeholder
    Response.ok()
}

internal fun Dashboard.dashboardSettingsRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        r.method == "GET" && seg == listOf("settings") -> jsonWithEtag(r, settings())
        r.method == "POST" && seg == listOf("settings") -> saveSettings(r)
        r.method == "GET" && seg == listOf("settings", "all") -> jsonWithEtag(r, allSettings())
        r.method == "POST" && seg == listOf("settings", "section") -> saveSection(r)
        else -> null
    }
}
