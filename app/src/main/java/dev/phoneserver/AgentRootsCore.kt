package dev.phoneserver

/**
 * Extra host folders the user explicitly exposed to OpenCode and the MCP file tools. Each one is
 * bound into Alpine at the same absolute path and listed as its own file-browser root, so an agent
 * can create a project in a chosen system/storage folder without getting the whole phone.
 * Android-free so the allow rules are unit-tested.
 */
object AgentRootsCore {
    const val MAX_ROOTS = 16

    /** Prefixes that must never be exposed: virtual filesystems and read-only Android partitions. */
    private val DENIED = listOf("/proc/", "/sys/", "/dev/", "/apex/", "/system/", "/vendor/", "/product/", "/system_ext/", "/odm/")

    /** Parses a comma/newline-separated list into clean absolute paths; invalid entries are dropped. */
    fun clean(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (part in raw.split(',', '\n', ';')) {
            val p = normalize(part.trim())
            if (p != null && seen.size < MAX_ROOTS) seen.add(p)
        }
        return seen.toList()
    }

    /** A clean absolute path, or null for the filesystem root, traversal, NUL or a denied prefix. */
    fun normalize(path: String?): String? {
        if (path.isNullOrBlank()) return null
        if ('\u0000' in path) return null
        if (!path.startsWith("/")) return null
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.any { it == "." || it == ".." }) return null
        val p = "/" + parts.joinToString("/")
        if (p == "/") return null
        if (DENIED.any { p == it.removeSuffix("/") || p.startsWith(it) }) return null
        return p
    }

    /** A stable file-root id for a host path: `sys-storage-emulated-0-projects`. */
    fun rootId(path: String): String {
        val n = normalize(path) ?: return "sys-invalid"
        val slug = n.removePrefix("/").replace(Regex("[^A-Za-z0-9]+"), "-").trim('-').lowercase().take(48)
        return "sys-$slug".trimEnd('-').take(40)
    }
}
