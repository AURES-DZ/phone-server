package dev.phoneserver

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Base64
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection

/**
 * Encrypted DNS for AdGuard Home: the admin UI over HTTPS, DNS-over-HTTPS and DNS-over-TLS, using
 * the phone's Tailscale certificate (`tailscale cert`). Android apps can't bind 443/853, so the
 * admin UI and DoH listen on [HTTPS_PORT] and AdGuard's DoT on [DOT_PORT]; Tailscale Serve maps the
 * well-known ports to them on the tailnet. [DOT_PORT] must stay different from [Doh.PORT], the
 * loopback listener used by the app's own DoH fallback.
 *
 * Filtering self-heal is file-first and does not depend on the AdGuard API password: repair
 * `AdGuardHome.yaml` with [AdGuardFilteringCore.validateAndRepair], then restart the AdGuard
 * daemon through the existing [Supervisor] path. The optional API refresh only runs best-effort
 * and logs `auth-unavailable` on 401.
 */
object AdGuardTls {
    const val HTTPS_PORT = 8443
    const val DOT_PORT = 8854
    /** Guest (proot) path of the certificate folder; AdGuard can't see Android's real paths. */
    private const val GUEST_HOME = "/var/lib/adguardhome"
    private const val TAG = "AdGuardTls"
    private const val VERIFY_DOMAIN = "doubleclick.net"
    private const val VERIFY_TTL_MS = 8_000L
    private const val API_CACHE_TTL_MS = 5_000L

    @Volatile private var lastError: String? = null
    @Volatile private var lastRepairKeys: List<String> = emptyList()
    @Volatile private var verifyCache: Pair<Long, JSONObject>? = null
    @Volatile private var apiCache: Pair<Long, JSONObject>? = null

    private fun home(ctx: Context): File = File(Paths(ctx).root, "alpine$GUEST_HOME")
    private fun yaml(ctx: Context) = File(home(ctx), "AdGuardHome.yaml")
    private fun cert(ctx: Context, name: String) = File(home(ctx), "certs/$name")

    /** Path of the AdGuard config file (for the dashboard status/repair handlers). */
    fun configFile(ctx: Context): File = yaml(ctx)

    /** Current AdGuardHome.yaml text, or "" when the module isn't installed. */
    fun configText(ctx: Context): String =
        runCatching { yaml(ctx).readText() }.getOrDefault("")

    /** Last error recorded by enable/repair, or null. */
    fun error(): String? = lastError

    /** Keys changed by the most recent [repairConfig] call (empty when nothing changed). */
    fun lastRepairKeys(): List<String> = lastRepairKeys

    /** Copies the YAML to `AdGuardHome.yaml.bak` before any write. */
    private fun backup(ctx: Context): Boolean {
        val f = yaml(ctx)
        if (!f.isFile) return false
        return runCatching {
            f.copyTo(File(f.parentFile, "AdGuardHome.yaml.bak"), overwrite = true)
            true
        }.getOrDefault(false)
    }

    private fun writeConfig(ctx: Context, text: String): Boolean {
        backup(ctx)
        return runCatching {
            val f = yaml(ctx)
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(text)
            tmp.renameTo(f)
            true
        }.getOrDefault(false)
    }

