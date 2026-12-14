package dev.phoneserver

/**
 * Pure helpers for the optional root path. Nothing here runs a command: [Root] does that, and
 * every decision that can be tested lives here so it is covered by JVM tests.
 *
 * Android without root cannot bind a port below 1024, and a few features (AdGuard Home's DHCP
 * server on UDP 67, some firewall rules) need that. Where root is present we say so plainly and
 * only then offer the rooted action; where it is not, the dashboard explains why the switch stays
 * off instead of pretending it works.
 */
object RootCore {
    /** Whether the output of `su -c id` shows the root user (uid=0). */
    fun isRoot(idOutput: String?): Boolean {
        val text = idOutput?.trim().orEmpty()
        return text.contains("uid=0(") || text == "uid=0"
    }

    /**
     * A shell command wrapped so a single argument list runs under `su`. Blank commands are
     * rejected; the command itself is passed as one string to `su -c`, exactly as the user typed
     * it in the terminal, so quoting stays the caller's responsibility.
     */
    fun suCommand(command: String): List<String>? {
        val cmd = command.trim()
        if (cmd.isEmpty() || cmd.length > 8192) return null
        return listOf("su", "-c", cmd)
    }

    /** What a rooted phone unlocks, for the honest capability note. */
    fun capabilities(): List<String> = listOf(
        "AdGuard Home DHCP on UDP port 67",
        "Firewall rules for ports below 1024",
        "Silent APK installs without the Shizuku service",
    )
}
