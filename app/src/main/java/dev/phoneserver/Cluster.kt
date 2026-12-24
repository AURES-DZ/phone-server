package dev.phoneserver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLEncoder
import java.util.LinkedHashSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Several phones as one: each phone keeps running its own modules, and any phone's dashboard
 * can manage all of them. Phones talk over mutual TLS on [ClusterState.PORT], each trusting
 * the others' certificates learned during pairing (see [ClusterState]).
 *
 * The dashboard reaches another phone through /api/nodes/<id>/<path>: the browser logs in to
 * the phone it opened, and that phone forwards the request to /api/<path> on the other one.
 * A paired phone gets the same control as a logged-in browser, so every phone's dashboard
 * password protects the whole cluster.
 */
class Cluster(context: Context, private val route: (Request, Peer) -> Response) {
    // The application context: [instance] outlives no service this way.
    private val ctx: Context = context.applicationContext
    private val dir = File(ctx.filesDir, "cluster")
    val identity = ClusterIdentity.load(dir)
    private val stateFile = File(dir, "state.json")
    val state = ClusterState(
        if (stateFile.exists()) stateFile.readText() else "{}", identity.fingerprint,
        persist = { s -> writeDurably(stateFile, s.toByteArray()) },
    )
    private val http = Http(ClusterState.PORT, ClusterTls.server(identity), 24, handler = ::handle)
    private val pool = Executors.newFixedThreadPool(8) { r -> Thread(r, "cluster").apply { isDaemon = true } }
    // Recovering a moved phone can try several addresses; keep it off the dashboard's threads.
    private val recovery = Executors.newFixedThreadPool(2) { r -> Thread(r, "cluster-recover").apply { isDaemon = true } }
    private val scanner = Executors.newFixedThreadPool(6) { r -> Thread(r, "cluster-probe").apply { isDaemon = true } }
    private val recovering = ConcurrentHashMap<String, Long>()
    // Per-peer live-endpoint tables (LivenessCore, keyed by candidate host): successful
    // calls record an RTT sample, failed ones a miss, and candidates are then tried
    // best-first with anti-flap stickiness instead of always in discovery order.
    private val livenessLock = Any()
    private val livenessTables = HashMap<String, LivenessCore.Table>()
    // Last connection error per peer id, in memory only: shown by membersJson() (and the MCP
    // cluster_status tool) so an unreachable member says *why*, not just "offline".
    private val lastErrors = ConcurrentHashMap<String, String>()
    // Device connect/disconnect notifications (Item 16): presence transitions derived from
    // the liveness probes in membersJson(), plus a lazily built Notify for push events.
    private val presence = ClusterNotifyCore.Tracker()
    private val presenceNotify by lazy { Notify(ctx) }
    @Volatile private var tailnetCache: Pair<Long, List<Pair<String, String>>>? = null
    val discovery = Discovery(ctx, this)

    /** Pairing this phone started with another one, shown in the dashboard until dismissed. */
    @Volatile private var outgoing: JSONObject? = null

    // Wave 18 join gate state (see JoinGate in ClusterCore.kt): consumed nonces and per-fingerprint
    // attempt counts, in memory only. pairRequest serializes decide+consume+pending creation
    // under joinLock so a replayed request cannot slip between the check and the consume.
    private val joinNonces = JoinGate.NonceCache()
    private val joinRate = JoinGate.RateLimiter()
    private val joinLock = Any()

    val name: String get() = state.name.ifEmpty { Build.MODEL }

    fun start() {
        http.start()
        instance = this
        // Registers mDNS only while the discoverable gate is on (default off — see Discovery).
        discovery.advertise()
    }

    /** Rebinds the cluster listener after an interface change (see Http.rebind). */
    fun rebindHttp() = runCatching { http.rebind() }

    fun stop() {
        if (instance === this) instance = null
        discovery.stop()
        http.stop()
        pool.shutdownNow()
        recovery.shutdownNow()
        scanner.shutdownNow()
    }

    private fun self() = JSONObject().put("id", state.id).put("name", name).put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
        .put("version", version()).put("protocol", ClusterState.PROTOCOL).put("port", ClusterState.PORT)
        .put("cert", java.util.Base64.getEncoder().encodeToString(identity.cert.encoded))

    private fun version() = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()

    /**
     * Every address another phone can use to reach this one. Tailscale addresses come first
     * because they keep working when the phone changes Wi-Fi or mobile network; the app's own
     * userspace tailscaled is not in [Device.ips], so ask it as well.
     */
    private fun localAddresses(): List<String> {
        val out = LinkedHashSet<String>()
        runCatching {
            val ips = Tailscale(Paths(ctx), Config(ctx)).status().optJSONArray("ips") ?: return@runCatching
            for (i in 0 until ips.length()) out += ips.optString(i)
        }
        out += Device(ctx).ips
        // IPv4 only: a zone id or an IPv6 literal is not useful in a Host header on every path.
        return out.filter { it.isNotBlank() && ':' !in it && !Peer.isLocal(it) }.distinct()
    }

    /** This phone as other members should record it. */
    private fun selfMember(): JSONObject {
        val addresses = localAddresses()
        val preferred = addresses.firstOrNull { it.startsWith("100.") } ?: addresses.firstOrNull().orEmpty()
        return self().put("fingerprint", identity.fingerprint).put("address", preferred)
            .put("addresses", JSONArray().apply { addresses.forEach { put(it) } })
    }

    // --- the cluster port -----------------------------------------------------------------

