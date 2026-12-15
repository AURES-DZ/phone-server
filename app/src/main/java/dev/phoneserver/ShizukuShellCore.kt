package dev.phoneserver

/**
 * Allowlist validation for the `shizuku_shell` MCP tool and shared-storage APK
 * paths for `install_apk` (pure logic, JVM-tested).
 *
 * ShizukuBridge.exec runs the command through `/system/bin/sh -c`, so this
 * validator is the security boundary: anything outside the named grammars
 * below is refused with a stable reason before a process ever starts.
 * Tokenization is whitespace-only with a strict per-token charset, so shell
 * metacharacters (`; | & > < $ \` ' " \\ * ? ~` and control characters) can
 * never reach the shell. Accepted commands are rebuilt by joining the
 * validated tokens with single spaces.
 */
object ShizukuShellCore {

    class Verdict(val ok: Boolean, val command: String?, val reason: String?)

    private fun ok(cmd: String) = Verdict(true, cmd, null)
    private fun no(reason: String) = Verdict(false, null, reason)

    const val MAX_COMMAND_CHARS = 1024

    // Built by concatenation so the '$' stays a literal char, never a template.
    private val METACHARS = ";|&><" + '$' + "`'\"\\*?~#(){}[]!"

    private val TOKEN = Regex("^[A-Za-z0-9_@%+=:,./-]+$")
    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    private val COMPONENT = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*/[A-Za-z0-9_.]+$")
    private val ACTION = Regex("^[A-Za-z][A-Za-z0-9_.]*$")
    private val URI = Regex("^[A-Za-z][A-Za-z0-9+.-]*://[A-Za-z0-9_@%+=:,./-]+$")
    private val LOG_LEVELS = setOf("V", "D", "I", "W", "E", "A", "S")

    fun isPackage(s: String): Boolean = PACKAGE.matches(s)

    /**
     * Validates an APK path for `install_apk`: absolute shared-storage path
     * only (`/sdcard/` normalizes to `/storage/emulated/0/`), no `..`/`//`
     * segments, `.apk` suffix. Returns the normalized path or null.
     */
    fun normalizeSharedApkPath(raw: String): String? {
        val p = raw.trim()
        if (!p.endsWith(".apk")) return null
        if (p.contains("..") || p.contains("//") || p.any { it.code < 0x20 }) return null
        val normalized = when {
            p.startsWith("/storage/emulated/0/") -> p
            p.startsWith("/sdcard/") -> "/storage/emulated/0/" + p.removePrefix("/sdcard/")
            else -> return null
        }
        if (normalized == "/storage/emulated/0/.apk") return null
        return normalized
    }

    /** Shared-storage (or /data/local/tmp) output path with the given suffix. */
    private fun outputPathOk(p: String, suffix: String): Boolean {
        if (!p.endsWith(suffix) || p.contains("..") || p.contains("//")) return false
        return p.startsWith("/storage/emulated/0/") || p.startsWith("/sdcard/") ||
            p.startsWith("/data/local/tmp/")
    }

    fun validate(rawCommand: String): Verdict {
        val raw = rawCommand.trim()
        if (raw.isEmpty()) return no("empty-command")
        if (raw.length > MAX_COMMAND_CHARS) return no("command-too-long")
        if (raw.any { (it.code < 0x20 && it != '\t') || METACHARS.contains(it) }) return no("shell-metachar")
        val tokens = raw.split(Regex("\\s+"))
        if (tokens.any { !TOKEN.matches(it) }) return no("bad-token")
        return when (tokens[0]) {
            "pm" -> pm(tokens)
            "am" -> am(tokens)
            "logcat" -> logcat(tokens)
            "dumpsys" -> dumpsys(tokens)
            "uiautomator" -> uiautomator(tokens)
            "screencap" -> screencap(tokens)
            else -> no("command-not-allowlisted")
        }
    }

    private fun accepted(tokens: List<String>) = ok(tokens.joinToString(" "))

