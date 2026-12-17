package dev.phoneserver

/**
 * Path rules for the developer workspace that MCP clients (OpenCode and friends) use. Pure and
 * Android-free so the traversal guards are unit-tested.
 */
object ProjectsCore {
    /** A normalized relative path inside a project, or null if it tries to escape. "" is the project root. */
    fun safeRelative(path: String): String? {
        val p = path.replace('\\', '/').trim()
        if (p.isEmpty() || p == "/") return ""
        val parts = p.trim('/').split('/')
        if (parts.isEmpty() || parts.any { it.isEmpty() || it == "." || it == ".." || '\u0000' in it }) return null
        return parts.joinToString("/")
    }

    /** A project name: letters, digits, dot, dash, underscore; never "." or "..". */
    fun safeProject(id: String): Boolean =
        id.isNotEmpty() && id.length <= 64 && id != "." && id != ".." &&
            id.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }

    /**
     * True when [candidate] is [base] itself or lives under it (both canonical paths). Used to
     * reject a project folder that is a symlink pointing outside its workspace base, and every
     * file found by a search walk that resolves outside the project.
     */
    fun within(base: String, candidate: String): Boolean {
        val b = base.replace('\\', '/').trimEnd('/')
        val c = candidate.replace('\\', '/').trimEnd('/')
        if (b.isEmpty()) return c.startsWith("/")
        return c == b || c.startsWith("$b/")
    }

    /**
     * The first `rm -rf`-style target in [command] that a workspace guard must refuse, or null.
     *
     * Refused: the project root itself (guest or host path), any ancestor of it, "."/"*" (which
     * expand to the project root's contents when the shell runs there), ".." escapes, anything at
     * or under a [protectedRoots] entry (the phone-storage binds), and any absolute path that is
     * not strictly below a project root. Allowed: recursive deletes strictly BELOW a project root
     * (a build folder, a cloned repo subfolder), and non-recursive or non-forced `rm`.
     *
     * Quoted spans are stripped first so an `echo` or a commit message mentioning `rm -rf /` is
     * not a false positive. This is defense in depth for the MCP exec path, not a sandbox: the
     * real confinement is that Alpine never binds the storage root into the workspace any more
     * (see AgentFolderCore), and project-scoped tokens run with only their folder bound.
     */
    fun refusedRmTarget(command: String, projectRoots: List<String>, protectedRoots: List<String>): String? {
        val bare = command.replace(Regex("\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'"), "''")
        val roots = projectRoots.map { it.trimEnd('/') }
        for (segment in bare.split(Regex("[;|&`\\n]+|\\$\\("))) {
            val tokens = segment.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val at = tokens.indexOfFirst { it.substringAfterLast('/') == "rm" }
            if (at < 0) continue
            var flagsEnd = at + 1
            var recursive = false
            var force = false
            while (flagsEnd < tokens.size && tokens[flagsEnd].startsWith("-") && tokens[flagsEnd] != "-") {
                val flag = tokens[flagsEnd]
                if (flag == "--") { flagsEnd++; break }
                if (flag == "--recursive") recursive = true
                if (flag == "--force") force = true
                if (!flag.startsWith("--") && flag.length > 1) {
                    if ('r' in flag || 'R' in flag) recursive = true
                    if ('f' in flag) force = true
                }
                flagsEnd++
            }
            if (!recursive || !force) continue
            for (target in tokens.drop(flagsEnd).filter { !it.startsWith("-") }) {
                val n = target.trim().removeSuffix("/*").trimEnd('/').ifEmpty { "/" }
                if (n == "*" || n == "." || n == ".." || n.startsWith("../")) return target
                if (roots.any { it != n && within(it, n) }) continue
                if (roots.any { it == n || it.startsWith("$n/") }) return target
                if (protectedRoots.any { within(it.trimEnd('/'), n) }) return target
                if (n.startsWith("/")) return target
            }
        }
        return null
    }

    /** Quotes one argument for /bin/sh, so a git message or path can't break out of the command. */
    fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