    private fun handle(r: Request): Response {
        val fp = r.peer ?: return Response.error(403, "A certificate is required")
        when {
            r.method == "GET" && r.path == "/cluster/hello" -> return Response.json(self())
            r.method == "POST" && r.path == "/cluster/pair" -> return pairRequest(r, fp)
            r.method == "GET" && r.path == "/cluster/pair" -> return pairStatus(fp)
        }
        val peer = state.byFingerprint(fp) ?: return Response.error(403, "This phone isn't in the cluster")
        state.noteCert(peer, r.peerCert)
        state.seen(peer, r.remote)
        return when {
            r.method == "POST" && r.path == "/cluster/heartbeat" -> heartbeat(r, peer)
            // HA replication: a paired phone fetches the owner's manifest and the chunks it lacks.
            // The cluster socket is mutual TLS, so these bytes never leave the encrypted channel.
            r.method == "GET" && r.path == "/cluster/ha/manifest" -> {
                val app = r.query["app"].orEmpty()
                if (app.isBlank() || app !in Config(ctx).haApps) Response.error(404, "not an HA app")
                else HaReplication.manifestJson(ctx, app)
                    ?.let { Response.json(it) }
                    ?: Response.error(404, "no manifest for $app")
            }
            r.method == "GET" && r.path == "/cluster/ha/chunk" -> {
                val hash = r.query["hash"].orEmpty()
                val data = if (HaReplicationCore.isHash(hash)) HaReplication.chunkBytes(ctx, hash) else null
                if (data == null) Response.error(404, "no chunk")
                else Response(200, data, "application/octet-stream")
            }
            r.method == "POST" && r.path == "/cluster/members" -> {
                val added = state.addMembers(r.json().optJSONArray("members"))
                if (added.isNotEmpty()) Jobs.line("Cluster: ${peer.name} added ${added.joinToString { it.name }}")
                Response.ok()
            }
            r.method == "POST" && r.path == "/cluster/remove" -> {
                val id = r.json().optString("id")
                // Revocation wipes trust *and* any pending request for that phone immediately:
                // reject() drops it from the pending list shown to the owner (and cancels its
                // notification), remove()/clear() drop the pinned membership. Re-joining later
                // needs a fresh signed request and fresh approval — never a silent restore.
                val removed = state.peer(id)
                if (id == state.id) {
                    state.pending().forEach { state.reject(it.peer.id); cancelNotification(it.peer.id) }
                    state.clear()
                    presence.clear()
                } else {
                    state.reject(id)
                    cancelNotification(id)
                    state.remove(id)
                    presence.forget(id)
                    WakeTargets(ctx).remove(id)
                }
                auditJoin("cluster.member_removed", removed?.name, removed?.fingerprint ?: "", r.remote, null)
                Response.ok()
            }
            // A paired phone can move the whole cluster into Lite (or back to Full) in one call.
            r.method == "POST" && r.path == "/cluster/edition" -> {
                val mode = EditionCore.normalize(r.json().optString("mode"))
                Config(ctx).editionMode = mode
                Jobs.line("Cluster: ${peer.name} switched this phone to $mode mode")
                Response.json(JSONObject().put("mode", mode))
            }
            r.path.startsWith("/api/") -> {
                // Pairing and forwarding stay with the phone they happen on. The cluster control
                // center is the exception: the quick-action catalog and its execution are fixed
                // allowlists, and every run is written to the audit log on the target phone.
                val first = r.path.removePrefix("/api/").substringBefore('/')
                val rest = r.path.removePrefix("/api/cluster/")
                val controlCenter = first == "cluster" &&
                    ((r.method == "GET" && rest == "commands") || (r.method == "POST" && rest == "exec"))
                if (!controlCenter && first in setOf("nodes", "cluster", "login", "logout")) Response.error(403, "Not available between phones")
                else route(r, peer)
            }
            else -> Response.error(404, "no such endpoint")
        }
    }

    /**
     * A join request over the mTLS channel (wave 18). An already-paired phone re-checking its
     * membership answers `approved` exactly as before and never reaches the gate — it is not a
     * new join, and paired members are unaffected by either privacy toggle. Everyone else must
     * present a signed, expiring, single-use request (see [JoinGate]): the gate decides before
     * any pending entry exists, every rejection is named (wire reason in the reply) and
     * audit-logged, and only an accepted request reaches [ClusterState.request], the pending
     * list and the owner's notification. Approval itself is unchanged (verification code
     * compared on this phone; membership granted through the existing pinned-fingerprint flow).
     */
    private fun pairRequest(r: Request, fp: String): Response {
        val body = r.json()
        if (body.optInt("protocol") != ClusterState.PROTOCOL) {
            return Response.error(409, "Update both phones to the same Phone Server version first (this one runs ${version()})")
        }
        state.byFingerprint(fp)?.let { existing ->
            state.noteCert(existing, r.peerCert)
            return Response.json(self().put("state", "approved"))
        }
        val name = Peer.cleanName(body.optString("name"))
        val now = System.currentTimeMillis()
        var rejected: JoinGate.Reason? = null
        var invalidBody = false
        var acceptedPeer: Peer? = null
        var acceptedCode: String? = null
        synchronized(joinLock) {
            val decision = JoinGate.decide(
                acceptJoins = Config(ctx).clusterAcceptJoins,
                selfFingerprint = identity.fingerprint,
                channelFingerprint = fp,
                request = JoinGate.parse(body.optJSONObject("join")),
                nowMs = now,
                hasPending = state.pending().any { it.peer.fingerprint == fp },
                recentAttempts = joinRate.recentCount(fp, now),
                nonces = joinNonces,
            )
            // Every non-member attempt counts towards the gate's window, accepted or not.
            joinRate.record(fp, now)
            if (!decision.allowed) {
                rejected = decision.reason
            } else {
                val certText = body.optString("cert").ifEmpty {
                    r.peerCert?.let { java.util.Base64.getEncoder().encodeToString(it) }.orEmpty()
                }
                val peer = Peer.from(JSONObject().put("id", body.optString("id")).put("name", body.optString("name"))
                    .put("model", body.optString("model")).put("fingerprint", fp).put("address", r.remote.takeUnless(Peer::isLocal) ?: "")
                    .put("port", body.optInt("port", ClusterState.PORT)).put("cert", certText))
                if (peer == null) {
                    invalidBody = true
                } else {
                    // ClusterState keeps its own per-address rate limit (and self check) as a
                    // backstop behind the gate; its failures map to the same named reasons.
                    // Note the gate already consumed the nonce at this point, so a requester
                    // retrying after such a failure must mint a fresh signed request — which
                    // pair() does on every attempt.
                    state.request(peer, r.remote).fold(
                        onSuccess = { code -> acceptedPeer = peer; acceptedCode = code },
                        onFailure = { e ->
                            rejected = if (e is IllegalStateException) JoinGate.Reason.RATE_LIMITED else JoinGate.Reason.SELF
                        },
                    )
                }
            }
        }
        rejected?.let { reason ->
            auditJoin("cluster.join_rejected", name, fp, r.remote, reason.wire)
            return joinRejected(reason)
        }
        if (invalidBody) {
            auditJoin("cluster.join_rejected", name, fp, r.remote, JoinGate.Reason.UNKNOWN_SIGNER.wire)
            return Response.error(400, "Invalid pairing request")
        }
        val peer = acceptedPeer ?: return Response.error(400, "Invalid pairing request")
        val code = acceptedCode ?: return Response.error(400, "Invalid pairing request")
        auditJoin("cluster.join_requested", peer.name, fp, r.remote, null)
        notifyRequest(peer, code)
        return Response.json(self().put("state", "pending").put("code", code))
    }

