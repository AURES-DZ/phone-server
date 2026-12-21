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
internal fun Dashboard.permissionsTour(): JSONObject {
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

internal fun Dashboard.diagnosticsJson(): JSONObject {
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

internal fun Dashboard.dashboardDiagnosticsRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        r.method == "GET" && seg == listOf("diagnostics") -> Response.json(diagnosticsJson())
        r.method == "GET" && seg == listOf("telemetry", "fingerprints") ->
            Response.json(JSONObject().put("fingerprints", TelemetryService.summariesJson(ctx, r.query["status"])))
        r.method == "GET" && seg.size == 3 && seg[0] == "telemetry" && seg[1] == "fingerprint" ->
            TelemetryService.detailJson(ctx, seg[2])?.let { Response.json(it) } ?: Response.error(404, "unknown fingerprint")
        else -> null
    }
}
