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
import java.util.concurrent.TimeUnit

/**
 * Runs each [Spec] on its own thread and restarts it with exponential backoff (+ jitter) when it
 * exits or fails its health check.
 *
 * Every daemon starts in its own session (setsid), and stops are sent to that whole process
 * group. Signalling only the direct child isn't enough: proot ignores SIGTERM, and killing it
 * orphans the program it was tracing.
 *
 * Health (wave 20, ported from PR #24 decision (1) — the maintainer split the watchdog/Supervisor
 * slice into its own PR, which approves touching this file for this slice; AGENTS.md otherwise
 * keeps it untouched unless Option 3B): a daemon that never answers its startup probe is left
 * up but [Daemon.healthState] reads `"degraded"`, and a crash loop that [SupervisorCore] gives
 * up on reads `"failed"` — both surfaced only through [Daemon.wireState] strings. The [State]
 * enum deliberately keeps its four values (same reasoning as the hibernation `sleeping`
 * substate) so every exhaustive `when` over it in the Activities keeps compiling untouched.
 */
class Supervisor(
    private val paths: Paths,
    specs: List<Spec>,
    /** Startup order edges by daemon name; empty (the default) preserves the given order. */
    private val dependsOn: Map<String, List<String>> = emptyMap(),
) {
    enum class State { STARTING, RUNNING, BACKOFF, STOPPED }

    /** Daemons ordered so dependencies start before the services that need them. */
    val daemons = ordered(specs.map { Daemon(it) })

    /** Topological order: a daemon starts only after the daemons it [dependsOn] are running. */
    private fun ordered(all: List<Daemon>): List<Daemon> {
        if (dependsOn.isEmpty()) return all
        val byName = all.associateBy { it.spec.name }
        val result = ArrayList<Daemon>()
        val done = HashSet<String>()
        fun visit(d: Daemon, stack: MutableSet<String>) {
            if (d !in result && d.spec.name !in done) {
                if (d.spec.name in stack) return // dependency cycle: break it, do not deadlock
                stack.add(d.spec.name)
                for (dep in dependsOn[d.spec.name].orEmpty()) byName[dep]?.let { visit(it, stack) }
                stack.remove(d.spec.name)
                result.add(d)
                done.add(d.spec.name)
            }
        }
        for (d in all) visit(d, HashSet())
        return result
    }

    fun start() = daemons.forEach { it.start() }

    /** Sends SIGTERM to everything, then SIGKILLs whatever is still alive after a grace period. */
    fun stop() {
        daemons.forEach { it.signalStop() }
        daemons.forEach { it.awaitStop(GRACE_MS) }
    }

    inner class Daemon(val spec: Spec) {
        @Volatile var state = State.STARTING; private set
        @Volatile var restarts = 0; private set

        /** True when the user stopped this daemon; false when it crashed or failed a health check. */
        @Volatile var stoppedByUser = false; private set

        /**
         * Health substate, surfaced only through [wireState]: `""` when answering (or unknown),
         * `"degraded"` when the process is up but never passed its startup probe, `"failed"`
         * when [SupervisorCore] gave up on a crash loop. Deliberately not [State] values, so
         * the Activities' exhaustive `when`s keep compiling.
         */
        @Volatile var healthState = ""; private set

        /**
         * Optional startup health probe. Null (the default) means "alive is enough". Wiring a
         * probe per daemon lives in Services.enabled (the AdGuard TCP probe); that file is
         * outside this slice, so nothing sets this yet and the probe path stays dormant.
         */
        @Volatile var healthCheck: HealthCheck? = null

        /** How long to wait for [healthCheck] to pass at startup before calling it degraded. */
        @Volatile var readyTimeoutMs: Long = 30_000

        val log = LogRing(200)

        /**
         * Hibernation (ROADMAP "Module hibernation"): this daemon was process-stopped by
         * policy after an idle window and will auto-wake on first use. Deliberately a
         * separate flag from [state]: the [State] enum keeps its four values so every
         * exhaustive `when` over it in the Activities keeps compiling untouched, while
         * [wireState] surfaces "sleeping" as the distinct wire state. An explicit
         * [stopNow] always clears it — a user stop is `STOPPED` and never auto-wakes,
         * a policy sleep is [sleeping] and does.
         */
        @Volatile var sleeping = false; private set

        /** Epoch ms when the current sleep began (0 while awake). */
        @Volatile var sleepStartedAtMs = 0L; private set

        /** Why the daemon slept (see IdlePolicyCore wire reasons); empty while awake. */
        @Volatile var sleepReason = ""; private set

        /**
         * The last wake failure's named reason (see IdlePolicyCore reasons / timeout),
         * set by the dashboard wake gate and cleared by the next successful wake.
         * Shown on the module card; the daemon stays [sleeping], never a Failing loop.
         */
        @Volatile var wakeFailureReason = ""; private set

        /**
         * Wire state: `"sleeping"` for a policy-slept daemon (always wins, so a sleeping daemon
         * is never read as failed/degraded), then `"failed"`/`"degraded"` from [healthState],
         * else the [state] name.
         */
        val wireState: String
            get() = when {
                sleeping && state == State.STOPPED -> "sleeping"
                healthState == "failed" -> "failed"
                healthState == "degraded" -> "degraded"
                else -> state.name.lowercase()
            }

        /** Records a wake failure for display; the daemon stays [sleeping]. */
        fun noteWakeFailure(reason: String) {
            wakeFailureReason = reason
        }

        private fun clearSleep() {
            sleeping = false
            sleepStartedAtMs = 0L
            sleepReason = ""
            wakeFailureReason = ""
            healthState = ""
        }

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

        /** Stops the daemon's processes; the loop starts it again straight away. */
        fun restart() {
            // A sleeping daemon has no live loop to restart into: wake it instead.
            if (sleeping) {
                log.add("! restart requested (waking from sleep)")
                startNow()
                return
            }
            restartRequested = true
            stoppedByUser = false
            log.add("! restart requested")
            if (!killGroup(SIGTERM)) process?.destroy()
        }

        /**
         * Stops the daemon and leaves it stopped until [startNow] or a server restart
         * enables it. An explicit user stop is never a sleep: [clearSleep] first, so
         * [wireState] reads "stopped" and nothing auto-wakes it.
         */
        fun stopNow() {
            clearSleep()
            stoppedByUser = true
            signalStop()
            awaitStop(GRACE_MS)
        }

        /**
         * Hibernation sleep: graceful stop (SIGTERM to the process group, grace, then
         * the SIGKILL in [awaitStop]) with on-disk data untouched — nothing here writes
         * to the module's folders. [sleeping] is set before signalling so the loop's
         * exit lands in the sleeping substate, not plain STOPPED. Returns true when
         * the loop thread is actually dead afterwards (the caller then verifies the
         * module's port is released; see Dashboard's sleep path).
         */
        fun sleepNow(reason: String): Boolean {
            if (sleeping) return thread?.isAlive != true
            sleeping = true
            sleepStartedAtMs = System.currentTimeMillis()
            sleepReason = reason
            wakeFailureReason = ""
            log.add("! hibernation sleep ($reason)")
            signalStop()
            awaitStop(GRACE_MS)
            thread?.join(1_000)
            killGroup(SIGKILL)
            val dead = thread?.isAlive != true
            if (!dead) log.add("! hibernation sleep: process still alive after grace + SIGKILL")
            return dead
        }

        /** Starts a daemon that [stopNow] stopped, [sleepNow] slept, or one that gave up and exited. */
        fun startNow() {
            clearSleep()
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
            val random = java.util.Random()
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
                    healthState = ""
                    backoff = MIN_BACKOFF_MS
                    fastCrashes = 0
                    continue
                }
                fastCrashes = SupervisorCore.nextStreak(fastCrashes, ranMs)
                if (SupervisorCore.gaveUp(fastCrashes)) {
                    // A crash loop (a driver llama.cpp cannot use, a bad model) must not spin the
                    // phone forever: leave it stopped and say why, so the cause can be fixed.
                    // State stays STOPPED (no new enum value); healthState marks it "failed".
                    state = State.STOPPED
                    healthState = "failed"
                    stoppedByUser = false
                    log.add("! gave up after ${fastCrashes} quick exits (last exit $rc); fix the cause and start it again")
                    return
                }
                if (ranMs > STABLE_MS) backoff = MIN_BACKOFF_MS
                restarts++
                state = State.BACKOFF
                log.add("! exited with $rc, restarting in ${backoff / 1000}s")
                try {
                    // Jitter spreads simultaneous restarts (e.g. after a server restart) so the
                    // phone is not hit by every daemon at the same instant. nextInt, not the
                    // Java-17 Random.nextLong(bound), for Android API reach.
                    Thread.sleep(backoff + random.nextInt(JITTER_MS.toInt()))
                } catch (_: InterruptedException) {
                    break
                }
                backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
            }
            state = State.STOPPED
        }

        private fun runOnce(): Int {
            val pb = ProcessBuilder(Setsid.prefix + spec.command).directory(spec.workdir ?: paths.home).redirectErrorStream(true)
            pb.environment().putAll(paths.env())
            pb.environment().putAll(spec.env)
            val p = pb.start()
            process = p
            // setsid either execs in place or (Android 11/12 toybox) forks; see Setsid.
            pgid = Setsid.groupOf(pidOf(p))
            if (stopping) signalStop()

            // When a health check is configured the daemon is not healthy until it answers; a
            // daemon that never becomes healthy is left up but marked degraded (via
            // healthState/wireState, not a new State), so the cause stays visible. A sleeping
            // daemon never reaches here: sleepNow stops its loop instead of re-entering runOnce.
            val hc = healthCheck
            if (hc != null && !stopping) {
                val deadline = SystemClock.elapsedRealtime() + readyTimeoutMs
                var healthy = false
                while (SystemClock.elapsedRealtime() < deadline && !stopping && !restartRequested && p.isAlive) {
                    if (checkHealth(hc)) { healthy = true; break }
                    try { Thread.sleep(HEALTH_POLL_MS) } catch (_: InterruptedException) { break }
                }
                state = State.RUNNING
                healthState = if (healthy) "" else "degraded"
                if (!healthy) {
                    log.add("! health check ${hc.kind} ${hc.path} did not become healthy within ${readyTimeoutMs / 1000}s; running degraded")
                }
            } else {
                state = State.RUNNING
                healthState = ""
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
                // use{} closes the socket (the PR leaked one socket per probe).
                try {
                    Socket().use { it.connect(InetSocketAddress(hc.host, hc.port), hc.timeoutMs.toInt()) }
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
        private val PID = Regex("""pid=(\d+)""")

        private fun pidOf(p: Process) = PID.find(p.toString())?.groupValues?.get(1)?.toInt() ?: 0

        private const val MIN_BACKOFF_MS = 1_000L
        private const val MAX_BACKOFF_MS = 60_000L
        private const val STABLE_MS = 60_000L
        private const val GRACE_MS = 3_000L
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

