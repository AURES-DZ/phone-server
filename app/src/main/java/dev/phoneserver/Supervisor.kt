package dev.phoneserver

import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.SIGKILL
import android.system.OsConstants.SIGTERM
import java.io.File
import java.io.FileWriter

/**
 * Runs each [Spec] on its own thread and restarts it with exponential backoff when it exits.
 *
 * Every daemon starts in its own session (setsid), and stops are sent to that whole process
 * group. Signalling only the direct child isn't enough: proot ignores SIGTERM, and killing it
 * orphans the program it was tracing.
 */
class Supervisor(private val paths: Paths, specs: List<Spec>) {
    enum class State { STARTING, RUNNING, BACKOFF, STOPPED }

    val daemons = specs.map { Daemon(it) }

    fun start() = daemons.forEach { it.start() }

    /** Sends SIGTERM to everything, then SIGKILLs whatever is still alive after a grace period. */
    fun stop() {
        daemons.forEach { it.signalStop() }
        daemons.forEach { it.awaitStop(GRACE_MS) }
    }

    inner class Daemon(val spec: Spec) {
        @Volatile var state = State.STARTING; private set
        @Volatile var restarts = 0; private set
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

        /** Wire state: `"sleeping"` for a policy-slept daemon, else the [state] name. */
        val wireState: String
            get() = if (sleeping && state == State.STOPPED) "sleeping" else state.name.lowercase()

        /** Records a wake failure for display; the daemon stays [sleeping]. */
        fun noteWakeFailure(reason: String) {
            wakeFailureReason = reason
        }

        private fun clearSleep() {
            sleeping = false
            sleepStartedAtMs = 0L
            sleepReason = ""
            wakeFailureReason = ""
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
            // A daemon stopped with stopNow (or one that gave up) has no live loop either.
            if (thread?.isAlive != true) {
                log.add("! restart requested (starting again)")
                startNow()
                return
            }
            restartRequested = true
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
                    backoff = MIN_BACKOFF_MS
                    fastCrashes = 0
                    continue
                }
                fastCrashes = SupervisorCore.nextStreak(fastCrashes, ranMs)
                if (SupervisorCore.gaveUp(fastCrashes)) {
                    // A crash loop (a driver llama.cpp cannot use, a bad model) must not spin the
                    // phone forever: leave it stopped and say why, so the cause can be fixed.
                    state = State.STOPPED
                    log.add("! gave up after ${fastCrashes} quick exits (last exit $rc); fix the cause and start it again")
                    return
                }
                if (ranMs > STABLE_MS) backoff = MIN_BACKOFF_MS
                restarts++
                state = State.BACKOFF
                log.add("! exited with $rc, restarting in ${backoff / 1000}s")
                try {
                    Thread.sleep(backoff)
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
            state = State.RUNNING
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
    }
}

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

