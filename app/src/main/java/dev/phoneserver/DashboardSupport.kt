package dev.phoneserver

import org.json.JSONObject
import java.security.MessageDigest

// DASH-R2 shared support constants/helpers moved verbatim from Dashboard's companion object.

internal const val ROLLOUT_POLL_MS = 10_000L
internal const val ROLLOUT_MEMBER_TIMEOUT_MS = 10 * 60_000L

/** Hibernation evaluator cadence: one idle pass per minute is plenty at a 5-minute minimum threshold. */
internal const val HIBERNATION_EVAL_MS = 60_000L

/** Wake-gate poll interval while waiting for a sleeping daemon to reach RUNNING. */
internal const val HIBERNATION_WAKE_POLL_MS = 100L

internal const val COOKIE = "ps_session"
/** Sessions set before 1.0.34; accepted so a dashboard tab is not logged out by the rename. */
internal const val LEGACY_COOKIE = "phoneserver_session"
internal val VENDOR = setOf("xterm.js", "xterm.css", "addon-fit.js", "JetBrainsMono-Regular.woff2")

internal val SECURITY_HEADERS = mapOf(
    "Content-Security-Policy" to "default-src 'self'; img-src 'self' blob:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; object-src 'none'; frame-src http: https:; base-uri 'none'; frame-ancestors 'none'; form-action 'self'",
    "X-Frame-Options" to "DENY",
    "Referrer-Policy" to "no-referrer",
)

internal class Core(val id: String, val name: String, val description: String, val port: Int, val service: String)

internal val CORE = listOf(
    Core("ssh", "SSH & SFTP", "Shell and file transfer, public-key login only.", Config.DEFAULT_SSH_PORT, "sshd"),
    Core("web", "Web hosting", "Caddy web server for ~/www and deployed sites.", 8080, "caddy"),
    Core("tunnel", "Cloudflare Tunnel", "Publishes services on the internet, no port forwarding.", 0, "cloudflared"),
    Core("tailscale", "Tailscale", "Private access from your own devices, anywhere. No VPN slot or root needed.", 0, "tailscaled"),
    Core("filetransfer", "File Transfer", "SFTP, FTPS and WebDAV over HTTPS for moving files to and from this phone. Off by default.", FileTransferCore.DEFAULT_FTP_PORT, "filetransfer"),
    Core("nginx-proxy", "Nginx Proxy", "HTTP path proxy: route each /<prefix> to a local service. Default off, port 8089.", NginxProxyCore.DEFAULT_PORT, "nginx-proxy"),
)

/** Weak validator for jsonWithEtag: quoted SHA-256 hex of the exact body bytes. */
internal fun etagFor(body: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(body)
    val hex = StringBuilder(digest.size * 2)
    for (b in digest) {
        val v = b.toInt() and 0xff
        hex.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0xf])
    }
    return "W/\"" + hex + "\""
}

/** RFC 9110 If-None-Match weak comparison: comma list, `*`, optional W/ prefixes. */
internal fun etagMatches(ifNoneMatch: String?, etag: String): Boolean {
    val current = normalizeEtag(etag) ?: return false
    return ifNoneMatch?.split(',')?.any { candidate ->
        val c = normalizeEtag(candidate)
        c == "*" || c == current
    } == true
}

private fun normalizeEtag(v: String): String? {
    var s = v.trim()
    if (s.startsWith("W/") || s.startsWith("w/")) s = s.substring(2).trim()
    return s.ifEmpty { null }
}
