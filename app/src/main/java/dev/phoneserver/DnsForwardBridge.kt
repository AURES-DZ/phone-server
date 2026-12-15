package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.BindException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Android shell for [DnsForwardCore]: a LAN DNS listener (UDP + TCP on the same port)
 * forwarding every accepted query through the ordered upstream chain — AdGuard on
 * `127.0.0.1:1053` by default — so router-DHCP clients that query `<phone-IP>:53` reach
 * AdGuard (`docs/MODEM_HOME_NETWORK.md` sections 2/5/8; ROADMAP "LAN DNS forwarding on
 * port 53"). All wire decisions live in the core; this object only owns sockets, threads,
 * counters and prefs, mirroring [LocalAdbBridge]'s shape (device-local prefs file,
 * default OFF, `enabled`/`setEnabled`/`status`).
 *
 * This wave ships the bridge only — no dashboard endpoint and no settings UI yet (the
 * exact insertion points are listed in the wave report). Nothing starts unless
 * [setEnabled] was called on this phone; there is no remote enable path.
 *
 * Privilege honesty: [start] asks [DnsForwardCore.bindPlan] first. A high port binds
 * unrooted but `status().mode` stays `high-port` (it does NOT serve standard :53
 * clients); the :53 plan under the unrooted tier attempts one bind as-is and, when the
 * device refuses it ([BindException], the documented behaviour here), the bridge stops
 * with `unavailable-unprivileged` in [lastError] and nothing listening. The root tier is
 * an explicit caller input ([DnsForwardCore.PrivilegeTier.ROOT]); wiring it to a real
 * root probe plus a user "root mode" pref is follow-up integration — this wave passes
 * UNROOTED by default and never assumes root.
 *
 * Exposure: binding `0.0.0.0` makes this an open resolver for the LAN interfaces it is
 * reachable on — that is the item's purpose (router-DHCP clients), and it is also why
 * the defaults are defensive: per-source-IP rate limiting ([DnsForwardCore.bucketAllow],
 * silent drop over budget), a standard query-type/class allowlist, chain validation
 * against self-recursion, query counters in `status`, and `Jobs.line` audit only on
 * start/stop/bind-failure/chain-exhaustion (never per query). A loopback-only option
 * ([setConfig]'s `loopbackOnly`) confines the listener to this phone. The listener is
 * never forwarded from WAN by this wave; do not add a router port-forward to it without
 * a separate open-resolver review (`docs/MODEM_HOME_NETWORK.md` section 6).
 *
 * Threading: the UDP and TCP listeners each run on a daemon thread; every query gets one
 * short-lived daemon worker thread with a single outstanding upstream attempt at a time
 * (fresh upstream socket per attempt; see the core KDoc). [start]/[stop] only bind/close
 * sockets and are safe to call off the main thread; callers should still prefer a
 * background thread from any future endpoint handler.
 *
 * NOT VERIFIED on a device in this wave: that a second LAN client using the
 * DHCP-assigned DNS gets answers via a real :53 bind (needs root-tier success or an
 * explicitly configured high port on the phone) remains the device check. JVM tests
 * cover the core only; this threaded loop is intentionally thin over it.
 */
object DnsForwardBridge {

    private const val PREFS = "dns-forward"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PORT = "port"
    private const val KEY_LOOPBACK_ONLY = "loopback_only"
    private const val KEY_UPSTREAMS = "upstreams"

    const val DEFAULT_PORT = DnsForwardCore.STANDARD_DNS_PORT
    const val DEFAULT_UPSTREAMS_CSV = "127.0.0.1:1053"

    /** Per-upstream attempt budget (connect + read share the socket timeout). */
    private const val UPSTREAM_TIMEOUT_MS = 2_000

    /** Idle budget for one client TCP connection between framed messages. */
    private const val TCP_CLIENT_TIMEOUT_MS = 5_000

    private const val TCP_BACKLOG = 16

    /** Bucket-map prune trigger/start age (LAN source counts are tiny; this is a ceiling). */
    private const val BUCKET_PRUNE_TRIGGER = 512
    private const val BUCKET_PRUNE_AGE_MS = 60_000L

    @Volatile var lastError: String? = null

    private val lock = Any()
    private val bucketLock = Any()
    private val buckets = ConcurrentHashMap<String, DnsForwardCore.BucketState>()

    @Volatile private var running = false
    @Volatile private var boundMode = DnsForwardCore.BindMode.UNAVAILABLE
    @Volatile private var boundAddress = "0.0.0.0"
    @Volatile private var boundPort = 0
    @Volatile private var activeTier = DnsForwardCore.PrivilegeTier.UNROOTED
    @Volatile private var planReason: String? = null
    @Volatile private var chain: List<DnsForwardCore.Upstream> = emptyList()
    @Volatile private var lastLoggedError: String? = null

    private var udpSocket: DatagramSocket? = null
    private var tcpSocket: ServerSocket? = null

    private val queries = AtomicLong(0)
    private val forwarded = AtomicLong(0)
    private val droppedRate = AtomicLong(0)
    private val droppedBad = AtomicLong(0)

    // --- prefs (device-local file, LocalAdbBridge pattern; default off) ---------------------

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean =
        prefs(ctx.applicationContext).getBoolean(KEY_ENABLED, false)

    fun port(ctx: Context): Int = prefs(ctx.applicationContext).getInt(KEY_PORT, DEFAULT_PORT)

    fun loopbackOnly(ctx: Context): Boolean =
        prefs(ctx.applicationContext).getBoolean(KEY_LOOPBACK_ONLY, false)

    fun upstreamsCsv(ctx: Context): String =
        prefs(ctx.applicationContext).getString(KEY_UPSTREAMS, DEFAULT_UPSTREAMS_CSV)
            ?: DEFAULT_UPSTREAMS_CSV

    /**
     * Persists listener settings for the next [start] (no validation beyond the core's:
     * [DnsForwardCore.bindPlan] will refuse an unusable port honestly at start time).
     * If the bridge is running, it restarts onto the new settings immediately.
     */
    fun setConfig(ctx: Context, port: Int, loopbackOnly: Boolean, upstreams: String) {
        val app = ctx.applicationContext
        prefs(app).edit()
            .putInt(KEY_PORT, port)
            .putBoolean(KEY_LOOPBACK_ONLY, loopbackOnly)
            .putString(KEY_UPSTREAMS, upstreams)
            .apply()
        if (running) {
            stop()
            start(app, activeTier)
        }
    }

    /**
     * The on-device enable switch future UI must call (no UI in this wave). Device-local
     * only: nothing remote can set this. Enabling starts the listener now (binds only,
     * no network waits); disabling closes both sockets immediately.
     */
    fun setEnabled(ctx: Context, on: Boolean, tier: DnsForwardCore.PrivilegeTier = DnsForwardCore.PrivilegeTier.UNROOTED) {
        val app = ctx.applicationContext
        prefs(app).edit().putBoolean(KEY_ENABLED, on).apply()
        if (on) start(app, tier) else stop()
    }

    fun isRunning(): Boolean = running

    // --- lifecycle ---------------------------------------------------------------------------

    /**
     * Binds UDP+TCP on the configured port/address and starts both listener threads.
     * Returns true only when both sockets are actually bound and threads are live;
     * every failure path leaves nothing listening, sets [lastError] (and a sampled
     * `Jobs.line`) and returns false — see the class KDoc for the privilege cases.
     * Idempotent while running.
     */
    fun start(ctx: Context, tier: DnsForwardCore.PrivilegeTier = DnsForwardCore.PrivilegeTier.UNROOTED): Boolean {
        val app = ctx.applicationContext
        synchronized(lock) {
            if (running) return true
            activeTier = tier
            val plan = DnsForwardCore.bindPlan(port(app), tier, loopbackOnly(app))
            planReason = plan.reason
            if (!plan.attemptBind) {
                lastError = plan.reason
                logSampled("dns-forward: ${plan.reason}")
                return false
            }
            val configured = DnsForwardCore.parseUpstreams(upstreamsCsv(app))
                .ifEmpty { DnsForwardCore.defaultChain() }
            val validation = DnsForwardCore.validateChain(configured, plan.bindAddress, plan.bindPort)
            if (!validation.ok) {
                lastError = "DNS forwarding not started: the upstream chain was refused " +
                    "(${validation.error}); check the configured upstreams — the chain " +
                    "must be non-empty and must never point back at this listener."
                logSampled("dns-forward: ${lastError}")
                return false
            }
            chain = validation.upstreams
            val address = try {
                InetAddress.getByName(plan.bindAddress)
            } catch (e: IOException) {
                lastError = "DNS forwarding not started: cannot resolve bind address " +
                    "${plan.bindAddress} (${e.message ?: e.javaClass.simpleName})."
                logSampled("dns-forward: ${lastError}")
                return false
            }
            var udp: DatagramSocket? = null
            var tcp: ServerSocket? = null
            try {
                udp = DatagramSocket(plan.bindPort, address)
                tcp = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(address, plan.bindPort), TCP_BACKLOG)
                }
            } catch (e: BindException) {
                closeQuietly(udp)
                closeQuietly(tcp)
                boundMode = DnsForwardCore.BindMode.UNAVAILABLE
                lastError = if (plan.bindPort < 1024) {
                    "unavailable-unprivileged: cannot bind ${plan.bindAddress}:${plan.bindPort} " +
                        "(${e.message ?: "permission denied"}) — unrooted Android refuses " +
                        "privileged ports, so nothing is listening and LAN clients querying " +
                        "port 53 will not be answered. Configure a high port explicitly or " +
                        "enable the root tier; no fallback port was substituted."
                } else {
                    "cannot bind ${plan.bindAddress}:${plan.bindPort} " +
                        "(${e.message ?: "address in use"}); nothing is listening."
                }
                logSampled("dns-forward: ${lastError}")
                return false
            } catch (e: IOException) {
                closeQuietly(udp)
                closeQuietly(tcp)
                boundMode = DnsForwardCore.BindMode.UNAVAILABLE
                lastError = "cannot bind ${plan.bindAddress}:${plan.bindPort} " +
                    "(${e.message ?: e.javaClass.simpleName}); nothing is listening."
                logSampled("dns-forward: ${lastError}")
                return false
            }
            udpSocket = udp
            tcpSocket = tcp
            boundAddress = plan.bindAddress
            boundPort = plan.bindPort
            // A successful probe bind under a plan that expected refusal (unrooted :53 on a
            // permissive device) really is a direct low-port listener now — say so plainly.
            boundMode = if (plan.mode == DnsForwardCore.BindMode.UNAVAILABLE) {
                DnsForwardCore.BindMode.DIRECT53
            } else {
                plan.mode
            }
            running = true
            lastError = null
            lastLoggedError = null
            val udpLive = udpSocket!!
            val tcpLive = tcpSocket!!
            Thread({ udpLoop(udpLive) }, "dns-forward-udp").apply { isDaemon = true }.start()
            Thread({ tcpLoop(tcpLive) }, "dns-forward-tcp").apply { isDaemon = true }.start()
            Jobs.line(
                "dns-forward: listening on $boundAddress:$boundPort (mode ${boundMode.wireName}, " +
                    "tier ${tier.wireName}) upstreams ${chain.joinToString(",") { DnsForwardCore.wire(it) }}",
            )
            return true
        }
    }

    /** Closes both listeners; worker threads exit as their sockets fail. Safe to repeat. */
    fun stop() {
        synchronized(lock) {
            val wasRunning = running
            running = false
            closeQuietly(udpSocket)
            closeQuietly(tcpSocket)
            udpSocket = null
            tcpSocket = null
            boundMode = DnsForwardCore.BindMode.UNAVAILABLE
            if (wasRunning) Jobs.line("dns-forward: stopped")
        }
    }

    private fun closeQuietly(socket: DatagramSocket?) {
        if (socket != null) try { socket.close() } catch (_: IOException) {}
    }

    private fun closeQuietly(socket: ServerSocket?) {
        if (socket != null) try { socket.close() } catch (_: IOException) {}
    }

    private fun closeQuietly(socket: Socket?) {
        if (socket != null) try { socket.close() } catch (_: IOException) {}
    }

    /** Audit without spam: `Jobs.line` only when the message last logged changed. */
    private fun logSampled(message: String) {
        if (message != lastLoggedError) {
            lastLoggedError = message
            Jobs.line(message)
        }
    }

    // --- status ------------------------------------------------------------------------------

    /**
     * Everything a future status endpoint needs, honestly: `mode` is `high-port` for a
     * high-port listener (never presented as standard :53 serving), `unavailable` when
     * nothing is bound. Before the first start attempt in this process, address/port are
     * the configured display values and counters are zero.
     */
    fun status(ctx: Context): JSONObject {
        val app = ctx.applicationContext
        val attempted = planReason != null || running
        val displayAddress = if (attempted) boundAddress else if (loopbackOnly(app)) "127.0.0.1" else "0.0.0.0"
        val displayPort = if (attempted) boundPort else port(app)
        val wire = JSONArray()
        val shown = if (chain.isNotEmpty()) chain else DnsForwardCore.parseUpstreams(upstreamsCsv(app))
            .ifEmpty { DnsForwardCore.defaultChain() }
        for (u in shown) wire.put(DnsForwardCore.wire(u))
        return JSONObject()
            .put("running", running)
            .put("enabled", enabled(app))
            .put("bindAddress", displayAddress)
            .put("bindPort", displayPort)
            .put("mode", boundMode.wireName)
            .put("tier", activeTier.wireName)
            .put("planReason", planReason ?: JSONObject.NULL)
            .put("upstreams", wire)
            .put("queries", queries.get())
            .put("forwarded", forwarded.get())
            .put("droppedRate", droppedRate.get())
            .put("droppedBad", droppedBad.get())
            .put("lastError", lastError ?: JSONObject.NULL)
    }

    // --- listener loops ------------------------------------------------------------------------

    private fun udpLoop(socket: DatagramSocket) {
        val buffer = ByteArray(DnsForwardCore.MAX_UDP_PACKET)
        val packet = DatagramPacket(buffer, buffer.size)
        while (running) {
            packet.length = buffer.size
            try {
                socket.receive(packet)
            } catch (_: SocketException) {
                if (!running) break else continue
            } catch (_: IOException) {
                if (!running) break else continue
            }
            val bytes = packet.data.copyOf(packet.length)
            val from = packet.address
            val fromPort = packet.port
            val sourceKey = from.hostAddress ?: "unknown"
            Thread({
                handleQuery(bytes, sourceKey, useTcp = false) { reply ->
                    try {
                        socket.send(DatagramPacket(reply, reply.size, from, fromPort))
                    } catch (_: IOException) {
                        // Listener stopped mid-answer; the client simply retries.
                    }
                }
            }, "dns-forward-query").apply { isDaemon = true }.start()
        }
    }

    private fun tcpLoop(server: ServerSocket) {
        while (running) {
            val client = try {
                server.accept()
            } catch (_: SocketException) {
                if (!running) break else continue
            } catch (_: IOException) {
                if (!running) break else continue
            }
            Thread({ handleTcpClient(client) }, "dns-forward-tcp-client").apply { isDaemon = true }.start()
        }
    }

    /** One client connection: sequential framed messages until EOF, timeout or bad framing. */
    private fun handleTcpClient(client: Socket) {
        try {
            client.soTimeout = TCP_CLIENT_TIMEOUT_MS
            val input = client.inputStream
            val out = client.outputStream
            val sourceKey = client.inetAddress?.hostAddress ?: "unknown"
            while (running) {
                val header = readExactOrNull(input, 2) ?: break
                val length = DnsForwardCore.tcpMessageLength(header) ?: break
                if (length > DnsForwardCore.MAX_TCP_MESSAGE) break
                val message = readExactOrNull(input, length) ?: break
                var replyBytes: ByteArray? = null
                try {
                    handleQuery(message, sourceKey, useTcp = true) { replyBytes = it }
                } catch (_: Throwable) {
                    break
                }
                val reply = replyBytes ?: continue
                val framed = DnsForwardCore.frameTcp(reply) ?: break
                out.write(framed)
                out.flush()
            }
        } catch (_: IOException) {
            // Client went away or the listener stopped; nothing to report per connection.
        } finally {
            closeQuietly(client)
        }
    }

    private fun readExactOrNull(input: InputStream, count: Int): ByteArray? {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(out, offset, count - offset)
            if (read < 0) return null
            offset += read
        }
        return out
    }

    // --- per-query path (all decisions delegated to DnsForwardCore) ----------------------------

    private fun handleQuery(
        bytes: ByteArray,
        sourceKey: String,
        useTcp: Boolean,
        reply: (ByteArray) -> Unit,
    ) {
        queries.incrementAndGet()
        val parsed = DnsForwardCore.parseQuery(bytes)
        if (parsed == null) {
            droppedBad.incrementAndGet()
            return
        }
        if (!DnsForwardCore.isAllowedQueryType(parsed.question.qtype) ||
            !DnsForwardCore.isAllowedQueryClass(parsed.question.qclass)
        ) {
            droppedBad.incrementAndGet()
            DnsForwardCore.buildServfailResponse(bytes, parsed)?.let(reply)
            return
        }
        if (!rateAllow(sourceKey)) {
            droppedRate.incrementAndGet()
            return
        }
        val links = chain
        var index = 0
        var lastWord = "no-upstream"
        while (index < links.size) {
            val (response, kind) = exchange(bytes, parsed.id, links[index], useTcp)
            val decision = DnsForwardCore.decide(index, links.size, kind)
            when (decision.action) {
                DnsForwardCore.Action.ACCEPT -> {
                    forwarded.incrementAndGet()
                    if (response != null) reply(response)
                    return
                }
                DnsForwardCore.Action.TRY_NEXT -> {
                    lastWord = decision.error ?: kind.errorWord
                    index++
                }
                DnsForwardCore.Action.FAIL -> {
                    lastWord = decision.error ?: kind.errorWord
                    index = links.size
                }
            }
        }
        lastError = "dns-forward: all ${links.size} upstream(s) failed ($lastWord) for " +
            "${parsed.question.qname} type ${parsed.question.qtype}"
        logSampled(lastError ?: "dns-forward: upstream chain failed")
        DnsForwardCore.buildServfailResponse(bytes, parsed)?.let(reply)
    }

    /** One upstream attempt over the client's transport; never throws. */
    private fun exchange(
        queryBytes: ByteArray,
        clientId: Int,
        upstream: DnsForwardCore.Upstream,
        useTcp: Boolean,
    ): Pair<ByteArray?, DnsForwardCore.AttemptKind> = if (useTcp) {
        exchangeTcp(queryBytes, clientId, upstream)
    } else {
        exchangeUdp(queryBytes, clientId, upstream)
    }

    private fun exchangeUdp(
        queryBytes: ByteArray,
        clientId: Int,
        upstream: DnsForwardCore.Upstream,
    ): Pair<ByteArray?, DnsForwardCore.AttemptKind> {
        var socket: DatagramSocket? = null
        var result: Pair<ByteArray?, DnsForwardCore.AttemptKind> =
            null to DnsForwardCore.AttemptKind.IO_ERROR
        try {
            val address = InetAddress.getByName(upstream.host)
            val ds = DatagramSocket().also { socket = it }
            ds.soTimeout = UPSTREAM_TIMEOUT_MS
            val out = DnsForwardCore.buildUpstreamQuery(queryBytes)
            ds.send(DatagramPacket(out, out.size, address, upstream.port))
            val buffer = ByteArray(DnsForwardCore.MAX_UDP_PACKET)
            val packet = DatagramPacket(buffer, buffer.size)
            ds.receive(packet)
            val response = packet.data.copyOf(packet.length)
            val check = DnsForwardCore.validateResponse(clientId, response)
            result = mappedResponse(check, response)
        } catch (_: SocketTimeoutException) {
            result = null to DnsForwardCore.AttemptKind.TIMEOUT
        } catch (_: IOException) {
            result = null to DnsForwardCore.AttemptKind.IO_ERROR
        } finally {
            closeQuietly(socket)
        }
        return result
    }

    private fun exchangeTcp(
        queryBytes: ByteArray,
        clientId: Int,
        upstream: DnsForwardCore.Upstream,
    ): Pair<ByteArray?, DnsForwardCore.AttemptKind> {
        var socket: Socket? = null
        var result: Pair<ByteArray?, DnsForwardCore.AttemptKind> =
            null to DnsForwardCore.AttemptKind.IO_ERROR
        try {
            val address = InetAddress.getByName(upstream.host)
            val framed = DnsForwardCore.frameTcp(DnsForwardCore.buildUpstreamQuery(queryBytes))
            if (framed == null) {
                result = null to DnsForwardCore.AttemptKind.BAD_RESPONSE
            } else {
                val s = Socket().also { socket = it }
                s.connect(InetSocketAddress(address, upstream.port), UPSTREAM_TIMEOUT_MS)
                s.soTimeout = UPSTREAM_TIMEOUT_MS
                val out: OutputStream = s.outputStream
                out.write(framed)
                out.flush()
                val input = s.inputStream
                val header = readExactOrNull(input, 2)
                val length = header?.let { DnsForwardCore.tcpMessageLength(it) }
                val response = if (header == null || length == null) {
                    null
                } else {
                    readExactOrNull(input, length)
                }
                result = if (response == null) {
                    null to if (header != null && length == null) {
                        DnsForwardCore.AttemptKind.BAD_RESPONSE
                    } else {
                        DnsForwardCore.AttemptKind.IO_ERROR
                    }
                } else {
                    val check = DnsForwardCore.validateResponse(
                        clientId, response, DnsForwardCore.MAX_TCP_MESSAGE,
                    )
                    mappedResponse(check, response)
                }
            }
        } catch (_: SocketTimeoutException) {
            result = null to DnsForwardCore.AttemptKind.TIMEOUT
        } catch (_: IOException) {
            result = null to DnsForwardCore.AttemptKind.IO_ERROR
        } finally {
            closeQuietly(socket)
        }
        return result
    }

    /** Valid-but-failover-worthy rcodes become attempt kinds; only SUCCESS carries bytes. */
    private fun kindOf(check: DnsForwardCore.ResponseCheck): DnsForwardCore.AttemptKind = when {
        !check.valid -> DnsForwardCore.AttemptKind.BAD_RESPONSE
        check.rcode == 2 -> DnsForwardCore.AttemptKind.SERVFAIL
        check.rcode == 5 -> DnsForwardCore.AttemptKind.REFUSED
        else -> DnsForwardCore.AttemptKind.SUCCESS
    }

    private fun mappedResponse(
        check: DnsForwardCore.ResponseCheck,
        response: ByteArray,
    ): Pair<ByteArray?, DnsForwardCore.AttemptKind> {
        val kind = kindOf(check)
        return (if (kind == DnsForwardCore.AttemptKind.SUCCESS) response else null) to kind
    }

    private fun rateAllow(sourceKey: String): Boolean = synchronized(bucketLock) {
        val now = System.currentTimeMillis()
        val (allowed, next) = DnsForwardCore.bucketAllow(
            buckets[sourceKey],
            DnsForwardCore.RATE_CAPACITY,
            DnsForwardCore.RATE_REFILL_PER_SEC,
            now,
        )
        buckets[sourceKey] = next
        if (buckets.size > BUCKET_PRUNE_TRIGGER) {
            val stale = buckets.entries
                .filter { now - it.value.lastMs > BUCKET_PRUNE_AGE_MS }
                .map { it.key }
            stale.forEach { buckets.remove(it) }
        }
        allowed
    }
}