    /**
     * True when AdGuard accepts both the HTTPS admin/DoH listener and the DoT listener. Checking
     * only 8443 used to report success while DoT was unable to bind its port.
     */
    private fun listening(): Boolean = listOf(HTTPS_PORT, DOT_PORT).all { port ->
        try {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 700); true }
        } catch (_: Exception) { false }
    }

    fun status(ctx: Context): JSONObject {
        val cfg = Config(ctx)
        val y = configText(ctx)
        val ts = runCatching { Tailscale(Paths(ctx), cfg).status() }.getOrNull() ?: JSONObject()
        return JSONObject()
            .put("enabled", AdGuardTlsCore.enabled(y))
            .put("httpsPort", HTTPS_PORT)
            .put("dotPort", DOT_PORT)
            .put("certs", cert(ctx, "fullchain.pem").isFile && cert(ctx, "privkey.pem").isFile)
            .put("listening", listening())
            .put("dnsName", ts.optString("dnsName"))
            .put("certDomains", ts.optJSONArray("certDomains") ?: JSONArray())
            .put("error", lastError ?: JSONObject.NULL)
    }

    /** Fetches the certificate and turns encryption on. Returns an error, or null. */
    fun enable(ctx: Context): String? {
        val paths = Paths(ctx)
        val cfg = Config(ctx)
        if (!home(ctx).isDirectory) return "AdGuard Home isn't installed".also { lastError = it }
        val ts = runCatching { Tailscale(paths, cfg).status() }.getOrNull() ?: JSONObject()
        val dns = ts.optString("dnsName")
        if (dns.isEmpty()) {
            return "Tailscale must be running with an HTTPS name. Turn on MagicDNS in Tailscale, then try again.".also { lastError = it }
        }
        val domains = ts.optJSONArray("certDomains")
        if (domains != null && domains.length() > 0 && (0 until domains.length()).none { domains.optString(it).trimEnd('.') == dns.trimEnd('.') }) {
            return "Tailscale hasn't issued an HTTPS certificate for $dns. In the Tailscale admin console open DNS and turn on HTTPS Certificates, then try again.".also { lastError = it }
        }
        val certFile = cert(ctx, "fullchain.pem").also { it.parentFile?.mkdirs() }
        val keyFile = cert(ctx, "privkey.pem")
        Tailscale(paths, cfg).cert(dns, certFile, keyFile)?.let { return it.also { e -> lastError = e } }
        val y = runCatching { yaml(ctx).readText() }.getOrElse { return "Couldn't read AdGuardHome.yaml: ${it.message}".also { e -> lastError = e } }
        // AdGuard runs inside proot, where the Alpine root is "/". The host path is not visible
        // there, so the YAML must point at the guest path of the same files.
        val guestCert = "$GUEST_HOME/certs/${certFile.name}"
        val guestKey = "$GUEST_HOME/certs/${keyFile.name}"
        val withTls = AdGuardTlsCore.withTls(y, dns, guestCert, guestKey, HTTPS_PORT, DOT_PORT)
        // Repair filtering in the same single write (backup once, before any change) and restart.
        val result = AdGuardFilteringCore.validateAndRepair(withTls)
        if (!writeConfig(ctx, result.text)) {
            return "Couldn't write AdGuardHome.yaml".also { lastError = it }
        }
        cfg.adguardTls = true
        lastError = null
        lastRepairKeys = result.changedKeys
        apiCache = null
        restartAdguard(ctx)
        return null
    }

    fun disable(ctx: Context): String? {
        val cfg = Config(ctx)
        val f = yaml(ctx)
        if (!f.isFile) return "AdGuard Home isn't installed".also { lastError = it }
        val y = f.readText()
        if (AdGuardTlsCore.enabled(y) && !writeConfig(ctx, AdGuardTlsCore.withTlsDisabled(y))) {
            return "Couldn't write AdGuardHome.yaml".also { lastError = it }
        }
        cfg.adguardTls = false
        apiCache = null
        verifyCache = null
        lastError = null
        restartAdguard(ctx)
        return null
    }

    /**
     * Repairs the AdGuard Home configuration and restarts the AdGuard daemon when changes were
     * made. Returns the [AdGuardFilteringCore.RepairResult] or null on error (see [error]).
     */
    fun repairConfig(ctx: Context, restart: Boolean = true): AdGuardFilteringCore.RepairResult? {
        val f = yaml(ctx)
        if (!f.isFile) {
            lastError = "AdGuard Home isn't installed"
            return null
        }
        val y = runCatching { f.readText() }.getOrElse {
            lastError = "Couldn't read AdGuardHome.yaml: ${it.message}"
            return null
        }
        val result = runCatching { AdGuardFilteringCore.validateAndRepair(y) }.getOrElse {
            // Parse/repair failed: restore from backup if it exists
            val bak = File(f.parentFile, "AdGuardHome.yaml.bak")
            if (bak.isFile) {
                runCatching { bak.copyTo(f, overwrite = true) }
            }
            lastError = "Repair parse failed: ${it.message}"
            return null
        }
        lastRepairKeys = result.changedKeys
        if (result.changed) {
            if (!writeConfig(ctx, result.text)) {
                lastError = "Couldn't write AdGuardHome.yaml"
                return null
            }
            apiCache = null
            verifyCache = null
            if (restart) {
                restartAdguard(ctx)
                tryApiRefresh(ctx)
            }
        }
        lastError = null
        return result
    }

    /** Restarts only the AdGuard daemon through the existing supervisor path. */
    private fun restartAdguard(ctx: Context) {
        val d = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == "adguard" }
        if (d != null) {
            d.restart()
        } else {
            ServerService.restart(ctx)
        }
    }

    /**
     * Optional best-effort AdGuard API refresh. Never needed for the self-heal path: if the
     * initial password is missing or the API answers 401, log `auth-unavailable` and continue.
     */
    private fun tryApiRefresh(ctx: Context) {
        runCatching {
            val pwFile = File(home(ctx), ".initial-password")
            if (!pwFile.isFile) return@runCatching
            val pw = pwFile.readText().trim()
            if (pw.isEmpty()) return@runCatching
            // Use the configured endpoint: when TLS is on, AdGuard no longer listens on the
            // plain HTTP port 3000, so a hardcoded http://127.0.0.1:3000 refresh always failed.
            val ep = AdGuardEndpointCore.resolve(configText(ctx))
            val conn = (URL("${ep.baseUrl}/control/filtering/refresh").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 800
                readTimeout = 1200
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("admin:$pw".toByteArray()))
                val serverName = ep.serverName
                if (this is HttpsURLConnection && serverName != null) {
                    hostnameVerifier = HostnameVerifier { _, session ->
                        HttpsURLConnection.getDefaultHostnameVerifier().verify(serverName, session)
                    }
                }
            }
            conn.outputStream.use { it.write("{\"whitelist\":false}".toByteArray()) }
            if (conn.responseCode == 401) Log.w(TAG, "auth-unavailable")
            conn.disconnect()
        }
    }

    /**
     * Asks AdGuard Home itself (`GET /control/filtering/status`) whether runtime filtering is
     * enabled and how many blocking rules its enabled filters carry. This is the end-to-end
     * self-check after a config repair: the daemon may reject or rewrite the file, so only the
     * running instance can prove `enabled=true`.
     *
     * Uses the generated admin password from `.initial-password`; it is never logged or returned.
     * Honest unavailable states: `available=false` with `error` = `not-installed`, `no-password`,
     * `auth-unavailable` (HTTP 401), `http-NNN` or a connection error. A reply is cached for 5 s.
     */
    fun apiFilteringStatus(ctx: Context, fresh: Boolean = false): JSONObject {
        if (!fresh) {
            apiCache?.let { (at, cached) ->
                val age = System.currentTimeMillis() - at
                if (age >= 0 && age < API_CACHE_TTL_MS) {
                    return JSONObject(cached.toString())
                }
            }
        }
        fun done(obj: JSONObject): JSONObject {
            apiCache = System.currentTimeMillis() to JSONObject(obj.toString())
            return obj
        }
        val y = configText(ctx)
        if (y.isBlank()) {
            return done(JSONObject().put("available", false).put("enabled", JSONObject.NULL)
                .put("enabledFilters", 0).put("rulesTotal", 0).put("healthy", false)
                .put("error", "not-installed"))
        }
        val pwFile = File(home(ctx), ".initial-password")
        val pw = runCatching { pwFile.readText().trim() }.getOrDefault("")
        if (pw.isEmpty()) {
            return done(JSONObject().put("available", false).put("enabled", JSONObject.NULL)
                .put("enabledFilters", 0).put("rulesTotal", 0).put("healthy", false)
                .put("error", "no-password"))
        }
        val ep = AdGuardEndpointCore.resolve(y)
        var conn: HttpURLConnection? = null
        return try {
            val http = URL("${ep.baseUrl}/control/filtering/status").openConnection() as HttpURLConnection
            conn = http
            http.apply {
                requestMethod = "GET"
                connectTimeout = 1200
                readTimeout = 1600
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("admin:$pw".toByteArray()))
                val serverName = ep.serverName
                if (this is HttpsURLConnection && serverName != null) {
                    hostnameVerifier = HostnameVerifier { _, session ->
                        HttpsURLConnection.getDefaultHostnameVerifier().verify(serverName, session)
                    }
                }
            }
            val code = http.responseCode
            if (code == 401) {
                done(JSONObject().put("available", false).put("enabled", JSONObject.NULL)
                    .put("enabledFilters", 0).put("rulesTotal", 0).put("healthy", false)
                    .put("error", "auth-unavailable"))
            } else if (code !in 200..299) {
                done(JSONObject().put("available", false).put("enabled", JSONObject.NULL)
                    .put("enabledFilters", 0).put("rulesTotal", 0).put("healthy", false)
                    .put("error", "http-$code"))
            } else {
                val text = http.inputStream.bufferedReader().use { it.readText() }
                val parsed = AdGuardFilteringCore.parseFilteringStatus(text)
                if (parsed == null) {
                    done(JSONObject().put("available", false).put("enabled", JSONObject.NULL)
                        .put("enabledFilters", 0).put("rulesTotal", 0).put("healthy", false)
                        .put("error", "unparseable"))
                } else {
                    done(JSONObject().put("available", true).put("enabled", parsed.enabled)
                        .put("enabledFilters", parsed.enabledFilters)
                        .put("rulesTotal", parsed.rulesTotal)
                        .put("healthy", parsed.healthy)
                        .put("error", JSONObject.NULL))
                }
            }
        } catch (e: Exception) {
            done(JSONObject().put("available", false).put("enabled", JSONObject.NULL)
                .put("enabledFilters", 0).put("rulesTotal", 0).put("healthy", false)
                .put("error", "unreachable: ${(e.message ?: e.javaClass.simpleName).take(120)}"))
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /**
     * Verifies that AdGuard filtering is actually working by querying a known blocked domain.
     * Returns JSON with `filteringVerified` (boolean), `domain` and `result`.
     * Does not require API authentication — sends a direct DNS query to 127.0.0.1:1053.
     */
    fun verifyFiltering(ctx: Context): JSONObject {
        verifyCache?.let { (at, cached) ->
            if (System.currentTimeMillis() - at in 0 until VERIFY_TTL_MS) {
                return JSONObject(cached.toString())
            }
        }
        val result = JSONObject()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket()
            socket.soTimeout = 1500
            val query = buildDnsQuery(VERIFY_DOMAIN)
            socket.send(DatagramPacket(query, query.size, InetSocketAddress("127.0.0.1", 1053)))
            val response = ByteArray(512)
            val packet = DatagramPacket(response, response.size)
            socket.receive(packet)
            val parsed = parseDnsResponse(response, packet.length)
            val blocked = parsed.contains("0.0.0.0") || parsed.contains("NXDOMAIN")
            result.put("filteringVerified", blocked)
            result.put("domain", VERIFY_DOMAIN)
            result.put("result", if (blocked) "BLOCKED ($parsed)" else "NOT BLOCKED ($parsed)")
        } catch (e: Exception) {
            result.put("filteringVerified", false)
            result.put("domain", VERIFY_DOMAIN)
            result.put("result", "ERROR: ${e.message}")
        } finally {
            runCatching { socket?.close() }
        }
        verifyCache = System.currentTimeMillis() to JSONObject(result.toString())
        return result
    }

    private fun buildDnsQuery(domain: String): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        dos.writeShort(0x1234) // Transaction ID
        dos.writeShort(0x0100) // Flags: standard query, recursion desired
        dos.writeShort(1) // QDCOUNT
        dos.writeShort(0) // ANCOUNT
        dos.writeShort(0) // NSCOUNT
        dos.writeShort(0) // ARCOUNT
        for (label in domain.split(".")) {
            dos.writeByte(label.length)
            dos.write(label.toByteArray(Charsets.US_ASCII))
        }
        dos.writeByte(0)
        dos.writeShort(1) // QTYPE A
        dos.writeShort(1) // QCLASS IN
        dos.flush()
        return baos.toByteArray()
    }

    /** Parses a DNS response: returns "NXDOMAIN", an rcode, or the A-record addresses. */
    private fun parseDnsResponse(data: ByteArray, length: Int): String {
        if (length < 12) return "TRUNCATED"
        fun u8(i: Int) = data[i].toInt() and 0xFF
        fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
        val flags = u16(2)
        val rcode = flags and 0x0F
        if (rcode == 3) return "NXDOMAIN"
        if (rcode != 0) return "RCODE=$rcode"
        val qdcount = u16(4)
        val ancount = u16(6)
        var pos = 12

        fun skipName() {
            while (pos < length) {
                val len = u8(pos)
                if (len == 0) { pos += 1; return }
                if ((len and 0xC0) == 0xC0) { pos += 2; return }
                pos += 1 + len
            }
        }

        repeat(qdcount) {
            skipName()
            pos += 4 // QTYPE + QCLASS
        }
        val ips = mutableListOf<String>()
        repeat(ancount) {
            if (pos >= length) return@repeat
            skipName()
            if (pos + 10 > length) return@repeat
            val type = u16(pos)
            val rdlength = u16(pos + 8)
            pos += 10
            if (type == 1 && rdlength == 4 && pos + 4 <= length) {
                ips.add("${u8(pos)}.${u8(pos + 1)}.${u8(pos + 2)}.${u8(pos + 3)}")
            }
            pos += rdlength
        }
        return if (ips.isEmpty()) "NO_A_RECORD" else ips.joinToString(" ")
    }
}
