package dev.phoneserver

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit

/**
 * Wake-on-direct-access gateway for a hibernation-sleeping module (ROADMAP
 * "Hibernation wake for direct module access (gateway path)").
 *
 * Why this exists: wave-16 hibernation wakes a sleeping module only at the dashboard
 * Open choke point (`Dashboard.wakeSleeping`). A client dialing the module's own port
 * directly (bookmarked LAN/tailnet URL, Caddy ingress connecting to 127.0.0.1:<port>)
 * never passes that gate, so `IdlePolicyCore.decide` refuses to sleep any direct-port
 * element (`directPortUngated`). This gateway is the missing front door: while a
 * module sleeps, a plain `java.net` listener owned by the app process holds its port
 * (wildcard bind, mirroring how the Alpine daemons themselves bind 0.0.0.0), and the
 * first accepted connection runs the wake sequence below and then splices the client
 * through to the real module. Pure JVM sockets only — no Android imports — so the
 * whole lifecycle is unit-tested with real loopback sockets (ModuleWakeGatewayTest).
 *
 * Registration lifecycle (owned by Dashboard, the only caller that registers):
 * 1. An element sleeps only after `Supervisor.Daemon.sleepNow` succeeds AND the module
 *    port is verified released (`Dashboard.sleepApp`); only then does Dashboard
 *    register this gateway for that port. If the bind fails there, sleepApp rolls the
 *    daemons back awake instead of leaving a sleeping module nobody can wake.
 * 2. On the first accepted connection a single-flight wake episode starts (see below).
 *    On success the gateway is fully removed (`completeWake`): listener closed before
 *    the daemon binds, registry entry dropped, module owns its port again.
 * 3. On manual stop/remove Dashboard unregisters the gateway (`unregister`), which
 *    closes the listener and any spliced sockets and forgets the port.
 *
 * Bootstrap rule (the eligibility circle, resolved honestly): `holds(port)` below is
 * what `Dashboard.hibElement` feeds into `directPortUngated`. At boot nothing is
 * proven, so a direct-port module is NOT auto-sleep eligible — auto-sleep of a
 * never-manually-slept direct module stays blocked. The explicit first step is the
 * manual sleep action (`Dashboard.sleepModuleNow`): it waives only the direct-port
 * guard (every other policy guard still applies), sleeps the module and registers
 * this gateway — which records the port as *proven*. From then on `holds(port)` is
 * true for this process (live-fronted while sleeping, proven-rearmable while awake),
 * so the auto evaluator may sleep the module again later; each such sleep re-registers
 * a fresh gateway in sleepApp before direct clients can be stranded. The proven mark
 * is in-memory only: a process restart resets it and the manual first step is needed
 * again. That is deliberate — gateway reach of real module ports on a phone is only
 * proven by a device cycle, never claimed from CI.
 *
 * Wake episode sequence (first accepted socket):
 * accept -> trigger/join the single wake flight -> close the listener (freeing the
 * port BEFORE the daemon binds; a short accept-drain first collects connections the
 * kernel already queued, see [ACCEPT_POLL_MS]) -> poll 127.0.0.1:<port> every
 * [pollIntervalMs] up to [portReadyTimeoutMs] -> splice bytes both ways. Every socket
 * accepted into the episode joins the same flight and splices after it; connections
 * arriving after the listener closes are refused by the OS during the switch window
 * (documented: HTTP/Caddy clients retry, and the window ends the moment the module
 * binds). The wake itself is delegated to a callback supplied by Dashboard, which
 * runs the existing `wakeSleeping` single-flight — so direct, Open-click and explicit
 * wake requests all compose into one wake, and the `IdlePolicyCore.wakeDecision`
 * backoff/battery/thermal deferrals apply unchanged (the callback reports them).
 *
 * Failure semantics: a failing wake never loop-retries inside the gateway. The client
 * socket is closed, Dashboard's wake path has already audited the failure
 * (`hibernation.wake_failed` / `wake_deferred`), and the gateway re-arms its listener
 * so the *next* direct attempt can try again — subject to that same backoff. Only
 * gateway-detected failures (the module never started accepting on its port within
 * [portReadyTimeoutMs], or the wake callback threw) are reported through
 * [onWakeFailure], which Dashboard wires to the same `hibernation.wake_failed` audit
 * action. A gateway timeout after a reported-successful wake means the process is up
 * but not listening yet: if it binds later it owns the port directly (the re-arm bind
 * then fails quietly and this gateway drops out, keeping the proven mark).
 *
 * Caddy ingress needs no configuration change: Caddy reverse-proxies to
 * 127.0.0.1:<port>, and the wildcard listener accepts loopback connections exactly
 * like LAN ones, so the first Caddy-originated connection wakes and splices the same
 * way. TLS/HTTP semantics are untouched — bytes are spliced verbatim.
 */
