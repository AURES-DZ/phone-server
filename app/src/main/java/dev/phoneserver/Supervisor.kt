package dev.phoneserver

import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.SIGKILL
import android.system.OsConstants.SIGTERM
import java.io.File
import java.io.FileWriter
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Random
import java.util.concurrent.TimeUnit

/** How long a stopped daemon gets before its process group is killed. */
private const val GRACE_MS = 3_000L

/**
 * Runs each [Spec] on its own thread and restarts it with exponential backoff (+ jitter) when it
 * exits or fails its health check.
 *
 * Every daemon starts in its own session (setsid), and stops are sent to that whole process
 * group. Signalling only the direct child isn't enough: proot ignores SIGTERM, and killing it
 * orphans the program it was tracing.
 */
class Supervisor(private val paths: Paths, specs: List<Spec>) {
    enum class State { STARTING, RUNNING, BACKOFF, DEGRADED, FAILED, STOPPED }

    /** Daemons ordered so dependencies start before the services that need them. */
    val daemons = ordered(specs.map { Daemon(it) })

    fun start() = daemons.forEach { it.start() }

    /** Sends SIGTERM to everything, then SIGKILLs whatever is still alive after a grace period. */
    fun stop() {
        daemons.forEach { it.signalStop() }
        daemons.forEach { it.awaitStop(GRACE_MS) }
    }

    /** Topological order: a daemon starts only after the daemons it [dependsOn] are running. */
    private fun ordered(all: List<Daemon>): List<Daemon> {
        val byName = all.associateBy { it.spec.name }
        val result = ArrayList<Daemon>()
        val done = HashSet<String>()
        fun visit(d: Daemon, stack: MutableSet<String>) {
            if (d !in result && d.spec.name !in done) {
                if (d.spec.name in stack) return // dependency cycle: break it, do not deadlock
                stack.add(d.spec.name)
                for (dep in d.spec.dependsOn) byName[dep]?.let { visit(it, stack) }
                stack.remove(d.spec.name)
                result.add(d)
                done.add(d.spec.name)
            }
        }
        for (d in all) visit(d, HashSet())
        return result
    }

