package dev.phoneserver

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Tailscale in userspace mode: joins the phone to a tailnet without root or a VPN slot.
 *
 * tailscaled forwards connections to the phone's Tailscale address to 127.0.0.1 on the same
 * port, so every module is reachable at 100.x.y.z:<port> (or <hostname>:<port> with MagicDNS).
 * DNS is the exception: an app can't listen on 53, so our tailscaled (patched, see
 * native/patches/tailscale-local-port-map.patch) sends port 53 to [DNS_PORT], where AdGuard
 * Home answers. Tailnet devices can then use the phone as their DNS server.
 * Settings are applied with `tailscale up --reset`, so the dashboard is the source of truth;
 * status is read straight from tailscaled's local API over its Unix socket.
 */
class Tailscale(private val p: Paths, private val c: Config) {
    val dir = File(p.root, "tailscale")
    private val socket = File(dir, "tailscaled.sock")
    private val authKeyFile = File(dir, "authkey")
    // Last-known-good settings and the armed dead-man rollback (IR-005). The snapshot stores
    // only whether an auth key is configured — never the key value itself.
    private val lastGoodFile = File(dir, "last-good.json")
    private val deadManFile = File(dir, "deadman.json")

    /**
     * Whether AdGuard filtering is wired into tailscaled's 100.100.100.100 resolver. Keyed off
     * the real module state (installed marker or AdGuard's config, not the legacy default-false
     * `adguard_enabled` preference, and the disabled flag) plus the live 1053 listener; the
     * reason is logged and exposed in /api/tailscale so a false gate is visible, never silent.
     */
    fun dnsPlan(): TailscaleDnsCore.Plan = TailscaleDnsCore.plan(
        adguardInstalled = File(p.root, "apps/adguard").exists() || ServiceNames.adguardReady(p),
        adguardEnabled = !c.isDisabled("adguard"),
        tailscaleEnabled = c.tailscaleEnabled,
        adguardRunning = ServiceNames.reachable(DNS_PORT, 300),
    )

    /** Full tailscaled environment: base dirs, the local port map and the DNS upstream override. */
    fun env(): Map<String, String> {
        val dnsProxyPort = DNS_PORT
        return mapOf(
            "TS_LOGS_DIR" to File(dir, "logs").path,
            "XDG_CACHE_HOME" to File(dir, "cache").path,
            "TS_LOCAL_PORT_MAP" to "53=$dnsProxyPort",
        ) + TailscaleDnsCore.environment(dnsPlan())
    }

    fun spec(): Spec {
        dir.mkdirs()
        val proxy = if (c.tailscaleProxy) listOf(
            "--socks5-server=127.0.0.1:$PROXY_PORT", "--outbound-http-proxy-listen=127.0.0.1:$PROXY_PORT",
        ) else emptyList()
        // Route DNS (53) straight to AdGuard Home (1053). The patched tailscaled
        // dials the loopback backend from a per-client loopback address (derived
        // from the client's tailnet IP) so AdGuard can tell tailnet clients apart
        // instead of seeing 127.0.0.1 for every device.
        // 100.100.100.100 (tailscaled's userspace DNS proxy) must resolve through AdGuard on
        // 1053, not the tailnet/public upstreams. The native patch reads this env and replaces
        // the root resolver route; when AdGuard is missing/disabled no override is added so DNS
        // keeps working honestly without filtering (REQ-20261221-002).
        return Spec(
            "tailscaled",
            listOf(
                p.exe("tailscaled"), "--tun=userspace-networking", "--statedir=${dir.path}",
                "--socket=${socket.path}", "--port=0",
            ) + proxy,
            env(),
        )
    }

    /** Runs the CLI (tailscaled answers to the name "tailscale"); returns exit code and output. */
    private fun cli(args: List<String>, timeoutS: Long = 30): Pair<Int, String> {
        val proc = ProcessBuilder(listOf(File(p.bin, "tailscale").path, "--socket=${socket.path}") + args)
            .redirectErrorStream(true).apply { environment().putAll(p.env()) }.start()
        val out = StringBuilder()
        val reader = Thread { proc.inputStream.bufferedReader().forEachLine { synchronized(out) { out.appendLine(it) } } }
            .apply { isDaemon = true; start() }
        val done = proc.waitFor(timeoutS, TimeUnit.SECONDS)
        if (!done) proc.destroy()
        reader.join(1000)
        return (if (done) proc.exitValue() else -1) to synchronized(out) { out.toString().trim() }
    }

