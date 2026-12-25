package dev.phoneserver

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Real loopback-socket proofs for [ModuleWakeGateway] (wave 18): the fake module is
 * a plain echo server that binds the gateway's port only after a delay, exactly like
 * a Supervisor-started daemon racing the still-held port. Everything runs on
 * ephemeral ports with shortened caps; the suite is designed to finish in a few
 * seconds, far under the 10 s budget.
 */
class ModuleWakeGatewayTest {

    /** Echo module that binds late (or never, when not started) and echoes bytes. */
    private class FakeModule(private val port: Int, private val bindDelayMs: Long) {
        @Volatile var bindError: Throwable? = null
        val bound = CountDownLatch(1)
        private val running = AtomicBoolean(true)
        private var server: ServerSocket? = null
        private val clients: MutableSet<Socket> =
            Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())

        fun start() {
            Thread {
                try {
                    if (bindDelayMs > 0) Thread.sleep(bindDelayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                // The gateway closes its listener on its own poll tick; retry the bind until
                // the port is free instead of racing a fixed delay (CI timing must not decide).
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                var socket: ServerSocket? = null
                var last: Exception? = null
                while (running.get() && socket == null && System.nanoTime() < deadline) {
                    try {
                        socket = ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"))
                    } catch (e: Exception) {
                        last = e
                        try {
                            Thread.sleep(10L)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            break
                        }
                    }
                }
                if (socket != null) {
                    server = socket
                    bound.countDown()
                    while (running.get()) {
                        val client = try {
                            socket.accept()
                        } catch (_: IOException) {
                            break
                        }
                        clients.add(client)
                        Thread({ echo(client) }).apply { isDaemon = true; start() }
                    }
                } else {
                    if (last != null) bindError = last
                    bound.countDown()
                }
            }.apply { isDaemon = true; start() }
        }

        private fun echo(client: Socket) {
            try {
                val input = client.getInputStream()
                val output = client.getOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    output.flush()
                }
            } catch (_: IOException) {
                // Client went away; nothing to assert on the module side.
            } finally {
                clients.remove(client)
                runCatching { client.close() }
            }
        }

        fun close() {
            running.set(false)
            runCatching { server?.close() }
            // Snapshot can race echo threads removing clients from the set (CI
            // Release run 51729971152: NoSuchElementException from the weakly
            // consistent iterator during teardown). Cleanup must never fail.
            runCatching { clients.toList() }.getOrDefault(emptyList())
                .forEach { runCatching { it.close() } }
        }
    }

    private val modules = mutableListOf<FakeModule>()

    @After
    fun tearDown() {
        ModuleWakeGateway.resetForTests()
        // Snapshot + per-module guard: a cleanup throw must never fail a test
        // that already passed (Release run 51729971152, NoSuchElementException).
        modules.toList().forEach { runCatching { it.close() } }
        modules.clear()
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private fun connect(port: Int): Socket = Socket().apply {
        soTimeout = 15_000
        connect(InetSocketAddress("127.0.0.1", port), 3_000)
    }

    /** One read where a reset counts as closed (a socket closed with unread input RSTs). */
    private fun readOrClosed(socket: Socket): Int = try {
        socket.getInputStream().read()
    } catch (_: java.net.SocketException) {
        -1
    }

    private fun readFully(socket: Socket, count: Int): ByteArray {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = socket.getInputStream().read(out, offset, count - offset)
            check(read >= 0) { "stream ended after $offset of $count bytes" }
            offset += read
        }
        return out
    }

    private fun gateway(
        appId: String,
        port: Int,
        onWakeFailure: (String, String) -> Unit = { _, _ -> },
        portReadyTimeoutMs: Long = ModuleWakeGateway.DEFAULT_PORT_READY_TIMEOUT_MS,
        pollIntervalMs: Long = ModuleWakeGateway.DEFAULT_POLL_INTERVAL_MS,
        callback: (String) -> ModuleWakeGateway.WakeResult,
    ) = ModuleWakeGateway(
        appId = appId,
        port = port,
        wakeCallback = callback,
        onWakeFailure = onWakeFailure,
        portReadyTimeoutMs = portReadyTimeoutMs,
        pollIntervalMs = pollIntervalMs,
        idleTimeoutMs = 3_000L,
    )

