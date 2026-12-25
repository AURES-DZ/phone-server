package dev.phoneserver

import android.content.Context
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

// DASH-R2 structural split: moved verbatim from Dashboard.kt; behavior unchanged.
// The volume route accepts a named stream ("music") or the legacy integer stream.
private fun volumeStreamOf(body: JSONObject): Int? {
    val named = VolumeCore.stream(body.optString("stream"))
    return named ?: if (body.has("stream") && body.opt("stream") is Number) body.optInt("stream") else null
}

internal fun Dashboard.dashboardCallsMessagesRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        r.method == "GET" && seg == listOf("phone", "shell") -> Response.json(JSONObject()
            .put("via", phoneControl.shellVia()).put("root", Root.available).put("shizuku", ShizukuBridge.ready()))
        r.method == "POST" && seg == listOf("phone", "shell") -> {
            val (ok, out) = phoneControl.shell(r.json().optString("command"))
            if (ok) Response.json(JSONObject().put("ok", true).put("output", out)) else Response.error(409, out)
        }
        r.method == "GET" && seg == listOf("power") -> Response.json(Power.status(ctx))
        r.method == "POST" && seg == listOf("power", "apply") -> Response.json(Power.apply(ctx, r.json().optString("profile")))
        r.method == "POST" && seg == listOf("power", "burn-in") -> Response.json(Power.setBurnIn(ctx, r.json()))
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
        r.method == "GET" && seg == listOf("phone", "guardian") -> {
            // RG-P1: one honest projection of every recovery layer on this phone.
            val sup = ServerService.supervisor
            val daemons = JSONArray()
            var runningCount = 0
            var backoffCount = 0
            for (d in sup?.daemons.orEmpty()) {
                if (d.wireState == "running") runningCount++
                if (d.state == Supervisor.State.BACKOFF) backoffCount++
                daemons.put(JSONObject().put("name", d.spec.name).put("state", d.wireState)
                    .put("restarts", d.restarts).put("sleeping", d.sleeping))
            }
            Response.json(JSONObject().put("ok", true)
                .put("server", JSONObject().put("running", ServerService.running)
                    .put("autostart", cfg.autostart)
                    .put("version", runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: JSONObject.NULL))
                .put("supervisor", JSONObject().put("daemons", daemons)
                    .put("running", runningCount).put("backoff", backoffCount)
                    .put("present", sup != null))
                .put("wakeListener", WakeListenerService.statusJson(ctx))
                .put("wakeAfterForceStop", false)
                .put("bootWatchdog", JSONObject().put("autostart", cfg.autostart)
                    .put("jobArmed", BootWatchdog.jobArmed(ctx))
                    .put("intervalMinutes", BootCore.WATCHDOG_MINUTES)))
        }
        r.method == "GET" && seg == listOf("wake-listener") ->
            Response.json(WakeListenerService.statusJson(ctx), headers = mapOf("Cache-Control" to "no-store"))
        r.method == "POST" && seg == listOf("wake-listener") -> {
            val on = r.json().optBoolean("enabled", true)
            mcp.auditEvent(r.client, "dashboard", "wake_listener.set", JSONObject().put("enabled", on))
            WakeListenerService.setEnabled(ctx, on)
            Response.json(WakeListenerService.statusJson(ctx))
        }
        r.method == "POST" && seg == listOf("wake", "send") -> {
            val body = r.json()
            val peerId = body.optString("peerId")
            val prefer = body.optString("prefer").trim().ifEmpty { null }
            val result = WakeClient.send(ctx, peerId, prefer)
            val ok = result.optBoolean("ok")
            mcp.auditEvent(r.client, "dashboard", "wake.send",
                JSONObject().put("peerId", peerId.take(16)).put("ok", ok)
                    .put("path", result.optString("path")).put("verified", result.optBoolean("verified"))
                    .put("delivered", result.optBoolean("delivered")),
                if (ok || result.optBoolean("delivered")) null else result.optString("reason"))
            Response.json(result)
        }
        // Per-phone wake settings (REQ-20261222-003): Wi-Fi MAC for Wake-on-LAN and number for
        // the signed SMS wake, validated by WakePathsCore before saving and keyed by peer id.
        r.method == "GET" && seg == listOf("wake", "targets") -> {
            val report = WakeTargets(ctx).report(cluster)
            Response.json(JSONObject()
                .put("targets", report)
                .put("order", JSONArray(WakePathsCore.ORDER)),
                headers = mapOf("Cache-Control" to "no-store"))
        }
        r.method == "POST" && seg == listOf("wake", "targets") -> {
            val body = r.json()
            val peerId = body.optString("peerId").trim()
            val saved = WakeTargets(ctx).save(peerId, body)
            saved.fold(
                onSuccess = { target ->
                    mcp.auditEvent(r.client, "dashboard", "wake.targets.set",
                        JSONObject().put("peerId", peerId.take(16))
                            .put("hasMac", target.optString("mac").isNotEmpty())
                            .put("hasPhone", target.optString("phone").isNotEmpty()))
                    Response.json(JSONObject().put("ok", true).put("target", target))
                },
                onFailure = { e ->
                    Response.error(400, e.message ?: "Could not save the wake settings")
                },
            )
        }
        r.method == "DELETE" && seg == listOf("wake", "targets") -> {
            val peerId = r.query["peerId"].orEmpty().trim().ifEmpty {
                runCatching { r.json().optString("peerId") }.getOrDefault("")
            }
            if (!Peer.ID.matches(peerId)) return Response.error(400, "Unknown phone")
            WakeTargets(ctx).remove(peerId)
            mcp.auditEvent(r.client, "dashboard", "wake.targets.remove",
                JSONObject().put("peerId", peerId.take(16)))
            Response.json(JSONObject().put("ok", true))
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
            PhoneAudit.append(ctx, JSONObject().put("kind", "telephony.placement")
                .put("enabled", on).put("actor", r.client))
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
        r.method == "POST" && seg == listOf("phone", "messages", "read") -> {
            val b = r.json()
            Response.json(PhoneTelephony(ctx).setSmsRead(r.client, b.optLong("id"), b.optBoolean("read", true)))
        }
        r.method == "POST" && seg == listOf("phone", "messages", "delete") -> {
            val b = r.json()
            Response.json(PhoneTelephony(ctx).deleteSms(r.client, b.optLong("id"), b.optString("target"), b.optString("address")))
        }
        r.method == "GET" && seg == listOf("phone", "comms", "retention") ->
            Response.json(JSONObject().put("ok", true).put("retention", retentionJson(ctx)))
        r.method == "POST" && seg == listOf("phone", "comms", "retention") -> {
            try {
                val saved = NotificationInbox.saveRetention(ctx, r.json())
                mcp.auditEvent(r.client, "dashboard", "comms.retention.set", saved, null)
                Response.json(JSONObject().put("ok", true).put("retention", saved))
            } catch (e: IllegalArgumentException) {
                Response.error(400, e.message ?: "Invalid retention settings")
            }
        }
        r.method == "POST" && seg == listOf("phone", "messages", "default-app") -> {
            val out = PhoneTelephony(ctx).requestDefaultSmsApp()
            mcp.auditEvent(r.client, "dashboard", "sms.default_app", JSONObject().put("ok", out.optBoolean("ok")))
            Response.json(out)
        }
        r.method == "GET" && seg == listOf("phone", "comms") -> {
            // MSC-R1 P2a: one normalized read over this phone's real providers.
            val q = r.query["q"]?.trim()?.lowercase().orEmpty()
            val kindFilter = r.query["kind"]?.trim()?.lowercase().orEmpty()
            val dirFilter = r.query["direction"]?.trim()?.lowercase().orEmpty()
            val limit = (r.query["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 200)
            val offset = (r.query["offset"]?.toIntOrNull() ?: 0).coerceAtLeast(0)
            val merged = CommsCore.merge(localCommsItems(r.client, q))
                .filter { kindFilter.isEmpty() || it.kind.wire == kindFilter }
                .filter { dirFilter.isEmpty() || it.direction == dirFilter }
            val page = merged.drop(offset).take(limit)
            Response.json(JSONObject().put("ok", true)
                .put("items", CommsCore.listJson(page))
                .put("total", merged.size).put("hasMore", merged.size > offset + page.size)
                .put("counts", CommsCore.counts(merged))
                .put("callState", CallState.current())
                .put("retention", retentionJson(ctx))
                .put("deviceId", cluster.state.id).put("deviceName", cluster.name))
        }
        r.method == "GET" && seg == listOf("phone", "comms", "cluster") -> {
            // MSC-R1 P2b: this phone plus every peer's own comms, merged by CommsCore.
            // A peer that does not answer is listed as offline with its error - never hidden.
            val q = r.query["q"]?.trim()?.lowercase().orEmpty()
            val kindFilter = r.query["kind"]?.trim()?.lowercase().orEmpty()
            val dirFilter = r.query["direction"]?.trim()?.lowercase().orEmpty()
            val limit = (r.query["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 200)
            val offset = (r.query["offset"]?.toIntOrNull() ?: 0).coerceAtLeast(0)
            val items = localCommsItems(r.client, q).toMutableList()
            val devices = JSONArray().put(JSONObject().put("id", cluster.state.id).put("name", cluster.name).put("online", true).put("callState", CallState.current()))
            val now = System.currentTimeMillis()
            for (p in cluster.state.peers()) {
                try {
                    val age = if (p.lastSeen > 0) now - p.lastSeen else Long.MAX_VALUE / 2
                    val state = CommsCore.stateFor(true, age)
                    val (peerItems, peerCall) = cluster.peerComms(p)
                    for (item in peerItems) items += CommsCore.withState(item, state)
                    devices.put(JSONObject().put("id", p.id).put("name", p.name).put("online", true).put("callState", peerCall))
                } catch (e: Exception) {
                    devices.put(JSONObject().put("id", p.id).put("name", p.name).put("online", false)
                        .put("error", e.message ?: e.javaClass.simpleName))
                }
            }
            val merged = CommsCore.merge(items)
                .filter { kindFilter.isEmpty() || it.kind.wire == kindFilter }
                .filter { dirFilter.isEmpty() || it.direction == dirFilter }
                .filter { q.isEmpty() || it.title.lowercase().contains(q) || it.address.lowercase().contains(q) || it.body.lowercase().contains(q) || it.appOrContact.lowercase().contains(q) }
            val page = merged.drop(offset).take(limit)
            Response.json(JSONObject().put("ok", true)
                .put("items", CommsCore.listJson(page))
                .put("total", merged.size).put("hasMore", merged.size > offset + page.size)
                .put("counts", CommsCore.counts(merged))
                .put("retention", retentionJson(ctx))
                .put("devices", devices))
        }
        r.method == "POST" && seg == listOf("phone", "calllog", "delete") -> {
            val b = r.json()
            Response.json(PhoneTelephony(ctx).deleteCallLog(r.client, b.optLong("id")))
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
        r.method == "GET" && seg == listOf("phone", "permissions") -> {
            val features = r.query["features"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            Response.json(JSONObject()
                .put("usageAccess", phoneControl.hasUsageAccess())
                .put("notificationAccess", phoneControl.hasNotificationAccess())
                .put("shizuku", ShizukuBridge.status(ctx))
                .put("deviceAdmin", PhoneAdmin.status(ctx))
                .put("cameraMic", phoneControl.getCameraMicStatus())
                .put("overlay", phoneControl.hasOverlayPermission())
                .put("exactAlarm", phoneControl.hasExactAlarmPermission())
                .put("batteryExemption", phoneControl.isIgnoringBatteryOptimizations())
                .put("center", PermissionCenter.snapshot(ctx, features))
                .put("oemScreens", PermissionCenter.oemScreens(ctx))
                .put("tour", permissionsTour()))
        }
        r.method == "POST" && seg == listOf("phone", "permissions", "request") -> {
            val body = r.json()
            val names = body.optJSONArray("names")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotEmpty) } }
                ?: body.optString("name").takeIf { it.isNotEmpty() }?.let { listOf(it) } ?: emptyList()
            if (names.isNotEmpty()) {
                val runtime = names.filter { PermissionCenter.isRuntime(it) }
                val openedRuntime = if (runtime.isNotEmpty()) PermissionCenter.requestRuntime(ctx, runtime) else false
                val settings = names.filter { it !in runtime }.map { PermissionCenter.openSettings(ctx, it) }
                val opened = openedRuntime || settings.any { it.optBoolean("opened") }
                // The request is audited by name; whether it was granted is only ever the next real check.
                mcp.auditEvent(r.client, "dashboard", "permission.request",
                    JSONObject().put("names", JSONArray(names)), if (opened) null else "not opened")
                Response.json(JSONObject().put("ok", opened).put("opened", opened)
                    .put("message", if (opened) "Opened the system screen; check again after granting" else "Could not open the system screen")
                    .put("runtime", JSONArray(runtime)).put("settings", JSONArray(settings)))
            } else {
                val message = when (body.optString("type")) {
                    "usageAccess" -> if (phoneControl.requestUsageAccess()) "Opened usage access settings" else "Failed"
                    "notificationAccess" -> if (phoneControl.requestNotificationAccess()) "Opened notification access settings" else "Failed"
                    "overlay" -> if (phoneControl.requestOverlayPermission()) "Opened overlay permission settings" else "Failed"
                    "exactAlarm" -> if (phoneControl.requestExactAlarmPermission()) "Opened exact alarm settings" else "Failed"
                    "batteryExemption" -> if (phoneControl.requestBatteryExemption()) "Opened battery optimization settings" else "Failed"
                    "autostart" -> phoneControl.requestAutostart().second
                    else -> "Unknown permission type"
                }
                mcp.auditEvent(r.client, "dashboard", "permission.request", JSONObject().put("type", body.optString("type")))
                Response.json(JSONObject().put("message", message))
            }
        }
        r.method == "POST" && seg == listOf("phone", "permissions", "oem") -> {
            val id = r.json().optString("id")
            val message = PermissionCenter.openOem(ctx, id)
            mcp.auditEvent(r.client, "dashboard", "permission.settings", JSONObject().put("screen", id))
            Response.json(JSONObject().put("ok", true).put("message", message))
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
        r.method == "GET" && seg == listOf("phone", "device", "volume") -> {
            val stream = VolumeCore.stream(r.query["stream"]) ?: AudioManager.STREAM_MUSIC
            Response.json(phoneControl.volumeState(stream))
        }
        r.method == "POST" && seg == listOf("phone", "device", "volume") -> {
            val body = r.json()
            val stream = volumeStreamOf(body)
            if (stream == null) return Response.error(400, "stream must be music, alarm, notification, ring or system")
            if (!body.has("level") || !VolumeCore.validLevel(body.optInt("level", -1))) {
                return Response.error(400, "level must be 0-100")
            }
            val level = body.optInt("level")
            phoneControl.setVolume(stream, level).let { (ok, msg) ->
                val out = JSONObject().put("ok", ok).put("message", msg).put("stream", VolumeCore.streamName(stream)).put("level", level)
                out.put("volume", phoneControl.volumeState(stream))
                if (ok) Response.json(out) else Response.error(409, msg)
            }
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

        r.method == "POST" && seg == listOf("update", "install", "shizuku") ->
            if (!ShizukuBridge.ready()) Response.error(409, "Shizuku not ready")
            else {
                val version = r.query["version"] ?: r.json().optString("version").ifBlank { null }
                mcp.auditEvent(r.client, "dashboard", "update.install.shizuku",
                    JSONObject().put("version", version ?: JSONObject.NULL), null)
                Updater.installVersion(ctx, version, installAfter = true)
                    ?.let { Response.error(409, it) } ?: Response.ok()
            }
        else -> null
    }
}

private fun retentionJson(ctx: android.content.Context): JSONObject {
    val c = NotificationInbox.retention(ctx)
    return JSONObject().put("notificationsDays", c.maxAgeDays)
        .put("notificationsMax", c.maxEntries).put("perAppMax", c.maxPerPackage)
}

// MSC-R1: this phone's normalized items from its real providers (shared by the comms routes).
private fun Dashboard.localCommsItems(client: String, q: String): List<CommsCore.Item> {
    val deviceId = cluster.state.id
    val deviceName = cluster.name
    val items = mutableListOf<CommsCore.Item>()
    val telephony = PhoneTelephony(ctx)
    val calls = telephony.readCallLog(client, null, 100, null, null, 90, false)
    if (calls.optBoolean("ok")) {
        val arr = calls.optJSONArray("entries") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            items += CommsCore.fromCall(
                CallLogCore.Entry(
                    e.optLong("id"), e.optString("number"), e.optString("name"),
                    e.optInt("typeCode", 1), e.optLong("time"), e.optInt("durationSec", 0),
                    e.optBoolean("masked", false) && e.optString("name").isEmpty(),
                ), deviceId, deviceName, CommsCore.State.LIVE,
            )
        }
    }
    val sms = telephony.readSms(client, SmsCore.TIER_FULL, q.ifEmpty { null }, 100, 0)
    if (sms.optBoolean("ok")) {
        val arr = sms.optJSONArray("messages") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            items += CommsCore.fromMessage(
                SmsCore.Message(
                    m.optLong("id"), m.optString("address"), m.optString("body"),
                    m.optLong("time"), if (m.optString("type") == "sent") 2 else 1, m.optBoolean("read", true),
                ), deviceId, deviceName, CommsCore.State.LIVE,
            )
        }
    }
    for (e in NotificationInbox.load(ctx)) {
        if (q.isNotEmpty() && !e.title.lowercase().contains(q) && !e.text.lowercase().contains(q) && !e.packageName.lowercase().contains(q)) continue
        items += CommsCore.fromNotification(e, deviceId, deviceName, CommsCore.State.LIVE)
    }
    return items
}