    /**
     * Applies the saved settings. Without an auth key this starts an interactive login: the
     * URL shows up in [status] for the user to open. Returns an error message, or null.
     */
    fun apply(): String? = synchronized(LOCK) {
        if (!waitForSocket()) return remember("tailscaled isn't running")
        val key = c.tailscaleAuthKey
        val running = state().optString("BackendState") == "Running"
        val dns = dnsPlan()
        runCatching { Jobs.line("Tailscale DNS: " + TailscaleDnsCore.describe(dns)) }
        val plan = TailscaleCore.plan(
            hasKey = key.isNotEmpty(), running = running,
            hostname = c.tailscaleHostname, routes = c.tailscaleRoutes,
            tags = c.tailscaleTags, exitNode = c.tailscaleExitNode,
            authKeyFile = authKeyFile.path,
        )
        // Only an explicitly provided key is written; a blank key never deletes the saved
        // file and never resets a running node (IR-005) — SET_ONLY keeps the current login.
        if (plan.mode == TailscaleCore.Mode.UP_WITH_KEY) {
            authKeyFile.writeText(key)
            authKeyFile.setReadable(false, false); authKeyFile.setReadable(true, true)
        }
        val (rc, out) = cli(plan.args, 60)
        // A timeout while waiting for the user to log in is expected.
        val loginPending = plan.mode == TailscaleCore.Mode.UP_INTERACTIVE &&
            ("To authenticate" in out || "timeout waiting" in out)
        if (rc != 0 && !loginPending) return remember(out.lines().lastOrNull { it.isNotBlank() } ?: "tailscale ${plan.mode} failed ($rc)")
        return remember(applyServe())
    }

    /** Publishes the dashboard over HTTPS on the tailnet (Serve) or the internet (Funnel). */
    private fun applyServe(): String? {
        if (state().optString("BackendState") != "Running") return null
        val port = c.dashboardPort.toString()
        val (rc, out) = when (c.tailscaleServe) {
            "tailnet" -> {
                cli(listOf("funnel", "reset"), 15)
                val served = cli(listOf("serve", "--bg", "--yes", port), 20)
                if (c.adguardTls) {
                    // AdGuard terminates TLS itself: DoT is a raw TCP pass-through and DoH goes
                    // to its HTTPS listener. The app's own DoH listener is skipped, so the two
                    // never compete for a port.
                    cli(listOf("serve", "--bg", "--yes", "--tcp=853", "tcp://127.0.0.1:${AdGuardTls.DOT_PORT}"), 20)
                    cli(listOf("serve", "--bg", "--yes", "--set-path=/dns-query", "http://127.0.0.1:${AdGuardTls.HTTPS_PORT}/dns-query"), 20)
                } else if (c.tailscaleDoh) {
                    // Fallback while AdGuard TLS is off: the app's loopback DoH listener.
                    cli(listOf("serve", "--bg", "--yes", "--set-path=${DohCore.PATH}", "http://127.0.0.1:${Doh.PORT}"), 20)
                }
                served
            }
            "funnel" -> cli(listOf("funnel", "--bg", "--yes", port), 20)
            else -> { cli(listOf("serve", "reset"), 15); return null }
        }
        if (rc == 0) return null
        // The CLI asks the admin to turn on HTTPS or Funnel for the tailnet and prints where.
        return out.lines().firstOrNull { "https://login.tailscale.com" in it }?.trim()?.let { "Needs a tailnet setting: $it" }
            ?: out.lines().lastOrNull { it.isNotBlank() } ?: "tailscale ${c.tailscaleServe} failed ($rc)"
    }

    fun logout(): String? = synchronized(LOCK) {
        if (!waitForSocket(2)) return "tailscaled isn't running"
        val (rc, out) = cli(listOf("logout"), 20)
        return remember(if (rc == 0) null else out.ifEmpty { "logout failed ($rc)" })
    }

