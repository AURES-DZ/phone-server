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
internal fun Dashboard.clusterJson(): JSONObject {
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

internal fun Dashboard.clusterRoute(r: Request, seg: List<String>): Response {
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

internal fun Dashboard.clusterExec(r: Request, body: JSONObject): Response {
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

internal fun Dashboard.clusterUpdateRollout(r: Request, body: JSONObject): Response {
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

internal fun Dashboard.runClusterRollout(client: String, order: List<String>, leaderId: String?, version: String) {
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

internal fun Dashboard.rolloutMemberArgs(id: String, name: String, index: Int, before: String, after: String?) =
    JSONObject().put("id", id).put("name", name).put("index", index)
        .put("before", before).put("after", after ?: JSONObject.NULL)

internal fun Dashboard.rolloutVersion(self: Boolean, peer: Peer?): String {
    if (self) return runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
    }.getOrDefault("")
    if (peer == null) return ""
    return runCatching {
        cluster.peerJson(peer, "GET", "/api/status", readTimeoutMs = 15_000).second.optString("version")
    }.getOrDefault("")
}

internal fun Dashboard.rolloutTrigger(self: Boolean, peer: Peer?, version: String): String? {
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

internal fun Dashboard.rolloutWaitVersion(self: Boolean, peer: Peer?, before: String): String? {
    val deadline = System.currentTimeMillis() + ROLLOUT_MEMBER_TIMEOUT_MS
    while (System.currentTimeMillis() < deadline) {
        Thread.sleep(ROLLOUT_POLL_MS)
        val now = rolloutVersion(self, peer)
        if (now.isNotEmpty() && now != before) return now
    }
    return null
}

internal fun Dashboard.dashboardClusterRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        seg.firstOrNull() == "cluster" -> clusterRoute(r, seg.drop(1))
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
        else -> null
    }
}