    @Test
    fun splicesAfterWakeAndFreesPortBeforeModuleBinds() {
        val port = freePort()
        val module = FakeModule(port, bindDelayMs = 400L).also { modules += it }
        val calls = AtomicInteger(0)
        val gateway = gateway("fake", port) {
            calls.incrementAndGet()
            module.start()
            ModuleWakeGateway.WakeResult(true, "wake", 10L)
        }
        assertEquals(ModuleWakeGateway.RegisterResult.REGISTERED, ModuleWakeGateway.register(gateway))
        assertTrue(ModuleWakeGateway.holds(port))
        assertTrue(ModuleWakeGateway.isListening(port))

        val payload = "hello gateway".toByteArray()
        connect(port).use { client ->
            client.getOutputStream().write(payload)
            client.getOutputStream().flush()
            // Half-close: the reply must still arrive in full, then EOF.
            client.shutdownOutput()
            assertArrayEquals(payload, readFully(client, payload.size))
            assertEquals(-1, client.getInputStream().read())
        }

        assertEquals(1, calls.get())
        assertTrue(module.bound.await(3, TimeUnit.SECONDS))
        assertNull("module bind failed (gateway still held the port): ${module.bindError}", module.bindError)
        // Wake completed: live fronting gone, module owns the port, proven mark kept
        // so the auto evaluator may sleep (and re-front) this module again.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (ModuleWakeGateway.gatewayFor(port) != null && System.nanoTime() < deadline) {
            Thread.sleep(25L)
        }
        assertNull(ModuleWakeGateway.gatewayFor(port))
        assertFalse(ModuleWakeGateway.isListening(port))
        assertTrue(ModuleWakeGateway.holds(port))
    }

    @Test
    fun concurrentDirectClientsShareOneWake() {
        val port = freePort()
        val module = FakeModule(port, bindDelayMs = 200L).also { modules += it }
        val calls = AtomicInteger(0)
        val wakeStarted = CountDownLatch(1)
        val releaseWake = CountDownLatch(1)
        val gateway = gateway("fake", port) {
            calls.incrementAndGet()
            wakeStarted.countDown()
            // Wait for the test to release only after both handlers have joined; a generous
            // guard timeout keeps a loaded CI runner from completing the wake prematurely.
            if (!releaseWake.await(30, TimeUnit.SECONDS)) return@gateway ModuleWakeGateway.WakeResult(false, "test-timeout", 0L)
            module.start()
            ModuleWakeGateway.WakeResult(true, "wake", 10L)
        }
        assertEquals(ModuleWakeGateway.RegisterResult.REGISTERED, ModuleWakeGateway.register(gateway))

        // Both clients connect (and queue in the accept backlog) before the wake is
        // released, so both must join the same single-flight episode.
        val first = connect(port)
        val second = connect(port)
        try {
            val firstPayload = "first".toByteArray()
            val secondPayload = "second!".toByteArray()
            first.getOutputStream().write(firstPayload)
            first.getOutputStream().flush()
            second.getOutputStream().write(secondPayload)
            second.getOutputStream().flush()
            assertTrue(wakeStarted.await(5, TimeUnit.SECONDS))
            // Deterministic locate of both client handlers joining the single-flight episode:
            // poll the gateway seam instead of sleeping a guessed accept-drain interval.
            val joinDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
            while (gateway.joinedHandlerCount() < 2 && System.nanoTime() < joinDeadline) Thread.sleep(10L)
            assertEquals("both clients must join the wake flight before it is released", 2, gateway.joinedHandlerCount())
            releaseWake.countDown()
            assertArrayEquals(firstPayload, readFully(first, firstPayload.size))
            assertArrayEquals(secondPayload, readFully(second, secondPayload.size))
            assertEquals(1, calls.get())
        } finally {
            releaseWake.countDown()
            runCatching { first.close() }
            runCatching { second.close() }
        }
    }

    @Test
    fun wakeFailureClosesClientAndNeverRetries() {
        val port = freePort()
        val calls = AtomicInteger(0)
        val gateway = gateway("fake", port) {
            calls.incrementAndGet()
            // Dashboard-side deferral (e.g. wakeDecision backoff) reported as failure.
            ModuleWakeGateway.WakeResult(false, "battery-saver", 0L)
        }
        assertEquals(ModuleWakeGateway.RegisterResult.REGISTERED, ModuleWakeGateway.register(gateway))

        connect(port).use { client ->
            client.getOutputStream().write("x".toByteArray())
            client.getOutputStream().flush()
            assertEquals(-1, readOrClosed(client))
        }
        Thread.sleep(400L)
        assertEquals(1, calls.get())
        // Re-armed for the next attempt (backoff still owned by the callback path),
        // but the failed episode itself never loop-retried.
        assertTrue(ModuleWakeGateway.isListening(port))
        assertTrue(ModuleWakeGateway.holds(port))
    }

    @Test
    fun portReadyTimeoutIsHonoredAndAuditedOnce() {
        val port = freePort()
        val calls = AtomicInteger(0)
        val failures = CopyOnWriteArrayList<String>()
        val gateway = gateway(
            "fake", port,
            callback = {
                calls.incrementAndGet()
                // Wake reports ok but nothing ever binds the port.
                ModuleWakeGateway.WakeResult(true, "wake", 10L)
            },
            onWakeFailure = { _, reason -> failures.add(reason) },
            portReadyTimeoutMs = 600L,
            pollIntervalMs = 50L,
        )
        assertEquals(ModuleWakeGateway.RegisterResult.REGISTERED, ModuleWakeGateway.register(gateway))

        val startedAt = System.nanoTime()
        connect(port).use { client ->
            client.getOutputStream().write("x".toByteArray())
            client.getOutputStream().flush()
            assertEquals(-1, readOrClosed(client))
        }
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
        assertTrue("client hung past the shortened cap: ${elapsedMs}ms", elapsedMs < 4_000L)
        assertEquals(1, calls.get())
        Thread.sleep(300L)
        assertEquals(listOf("timeout"), failures.toList())
        assertEquals(1, calls.get())
        assertTrue(ModuleWakeGateway.isListening(port))
    }

    @Test
    fun unregisterClearsLiveEntryAndProvenMark() {
        val port = freePort()
        val gateway = gateway("fake", port) { ModuleWakeGateway.WakeResult(true, "wake", 0L) }
        assertEquals(ModuleWakeGateway.RegisterResult.REGISTERED, ModuleWakeGateway.register(gateway))
        assertTrue(ModuleWakeGateway.holds(port))
        assertTrue(ModuleWakeGateway.isListening(port))

        assertTrue(ModuleWakeGateway.unregister(port))
        assertFalse(ModuleWakeGateway.holds(port))
        assertFalse(ModuleWakeGateway.isListening(port))
        assertNull(ModuleWakeGateway.gatewayFor(port))
        assertFalse(ModuleWakeGateway.unregister(port))

        val invalid = gateway("fake", 0) { ModuleWakeGateway.WakeResult(true, "wake", 0L) }
        assertEquals(ModuleWakeGateway.RegisterResult.INVALID_PORT, ModuleWakeGateway.register(invalid))
        assertFalse(ModuleWakeGateway.holds(0))
    }
}