    /** The named-reason refusal reply: `error` for humans, `reason` (stable wire name) for callers. */
    private fun joinRejected(reason: JoinGate.Reason): Response {
        val status = when (reason) {
            JoinGate.Reason.ACCEPT_DISABLED, JoinGate.Reason.UNKNOWN_SIGNER, JoinGate.Reason.BAD_SIGNATURE -> 403
            JoinGate.Reason.UNKNOWN_PROTOCOL, JoinGate.Reason.REPLAY, JoinGate.Reason.DUPLICATE_PENDING -> 409
            JoinGate.Reason.RATE_LIMITED -> 429
            JoinGate.Reason.EXPIRED, JoinGate.Reason.SELF -> 400
        }
        return Response.json(JSONObject().put("error", reason.message).put("reason", reason.wire), status)
    }

    /**
     * One audit line (via the dashboard's [Mcp] audit log when it exists — the same
     * self-registered-instance seam ServerService uses) plus the Jobs log line Cluster has
     * always used. Fingerprints are truncated; the full identity stays in cluster state.
     */
    private fun auditJoin(tool: String, name: String?, fingerprint: String, client: String, error: String?) {
        val args = JSONObject().put("fingerprint", fingerprint.take(16)).put("remote", client.take(64))
        Peer.cleanName(name.orEmpty()).takeIf { it.isNotEmpty() }?.let { args.put("name", it) }
        runCatching { Mcp.instance?.auditEvent(client.take(64).ifEmpty { "cluster" }, "cluster", tool, args, error) }
        Jobs.line("Cluster: $tool${error?.let { " ($it)" } ?: ""} ${Peer.cleanName(name.orEmpty()).ifEmpty { fingerprint.take(8) }}".trimEnd())
    }

    private fun pairStatus(fp: String): Response {
        val s = state.requestState(fp)
        val o = JSONObject().put("state", s)
        if (s == "approved") o.put("members", JSONArray().apply { state.peers().filter { it.fingerprint != fp }.forEach { put(it.toJson()) } })
        return Response.json(o)
    }

    /**
     * A member's heartbeat: proof that it is alive, plus the lease terms it holds. Recording the
     * terms here is what stops a phone that was split off from taking an app back with an older
     * term when it returns.
     */
    private fun heartbeat(r: Request, peer: Peer): Response {
        val cfg = Config(ctx)
        val apps = cfg.haApps
        val terms = r.json().optJSONObject("terms")
        if (terms != null) {
            for (id in apps) {
                val term = terms.optLong(id, 0)
                cfg.setHaPeerTerm(id, peer.id, term)
                if (term > cfg.haTerm(id)) cfg.setHaTerm(id, term)
            }
        }
        return Response.json(JSONObject().put("id", state.id).put("terms", JSONObject().apply {
            for (id in apps) put(id, cfg.haTerm(id))
        }))
    }

    // --- pairing, from the dashboard ----------------------------------------------------
    /**
     * Asks the phone at [host] to join; the user then approves it there. Manual host/port
     * pairing is unchanged as a flow (same endpoint, same waiting/approval/polling), but the
     * request is now signed (wave 18): first an unpinned mTLS hello learns the target's
     * certificate fingerprint — the target identity the signature binds — then the pair POST
     * presents the signed, expiring, single-use request (see [JoinGate.build]) pinned to that
     * fingerprint, so the POST cannot land on a different phone than the hello reached. A
     * target running older code ignores the extra `join` object and pairs as before.
     */
    fun pair(host: String, port: Int): Response {
        if (!Peer.validHost(host) || port !in 1..65535) return Response.error(400, "Enter the other phone's address, like 192.168.1.20")
        fun unreachable(e: Exception) = Response.error(502, "Couldn't reach Phone Server at $host:$port. Is its server running on the same network? (${e.message ?: e.javaClass.simpleName})")
        val targetFp = try {
            PeerHttp.request(identity, host, port, null, "GET", "/cluster/hello").use { res ->
                res.text()
                if (res.status != 200) return Response.error(res.status, "The other phone refused")
                res.fingerprint
            }
        } catch (e: Exception) {
            return unreachable(e)
        }
        if (targetFp == identity.fingerprint) return Response.error(400, "That's this phone")
        val hello = self().put("join", JoinGate.build(identity, targetFp, System.currentTimeMillis())).toString().toByteArray()
        val (status, reply, fp) = try {
            PeerHttp.request(identity, host, port, targetFp, "POST", "/cluster/pair", mapOf("Content-Type" to "application/json"),
                hello.size.toLong(), { it.write(hello) }).use { res ->
                Triple(res.status, try { JSONObject(res.text()) } catch (_: Exception) { JSONObject() }, res.fingerprint)
            }
        } catch (e: Exception) {
            return unreachable(e)
        }
        if (status != 200) {
            // Keep the target's named refusal reason so the dashboard can show *why* (wave 18).
            val error = reply.optString("error", "The other phone refused")
            val reason = reply.optString("reason")
            return if (reason.isNotEmpty()) Response.json(JSONObject().put("error", error).put("reason", reason), status)
            else Response.error(status, error)
        }
        if (fp == identity.fingerprint) return Response.error(400, "That's this phone")
        val o = JSONObject().put("address", host).put("port", port).put("id", reply.optString("id"))
            .put("name", reply.optString("name")).put("model", reply.optString("model"))
            .put("cert", reply.optString("cert"))
            // Computed here, not taken from the reply: only matches B's screen if nobody is in between.
            .put("code", ClusterState.code(identity.fingerprint, fp)).put("state", "waiting").put("started", System.currentTimeMillis())
        outgoing = o
        if (reply.optString("state") == "approved") finishPairing(o, fp, JSONArray()) else pool.execute { waitForApproval(o, host, port, fp) }
        return Response.json(o)
    }