    private fun pm(t: List<String>): Verdict {
        if (t.size < 2) return no("pm-subcommand-missing")
        return when (t[1]) {
            "install" -> {
                val rest = t.drop(2)
                val path = rest.lastOrNull() ?: return no("pm-install-path-missing")
                val flags = rest.dropLast(1)
                if (flags.any { it !in setOf("-r", "-d") }) return no("pm-install-flag-not-allowlisted")
                if (flags.size != flags.toSet().size) return no("pm-install-flag-duplicated")
                normalizeSharedApkPath(path) ?: return no("pm-install-path-not-shared-apk")
                accepted(t)
            }
            "uninstall" -> {
                val rest = t.drop(2)
                val pkg = rest.lastOrNull() ?: return no("pm-uninstall-package-missing")
                val flags = rest.dropLast(1)
                if (flags.any { it != "-k" }) return no("pm-uninstall-flag-not-allowlisted")
                if (!isPackage(pkg)) return no("pm-package-shape")
                accepted(t)
            }
            "path" -> {
                if (t.size != 3 || !isPackage(t[2])) return no("pm-path-package-shape")
                accepted(t)
            }
            "list" -> {
                if (t.size < 3 || t[2] != "packages") return no("pm-list-not-packages")
                if (t.drop(3).any { it !in setOf("-f", "-3") }) return no("pm-list-flag-not-allowlisted")
                accepted(t)
            }
            else -> no("pm-subcommand-not-allowlisted")
        }
    }

    private fun am(t: List<String>): Verdict {
        if (t.size < 2) return no("am-subcommand-missing")
        return when (t[1]) {
            "force-stop" -> {
                if (t.size != 3 || !isPackage(t[2])) return no("am-force-stop-package-shape")
                accepted(t)
            }
            "start" -> amStart(t)
            else -> no("am-subcommand-not-allowlisted")
        }
    }

    private fun amStart(t: List<String>): Verdict {
        var i = 2
        var sawActivity = false
        var sawAction = false
        var sawData = false
        while (i < t.size) {
            when (t[i]) {
                "-n" -> {
                    val v = t.getOrNull(i + 1) ?: return no("am-start-component-missing")
                    if (!COMPONENT.matches(v)) return no("am-start-component-shape")
                    sawActivity = true
                    i += 2
                }
                "-a" -> {
                    val v = t.getOrNull(i + 1) ?: return no("am-start-action-missing")
                    if (!ACTION.matches(v)) return no("am-start-action-shape")
                    sawAction = true
                    i += 2
                }
                "-W" -> i++
                else -> {
                    if (!sawAction || sawData || !URI.matches(t[i])) return no("am-start-data-not-allowed")
                    sawData = true
                    i++
                }
            }
        }
        if (!sawActivity && !sawAction) return no("am-start-target-missing")
        return accepted(t)
    }

    private fun logcat(t: List<String>): Verdict {
        if (t.getOrNull(1) != "-d") return no("logcat-requires-dump-flag")
        var i = 2
        var sawFilter = false
        while (i < t.size) {
            val tok = t[i]
            when {
                tok == "-t" -> {
                    val n = t.getOrNull(i + 1)?.toIntOrNull() ?: return no("logcat-lines-shape")
                    if (n !in 1..10_000) return no("logcat-lines-range")
                    i += 2
                }
                tok == "-s" -> {
                    if (sawFilter) return no("logcat-filter-duplicated")
                    val tag = t.getOrNull(i + 1) ?: return no("logcat-tag-missing")
                    if (!TOKEN.matches(tag) || tag.contains(':')) return no("logcat-tag-shape")
                    sawFilter = true
                    i += 2
                }
                tok.contains(':') -> {
                    if (sawFilter) return no("logcat-filter-duplicated")
                    val (tag, level) = tok.split(':', limit = 2)
                    if (tag.isEmpty() || level !in LOG_LEVELS) return no("logcat-filter-shape")
                    sawFilter = true
                    i++
                }
                else -> return no("logcat-arg-not-allowlisted")
            }
        }
        return accepted(t)
    }

    private fun dumpsys(t: List<String>): Verdict = when (t.getOrNull(1)) {
        "package" -> if (t.size == 3 && isPackage(t[2])) accepted(t) else no("dumpsys-package-shape")
        "activity" -> if (t.size == 2 || (t.size == 3 && t[2] in setOf("activities", "top")))
            accepted(t) else no("dumpsys-activity-arg-not-allowlisted")
        else -> no("dumpsys-service-not-allowlisted")
    }

    private fun uiautomator(t: List<String>): Verdict {
        if (t.getOrNull(1) != "dump") return no("uiautomator-subcommand-not-allowlisted")
        return when {
            t.size == 2 -> accepted(t)
            t.size == 3 && outputPathOk(t[2], ".xml") -> accepted(t)
            else -> no("uiautomator-path-not-allowed")
        }
    }

    private fun screencap(t: List<String>): Verdict {
        if (t.size != 3 || t[1] != "-p") return no("screencap-requires-png-path")
        if (!outputPathOk(t[2], ".png")) return no("screencap-path-not-allowed")
        return accepted(t)
    }
}