    inner class Daemon(val spec: Spec) {
        @Volatile var state = State.STARTING; private set
        @Volatile var restarts = 0; private set
        /** True when the user stopped this daemon; false when it crashed or failed a health check. */
        @Volatile var stoppedByUser = false; private set
        val log = LogRing(200)

        @Volatile private var process: Process? = null
        @Volatile private var pgid = 0
        @Volatile private var stopping = false
        @Volatile private var restartRequested = false
        private var thread: Thread? = null

        fun start() {
            thread = Thread(::loop, "sv-${spec.name}").apply { isDaemon = true; start() }
        }

        fun signalStop() {
            stopping = true
            if (!killGroup(SIGTERM)) process?.destroy()
            thread?.interrupt()
        }

        fun restart() {
            restartRequested = true
            stoppedByUser = false
            log.add("! restart requested")
            if (!killGroup(SIGTERM)) process?.destroy()
        }

        /** Stops the daemon and leaves it stopped until [startNow] or a server restart enables it. */
        fun stopNow() {
            stoppedByUser = true
            signalStop()
            awaitStop(GRACE_MS)
        }

        /** Starts a daemon that [stopNow] stopped, or one that gave up and exited. */
        fun startNow() {
            stopping = false
            restartRequested = false
            stoppedByUser = false
            if (thread?.isAlive != true) {
                state = State.STARTING
                start()
            }
        }

        fun awaitStop(ms: Long) {
            thread?.join(ms)
            killGroup(SIGKILL)
            process?.takeIf { it.isAlive }?.destroyForcibly()
        }

        /** Signals the daemon's process group; false if there's no group to signal. */
        private fun killGroup(signal: Int): Boolean {
            val id = pgid.takeIf { it > 0 } ?: return false
            return try {
                Os.kill(-id, signal)
                true
            } catch (_: ErrnoException) {
                false
            }
        }

        private fun loop() {
            var backoff = MIN_BACKOFF_MS
            var fastCrashes = 0
            val random = Random()
            while (!stopping) {
                val t0 = SystemClock.elapsedRealtime()
                val rc = try {
                    runOnce()
                } catch (e: Exception) {
                    log.add("! ${e.message}")
                    -1
                }
                val ranMs = SystemClock.elapsedRealtime() - t0
                if (stopping) break
                if (restartRequested) {
                    restartRequested = false
                    stoppedByUser = false
                    backoff = MIN_BACKOFF_MS
                    fastCrashes = 0
                    continue
                }
                fastCrashes = SupervisorCore.nextStreak(fastCrashes, ranMs)
                if (SupervisorCore.gaveUp(fastCrashes)) {
                    // A crash loop (a driver llama.cpp cannot use, a bad model) must not spin the
                    // phone forever: pause instead of stopping for good, so a cause fixed while
                    // waiting (a quarantined database, a freed port, a new build) recovers alone.
                    state = State.FAILED
                    stoppedByUser = false
                    log.add("! gave up after ${fastCrashes} quick exits (last exit $rc); retrying in ${SupervisorCore.GIVEUP_RETRY_MS / 60_000} min")
                    val giveupStart = SystemClock.elapsedRealtime()
                    while (!stopping && !restartRequested &&
                        SupervisorCore.inGiveupCooldown(SystemClock.elapsedRealtime() - giveupStart)) {
                        try { Thread.sleep(1_000) } catch (_: InterruptedException) { break }
                    }
                    if (stopping) break
                    if (restartRequested) {
                        restartRequested = false
                        stoppedByUser = false
                        backoff = MIN_BACKOFF_MS
                        fastCrashes = 0
                        continue
                    }
                    fastCrashes = 0
                    backoff = MAX_BACKOFF_MS
                    continue
                }
                if (ranMs > STABLE_MS) backoff = MIN_BACKOFF_MS
                restarts++
                state = State.BACKOFF
                log.add("! exited with $rc, restarting in ${backoff / 1000}s")
                try {
                    // nextInt, not nextLong(bound): java.util.Random only gains that RandomGenerator
                    // method in API 35, while this app supports API 29.
                    Thread.sleep(backoff + random.nextInt(JITTER_MS.toInt()).toLong())
                } catch (_: InterruptedException) {
                    break
                }
                backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
            }
            state = State.STOPPED
        }

        private fun runOnce(): Int {
            state = State.STARTING
            // A previous run can leave orphans in its process group (proot's traced child survives
            // when the tracer is killed); they hold the daemon's ports and make every restart
            // fail with "address already in use". Kill the stale group before starting.
            val stale = pgid
            if (stale > 0) runCatching { Os.kill(-stale, SIGKILL) }
            val pb = ProcessBuilder(Setsid.prefix + spec.command).directory(spec.workdir ?: paths.home).redirectErrorStream(true)
            pb.environment().putAll(paths.env())
            pb.environment().putAll(spec.env)
            val p = pb.start()
            process = p
            // setsid either execs in place or (Android 11/12 toybox) forks; see Setsid.
            pgid = Setsid.groupOf(pidOf(p))
            if (stopping) signalStop()

            // When a health check is configured the daemon is not ready until it answers; a daemon
            // that never becomes healthy is left DEGRADED (it stays up, so the cause is visible).
            spec.health?.let { hc ->
                val deadline = SystemClock.elapsedRealtime() + spec.readyTimeoutMs
                var healthy = false
                while (SystemClock.elapsedRealtime() < deadline && !stopping && !restartRequested && p.isAlive) {
                    if (checkHealth(hc)) { healthy = true; break }
                    try { Thread.sleep(HEALTH_POLL_MS) } catch (_: InterruptedException) { break }
                }
                state = if (healthy) State.RUNNING else State.DEGRADED
                if (!healthy) {
                    log.add("! health check ${hc.kind} ${hc.path} did not become healthy within ${spec.readyTimeoutMs / 1000}s; running degraded")
                }
            } ?: run {
                state = State.RUNNING
            }

            p.outputStream.close()

            val file = File(paths.logs, "${spec.name}.log")
            var out = FileWriter(file, true)
            var written = file.length()
            try {
                p.inputStream.bufferedReader().forEachLine { line ->
                    log.add(line)
                    if (written > MAX_LOG_BYTES) {
                        out.close()
                        file.renameTo(File(file.path + ".1"))
                        out = FileWriter(file)
                        written = 0
                    }
                    out.write(line)
                    out.write("\n")
                    out.flush()
                    written += line.length + 1
                }
            } finally {
                out.close()
            }
            val rc = p.waitFor()
            // Don't leave anything the daemon spawned running into the next attempt.
            killGroup(SIGKILL)
            pgid = 0
            return rc
        }

        /** One health probe: true when the daemon is answering. */
        private fun checkHealth(hc: HealthCheck): Boolean = when (hc.kind) {
            "http" -> {
                val c = try { URL(hc.path).openConnection() as HttpURLConnection } catch (_: Exception) { return false }
                c.connectTimeout = hc.timeoutMs.toInt()
                c.readTimeout = hc.timeoutMs.toInt()
                try { c.responseCode in 200..299 } catch (_: Exception) { false } finally { c.disconnect() }
            }
            "tcp" -> {
                try {
                    Socket().connect(InetSocketAddress(hc.host, hc.port), hc.timeoutMs.toInt())
                    true
                } catch (_: Exception) { false }
            }
            "cmd" -> {
                try { ProcessBuilder(hc.command).redirectErrorStream(true).start().waitFor(hc.timeoutMs, TimeUnit.MILLISECONDS) } catch (_: Exception) { false }
            }
            else -> false
        }
    }

