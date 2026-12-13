package dev.phoneserver

import android.net.LocalSocket
import android.net.LocalSocketAddress
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Tailscale in userspace mode: joins the phone to a tailnet without root or a VPN slot.
 *
 * tailscaled forwards connections to the phone's Tailscale address to 127.0.0.1 on the same
 * port, so every module is reachable at 100.x.y.z:<port> (or <hostname>:<port> with MagicDNS).
 * DNS is the exception: an app can't listen on 53, so our tailscaled (patched, see
 * native/patches/tailscale-local-port-map.patch) sends port 53 to [DNS_PORT], where AdGuard
 * Home answers. Tailnet devices can then use the phone as their DNS server.
 * Settings are applied with `tailscale up --reset`, so the dashboard is the source of truth;
 * status is read straight from tailscaled's local API over its Unix socket.
 */
class Tailscale(private val p: Paths, private val c: Config) {
    val dir = File(p.root, "tailscale")
    private val socket = File(dir, "tailscaled.sock")
    private val authKeyFile = File(dir, "authkey")

    fun spec(): Spec {
        dir.mkdirs()
        val proxy = if (c.tailscaleProxy) listOf(
            "--socks5-server=127.0.0.1:$PROXY_PORT", "--outbound-http-proxy-listen=127.0.0.1:$PROXY_PORT",
        ) else emptyList()
        // Route DNS (53) straight to AdGuard Home (1053). The patched tailscaled
        // dials the loopback backend from a per-client loopback address (derived
        // from the client's tailnet IP) so AdGuard can tell tailnet clients apart
        // instead of seeing 127.0.0.1 for every device.
        val dnsProxyPort = DNS_PORT
        return Spec(
            "tailscaled",
            listOf(
                p.exe("tailscaled"), "--tun=userspace-networking", "--statedir=${dir.path}",
                "--socket=${socket.path}", "--port=0",
            ) + proxy,
            mapOf("TS_LOGS_DIR" to File(dir, "logs").path, "XDG_CACHE_HOME" to File(dir, "cache").path,
                "TS_LOCAL_PORT_MAP" to "53=$dnsProxyPort"),
        )
    }

    /** Runs the CLI (tailscaled answers to the name "tailscale"); returns exit code and output. */
    private fun cli(args: List<String>, timeoutS: Long = 30): Pair<Int, String> {
        val proc = ProcessBuilder(listOf(File(p.bin, "tailscale").path, "--socket=${socket.path}") + args)
            .redirectErrorStream(true).apply { environment().putAll(p.env()) }.start()
        val out = StringBuilder()
        val reader = Thread { proc.inputStream.bufferedReader().forEachLine { synchronized(out) { out.appendLine(it) } } }
            .apply { isDaemon = true; start() }
        val done = proc.waitFor(timeoutS, TimeUnit.SECONDS)
        if (!done) proc.destroy()
        reader.join(1000)
        return (if (done) proc.exitValue() else -1) to synchronized(out) { out.toString().trim() }
    }

    /**
     * Applies the saved settings. Without an auth key this starts an interactive login: the
     * URL shows up in [status] for the user to open. Returns an error message, or null.
     */
    fun apply(): String? = synchronized(LOCK) {
        if (!waitForSocket()) return remember("tailscaled isn't running")
        val key = c.tailscaleAuthKey
        if (key.isNotEmpty()) {
            authKeyFile.writeText(key)
            authKeyFile.setReadable(false, false); authKeyFile.setReadable(true, true)
        } else authKeyFile.delete()
        val args = mutableListOf("up", "--reset", "--timeout=${if (key.isEmpty()) 5 else 45}s", "--hostname=${c.tailscaleHostname}")
        if (key.isNotEmpty()) args += "--auth-key=file:${authKeyFile.path}"
        if (c.tailscaleExitNode) args += "--advertise-exit-node"
        c.tailscaleRoutes.takeIf { it.isNotEmpty() }?.let { args += "--advertise-routes=$it" }
        c.tailscaleTags.takeIf { it.isNotEmpty() }?.let { args += "--advertise-tags=$it" }
        val (rc, out) = cli(args, 60)
        // A timeout while waiting for the user to log in is expected.
        val loginPending = "To authenticate" in out || "timeout waiting" in out
        if (rc != 0 && !loginPending) return remember(out.lines().lastOrNull { it.isNotBlank() } ?: "tailscale up failed ($rc)")
        return remember(applyServe())
    }

