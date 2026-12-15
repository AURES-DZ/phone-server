package dev.phoneserver

import java.net.URI

/** Validation shared by the native controls and their security boundaries. */
object PhoneSettings {
    fun validPassword(value: String) = value.length in 12..128 && value.none { it.isISOControl() }
    fun validHostname(value: String) = value.length in 1..63 && Regex("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?").matches(value)
    fun isPanelUrl(value: String, port: Int): Boolean = try {
        val uri = URI(value)
        uri.scheme == "http" && uri.host == "127.0.0.1" && uri.port == port && uri.rawUserInfo == null
    } catch (_: Exception) { false }

    fun isLoopbackHost(host: String?): Boolean = host == "127.0.0.1" || host == "localhost"

    /**
     * URLs the in-app WebView may load itself: the panel origin (no userinfo tricks) and
     * loopback ports of catalog modules that use HTTP Basic auth (OpenCode), where userinfo
     * is the sanctioned credential channel. Anything else is diverted to the system browser
     * so the WebView never wanders off (IR-001 follow-up).
     */
    fun isInternalModuleUrl(value: String, panelPort: Int, basicPorts: Set<Int>): Boolean = try {
        val uri = URI(value)
        uri.scheme == "http" && isLoopbackHost(uri.host) &&
            ((uri.port == panelPort && uri.rawUserInfo == null) || uri.port in basicPorts)
    } catch (_: Exception) { false }

    /** Explicit port of [value], or null when the URL has none / does not parse. */
    fun urlPort(value: String): Int? = try {
        URI(value).port.takeIf { it in 1..65535 }
    } catch (_: Exception) { null }
}