    companion object {
        // Android has no Process.pid(); its Process.toString() is "Process[pid=123, ...]".
        private val PID = Regex("""pid=(\d+)"""")

        private fun pidOf(p: Process) = PID.find(p.toString())?.groupValues?.get(1)?.toInt() ?: 0

        private const val MIN_BACKOFF_MS = 1_000L
        private const val MAX_BACKOFF_MS = 60_000L
        private const val STABLE_MS = 60_000L
        private const val MAX_LOG_BYTES = 512 * 1024L
        private const val JITTER_MS = 1_000L
        private const val HEALTH_POLL_MS = 1_000L
    }
}

/** How the supervisor checks a daemon is actually answering, not just alive. */
data class HealthCheck(
    /** "http" (GET [path]), "tcp" ([host]:[port]) or "cmd" ([command]). */
    val kind: String,
    /** HTTP path, "host:port" for tcp, or the command line for cmd. */
    val path: String,
    /** How long to wait for one probe. */
    val timeoutMs: Long = 5_000,
)

/** tcp host / port parsed from [HealthCheck.path]. */
private val HealthCheck.host: String
    get() = path.substringBefore(':')
private val HealthCheck.port: Int
    get() = path.substringAfter(':').toIntOrNull() ?: -1
/** The command line for a "cmd" health check. */
private val HealthCheck.command: List<String>
    get() = path.split(" ", limit = -1)

/** A daemon to supervise: its argv, extra environment and, if not the home folder, its working directory. */
class Spec(
    val name: String,
    val command: List<String>,
    val env: Map<String, String> = emptyMap(),
    val workdir: File? = null,
    /** Optional health check; the daemon is not [State.RUNNING] until it passes at startup. */
    val health: HealthCheck? = null,
    /** How long to wait for the daemon to become healthy at startup. */
    val readyTimeoutMs: Long = 30_000,
    /** How long to wait for one probe. */
    val healthIntervalMs: Long = 10_000,
    /** Daemons (by name) that must be running before this one is considered ready. */
    val dependsOn: List<String> = emptyList(),
)

/** Fixed-size in-memory tail of a daemon's output, for the UI. */
class LogRing(private val capacity: Int) {
    private val lines = ArrayDeque<String>(capacity)

    @Synchronized
    fun add(line: String) {
        if (lines.size == capacity) lines.removeFirst()
        lines.addLast(line)
    }

    @Synchronized
    fun tail(n: Int): List<String> = lines.takeLast(n)
}