    /** Publishes the dashboard over HTTPS on the tailnet (Serve) or the internet (Funnel). */
    private fun applyServe(): String? {
        if (state().optString("BackendState") != "Running") return null
        val port = c.dashboardPort.toString()
        val (rc, out) = when (c.tailscaleServe) {
            "tailnet" -> {
                cli(listOf("funnel", "reset"), 15)
                val served = cli(listOf("serve", "--bg", "--yes", port), 20)
                if (c.adguardTls) {
                    // AdGuard terminates TLS itself: DoT is a raw TCP pass-through and DoH goes
                    // to its HTTPS listener. The app's own DoH listener is skipped, so the two
                    // never compete for a port.
                    cli(listOf("serve", "--bg", "--yes", "--tcp=853", "tcp://127.0.0.1:${AdGuardTls.DOT_PORT}"), 20)
                    cli(listOf("serve", "--bg", "--yes", "--set-path=/dns-query", "http://127.0.0.1:${AdGuardTls.HTTPS_PORT}/dns-query"), 20)
                } else if (c.tailscaleDoh) {
                    // Fallback while AdGuard TLS is off: the app's loopback DoH listener.
                    cli(listOf("serve", "--bg", "--yes", "--set-path=${DohCore.PATH}", "http://127.0.0.1:${Doh.PORT}"), 20)
                }
                served
            }
            "funnel" -> cli(listOf("funnel", "--bg", "--yes", port), 20)
            else -> { cli(listOf("serve", "reset"), 15); return null }
        }
        if (rc == 0) {
            // Extra HTTPS mounts next to the dashboard: /mcp explicitly on 443, AdGuard's UI on
            // 8443 and OpenCode on 10000 when installed (Tailscale only serves 443/8443/10000).
            val adguardInstalled = File(p.root, "apps/adguard").exists()
            val opencodeInstalled = File(p.root, "apps/opencode").exists()
            for (args in TailscaleServeCore.extraMounts(c.dashboardPort, adguardInstalled, opencodeInstalled)) {
                val (mrc, mout) = cli(listOf("serve") + args, 20)
                if (mrc != 0) return remember(mout.lines().lastOrNull { it.isNotBlank() } ?: "tailscale serve mount failed ($mrc)")
            }
            return null
        }
        // The CLI asks the admin to turn on HTTPS or Funnel for the tailnet and prints where.
        return out.lines().firstOrNull { "https://login.tailscale.com" in it }?.trim()?.let { "Needs a tailnet setting: $it" }
            ?: out.lines().lastOrNull { it.isNotBlank() } ?: "tailscale ${c.tailscaleServe} failed ($rc)"
    }

    fun logout(): String? = synchronized(LOCK) {
        if (!waitForSocket(2)) return "tailscaled isn't running"
        val (rc, out) = cli(listOf("logout"), 20)
        return remember(if (rc == 0) null else out.ifEmpty { "logout failed ($rc)" })
    }

    /** Fetches this node's HTTPS certificate for [dnsName] into [certFile]/[keyFile]. */
    fun cert(dnsName: String, certFile: File, keyFile: File): String? = synchronized(LOCK) {
        if (!waitForSocket()) return "tailscaled isn't running"
        val (rc, out) = cli(listOf("cert", "--cert-file=${certFile.path}", "--key-file=${keyFile.path}", dnsName), 60)
        if (rc == 0 && certFile.isFile && keyFile.isFile) return null
        // Some builds of tailscaled answer the CLI's cert request with a plain 404 even though
        // the LocalAPI can issue the pair. Ask the daemon directly and unpack its ZIP.
        val apiError = certViaApi(dnsName, certFile, keyFile)
        if (apiError == null) return null
        // Android builds compile the LocalAPI cert route out (ipn/localapi/cert.go is !android),
        // but tailscaled still fetches the certificate for HTTPS Serve. Reuse that cached pair.
        if (TailscaleCertCore.install(dir, dnsName, certFile, keyFile)) return null
        val resetServe = c.tailscaleServe == "off"
        try {
            cli(listOf("serve", "--bg", "--yes", c.dashboardPort.toString()), 30)
            repeat(40) {
                if (TailscaleCertCore.install(dir, dnsName, certFile, keyFile)) return null
                Thread.sleep(500)
            }
        } finally {
            // Don't leave Serve turned on when the user had it off.
            if (resetServe) cli(listOf("serve", "reset"), 15)
        }
        return "Tailscale didn't issue an HTTPS certificate for $dnsName. In the Tailscale admin " +
            "console open DNS and turn on HTTPS Certificates, then try again. ($apiError)"
    }

