package dev.phoneserver

/**
 * Stable, memorable names for everything the phone serves, so nobody has to remember an IP and a
 * port. `jellyfin.home.arpa` is the same on the LAN and over Tailscale because the name is only a
 * DNS rewrite in AdGuard Home; the addresses behind it are the phone's own addresses.
 */
object ServiceNamesCore {
    /** `home.arpa` is the IETF name reserved for home networks, so it never collides with the internet. */
    const val ZONE = "home.arpa"

    class Service(val id: String, val name: String, val host: String, val url: String, val port: Int) {
        fun json() = org.json.JSONObject()
            .put("id", id).put("name", name).put("host", host).put("url", url).put("port", port)
    }

    /** A DNS-safe hostname for a service id, never blank and never longer than a DNS label allows. */
    fun host(id: String): String {
        val label = id.lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-').take(63)
        return "${label.ifEmpty { "service" }}.$ZONE"
    }

    fun service(id: String, name: String, port: Int, path: String = ""): Service =
        Service(id, name, host(id), "http://${host(id)}:$port$path", port)

    /** The phone's own tools, which are not catalog modules but deserve a name too. */
    fun builtins(dashboardPort: Int): List<Service> = listOf(
        service("dashboard", "Phone Server dashboard", dashboardPort),
        service("files", "Files", dashboardPort, "/#files"),
        service("share", "Direct Share", dashboardPort, "/share/"),
        service("ai", "AI chat", dashboardPort, "/#ai"),
        service("mcp", "MCP for AI tools", dashboardPort, "/mcp"),
        service("ha", "Cluster and high availability", dashboardPort, "/#cluster"),
    )
}