    /** Fetches this node's HTTPS certificate for [dnsName] into [certFile]/[keyFile]. */
    fun cert(dnsName: String, certFile: File, keyFile: File): String? = synchronized(LOCK) {
        if (!waitForSocket()) return "tailscaled isn't running"
        val (rc, out) = cli(listOf("cert", "--cert-file=${certFile.path}", "--key-file=${keyFile.path}", dnsName), 60)
        if (rc == 0 && certFile.isFile && keyFile.isFile) return null
        // Some builds of tailscaled answer the CLI's cert request with a plain 404 even though
        // the LocalAPI can issue the pair. Ask the daemon directly and unpack its ZIP.
        val apiError = certViaApi(dnsName, certFile, keyFile)
        if (apiError == null) return null
        // Android builds compile the LocalAPI cert route out (ipn/localapi/cert.go is !android),
        // but tailscaled still fetches the certificate for HTTPS Serve. Reuse that cached pair.
        if (TailscaleCertCore.install(dir, dnsName, certFile, keyFile)) return null
        val resetServe = c.tailscaleServe == "off"
        try {
            cli(listOf("serve", "--bg", "--yes", c.dashboardPort.toString()), 30)
            repeat(40) {
                if (TailscaleCertCore.install(dir, dnsName, certFile, keyFile)) return null
                Thread.sleep(500)
            }
        } finally {
            // Don't leave Serve turned on when the user had it off.
            if (resetServe) cli(listOf("serve", "reset"), 15)
        }
        return "Tailscale didn't issue an HTTPS certificate for $dnsName. In the Tailscale admin " +
            "console open DNS and turn on HTTPS Certificates, then try again. ($apiError)"
    }