    /** Fetches the certificate pair from tailscaled's LocalAPI (a ZIP with .crt and .key). */
    private fun certViaApi(dnsName: String, certFile: File, keyFile: File): String? {
        val path = "/localapi/v0/cert/${java.net.URLEncoder.encode(dnsName, "UTF-8")}?type=pair"
        val (code, body) = request(path) ?: return "tailscaled isn't answering on its socket"
        if (code != 200) {
            val text = String(body, Charsets.UTF_8).trim().take(240)
            return "Tailscale couldn't issue a certificate (HTTP $code)${if (text.isEmpty()) "" else ": $text"}. Enable HTTPS Certificates in the Tailscale admin console → DNS."
        }
        var crt: ByteArray? = null
        var key: ByteArray? = null
        try {
            java.util.zip.ZipInputStream(body.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val bytes = zip.readBytes()
                    when {
                        entry.name.endsWith(".crt") || entry.name.endsWith(".pem") && crt == null -> crt = bytes
                        entry.name.endsWith(".key") -> key = bytes
                    }
                }
            }
        } catch (e: Exception) {
            return "Tailscale returned an unreadable certificate: ${e.message}"
        }
        if (crt == null || key == null) return "Tailscale returned no certificate pair"
        certFile.parentFile?.mkdirs()
        certFile.writeBytes(crt)
        keyFile.writeBytes(key)
        return null
    }

    private fun waitForSocket(seconds: Int = 20): Boolean {
        repeat(seconds * 4) {
            if (socket.exists() && get("/localapi/v0/status?peers=false") != null) return true
            Thread.sleep(250)
        }
        return false
    }

    private fun state() = get("/localapi/v0/status?peers=false")?.let(::JSONObject) ?: JSONObject()

    /** What the dashboard shows: login state, addresses, peers and the Serve address. */
    fun status(): JSONObject {
        val o = JSONObject().put("error", lastError ?: JSONObject.NULL)
        val raw = get("/localapi/v0/status") ?: return o.put("state", "Stopped")
        val s = JSONObject(raw)
        val self = s.optJSONObject("Self")
        val dns = self?.optString("DNSName").orEmpty().trimEnd('.')
        val peers = s.optJSONObject("Peer")
        val online = peers?.keys()?.asSequence()?.count { peers.getJSONObject(it).optBoolean("Online") } ?: 0
        o.put("state", s.optString("BackendState"))
            .put("authUrl", s.optString("AuthURL"))
            .put("ips", s.optJSONArray("TailscaleIPs") ?: org.json.JSONArray())
            .put("dnsName", dns)
            .put("tailnet", s.optJSONObject("CurrentTailnet")?.optString("Name").orEmpty())
            .put("peers", peers?.length() ?: 0)
            .put("peersOnline", online)
            .put("version", s.optString("Version"))
            .put("certDomains", s.optJSONArray("CertDomains") ?: org.json.JSONArray())
            .put("peersListed", org.json.JSONArray().apply {
                for ((name, ip) in listedPeers(s)) put(JSONObject().put("name", name).put("ip", ip))
            })
        if (dns.isNotEmpty() && c.tailscaleServe != "off" && s.optString("BackendState") == "Running") o.put("serveUrl", "https://$dns")
        if (dns.isNotEmpty() && c.tailscaleServe == "tailnet" && c.tailscaleDoh) o.put("dohUrl", "https://$dns${DohCore.PATH}")
        s.optJSONArray("Health")?.let { o.put("health", it) }
        return o
    }

    /**
     * Tailnet devices that have an IPv4 address, as (name, 100.x.y.z). Read-only; used to
     * register each device as a named client in AdGuard Home. Empty if tailscaled is down.
     */
    fun peerAddresses(): List<Pair<String, String>> {
        val s = get("/localapi/v0/status")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyList()
        return listedPeers(s)
    }

    /** The (name, 100.x.y.z) pairs in a raw status body; IPv4 only, names from the device's host name. */
    private fun listedPeers(s: JSONObject): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        fun add(o: JSONObject?) {
            if (o == null) return
            val name = o.optString("HostName").ifBlank {
                o.optString("DNSName").trimEnd('.').substringBefore('.')
            }
            val ips = o.optJSONArray("TailscaleIPs") ?: return
            for (i in 0 until ips.length()) {
                val ip = ips.optString(i)
                if (ip.isEmpty() || ip.contains(':')) continue // IPv4 only
                out += (name.ifBlank { ip }) to ip
            }
        }
        add(s.optJSONObject("Self"))
        s.optJSONObject("Peer")?.let { peers -> peers.keys().forEach { add(peers.optJSONObject(it)) } }
        return out
    }

    /** GET on the local API over the Unix socket; null if tailscaled isn't answering. */
    private fun get(path: String): String? = request(path)?.let { (code, body) ->
        if (code == 200) String(body, Charsets.UTF_8) else null
    }

    /** A raw LocalAPI request: HTTP status and body bytes, or null when the socket is down. */
    private fun request(path: String): Pair<Int, ByteArray>? = try {
        LocalSocket().use { s ->
            s.connect(LocalSocketAddress(socket.path, LocalSocketAddress.Namespace.FILESYSTEM))
            s.soTimeout = 15000
            s.outputStream.write("GET $path HTTP/1.0\r\nHost: local-tailscaled.sock\r\n\r\n".toByteArray())
            val all = s.inputStream.readBytes()
            val split = indexOfHeaderEnd(all)
            if (split < 0) null else {
                val head = String(all, 0, split, Charsets.UTF_8)
                val code = head.substringBefore("\r\n").split(' ').getOrNull(1)?.toIntOrNull() ?: 0
                code to all.copyOfRange(split + 4, all.size)
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun indexOfHeaderEnd(b: ByteArray): Int {
        for (i in 0..b.size - 4) {
            if (b[i] == 13.toByte() && b[i + 1] == 10.toByte() && b[i + 2] == 13.toByte() && b[i + 3] == 10.toByte()) return i
        }
        return -1
    }

    companion object {
        const val PROXY_PORT = 1055
        /** Where AdGuard Home serves plain DNS; see apps.json. */
        const val DNS_PORT = 1053
        private val LOCK = Any()

        /** The last error from applying settings, until the next successful apply. */
        @Volatile
        private var lastError: String? = null

        private fun remember(error: String?) = error.also { lastError = it }
    }
}

