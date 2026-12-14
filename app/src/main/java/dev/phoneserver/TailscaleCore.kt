package dev.phoneserver

/**
 * Decides how [Tailscale.apply] (re)configures the embedded daemon. Pure logic, unit-tested.
 *
 * The rule that prevents stranding a phone (IR-005): a blank auth key must never reset a
 * running node. With no key and a running backend we only `set` prefs (hostname/routes/tags)
 * and keep the existing login; the interactive `up --reset` flow is reserved for a genuinely
 * logged-out node, and `--reset` with a key only when a key was explicitly provided.
 */
object TailscaleCore {
    enum class Mode { UP_WITH_KEY, SET_ONLY, UP_INTERACTIVE }

    data class Plan(val mode: Mode, val args: List<String>)

    fun plan(
        hasKey: Boolean,
        running: Boolean,
        hostname: String,
        routes: String,
        tags: String,
        exitNode: Boolean,
        authKeyFile: String,
    ): Plan {
        val extras = mutableListOf<String>()
        if (routes.isNotEmpty()) extras += "--advertise-routes=$routes"
        if (tags.isNotEmpty()) extras += "--advertise-tags=$tags"
        return when {
            hasKey -> Plan(Mode.UP_WITH_KEY, mutableListOf(
                "up", "--reset", "--timeout=45s", "--hostname=$hostname",
                "--auth-key=file:$authKeyFile",
            ).also { if (exitNode) it += "--advertise-exit-node"; it += extras })

            running -> Plan(Mode.SET_ONLY, mutableListOf(
                "set", "--hostname=$hostname", "--advertise-exit-node=$exitNode",
            ).also { it += extras })

            else -> Plan(Mode.UP_INTERACTIVE, mutableListOf(
                "up", "--reset", "--timeout=5s", "--hostname=$hostname",
            ).also { if (exitNode) it += "--advertise-exit-node"; it += extras })
        }
    }
}
