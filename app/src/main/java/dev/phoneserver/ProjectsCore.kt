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

    /** Quotes one argument for /bin/sh, so a git message or path can't break out of the command. */
    fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