    /** Fetches the certificate pair from tailscaled's LocalAPI (a ZIP with .crt and .key). */
    private fun certViaApi(dnsName: String, certFile: File, keyFile: File): String? {
        val path = "/localapi/v0/cert/${java.net.URLEncoder.encode(dnsName, "UTF-8")}?type=pair"
        val (code, body) = request(path) ?: return "tailscaled isn't answering on its socket"
        if (code != 200) {
            val text = String(body, Charsets.UTF_8).trim().take(240)
            return "Tailscale couldn't issue a certificate (HTTP $code)${if (text.isEmpty()) "" else ": $text"}. Enable HTTPS Certificates in the Tailscale admin console → DNS."
        }
        var crt: ByteArray? = null
        var key: ByteArray? = null
        try {
            java.util.zip.ZipInputStream(body.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val bytes = zip.readBytes()
                    when {
                        entry.name.endsWith(".crt") || entry.name.endsWith(".pem") && crt == null -> crt = bytes
                        entry.name.endsWith(".key") -> key = bytes
                    }
                }
            }
        } catch (e: Exception) {
            return "Tailscale returned an unreadable certificate: ${e.message}"
        }
        if (crt == null || key == null) return "Tailscale returned no certificate pair"
        certFile.parentFile?.mkdirs()
        certFile.writeBytes(crt)
        keyFile.writeBytes(key)
        return null
    }

    private fun waitForSocket(seconds: Int = 20): Boolean {
        repeat(seconds * 4) {
            if (socket.exists() && get("/localapi/v0/status?peers=false") != null) return true
            Thread.sleep(250)
        }
        return false
    }

    private fun state() = get("/localapi/v0/status?peers=false")?.let(::JSONObject) ?: JSONObject()

    /** What the dashboard shows: login state, addresses, peers and the Serve address. */
    fun status(): JSONObject {
        val o = JSONObject().put("error", lastError ?: JSONObject.NULL)
        val raw = get("/localapi/v0/status") ?: return o.put("state", "Stopped")
        val s = JSONObject(raw)
        val self = s.optJSONObject("Self")
        val dns = self?.optString("DNSName").orEmpty().trimEnd('.')
        val peers = s.optJSONObject("Peer")
        val online = peers?.keys()?.asSequence()?.count { peers.getJSONObject(it).optBoolean("Online") } ?: 0
        o.put("state", s.optString("BackendState"))
            .put("authUrl", s.optString("AuthURL"))
            .put("ips", s.optJSONArray("TailscaleIPs") ?: org.json.JSONArray())
            .put("dnsName", dns)
            .put("tailnet", s.optJSONObject("CurrentTailnet")?.optString("Name").orEmpty())
            .put("peers", peers?.length() ?: 0)
            .put("peersOnline", online)
            .put("version", s.optString("Version"))
            .put("certDomains", s.optJSONArray("CertDomains") ?: org.json.JSONArray())
            .put("peersListed", org.json.JSONArray().apply {
                for ((name, ip) in listedPeers(s)) put(JSONObject().put("name", name).put("ip", ip))
            })
        runCatching {
            val plan = dnsPlan()
            o.put("dnsUpstream", plan.upstream ?: JSONObject.NULL)
                .put("dnsFiltered", plan.enabled)
                .put("dnsReason", plan.reason)
        }
        if (dns.isNotEmpty() && c.tailscaleServe != "off" && s.optString("BackendState") == "Running") o.put("serveUrl", "https://$dns")
        if (dns.isNotEmpty() && c.tailscaleServe == "tailnet" && c.tailscaleDoh) o.put("dohUrl", "https://$dns${DohCore.PATH}")
        s.optJSONArray("Health")?.let { o.put("health", it) }
        // Node-key watchdog: expiry/auth warnings and stale duplicate node names, derived
        // purely from fields already read here (KeyExpiry, BackendState, Health, peer names).
        val health = ArrayList<String>()
        s.optJSONArray("Health")?.let { arr ->
            for (i in 0 until arr.length()) {
                val entry = arr.opt(i)
                health += if (entry is JSONObject) entry.optString("text") else entry?.toString().orEmpty()
            }
        }
        val peerNames = ArrayList<String>()
        peers?.keys()?.asSequence()?.forEach { key ->
            val peer = peers.optJSONObject(key) ?: return@forEach
            peerNames += peer.optString("HostName").ifBlank { peer.optString("DNSName") }
        }
        val selfName = self?.optString("HostName").orEmpty().ifBlank { dns }
        val backendState = s.optString("BackendState")
        val keyExpiry = self?.optString("KeyExpiry").orEmpty()
        val watchdog = TailscaleCore.watchdog(
            keyExpiryIso = keyExpiry.ifEmpty { null },
            nowMs = System.currentTimeMillis(),
            backendState = backendState,
            authUrl = s.optString("AuthURL"),
            health = health,
            selfName = selfName,
            peerNames = peerNames,
        )
        o.put("keyExpiry", keyExpiry.ifEmpty { JSONObject.NULL })
            .put("keyExpiryDays", watchdog.keyExpiryDays ?: JSONObject.NULL)
            .put("keyWarning", watchdog.keyWarning ?: JSONObject.NULL)
            .put("authWarning", watchdog.authWarning ?: JSONObject.NULL)
            .put("duplicateNodes", org.json.JSONArray(watchdog.duplicateNodes))
            .put("warnings", org.json.JSONArray(watchdog.warnings))
        // A status check that finds the backend Running confirms a just-applied network
        // change (DeadManCore): the phone demonstrably still talks to the tailnet.
        noteBackendState(backendState)
        return o
    }

    // --- last-known-good snapshot, restore and the dead-man rollback (IR-005) ----------------
    //
    // Every network-settings save first snapshots the prior effective config (see [capture] /
    // [onSaved], called from the dashboard save paths). A network-fatal change additionally
    // arms a dead-man pending entry and an alarm (mirroring BootWatchdog's AlarmManager
    // pattern): if nothing confirms the change within DeadManCore.WINDOW_MS — a later status
    // check showing Running ([noteBackendState]) or POST /api/tailscale/confirm — the alarm
    // receiver re-applies the snapshot, unless the node is healthy at that moment.

    /** The effective config right now; only whether a key is set, never the key itself. */
    fun capture(): TailscaleCore.Snapshot = TailscaleCore.Snapshot(
        hostname = c.tailscaleHostname,
        routes = c.tailscaleRoutes,
        tags = c.tailscaleTags,
        serve = c.tailscaleServe,
        exitNode = c.tailscaleExitNode,
        proxy = c.tailscaleProxy,
        doh = c.tailscaleDoh,
        enabled = c.tailscaleEnabled,
        hasAuthKey = c.tailscaleAuthKey.isNotEmpty(),
        takenAtMs = System.currentTimeMillis(),
    )

    /**
     * Called after a settings save mutated [Config]: snapshots [before] as last-known-good
     * when anything changed, and arms the dead-man rollback for network-fatal changes. While
     * a rollback is already armed the older (pre-fatal) snapshot is kept, not overwritten.
     */
    fun onSaved(ctx: Context, before: TailscaleCore.Snapshot) {
        val after = capture()
        if (!TailscaleCore.needsSnapshot(before, after)) return
        synchronized(LOCK) {
            dir.mkdirs()
            val armed = loadPending() != null
            // A snapshot only counts as last-known-good from a config that was in use; merely
            // enabling the module must not overwrite a good enabled snapshot with a disabled one.
            if (!armed && (before.enabled || loadLastGood() == null)) writeLastGood(before)
            if (TailscaleCore.isNetworkFatal(before, after)) {
                val pending = DeadManCore.pending(System.currentTimeMillis())
                writePending(pending)
                scheduleDeadManAlarm(ctx, pending.deadlineMs)
                Jobs.line("Tailscale: network settings changed; rolling back in ${DeadManCore.WINDOW_MS / 1000}s unless the node stays connected")
            }
        }
    }

    /** The saved last-known-good snapshot as JSON for the dashboard, or null. No key value. */
    fun lastGoodJson(): JSONObject? = loadLastGood()?.let(::snapshotJson)

    /** The armed dead-man rollback for the dashboard (deadline and time left), or null. */
    fun deadManJson(): JSONObject? {
        val pending = loadPending() ?: return null
        val leftMs = (pending.deadlineMs - System.currentTimeMillis()).coerceAtLeast(0)
        return JSONObject()
            .put("deadline", pending.deadlineMs)
            .put("secondsLeft", leftMs / 1000)
            .put("windowSeconds", DeadManCore.WINDOW_MS / 1000)
    }

    /** Explicit confirmation from an authorized, freshly connected user; disarms the rollback. */
    fun confirmDeadMan(ctx: Context) {
        val wasArmed = synchronized(LOCK) {
            val armed = loadPending() != null
            if (armed) clearPendingLocked()
            armed
        }
        if (wasArmed) {
            cancelDeadManAlarm(ctx)
            Jobs.line("Tailscale: dead-man rollback confirmed by the user; keeping the new settings")
        }
    }

    /**
     * Re-applies the last-known-good snapshot to [Config]. Returns an error, or null. The
     * snapshot holds no key value: when it had a key and the setting now has none, the value
     * is re-read from the authkey file an earlier apply wrote (clearing the setting does not
     * delete that file); with no file either, the next apply starts the sign-in flow.
     * The caller applies/restarts afterwards, like the ordinary save path (proxy changes and
     * turning the module back on need a daemon restart).
     */
    fun restoreLastGood(ctx: Context): String? = synchronized(LOCK) {
        val good = loadLastGood() ?: return "No last-known-good Tailscale settings saved yet"
        applySnapshotLocked(ctx, good)
        null
    }

    /** Writes [good] into the config and disarms the dead-man rollback. Caller holds [LOCK]. */
    private fun applySnapshotLocked(ctx: Context, good: TailscaleCore.Snapshot) {
        c.tailscaleHostname = good.hostname
        c.tailscaleRoutes = good.routes
        c.tailscaleTags = good.tags
        c.tailscaleServe = good.serve
        c.tailscaleExitNode = good.exitNode
        c.tailscaleProxy = good.proxy
        c.tailscaleDoh = good.doh
        c.tailscaleEnabled = good.enabled
        // Decide with the same core plan apply() uses: only a restore that would log in with
        // a key needs the key value back, and it can only come from the existing authkey file.
        val running = state().optString("BackendState") == "Running"
        val hasKeyFile = authKeyFile.isFile && authKeyFile.length() > 0
        val plan = TailscaleCore.restorePlan(good, hasKeyFile, running, authKeyFile.path)
        if (plan.mode == TailscaleCore.Mode.UP_WITH_KEY && c.tailscaleAuthKey.isEmpty()) {
            val fromFile = runCatching { authKeyFile.readText() }.getOrDefault("").trim()
            if (fromFile.isNotEmpty()) c.tailscaleAuthKey = fromFile
        }
        clearPendingLocked()
        cancelDeadManAlarm(ctx)
        Jobs.line("Tailscale: restored last-known-good settings (${good.hostname}, serve=${good.serve}, key ${if (good.hasAuthKey) "kept" else "not configured"})")
    }

    /** Runs when the dead-man alarm fires: revert only if unconfirmed, past due and unhealthy. */
    fun onDeadManAlarm(ctx: Context) {
        synchronized(LOCK) {
            val pending = loadPending() ?: return
            val healthy = state().optString("BackendState") == "Running"
            when (DeadManCore.decide(System.currentTimeMillis(), pending, confirmed = false, healthy = healthy)) {
                DeadManCore.Decision.WAIT -> scheduleDeadManAlarm(ctx, pending.deadlineMs)
                DeadManCore.Decision.REVERT -> {
                    val good = loadLastGood()
                    if (good == null) {
                        clearPendingLocked()
                        Jobs.line("Tailscale: dead-man deadline passed but no last-known-good snapshot exists; keeping current settings")
                        return
                    }
                    val proxyBefore = c.tailscaleProxy
                    val enabledBefore = c.tailscaleEnabled
                    Jobs.line("Tailscale: no healthy connection within ${DeadManCore.WINDOW_MS / 1000}s of a network change; rolling back to last-known-good settings")
                    applySnapshotLocked(ctx, good)
                    // A proxy-flag or module on/off change needs the daemon restarted, exactly
                    // like the dashboard save path; anything else is a plain re-apply.
                    if (proxyBefore != c.tailscaleProxy || c.tailscaleEnabled != enabledBefore) {
                        ServerService.restart(ctx)
                    } else if (c.tailscaleEnabled) {
                        apply()
                    }
                }
                DeadManCore.Decision.CONFIRMED_KEEP, DeadManCore.Decision.KEEP_HEALTHY -> {
                    clearPendingLocked()
                    Jobs.line("Tailscale: rollback window passed with the node healthy; keeping the new settings")
                }
            }
        }
    }

    /** A Running backend on a fresh status check confirms an armed dead-man change. */
    private fun noteBackendState(backendState: String) {
        if (!DeadManCore.isConfirmed(backendState, lastError)) return
        if (loadPending() == null) return
        synchronized(LOCK) {
            if (loadPending() != null) {
                clearPendingLocked()
                Jobs.line("Tailscale: healthy status check confirmed the new settings; dead-man rollback cancelled")
            }
        }
    }

    // -- snapshot / pending persistence (boolean key presence only; never the key value) ---

    private fun snapshotJson(s: TailscaleCore.Snapshot): JSONObject = JSONObject()
        .put("hostname", s.hostname).put("routes", s.routes).put("tags", s.tags)
        .put("serve", s.serve).put("exitNode", s.exitNode).put("proxy", s.proxy)
        .put("doh", s.doh).put("enabled", s.enabled)
        .put("hasAuthKey", s.hasAuthKey)
        .put("takenAt", s.takenAtMs)

    private fun snapshotFromJson(o: JSONObject): TailscaleCore.Snapshot = TailscaleCore.Snapshot(
        hostname = o.optString("hostname"), routes = o.optString("routes"), tags = o.optString("tags"),
        serve = o.optString("serve", "off"), exitNode = o.optBoolean("exitNode"),
        proxy = o.optBoolean("proxy"), doh = o.optBoolean("doh"),
        enabled = o.optBoolean("enabled"), hasAuthKey = o.optBoolean("hasAuthKey"),
        takenAtMs = o.optLong("takenAt", 0),
    )

    private fun writeLastGood(s: TailscaleCore.Snapshot) {
        dir.mkdirs()
        writeDurably(lastGoodFile, snapshotJson(s).toString().toByteArray())
    }

    private fun loadLastGood(): TailscaleCore.Snapshot? {
        val text = runCatching { if (lastGoodFile.isFile) lastGoodFile.readText() else null }.getOrNull() ?: return null
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return null
        // A snapshot without a hostname is not a usable restore point.
        if (o.optString("hostname").isEmpty()) return null
        return snapshotFromJson(o)
    }

    private fun writePending(p: DeadManCore.Pending) {
        dir.mkdirs()
        val o = JSONObject().put("takenAt", p.takenAtMs).put("deadline", p.deadlineMs)
        writeDurably(deadManFile, o.toString().toByteArray())
    }

    private fun loadPending(): DeadManCore.Pending? {
        val text = runCatching { if (deadManFile.isFile) deadManFile.readText() else null }.getOrNull() ?: return null
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val deadline = o.optLong("deadline", 0)
        if (deadline <= 0) return null
        return DeadManCore.Pending(o.optLong("takenAt", 0), deadline)
    }

    /** Caller holds [LOCK] (or accepts a plain delete racing a writer). */
    private fun clearPendingLocked() {
        runCatching { deadManFile.delete() }
    }

    // -- alarm scheduling, mirroring BootWatchdog's setAndAllowWhileIdle pattern ------------

    private fun deadManIntent(ctx: Context) = PendingIntent.getBroadcast(
        ctx, DEAD_MAN_REQUEST_CODE,
        Intent(ctx, TailscaleDeadManReceiver::class.java).setAction(ACTION_DEAD_MAN),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun scheduleDeadManAlarm(ctx: Context, deadlineMs: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val delayMs = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(1_000)
        runCatching {
            am.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + delayMs,
                deadManIntent(ctx),
            )
        }
    }

    private fun cancelDeadManAlarm(ctx: Context) {
        runCatching { ctx.getSystemService(AlarmManager::class.java)?.cancel(deadManIntent(ctx)) }
    }

    /**
     * Tailnet devices that have an IPv4 address, as (name, 100.x.y.z). Read-only; used to
     * register each device as a named client in AdGuard Home. Empty if tailscaled is down.
     */
    fun peerAddresses(): List<Pair<String, String>> {
        val s = get("/localapi/v0/status")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyList()
        return listedPeers(s)
    }

    /** The (name, 100.x.y.z) pairs in a raw status body; IPv4 only, names from the device's host name. */
    private fun listedPeers(s: JSONObject): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        fun add(o: JSONObject?) {
            if (o == null) return
            val name = o.optString("HostName").ifBlank {
                o.optString("DNSName").trimEnd('.').substringBefore('.')
            }
            val ips = o.optJSONArray("TailscaleIPs") ?: return
            for (i in 0 until ips.length()) {
                val ip = ips.optString(i)
                if (ip.isEmpty() || ip.contains(':')) continue // IPv4 only
                out += (name.ifBlank { ip }) to ip
            }
        }
        add(s.optJSONObject("Self"))
        s.optJSONObject("Peer")?.let { peers -> peers.keys().forEach { add(peers.optJSONObject(it)) } }
        return out
    }

    /** GET on the local API over the Unix socket; null if tailscaled isn't answering. */
    private fun get(path: String): String? = request(path)?.let { (code, body) ->
        if (code == 200) String(body, Charsets.UTF_8) else null
    }

    /** A raw LocalAPI request: HTTP status and body bytes, or null when the socket is down. */
    private fun request(path: String): Pair<Int, ByteArray>? = try {
        LocalSocket().use { s ->
            s.connect(LocalSocketAddress(socket.path, LocalSocketAddress.Namespace.FILESYSTEM))
            s.soTimeout = 15000
            s.outputStream.write("GET $path HTTP/1.0\r\nHost: local-tailscaled.sock\r\n\r\n".toByteArray())
            val all = s.inputStream.readBytes()
            val split = indexOfHeaderEnd(all)
            if (split < 0) null else {
                val head = String(all, 0, split, Charsets.UTF_8)
                val code = head.substringBefore("\r\n").split(' ').getOrNull(1)?.toIntOrNull() ?: 0
                code to all.copyOfRange(split + 4, all.size)
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun indexOfHeaderEnd(b: ByteArray): Int {
        for (i in 0..b.size - 4) {
            if (b[i] == 13.toByte() && b[i + 1] == 10.toByte() && b[i + 2] == 13.toByte() && b[i + 3] == 10.toByte()) return i
        }
        return -1
    }

    companion object {
        const val PROXY_PORT = 1055
        /** Where AdGuard Home serves plain DNS; see apps.json. */
        const val DNS_PORT = 1053
        /** The dead-man alarm broadcast (see [TailscaleDeadManReceiver]); declared in the manifest. */
        const val ACTION_DEAD_MAN = "dev.phoneserver.TAILSCALE_DEADMAN"
        private const val DEAD_MAN_REQUEST_CODE = 0x5453
        private val LOCK = Any()

        /** The last error from applying settings, until the next successful apply. */
        @Volatile
        private var lastError: String? = null

        private fun remember(error: String?) = error.also { lastError = it }
    }
}

/** Fires when a network-fatal Tailscale change stayed unconfirmed past its dead-man window. */
class TailscaleDeadManReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Tailscale.ACTION_DEAD_MAN) return
        val pending = goAsync()
        Thread({
            try {
                Tailscale(Paths(context), Config(context)).onDeadManAlarm(context.applicationContext)
            } catch (e: Exception) {
                Jobs.line("Tailscale dead-man check failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }, "tailscale-deadman").apply { isDaemon = true; start() }
    }
}