    private fun waitForApproval(o: JSONObject, host: String, port: Int, fp: String) {
        val deadline = System.currentTimeMillis() + ClusterState.PAIR_TIMEOUT
        while (outgoing === o && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(2000)
                val (status, reply) = PeerHttp.json(identity, host, port, fp, "GET", "/cluster/pair")
                when (if (status == 200) reply.optString("state") else "failed") {
                    "approved" -> return finishPairing(o, fp, reply.optJSONArray("members"))
                    "rejected" -> { o.put("state", "rejected"); return }
                    "expired" -> { o.put("state", "expired"); return }
                }
            } catch (_: InterruptedException) {
                return
            } catch (_: Exception) {
                // Keep trying until the deadline; the other phone may be switching networks.
            }
        }
        if (outgoing === o) o.put("state", "expired")
    }

    private fun finishPairing(o: JSONObject, fp: String, members: JSONArray?) {
        val peer = Peer.from(JSONObject(o.toString()).put("fingerprint", fp))
        if (peer == null || !state.add(peer)) { o.put("state", "failed").put("error", "That phone's identity conflicts with another member"); return }
        state.addMembers(members)
        o.put("state", "approved")
        Jobs.line("Cluster: paired with ${peer.name}")
        announceMembers()
    }

    fun cancelPairing() { outgoing = null }

    /** Tells every member about every other member, so a new phone is known everywhere. */
    private fun announceMembers() {
        val members = JSONArray().put(selfMember())
        val peers = state.peers()
        peers.forEach { members.put(it.toJson()) }
        val body = JSONObject().put("members", members)
        for (p in peers) pool.execute { call(p) { PeerHttp.json(identity, p.address, p.port, p.fingerprint, "POST", "/cluster/members", body) } }
    }

    fun approve(id: String): Boolean {
        val p = state.approve(id) ?: return false
        cancelNotification(p.id)
        auditJoin("cluster.join_approved", p.name, p.fingerprint, "dashboard", null)
        announceMembers()
        return true
    }

    fun reject(id: String): Boolean {
        val p = state.pending().firstOrNull { it.peer.id == id }?.peer
        return state.reject(id).also {
            cancelNotification(id)
            if (it) auditJoin("cluster.join_rejected", p?.name, p?.fingerprint ?: "", "dashboard", "rejected-by-owner")
        }
    }

    /**
     * Removes [id] from the cluster on every phone, including that one if it's reachable.
     * Locally this also drops any pending request for [id] and its notification at once, so
     * removal cannot leave an approvable request behind; the receiving phones do the same in
     * their `/cluster/remove` handler.
     */
    fun remove(id: String): Boolean {
        val target = state.peer(id) ?: return false
        val body = JSONObject().put("id", id)
        for (p in state.peers()) pool.execute { call(p) { PeerHttp.json(identity, p.address, p.port, p.fingerprint, "POST", "/cluster/remove", body) } }
        state.reject(id)
        cancelNotification(id)
        state.remove(target.id)
        presence.forget(target.id)
        auditJoin("cluster.member_removed", target.name, target.fingerprint, "dashboard", null)
        return true
    }

    /**
     * Switches this phone and every paired phone to edition [mode] ("full"/"lite"), so the host
     * never notices: Lite only hides the heavy catalog modules, nothing installed is stopped.
     * Returns what was applied where; unreachable phones are listed in "failed".
     */
    fun setEdition(mode: String): JSONObject {
        val m = EditionCore.normalize(mode)
        Config(ctx).editionMode = m
        val peers = state.peers()
        var applied = 0
        val failed = ArrayList<String>()
        for (p in peers) {
            val ok = p.candidates().any { host ->
                runCatching {
                    PeerHttp.json(identity, host, p.port, p.fingerprint, "POST", "/cluster/edition",
                        JSONObject().put("mode", m), timeoutMs = 1500, readTimeoutMs = 2500).first == 200
                }.getOrDefault(false)
            }
            if (ok) applied++ else failed.add(p.name)
        }
        Jobs.line("Edition: $m mode applied on this phone and $applied other phone(s)" +
            (if (failed.isNotEmpty()) ", unreachable: ${failed.joinToString()}" else ""))
        return JSONObject().put("mode", m).put("applied", applied).put("failed", JSONArray(failed))
    }

    /**
     * Leaves the cluster: the others forget this phone, and it forgets them. The removal calls run
     * before the local state is cleared, so a server restart straight after (HA restoring a stopped
     * app, for example) cannot interrupt them and leave stale members on the other phones.
     */
    fun leave(): JSONObject {
        val body = JSONObject().put("id", state.id)
        val peers = state.peers()
        var told = 0
        val failed = ArrayList<String>()
        for (p in peers) {
            val ok = p.candidates().any { host ->
                runCatching {
                    PeerHttp.json(identity, host, p.port, p.fingerprint, "POST", "/cluster/remove", body,
                        timeoutMs = 1500, readTimeoutMs = 2500).first == 200
                }.getOrDefault(false)
            }
            if (ok) told++ else failed.add(p.name)
        }
        state.clear()
        presence.clear()
        return JSONObject().put("left", true).put("told", told).put("failed", JSONArray(failed))
    }

    /** [p]'s candidate hosts with the fastest live endpoint (per LivenessCore) first. */
    private fun orderedCandidates(p: Peer): List<String> {
        val hosts = p.candidates()
        if (hosts.size <= 1) return hosts
        val now = System.currentTimeMillis()
        val best = synchronized(livenessLock) {
            val t = (livenessTables[p.id] ?: LivenessCore.Table()).chooseBest(now)
            livenessTables[p.id] = t
            t.best
        } ?: return hosts
        if (best !in hosts) return hosts
        return listOf(best) + hosts.filter { it != best }
    }

    /** Remembers why the last call to [p] failed; cleared by the next successful one. */
    private fun notePeerError(p: Peer, e: Exception) {
        lastErrors[p.id] = (e.message ?: e.javaClass.simpleName).take(200)
    }

    private fun notePeerOk(id: String) {
        lastErrors.remove(id)
    }

    /** Records one call outcome for ([peerId], [host]) in the peer's LivenessCore table. */
    private fun livenessSample(peerId: String, host: String, rttMs: Double?) {
        if (host.isEmpty()) return
        val now = System.currentTimeMillis()
        synchronized(livenessLock) {
            val t = livenessTables[peerId] ?: LivenessCore.Table()
            livenessTables[peerId] = t.recordSample(host, rttMs, now).chooseBest(now)
        }
    }

    /**
     * Happy-Eyeballs-style staggered race over [hosts] (best first, RFC 8305): candidate 0
     * starts at once, candidate i starts [STAGGER_MS] after candidate i-1 (see
     * [attemptsToStart]) until one attempt succeeds; the first success wins. Attempts are
     * blocking PeerHttp calls on [pool]: cancel(true) only interrupts a losing thread, and a
     * socket connect/read in progress generally ignores interrupts, so a superseded attempt
     * may linger until its own connect/read timeout. That is safe by construction here: the
     * race is already decided, a streamed loser closes its own response as soon as it observes
     * the race decided (and the winner path closes any loser that finished in the meantime),
     * and every started attempt still records its liveness sample (RTT on success, a miss on
     * failure) from its own thread. Only the winner updates seen/last-error. Total failure
     * throws the last candidate's error, exactly as the sequential loop did. Callers must not
     * be [pool] threads themselves (the attempts would queue behind their own waiters); no
     * current call site is one — peerJson/peerStream run on HTTP/service/job threads.
     */
    private fun <T> staggeredRace(p: Peer, hosts: List<String>, onDiscarded: (T) -> Unit = {}, attempt: (String) -> T): T {
        val decided = java.util.concurrent.atomic.AtomicBoolean(false)
        val startedAt = System.nanoTime()
        val futures = arrayOfNulls<java.util.concurrent.Future<T?>>(hosts.size)
        val failures = arrayOfNulls<Exception>(hosts.size)
        var started = 0
        var completed = 0
        try {
            while (true) {
                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
                val due = attemptsToStart(elapsedMs, hosts.size)
                while (started < due) {
                    val host = hosts[started]
                    futures[started] = pool.submit<T?> {
                        val attemptStarted = System.nanoTime()
                        try {
                            val value = attempt(host)
                            livenessSample(p.id, host, (System.nanoTime() - attemptStarted) / 1_000_000.0)
                            if (decided.get()) { onDiscarded(value); null } else value
                        } catch (e: Exception) {
                            livenessSample(p.id, host, null)
                            throw e
                        }
                    }
                    started++
                }
                for (i in 0 until started) {
                    val f = futures[i] ?: continue
                    if (!f.isDone) continue
                    futures[i] = null
                    completed++
                    val value = try {
                        f.get()
                    } catch (e: java.util.concurrent.ExecutionException) {
                        val cause = e.cause as? Exception ?: e
                        failures[i] = cause
                        notePeerError(p, cause)
                        null
                    }
                    if (value != null) {
                        decided.set(true)
                        for (j in 0 until started) {
                            val other = futures[j] ?: continue
                            futures[j] = null
                            if (other.isDone) runCatching { other.get() }.getOrNull()?.let { onDiscarded(it) }
                            else other.cancel(true)
                        }
                        state.seen(p, hosts[i])
                        notePeerOk(p.id)
                        return value
                    }
                }
                if (started == hosts.size && completed >= started) break
                Thread.sleep(10)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            decided.set(true)
            for (f in futures) {
                if (f == null) continue
                if (f.isDone) runCatching { f.get() }.getOrNull()?.let { onDiscarded(it) } else f.cancel(true)
            }
            throw IOException("Interrupted while contacting ${p.name}")
        }
        val error = (hosts.indices.lastOrNull()?.let { failures[it] })
            ?: failures.filterNotNull().lastOrNull()
            ?: IOException("${p.name}'s address isn't known yet")
        throw error
    }

    /** A JSON call to member [p]'s API, made by this phone. */
    fun peerJson(p: Peer, method: String, path: String, body: JSONObject? = null, readTimeoutMs: Int = 30_000): Pair<Int, JSONObject> {
        if (method == "GET" || method == "HEAD") {
            try {
                return staggeredRace<Pair<Int, JSONObject>>(p, orderedCandidates(p)) { host ->
                    PeerHttp.json(identity, host, p.port, p.fingerprint, method, path, body, readTimeoutMs = readTimeoutMs)
                }
            } catch (e: Exception) {
                recoverAsync(p)
                throw e
            }
        }
        val started = System.nanoTime()
        try {
            val reply = PeerHttp.json(identity, p.address, p.port, p.fingerprint, method, path, body, readTimeoutMs = readTimeoutMs)
            livenessSample(p.id, p.address, (System.nanoTime() - started) / 1_000_000.0)
            state.seen(p, p.address)
            notePeerOk(p.id)
            return reply
        } catch (e: Exception) {
            livenessSample(p.id, p.address, null)
            notePeerError(p, e)
            throw e
        }
    }

    /** A streamed GET from member [p], such as an app's data; close it when done. */
    fun peerStream(p: Peer, path: String): PeerResponse {
        try {
            return staggeredRace<PeerResponse>(p, orderedCandidates(p), onDiscarded = { reply -> reply.close() }) { host ->
                PeerHttp.request(identity, host, p.port, p.fingerprint, "GET", path, readTimeoutMs = 120_000)
            }
        } catch (e: Exception) {
            recoverAsync(p)
            throw e
        }
    }

    /** Runs [block] against [p]; on a connection error, looks the phone up again on the network. */
    private fun <T> call(p: Peer, block: () -> T): T? = try {
        block()
    } catch (e: IOException) {
        discovery.discover()
        recoverAsync(p)
        null
    }

    // --- finding a phone that moved -------------------------------------------------------

    /** Tailnet devices, cached briefly; used only when a paired phone's old address stops answering. */
    private fun tailnetPeers(): List<Pair<String, String>> {
        val now = System.currentTimeMillis()
        tailnetCache?.let { (t, list) -> if (now - t < 30_000) return list }
        val list = runCatching {
            if (!Config(ctx).tailscaleEnabled) emptyList()
            else Tailscale(Paths(ctx), Config(ctx)).peerAddresses()
        }.getOrDefault(emptyList())
        tailnetCache = now to list
        return list
    }

    /** The tailnet names that could belong to [p], best match first. */
    private fun tailnetCandidates(p: Peer): List<String> {
        val peers = tailnetPeers()
        if (peers.isEmpty()) return emptyList()
        val words = Regex("[a-z0-9]{3,}").findAll("${p.name} ${p.model}".lowercase()).map { it.value }.toSet()
        val scored = peers.filter { (name, _) -> words.any { name.lowercase().contains(it) } }
        val list = if (scored.isNotEmpty()) scored else peers
        val skip = p.candidates().toSet()
        return list.map { it.second }.filter { it !in skip }.distinct()
    }

    /** Opens a pinned connection to [host] and checks that it is really [p]. */
    private fun probe(p: Peer, host: String): Boolean = try {
        val (status, hello) = PeerHttp.json(identity, host, p.port, p.fingerprint, "GET", "/cluster/hello",
            timeoutMs = 1200, readTimeoutMs = 2500)
        status == 200 && hello.optString("id") == p.id
    } catch (_: Exception) {
        false
    }

    /**
     * A member's saved address can be an old Wi-Fi address after it moves to another network.
     * When every known address fails, ask Tailscale for the tailnet's devices and try the ones
     * that look like this phone. The certificate pin makes a wrong device harmless.
     */
    private fun recover(p: Peer) {
        val now = System.currentTimeMillis()
        if (now - (recovering[p.id] ?: 0) < 60_000) return
        recovering[p.id] = now
        val hosts = tailnetCandidates(p)
        if (hosts.isEmpty()) return
        val futures = hosts.map { host -> scanner.submit<Boolean> { probe(p, host) } to host }
        try {
            for ((future, host) in futures) {
                if (runCatching { future.get(4, TimeUnit.SECONDS) }.getOrDefault(false)) {
                    state.seen(p, host)
                    notePeerOk(p.id)
                    Jobs.line("Cluster: ${p.name} is reachable again at $host")
                    return
                }
            }
        } finally {
            futures.forEach { it.first.cancel(true) }
        }
    }

    private fun recoverAsync(p: Peer) = runCatching { recovery.execute { recover(p) } }

    // --- the dashboard's view -----------------------------------------------------------

    @Volatile private var cached: Pair<Long, JSONArray>? = null

    /** Every member with its live status (asked in parallel, cached for two seconds). */
    fun membersJson(): JSONArray {
        cached?.let { (t, v) -> if (System.currentTimeMillis() - t < 2000) return v }
        val futures = state.peers().map { p ->
            p to pool.submit<JSONObject> {
                try {
                    val status = peerStatus(p)
                    notePeerOk(p.id)
                    JSONObject().put("online", true).put("status", status)
                } catch (e: Exception) {
                    notePeerError(p, e)
                    discovery.discover()
                    recoverAsync(p)
                    JSONObject().put("online", false).put("error", e.message ?: e.javaClass.simpleName)
                }
            }
        }
        val out = JSONArray()
        val now = System.currentTimeMillis()
        for ((p, f) in futures) {
            val o = try { f.get(8, TimeUnit.SECONDS) } catch (_: Exception) {
                lastErrors[p.id] = "No answer"
                JSONObject().put("online", false).put("error", "No answer")
            }
            observePresence(p, o.optBoolean("online"))
            out.put(o.put("id", p.id).put("name", p.name).put("model", p.model).put("address", p.address).put("port", p.port)
                .put("addresses", JSONArray().apply { p.candidates().forEach { put(it) } })
                .put("lastSeen", p.lastSeen)
                .put("lastSeenAgeMs", if (p.lastSeen > 0) now - p.lastSeen else JSONObject.NULL)
                .put("lastError", lastErrors[p.id] ?: o.optString("error").takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
                .put("fingerprint", p.fingerprint.take(16))
                .put("callState", memberCallState(o.optJSONObject("status"))))
        }
        cached = System.currentTimeMillis() to out
        return out
    }

    /**
     * Heartbeat liveness tick: probes every paired member once so connect/disconnect
     * transitions are observed even when nobody has the dashboard open. [membersJson]
     * records each result in [presence] and posts the resulting alerts; its short cache
     * and the tracker's observation gap keep extra dashboard polls from counting as misses.
     */
    fun presenceTick() {
        if (state.peers().isEmpty()) return
        runCatching { membersJson() }
    }

    private fun observePresence(p: Peer, online: Boolean) {
        val alerts = presence.observe(p.id, p.name, online, System.currentTimeMillis())
        for (a in alerts) postPresenceAlert(a)
    }

    /**
     * Delivers one cluster presence alert: push through the Notify event catalogue (policy,
     * quiet hours and cooldowns apply) and a local shade notification gated by the same
     * per-service policy, using the distinct [R.drawable.ic_cluster] icon and naming the
     * concerned member in title and body.
     */
    private fun postPresenceAlert(a: ClusterNotifyCore.Alert) {
        Jobs.line("Cluster: ${a.body}")
        runCatching { presenceNotify.event(a.eventId, a.title, a.body, a.severity) }
        val decision = Notify.decideFor(
            ctx, "cluster", NotifyPolicyCore.Category.CLUSTER, Notify.policySeverity(a.severity),
        )
        if (!decision.notify) return
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(decision.channelId, "Cluster pairing", NotificationManager.IMPORTANCE_HIGH),
            )
            val n = Notification.Builder(ctx, decision.channelId)
                .setSmallIcon(R.drawable.ic_cluster)
                .setContentTitle(a.title)
                .setContentText(a.body)
                .setStyle(Notification.BigTextStyle().bigText(a.body))
                .setAutoCancel(true)
                .build()
            nm.notify(notificationId("presence:${a.eventId}:${a.memberId}"), n)
        }
    }

    /** Normalized comms items + call state from [p]'s own /api/phone/comms (MSC-R1 P2b/P3). */
    fun peerComms(p: Peer): Pair<List<CommsCore.Item>, String> {
        val (_, reply) = peerJson(p, "GET", "/api/phone/comms?limit=50")
        val arr = reply.optJSONArray("items") ?: JSONArray()
        val items = (0 until arr.length()).mapNotNull { CommsCore.fromJson(arr.optJSONObject(it)) }
        return items to CallStateCore.fromWire(reply.optString("callState"))
    }

    fun peerCommsItems(p: Peer): List<CommsCore.Item> = peerComms(p).first

    /** GET /api/status from [p], trying every address it has been seen at. */
    private fun peerStatus(p: Peer): JSONObject {
        var last: Exception? = null
        for (host in p.candidates()) {
            try {
                val (status, s) = PeerHttp.json(identity, host, p.port, p.fingerprint, "GET", "/api/status",
                    timeoutMs = 1800, readTimeoutMs = 4000)
                if (status != 200) throw IOException(s.optString("error", "status $status"))
                state.seen(p, host, s.optJSONObject("node")?.put("model", s.optString("model")))
                return s
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("${p.name}'s address isn't known yet")
    }

    fun json(): JSONObject {
        // Reconciling visibility here makes a settings toggle take effect on the next cluster
        // status poll, without a server restart and without a Dashboard callback into Cluster.
        discovery.refreshVisibility()
        val cfg = Config(ctx)
        return JSONObject()
        // Wave 18 privacy gates, top-level booleans for the dashboard toggles (see Config).
        .put("discoverable", cfg.clusterDiscoverable)
        .put("acceptJoins", cfg.clusterAcceptJoins)
        .put("self", self().put("fingerprint", identity.fingerprint.take(16)).put("ips", jsonArray(Device(ctx).ips)).put("android", Device(ctx).android).put("callState", CallState.current()))
        .put("members", membersJson())
        .put("pending", JSONArray().apply {
            val now = System.currentTimeMillis()
            state.pending().forEach { p ->
                put(p.peer.toJson().apply { remove("fingerprint") }.put("code", p.code)
                    .put("expiresIn", (ClusterState.PAIR_TIMEOUT - (now - p.created)) / 1000))
            }
        })
        .put("outgoing", outgoing ?: JSONObject.NULL)
        .put("discovering", discovery.running)
        .put("discovered", JSONArray().apply {
            discovery.found.values.filter { it.id != state.id }.sortedBy { it.name }.forEach { f ->
                put(JSONObject().put("id", f.id).put("name", f.name).put("address", f.address).put("port", f.port).put("member", state.peer(f.id) != null))
            }
        })
    }

    fun onDiscovered(id: String, address: String, port: Int) {
        val p = state.peer(id) ?: return
        state.seen(p, address, port = port)
    }

    // --- forwarding -----------------------------------------------------------------------

    /**
     * Forwards the browser's request to phone [id] as /api/[rest], streaming both ways, so file
     * downloads with ranges, uploads, live frames and the terminal work like on this phone.
     */
    fun proxy(r: Request, id: String, rest: List<String>, authorized: () -> Boolean): Response {
        val p = state.peer(id) ?: return Response.error(404, "That phone isn't in the cluster")
        if (p.address.isEmpty()) { discovery.discover(); return Response.error(502, "${p.name}'s address isn't known yet") }
        val query = r.query.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        val path = "/api/" + rest.joinToString("/", transform = ::enc) + if (query.isEmpty()) "" else "?$query"
        val headers = FORWARD.mapNotNull { h -> r.headers[h]?.let { h to it } }.toMap()
        val ws = r.headers["upgrade"]?.lowercase() == "websocket"
        // Retrying a GET is safe; a body-carrying request is sent only to the saved address,
        // because a retry could run it twice.
        val hosts = if (r.method == "GET" || r.method == "HEAD") p.candidates() else listOf(p.address)
        var res: PeerResponse? = null
        var last: Exception? = null
        for (host in hosts) {
            try {
                res = PeerHttp.request(identity, host, p.port, p.fingerprint, r.method, path, headers,
                    if (ws) 0 else r.length, if (!ws && r.length > 0) { out -> if (!r.bodyTo(out)) throw IOException("upload cut off") } else null,
                    timeoutMs = 4000, readTimeoutMs = if (ws) 0 else 120_000)
                state.seen(p, host)
                notePeerOk(p.id)
                break
            } catch (e: Exception) {
                notePeerError(p, e)
                last = e
            }
        }
        val reply = res ?: run {
            discovery.discover()
            recoverAsync(p)
            return Response.error(502, "${p.name} isn't reachable right now (${last?.message ?: last?.javaClass?.simpleName ?: "no address"})")
        }
        val back = RETURN.mapNotNull { h -> reply.headers[h]?.let { canonical(h) to it } }.toMap()
        if (ws && reply.status == 101) {
            return Response(101, ByteArray(0), "", back, upgrade = { input, output -> pipe(input, output, reply) }, upgradeAuthorized = authorized)
        }
        val length = reply.headers["content-length"]?.toLongOrNull()
        // Streams without a length (AI answers as they're written) are passed on piece by piece.
        return Response(reply.status, ByteArray(0), reply.headers["content-type"] ?: "application/octet-stream", back,
            stream = { out -> reply.use { copy(it.body, out, flush = length == null) } }, length = length)
    }

    /** Relays a WebSocket between the browser and the other phone until either side closes. */
    private fun pipe(input: InputStream, output: OutputStream, res: PeerResponse) = res.use {
        res.socket.soTimeout = 0
        val up = Thread({ try { copy(input, res.socket.outputStream, flush = true) } catch (_: IOException) {} ; res.close() }, "cluster-ws").apply { isDaemon = true; start() }
        try { copy(res.body, output, flush = true) } catch (_: IOException) {}
        res.close()
        up.join(2000)
    }

    private fun copy(input: InputStream, out: OutputStream, flush: Boolean = false) {
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (flush) out.flush()
        }
        out.flush()
    }

    // --- notifications on the phone being added ------------------------------------------

    private fun notifyRequest(peer: Peer, code: String) {
        // CRITICAL matches this channel's IMPORTANCE_HIGH (the core table maps CRITICAL to
        // HIGH, and UpdateNotifications.ensureChannels creates "cluster" the same way), so
        // with silent mode off and no "cluster" policy configured this posts exactly as
        // before. The pending request is already recorded in cluster state by pairRequest,
        // so a suppressed post still leaves the pairing visible in the dashboard.
        val decision = Notify.decideFor(
            ctx, "cluster", NotifyPolicyCore.Category.CLUSTER, NotifyPolicyCore.Severity.CRITICAL,
        )
        if (!decision.notify) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Cluster pairing", NotificationManager.IMPORTANCE_HIGH))
        fun action(what: String) = PendingIntent.getBroadcast(
            ctx, (peer.id + what).hashCode(),
            Intent(ctx, ClusterReceiver::class.java).setAction(what).putExtra("id", peer.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(ctx, decision.channelId)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Add ${peer.name} to your cluster?")
            .setStyle(Notification.BigTextStyle().bigText(
                "${peer.name} (${peer.address}) wants to join. Approve only if the other dashboard shows code $code. " +
                    "A cluster member can fully control this phone."))
            .setContentText("Code $code · approve only if it matches")
            .setTimeoutAfter(ClusterState.PAIR_TIMEOUT)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Approve", action(ClusterReceiver.APPROVE)).build())
            .addAction(Notification.Action.Builder(null, "Reject", action(ClusterReceiver.REJECT)).build())
            .build()
        nm.notify(notificationId(peer.id), n)
    }

    private fun cancelNotification(id: String) = ctx.getSystemService(NotificationManager::class.java).cancel(notificationId(id))

    private fun notificationId(id: String) = 1000 + (id.hashCode() and 0xfff)

    companion object {
        private const val CHANNEL = "cluster"

        /** Delay between staggered peer connection attempts (RFC 8305 happy eyeballs). */
        const val STAGGER_MS = 250L

        /**
         * How many of [candidateCount] staggered attempts should have started after
         * [elapsedMs]: the first immediately, then one more every [staggerMs]. Pure timing
         * policy, kept here (not LivenessCore, which is outside this change's file scope) so
         * it is unit-testable without sockets or Android.
         */
        fun attemptsToStart(elapsedMs: Long, candidateCount: Int, staggerMs: Long = STAGGER_MS): Int {
            if (candidateCount <= 0) return 0
            if (staggerMs <= 0) return candidateCount
            val due = (if (elapsedMs < 0) 0 else elapsedMs) / staggerMs + 1
            return if (due >= candidateCount) candidateCount else due.toInt()
        }

        // Holds only the application context (see ctx), so nothing short-lived leaks.
        @android.annotation.SuppressLint("StaticFieldLeak")
        @Volatile var instance: Cluster? = null
            private set

        // x-service-password rides along so a protected service can be acted on through a
        // proxying phone (/api/nodes/<id>/services/<name>/...) exactly as locally.
        private val FORWARD = listOf("content-type", "range", "upgrade", "connection", "sec-websocket-key", "sec-websocket-version", "x-service-password", "if-none-match")
        private val RETURN = listOf("location", "etag", "content-range", "accept-ranges", "content-disposition", "content-security-policy", "cache-control",
            "x-frame", "retry-after", "upgrade", "connection", "sec-websocket-accept",
            "x-phoneserver-model", "x-phoneserver-where", "x-phoneserver-note",
            "x-phoneserver-model", "x-phoneserver-where", "x-phoneserver-note")

        private fun canonical(h: String) = h.split('-').joinToString("-") { it.replaceFirstChar(Char::uppercase) }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }
}

/** Approve and Reject on the pairing notification. */
class ClusterReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val cluster = Cluster.instance ?: return
        // Network calls follow an approval, so leave the main thread.
        val pending = goAsync()
        Thread({
            try { if (intent.action == APPROVE) cluster.approve(id) else cluster.reject(id) } finally { pending.finish() }
        }, "cluster-approve").start()
    }

    companion object {
        const val APPROVE = "dev.phoneserver.CLUSTER_APPROVE"
        const val REJECT = "dev.phoneserver.CLUSTER_REJECT"
    }
}

