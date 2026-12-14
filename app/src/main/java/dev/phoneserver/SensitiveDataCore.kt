package dev.phoneserver

/** Keeps generated module credentials out of routine status and log responses. */
object SensitiveDataCore {
    private val patterns = listOf(
        Regex("(?i)(temporary password is provided for this session:\\s*)\\S+"),
        Regex("(?i)((?:Web UI|CalDAV/CardDAV|AdGuard Home|Syncthing|Ntfy|Radicale) login:\\s*\\S+\\s*/\\s*)\\S+"),
        Regex("(?i)(RPC\\b[^.·]*\\bsecret[:\\s]+)\\S+"),
    )

    /** The explicit module-connection endpoint is the only place that returns the plaintext. */
    fun redactLog(line: String): String = patterns.fold(line) { text, pattern ->
        pattern.replace(text) { match -> match.groupValues[1] + "[hidden — use Connection details]" }
    }
}