class ModuleWakeGateway(
    /** Catalog app id this gateway fronts; handed to [wakeCallback] per episode. */
    val appId: String,
    /** The sleeping module's own port; the gateway listener binds this (wildcard). */
    val port: Int,
    /**
     * Starts (or joins) the module wake for [appId]. Dashboard supplies its existing
     * single-flight `wakeSleeping` adapted to [WakeResult]; that path owns the
     * wakeDecision backoff and audits its own failures, so this gateway does not
     * audit a `!ok` result again — it only closes the client and re-arms.
     */
    private val wakeCallback: (String) -> WakeResult,
    /**
     * Gateway-detected failures only (port-ready timeout / wake callback threw):
     * `(appId, reason)`. Dashboard audits these as `hibernation.wake_failed`.
     */
    private val onWakeFailure: (String, String) -> Unit = { _, _ -> },
    /** Hard cap for the port-ready poll after a successful wake callback (15 s in production). */
    private val portReadyTimeoutMs: Long = DEFAULT_PORT_READY_TIMEOUT_MS,
    /** Port-ready probe interval (100 ms in production). */
    private val pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
    /** Idle timeout for a spliced connection: no bytes either way for this long ends it. */
    private val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
    /**
     * Bind address; null binds the wildcard address (0.0.0.0, as the modules
     * themselves bind). Tests pass loopback or rely on the wildcard default.
     */
    private val bindAddress: InetAddress? = null,
) {
    /** Outcome of one wake attempt, as reported by the Dashboard-supplied callback. */
    data class WakeResult(val ok: Boolean, val reason: String, val latencyMs: Long = 0L)

    /** Result of [register]. */
    enum class RegisterResult { REGISTERED, ALREADY_HELD, INVALID_PORT, BIND_FAILED }

    /** True once this gateway must never listen again (unregistered / wake completed). */
    @Volatile private var stopped = false

    /** True once a wake completed for this instance: no listener, no re-arm. */
    @Volatile private var finished = false

    private val listenLock = Any()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var listenerLatch = CountDownLatch(0)

    private val wakeLock = Any()
    private var wakeFuture: CompletableFuture<WakeResult>? = null

    /** Accepted client sockets and spliced upstream sockets, closed wholesale by [stop]. */
    private val activeSockets: MutableSet<Socket> =
        Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())

    /** Test seam: client handlers that have joined (or started) the current wake flight. */
    private val joinedHandlers = AtomicInteger(0)
    internal fun joinedHandlerCount(): Int = joinedHandlers.get()

    /** Whether the underlying server socket is currently open and accepting. */
    fun isListening(): Boolean =
        !stopped && !finished && serverSocket?.let { !it.isClosed } == true

    /**
     * Binds the listener (wildcard unless [bindAddress] was given) and starts the
     * accept loop. Idempotent while already listening; refuses once stopped/finished
     * so a completed gateway can never sneak back onto the port. False on bind failure.
     */
    fun startListening(): Boolean {
        synchronized(listenLock) {
            if (stopped || finished) return false
            serverSocket?.takeIf { !it.isClosed }?.let { return true }
            val socket = try {
                val bound = if (bindAddress != null) {
                    ServerSocket(port, LISTEN_BACKLOG, bindAddress)
                } else {
                    ServerSocket(port, LISTEN_BACKLOG, InetAddress.getByName("0.0.0.0"))
                }
                bound.soTimeout = ACCEPT_POLL_MS.toInt()
                bound
            } catch (_: IOException) {
                return false
            }
            val latch = CountDownLatch(1)
            serverSocket = socket
            listenerLatch = latch
            Thread({ acceptLoop(socket, latch) }, "hib-gateway-$appId").apply {
                isDaemon = true
                start()
            }
            return true
        }
    }

    /** Closes the listener socket (idempotent). Accepted client sockets are untouched. */
    fun closeListener() {
        val socket = synchronized(listenLock) { serverSocket }
        runCatching { socket?.close() }
        if (socket == null) listenerLatch.countDown()
    }

    /** Waits (bounded) for the accept loop to release the port. */
    fun awaitListenerClosed(timeoutMs: Long): Boolean {
        val socket = serverSocket
        if (socket == null || socket.isClosed) return true
        return try {
            listenerLatch.await(timeoutMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            serverSocket?.isClosed == true
        }
    }

    /**
     * Marks the wake complete: never listens or re-arms again, listener closed, but
     * sockets already accepted into the episode stay open so their splices proceed.
     */
    fun finishFronting() {
        finished = true
        closeListener()
    }

    /**
     * Full teardown (unregister / shutdown): listener closed, every accepted or
     * spliced socket closed, and any in-flight wake flight completed as failed so
     * waiting handlers release their clients at once instead of hanging.
     */
    fun stop() {
        stopped = true
        finished = true
        closeListener()
        val flight = synchronized(wakeLock) { wakeFuture }
        flight?.complete(WakeResult(false, REASON_STOPPED, 0L))
        // Weakly-consistent set snapshot can race handler threads removing sockets.
        val sockets = runCatching { activeSockets.toList() }.getOrDefault(emptyList())
        for (socket in sockets) runCatching { socket.close() }
    }

    private fun acceptLoop(socket: ServerSocket, latch: CountDownLatch) {
        try {
            while (!stopped && !finished) {
                val client = try {
                    socket.accept()
                } catch (_: SocketTimeoutException) {
                    // Poll tick: once a wake episode has started, a quiet accept
                    // timeout means the kernel queue is drained — close the listener
                    // so the module can bind. Before any wake, just keep waiting.
                    if (synchronized(wakeLock) { wakeFuture } != null) break
                    continue
                } catch (_: IOException) {
                    break // listener closed (wake start, finish, or stop)
                }
                activeSockets.add(client)
                Thread({ handleClient(client) }, "hib-gateway-client-$appId").apply {
                    isDaemon = true
                    start()
                }
            }
        } finally {
            runCatching { socket.close() }
            synchronized(listenLock) {
                if (serverSocket === socket) serverSocket = null
            }
            latch.countDown()
        }
    }

    /**
     * One accepted direct connection: join (or start) the single wake flight, then
     * splice to the module. On any failure the client socket is simply closed — the
     * audit record is Dashboard's (see [wakeCallback]) or [onWakeFailure]'s.
     */
    private fun handleClient(client: Socket) {
        try {
            val flight = initiateWake()
            joinedHandlers.incrementAndGet()
            val result = try {
                flight.get(portReadyTimeoutMs + HANDLER_SLACK_MS, TimeUnit.MILLISECONDS)
            } catch (_: Exception) {
                WakeResult(false, REASON_TIMEOUT, 0L)
            }
            if (!result.ok || stopped) return
            val upstream = Socket()
            activeSockets.add(upstream)
            try {
                // The coordinator's port-ready poll just succeeded, so this connect
                // is expected to land immediately; the timeout only bounds a race
                // where the module died between poll and splice.
                upstream.connect(
                    InetSocketAddress(LOOPBACK, port),
                    CONNECT_TIMEOUT_MS.toInt(),
                )
            } catch (_: IOException) {
                runCatching { upstream.close() }
                activeSockets.remove(upstream)
                return
            }
            splice(client, upstream)
        } catch (_: Exception) {
            // Nothing surfaces to the client beyond the close in finally.
        } finally {
            joinedHandlers.decrementAndGet()
            activeSockets.remove(client)
            runCatching { client.close() }
        }
    }

    private fun initiateWake(): CompletableFuture<WakeResult> {
        synchronized(wakeLock) {
            wakeFuture?.let { return it }
            val flight = CompletableFuture<WakeResult>()
            wakeFuture = flight
            Thread({ runWakeEpisode(flight) }, "hib-gateway-wake-$appId").apply {
                isDaemon = true
                start()
            }
            return flight
        }
    }

    /**
     * The wake coordinator: exactly one callback invocation per episode. The listener
     * closes while the callback runs (accept-drain above), freeing the port before
     * the daemon binds; the port-ready poll only starts once the listener is
     * confirmed closed, so a probe can never mistake this gateway for the module.
     */
    private fun runWakeEpisode(flight: CompletableFuture<WakeResult>) {
        var result: WakeResult
        var gatewayFailure: String? = null
        try {
            result = wakeCallback(appId)
        } catch (_: Exception) {
            result = WakeResult(false, REASON_WAKE_ERROR, 0L)
            gatewayFailure = REASON_WAKE_ERROR
        }
        if (result.ok) {
            if (!awaitListenerClosed(LISTENER_CLOSE_WAIT_MS)) {
                closeListener()
                awaitListenerClosed(LISTENER_CLOSE_WAIT_MS)
            }
            if (!awaitPortReady()) {
                result = WakeResult(false, REASON_TIMEOUT, 0L)
                gatewayFailure = REASON_TIMEOUT
            }
        }
        flight.complete(result)
        if (result.ok) {
            completeWake(this)
        } else {
            gatewayFailure?.let { reason -> runCatching { onWakeFailure(appId, reason) } }
            rearm()
        }
    }

    /** Probes 127.0.0.1:[port] until something accepts or the hard cap elapses. */
    private fun awaitPortReady(): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(portReadyTimeoutMs)
        while (System.nanoTime() < deadline) {
            if (stopped) return false
            val probe = Socket()
            try {
                probe.connect(
                    InetSocketAddress(LOOPBACK, port),
                    pollIntervalMs.toInt().coerceIn(CONNECT_TIMEOUT_MS_RANGE),
                )
                return true
            } catch (_: IOException) {
                // Module not bound yet; fall through to the poll sleep.
            } finally {
                runCatching { probe.close() }
            }
            try {
                Thread.sleep(pollIntervalMs.coerceAtLeast(1L))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return false
    }

    /**
     * After a failed episode the module is still sleeping (Dashboard re-slept it, or
     * deferred the wake), so re-bind the listener for the next direct attempt. This
     * never retries the wake itself — backoff still owns retries. If the port is now
     * taken (a late-binding module, say), the gateway quietly drops out of the
     * registry and the module simply owns its port.
     */
    private fun rearm() {
        if (stopped || finished) return
        synchronized(wakeLock) { wakeFuture = null }
        if (!ensureRegistered(this)) {
            removeLive(port, this)
        }
    }

    /**
     * Bidirectional byte splice with half-close propagation and an idle timeout:
     * EOF on one side shuts down the opposite output (so a client that half-closes
     * after its request still reads the full reply); an idle timeout or I/O error
     * closes both sockets, which also unblocks the sibling pump.
     */
    private fun splice(client: Socket, upstream: Socket) {
        try {
            client.soTimeout = idleTimeoutMs.toInt().coerceAtLeast(1)
            upstream.soTimeout = idleTimeoutMs.toInt().coerceAtLeast(1)
        } catch (_: IOException) {
            return
        }
        val pumps = listOf(
            Thread({ pump(client, upstream) }, "hib-gateway-pump-in").apply {
                isDaemon = true
                start()
            },
            Thread({ pump(upstream, client) }, "hib-gateway-pump-out").apply {
                isDaemon = true
                start()
            },
        )
        try {
            for (pumpThread in pumps) {
                var joined = false
                while (!joined) {
                    try {
                        pumpThread.join()
                        joined = true
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        runCatching { client.close() }
                        runCatching { upstream.close() }
                        joined = pumpThread.isAlive.not()
                    }
                }
            }
        } finally {
            activeSockets.remove(upstream)
            runCatching { upstream.close() }
            runCatching { client.close() }
        }
    }

    private fun pump(from: Socket, to: Socket) {
        val input: InputStream
        val output: OutputStream
        try {
            input = from.getInputStream()
            output = to.getOutputStream()
        } catch (_: IOException) {
            closeBoth(from, to)
            return
        }
        val buffer = ByteArray(PUMP_BUFFER_BYTES)
        try {
            while (true) {
                val read = input.read(buffer)
                if (read < 0) {
                    // Half-close: signal EOF to the peer without tearing down the
                    // reverse direction, which may still deliver a reply.
                    runCatching { to.shutdownOutput() }
                    return
                }
                if (read > 0) {
                    output.write(buffer, 0, read)
                    output.flush()
                }
            }
        } catch (_: SocketTimeoutException) {
            closeBoth(from, to) // idle timeout ends the splice
        } catch (_: IOException) {
            closeBoth(from, to)
        }
    }

    private fun closeBoth(a: Socket, b: Socket) {
        runCatching { a.close() }
        runCatching { b.close() }
    }

    companion object {
        /** Production port-ready hard cap (IdlePolicyCore.WAKE_HARD_CAP_MS, passed explicitly by Dashboard). */
        const val DEFAULT_PORT_READY_TIMEOUT_MS = 15_000L

        /** Production port-ready probe interval. */
        const val DEFAULT_POLL_INTERVAL_MS = 100L

        /** Production spliced-connection idle timeout. */
        const val DEFAULT_IDLE_TIMEOUT_MS = 60_000L

        const val REASON_TIMEOUT = "timeout"
        const val REASON_WAKE_ERROR = "wake-error"
        const val REASON_STOPPED = "stopped"

        private const val LISTEN_BACKLOG = 50

        /**
         * Accept poll tick. While a wake episode runs, this many ms without a queued
         * connection closes the listener (the drain grace for connections that
         * already completed their handshake into the kernel backlog).
         */
        private const val ACCEPT_POLL_MS = 250L

        /** Bounded wait for the listener to release the port before probing. */
        private const val LISTENER_CLOSE_WAIT_MS = 1_000L

        /** Upstream connect timeout when splicing after a successful port-ready poll. */
        private const val CONNECT_TIMEOUT_MS = 2_000L

        private val CONNECT_TIMEOUT_MS_RANGE = 100..5_000

        /** Extra handler patience beyond the port-ready cap (the wake callback has its own 15 s cap). */
        private const val HANDLER_SLACK_MS = 30_000L

        private const val PUMP_BUFFER_BYTES = 16 * 1024

        private val LOOPBACK: InetAddress = InetAddress.getByName("127.0.0.1")

        private val registryLock = Any()

        /** Live gateways by port. */
        private val live = ConcurrentHashMap<Int, ModuleWakeGateway>()

        /**
         * Ports this process has successfully fronted at least once (the bootstrap
         * "proven" mark: see the class doc). Cleared with the live entry on
         * [unregister], kept across a completed wake so auto-eligibility survives
         * until the next sleep re-registers a gateway.
         */
        private val provenPorts: MutableSet<Int> =
            Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())

        /**
         * Registers [gateway] as the front door for its port and starts listening.
         * The port must already be free (Dashboard registers only after the sleep
         * verified release); a bind failure registers nothing and proves nothing.
         */
        fun register(gateway: ModuleWakeGateway): RegisterResult {
            if (gateway.port !in 1..65535) return RegisterResult.INVALID_PORT
            synchronized(registryLock) {
                live[gateway.port]?.let { existing ->
                    if (existing !== gateway) return RegisterResult.ALREADY_HELD
                    val relistened = existing.startListening()
                    if (relistened) provenPorts.add(gateway.port)
                    return if (relistened) RegisterResult.REGISTERED else RegisterResult.BIND_FAILED
                }
                if (!gateway.startListening()) return RegisterResult.BIND_FAILED
                live[gateway.port] = gateway
                provenPorts.add(gateway.port)
                return RegisterResult.REGISTERED
            }
        }

        /** Re-ensures a known gateway is the live entry and listening (post-failure re-arm). */
        internal fun ensureRegistered(gateway: ModuleWakeGateway): Boolean {
            synchronized(registryLock) {
                val existing = live[gateway.port]
                if (existing != null && existing !== gateway) return false
                live[gateway.port] = gateway
                provenPorts.add(gateway.port)
                return gateway.startListening()
            }
        }

        /**
         * Whether direct traffic to [port] is gateway-fronted for eligibility
         * purposes: a gateway is live on the port now, or fronted it successfully
         * earlier in this process (proven — the next sleep re-registers before any
         * direct client can be stranded). This is the value Dashboard feeds into
         * `IdlePolicyCore.Element.directPortUngated` (negated).
         */
        fun holds(port: Int): Boolean =
            port in 1..65535 && (live.containsKey(port) || provenPorts.contains(port))

        /** Whether a gateway listener is actually accepting on [port] right now. */
        fun isListening(port: Int): Boolean = live[port]?.isListening() == true

        /** The live gateway for [port], if any. */
        fun gatewayFor(port: Int): ModuleWakeGateway? = live[port]

        /**
         * Removes [gateway] from the live registry after a completed wake (the module
         * owns its port again) and marks the instance finished. Already spliced
         * client sockets are preserved; only the listener is gone.
         */
        fun completeWake(gateway: ModuleWakeGateway) {
            synchronized(registryLock) {
                removeLiveLocked(gateway.port, gateway)
                provenPorts.add(gateway.port)
            }
            gateway.finishFronting()
        }

        /** Port-addressed [completeWake] for Dashboard's own wake path. */
        fun completeWake(port: Int) {
            val gateway = synchronized(registryLock) { live[port] } ?: return
            completeWake(gateway)
        }

        /**
         * Full removal for [port] (manual stop/remove): live entry and proven mark
         * dropped, gateway stopped (listener and spliced sockets closed).
         */
        fun unregister(port: Int): Boolean {
            val (gateway, wasProven) = synchronized(registryLock) {
                live.remove(port) to provenPorts.remove(port)
            }
            gateway?.stop()
            return gateway != null || wasProven
        }

        /** Stops every live gateway and forgets all proven marks (Dashboard shutdown; tests). */
        fun stopAll() {
            val gateways = synchronized(registryLock) {
                val snapshot = live.values.toList()
                live.clear()
                provenPorts.clear()
                snapshot
            }
            gateways.forEach { it.stop() }
        }

        /** Test isolation: [stopAll] under its test-facing name. */
        fun resetForTests() = stopAll()

        private fun removeLive(port: Int, gateway: ModuleWakeGateway) {
            synchronized(registryLock) { removeLiveLocked(port, gateway) }
        }

        private fun removeLiveLocked(port: Int, gateway: ModuleWakeGateway) {
            if (live[port] === gateway) live.remove(port)
        }
    }
}