/**
 * Finds other Phone Server phones on the local network with mDNS (_phoneserver._tcp), and keeps
 * members' addresses current when their IP changes. Searches only on demand, briefly.
 */
class Discovery(private val ctx: Context, private val cluster: Cluster) {
    class Found(val id: String, val name: String, val address: String, val port: Int, val at: Long)

    val found = ConcurrentHashMap<String, Found>()
    @Volatile var running = false; private set

    private val nsd = ctx.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var registration: NsdManager.RegistrationListener? = null
    private val registrations = mutableListOf<NsdManager.RegistrationListener>()
    private var listener: NsdManager.DiscoveryListener? = null
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private var lock: WifiManager.MulticastLock? = null
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    @Volatile private var lastSearch = 0L

    /**
     * Registers this phone's mDNS services — but only while [Config.clusterDiscoverable] is on
     * (wave 18 privacy gate, default off). While off, both service types are unregistered, so
     * browsers cannot find this phone; already-paired members are unaffected (they reach this
     * phone by pinned address, and [discover] browsing below is a separate path). Compat:
     * advertising used to run unconditionally at cluster start, so upgrading phones stop being
     * discoverable until the owner opts in — see the preference's KDoc in Config.
     */
    fun advertise() = refreshVisibility()

    /** Re-applies the discoverable preference on the main thread; safe to call on every status poll. */
    fun refreshVisibility() = main.post {
        if (Config(ctx).clusterDiscoverable) advertiseNow() else unadvertise()
    }

