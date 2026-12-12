package dev.phoneserver

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The optional root path, detected once and cached. Root is never required: every rooted action is
 * off unless a working `su` says otherwise, and the dashboard shows the reason when it is missing.
 */
object Root {
    @Volatile private var cached: Boolean? = null

    /** True when `su -c id` answers with uid=0 within a short timeout. Cached for the process. */
    val available: Boolean
        get() = cached ?: synchronized(this) {
            cached ?: detect().also { cached = it }
        }

    private fun detect(): Boolean = runCatching {
        val p = ProcessBuilder(RootCore.suCommand("id") ?: return false)
            .redirectErrorStream(true)
            .start()
        p.outputStream.close()
        val out = p.inputStream.bufferedReader().use { it.readText() }
        val done = p.waitFor(4, TimeUnit.SECONDS)
        if (!done) { p.destroyForcibly(); return false }
        RootCore.isRoot(out)
    }.getOrDefault(false)

    /** Runs [command] as root; null when root is unavailable or the command fails to start. */
    fun run(command: String): String? {
        if (!available) return null
        val argv = RootCore.suCommand(command) ?: return null
        return runCatching {
            val p = ProcessBuilder(argv).redirectErrorStream(true).start()
            p.outputStream.close()
            val out = p.inputStream.bufferedReader().use { it.readText() }
            if (!p.waitFor(30, TimeUnit.SECONDS)) { p.destroyForcibly() }
            out
        }.getOrNull()
    }

    /** Runs [command] as root and returns its raw stdout; null when root is unavailable. */
    fun runBytes(command: String): ByteArray? {
        if (!available) return null
        val argv = RootCore.suCommand(command) ?: return null
        return runCatching {
            val p = ProcessBuilder(argv).start()
            p.outputStream.close()
            val out = java.io.ByteArrayOutputStream()
            val err = Thread { runCatching { p.errorStream.use { it.copyTo(java.io.ByteArrayOutputStream()) } } }
            err.isDaemon = true
            err.start()
            val reader = Thread { runCatching { p.inputStream.use { it.copyTo(out) } } }
            reader.isDaemon = true
            reader.start()
            val done = p.waitFor(30, TimeUnit.SECONDS)
            if (!done) { p.destroyForcibly() }
            reader.join(3000)
            if (!done || runCatching { p.exitValue() }.getOrDefault(-1) != 0) null else out.toByteArray()
        }.getOrNull()
    }

    /** Where a working `su` was found, for the dashboard's capability note; null when none. */
    fun binaryPath(): String? {
        if (!available) return null
        return listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su")
            .firstOrNull { File(it).exists() }
    }
}