    /** Registers both service types; a no-op when already registered. Main thread only (via [main]). */
    private fun advertiseNow() {
        if (registration != null || registrations.isNotEmpty()) return
        val info = NsdServiceInfo().apply {
            serviceName = "Phone Server ${cluster.name}".take(60)
            serviceType = TYPE
            port = ClusterState.PORT
            setAttribute("id", cluster.state.id)
            setAttribute("v", ClusterState.PROTOCOL.toString())
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) { Jobs.line("Cluster: couldn't announce this phone on the network ($code)") }
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
        }
        try { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l); registration = l } catch (_: Exception) {}
        // Phones older than 1.0.34 still browse the old service type; announce both for now.
        val legacy = NsdServiceInfo().apply {
            serviceName = info.serviceName
            serviceType = LEGACY_TYPE
            port = ClusterState.PORT
            setAttribute("id", cluster.state.id)
            setAttribute("v", ClusterState.PROTOCOL.toString())
        }
        val ll = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) {}
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
        }
        runCatching { nsd.registerService(legacy, NsdManager.PROTOCOL_DNS_SD, ll); registrations += ll }
    }

    /** Searches for ~20 seconds; repeated calls while searching (or just after) do nothing. */
    fun discover() = main.post {
        if (running || System.currentTimeMillis() - lastSearch < 15_000) return@post
        running = true
        lastSearch = System.currentTimeMillis()
        lock = ctx.applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("phone-server:discovery")
            .apply { setReferenceCounted(false); acquire() }
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onServiceFound(info: NsdServiceInfo) { main.post { queue.addLast(info); resolveNext() } }
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { main.post { finish() } }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
        }
        try {
            nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, l)
            listener = l
            listeners += l
        } catch (_: Exception) { finish(); return@post }
        // Also look for phones that still announce the old type.
        val legacy = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onServiceFound(info: NsdServiceInfo) { main.post { queue.addLast(info); resolveNext() } }
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) {}
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
        }
        runCatching { nsd.discoverServices(LEGACY_TYPE, NsdManager.PROTOCOL_DNS_SD, legacy); listeners += legacy }
        main.postDelayed(::finish, 20_000)
    }

    private fun finish() {
        for (l in listeners) runCatching { nsd.stopServiceDiscovery(l) }
        listeners.clear()
        listener = null
        lock?.release(); lock = null
        running = false
    }

    /** Resolves one service at a time; older Android versions refuse concurrent resolves. */
    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving) return
        val info = queue.removeFirstOrNull() ?: return
        resolving = true
        try {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(i: NsdServiceInfo, code: Int) { main.post { resolving = false; resolveNext() } }
                override fun onServiceResolved(i: NsdServiceInfo) {
                    main.post {
                        resolving = false
                        val id = i.attributes["id"]?.toString(Charsets.UTF_8)
                        val host = i.host?.hostAddress
                        if (id != null && Peer.ID.matches(id) && host != null && Peer.validHost(host) && id != cluster.state.id) {
                            found[id] = Found(id, i.serviceName.removePrefix("Phone Server ").removePrefix("Phone Server "), host, i.port, System.currentTimeMillis())
                            cluster.onDiscovered(id, host, i.port)
                        }
                        resolveNext()
                    }
                }
            })
        } catch (_: Exception) { resolving = false; main.post(::resolveNext) }
    }

    /** Unregisters both service types (the discoverable-off path and [stop]). Main thread only. */
    private fun unadvertise() {
        registration?.let { try { nsd.unregisterService(it) } catch (_: Exception) {} }
        registration = null
        for (r in registrations) runCatching { nsd.unregisterService(r) }
        registrations.clear()
    }

    fun stop() = main.post {
        finish()
        unadvertise()
    }

    companion object {
        private const val TYPE = "_phoneserver._tcp"
        /** What phones before 1.0.34 announce and browse; kept so a mixed cluster still pairs. */
        private const val LEGACY_TYPE = "_phoneserver._tcp"
    }
}

