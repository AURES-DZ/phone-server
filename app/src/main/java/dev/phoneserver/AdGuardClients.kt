package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection

/**
 * Registers every Tailscale device as a named client in AdGuard Home, so its query log and
 * statistics show device names instead of the derived loopback address.
 *
 * Phone Server's patched tailscaled dials AdGuard from a per-device loopback address
 * (100.a.b.c -> 127.a.b.c), so AdGuard can already tell devices apart; this adds the names.
 * Runs on the server's scheduler; every step is best-effort and never throws.
 */
object AdGuardClients {

    /** The admin API address, read from AdGuard's own config (TLS moves it to https :8443). */
    private fun endpoint(paths: Paths): AdGuardEndpointCore.Endpoint {
        val yaml = File(paths.root, "alpine/var/lib/adguardhome/AdGuardHome.yaml")
            .takeIf { it.isFile }?.readText()
        return AdGuardEndpointCore.resolve(yaml)
    }

    /** True when every client name was accepted; false when AdGuard was not ready, so a retry is due. */
    fun sync(paths: Paths, cfg: Config, lanNames: Map<String, String> = emptyMap()): Boolean {
        val password = File(paths.root, "alpine/var/lib/adguardhome/.initial-password")
            .takeIf { it.isFile }?.readText()?.trim().orEmpty()
        if (password.isEmpty()) return true
        // /localapi/v0/status is the call the dashboard itself uses, so read the peer list from it
        // first and fall back to peerAddresses(): a change in one path can no longer silence naming.
        val tailscale = Tailscale(paths, cfg)
        val peers = if (!cfg.tailscaleEnabled) emptyList() else runCatching {
            val fromStatus = tailscale.status().optJSONArray("peersListed")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    a.optJSONObject(i)?.let { o -> o.optString("name") to o.optString("ip") }
                }
            }.orEmpty()
            if (fromStatus.isNotEmpty()) fromStatus else tailscale.peerAddresses()
        }.getOrDefault(emptyList())
        if (peers.isEmpty() && lanNames.isEmpty()) {
            Jobs.line("AdGuard names: no tailnet devices or saved LAN names to register yet")
            return true
        }
        val auth = "Basic " + Base64.getEncoder().encodeToString("admin:$password".toByteArray())
        val ep = endpoint(paths)
        val existing = existingClients(ep, auth)
        val knownDomains = existingRewrites(ep, auth)
        var added = 0
        var updated = 0
        var failed = 0
        var lastCode = 0
        var lastWhy = ""
        // AdGuard Home ≥ v1.0.0 answers /control/clients/add with HTTP 400 when another
        // persistent client already uses the same name or IP, so the writes are planned up
        // front: known ids are skipped, known names are updated in place, the rest is added.
        for (action in AdGuardClientsCore.planClientActions(existing, peers)) {
            when (action) {
                is AdGuardClientsCore.ClientAction.Skip -> {}
                is AdGuardClientsCore.ClientAction.Add -> {
                    // AdGuard defaults a new client to its own (empty) settings; opt it into the
                    // global blocklists or this device would bypass every filter.
                    val body = JSONObject().put("name", action.name).put("ids", JSONArray().put(action.id))
                        .put("use_global_settings", true).put("use_global_blocked_services", true).toString()
                    val (code, why) = runCatching { post(ep, "/control/clients/add", auth, body) }.getOrElse { -1 to it.message.orEmpty() }
                    if (code in 200..299) added++ else { failed++; lastCode = code; lastWhy = why }
                }
                is AdGuardClientsCore.ClientAction.Update -> {
                    val data = JSONObject().put("name", action.name).put("ids", JSONArray(action.ids))
                    val body = JSONObject().put("name", action.name).put("data", data).toString()
                    val (code, why) = runCatching { post(ep, "/control/clients/update", auth, body) }.getOrElse { -1 to it.message.orEmpty() }
                    if (code in 200..299) updated++ else { failed++; lastCode = code; lastWhy = why }
                }
            }
        }
        // Tailnet and LAN devices both get <name>.home.arpa when that name is still free.
        var rewrites = 0
        for ((name, ip) in peers + lanNames.toList()) {
            val domain = AdGuardClientsCore.domain(name) ?: continue
            if (domain in knownDomains) continue
            val body = JSONObject().put("domain", domain).put("answer", ip).put("enabled", true).toString()
            val (code, why) = runCatching { post(ep, "/control/rewrite/add", auth, body) }.getOrElse { -1 to it.message.orEmpty() }
            if (code in 200..299) rewrites++ else { failed++; lastCode = code; lastWhy = why }
        }
        // Say plainly what happened: a failure here used to look like success and silently stop naming.
        Jobs.line("AdGuard names on ${ep.baseUrl}: $added added, $updated updated, $rewrites rewrite(s) registered" +
            (if (failed > 0) ", $failed failed (last HTTP " + (if (lastCode <= 0) "no answer" else lastCode.toString()) +
                (if (lastWhy.isNotBlank()) ": ${lastWhy.take(140)}" else "") + ")" else "") +
            ", ${peers.size} tailnet device(s), ${lanNames.size} LAN name(s)")
        return failed == 0
    }

    /**
     * Publishes service hostnames as DNS rewrites. Each name points at every address this phone
     * has, so `jellyfin.home.arpa` works on the LAN and over Tailscale alike. Existing rewrites are
     * left alone: a name the user set up by hand is never overwritten.
     */
    fun publish(paths: Paths, services: Map<String, List<String>>): Int {
        if (services.isEmpty()) return 0
        val password = File(paths.root, "alpine/var/lib/adguardhome/.initial-password")
            .takeIf { it.isFile }?.readText()?.trim().orEmpty()
        if (password.isEmpty()) return 0
        val auth = "Basic " + Base64.getEncoder().encodeToString("admin:$password".toByteArray())
        val ep = endpoint(paths)
        val have = existingRewritePairs(ep, auth)
        var added = 0
        for ((domain, answers) in services) {
            for (ip in answers.map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
                if ("$domain\u0000$ip" in have) continue
                val body = JSONObject().put("domain", domain).put("answer", ip).put("enabled", true).toString()
                val (code, _) = runCatching { post(ep, "/control/rewrite/add", auth, body) }.getOrElse { -1 to "" }
                if (code in 200..299) added++
            }
        }
        if (added > 0) Jobs.line("AdGuard names published: $added rewrite(s)")
        return added
    }

    /** Every (domain, answer) rewrite already in AdGuard, so a repeat run does not duplicate one. */
    private fun existingRewritePairs(ep: AdGuardEndpointCore.Endpoint, auth: String): Set<String> = runCatching {
        val text = get(ep, "/control/rewrite/list", auth) ?: return emptySet()
        val arr = JSONArray(text)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val domain = o.optString("domain").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            "$domain\u0000${o.optString("answer")}"
        }.toSet()
    }.getOrDefault(emptySet())

    /** Domains already in AdGuard's DNS rewrites, with their answers, so we don't re-add or hijack one. */
    private fun existingRewrites(ep: AdGuardEndpointCore.Endpoint, auth: String): Map<String, String> = runCatching {
        val text = get(ep, "/control/rewrite/list", auth) ?: return emptyMap()
        val arr = JSONArray(text)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            o.optString("domain").takeIf { it.isNotEmpty() }?.let { it to o.optString("answer") }
        }.toMap()
    }.getOrDefault(emptyMap())

    /** Every persistent client in AdGuard as (name, ids), so the add/update plan cannot clash. */
    private fun existingClients(ep: AdGuardEndpointCore.Endpoint, auth: String): List<Pair<String, List<String>>> = runCatching {
        val text = get(ep, "/control/clients", auth) ?: return emptyList()
        val clients = JSONObject(text).optJSONArray("clients") ?: return emptyList()
        (0 until clients.length()).mapNotNull { i ->
            val c = clients.optJSONObject(i) ?: return@mapNotNull null
            val idsArr = c.optJSONArray("ids") ?: JSONArray()
            val ids = (0 until idsArr.length()).map(idsArr::optString)
            c.optString("name") to ids
        }
    }.getOrDefault(emptyList())

    /**
     * Repairs every registered loopback client (the per-device addresses tailscaled uses) that does
     * not follow AdGuard's global settings. Runs even when no Tailscale peer is currently listed, so
     * a device registered earlier is fixed after an AdGuard update or a config reset. Returns the
     * number of clients switched; never throws.
     */
    fun ensureGlobalClients(paths: Paths): Int {
        val password = password(paths) ?: return 0
        val auth = auth(password)
        val ep = endpoint(paths)
        var fixed = 0
        for ((id, client) in existingClientObjects(ep, auth)) {
            if (!id.startsWith("127.")) continue
            if (!AdGuardClientsCore.needsGlobalSettings(
                    client.optBoolean("use_global_settings", false),
                    client.optBoolean("use_global_blocked_services", false)
                )) continue
            val clientName = client.optString("name").ifBlank { id }
            val ids = client.optJSONArray("ids") ?: JSONArray().put(id)
            val body = JSONObject()
                .put("name", clientName)
                .put("data", JSONObject()
                    .put("name", clientName)
                    .put("ids", ids)
                    .put("use_global_settings", true)
                    .put("use_global_blocked_services", true))
                .toString()
            val (code, _) = runCatching { post(ep, "/control/clients/update", auth, body) }.getOrElse { -1 to "" }
            if (code in 200..299) fixed++
        }
        return fixed
    }

    /** Reads a JSON object from AdGuard's API with the generated admin password; null when unreachable. */
    internal fun authedGet(paths: Paths, path: String): JSONObject? {
        val password = password(paths) ?: return null
        val ep = endpoint(paths)
        return runCatching { get(ep, path, auth(password)) }?.getOrNull()?.let(::JSONObject)
    }

    /** POSTs to AdGuard's API with the generated admin password; returns HTTP code and body. */
    internal fun authedPost(paths: Paths, path: String, body: JSONObject? = null): Pair<Int, String> {
        val password = password(paths) ?: return -1 to "no admin password"
        val ep = endpoint(paths)
        val text = body?.toString() ?: ""
        return runCatching { post(ep, path, auth(password), text) }.getOrElse { -1 to (it.message ?: "request failed") }
    }

    private fun password(paths: Paths): String? =
        File(paths.root, "alpine/var/lib/adguardhome/.initial-password")
            .takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

    private fun auth(password: String): String =
        "Basic " + Base64.getEncoder().encodeToString("admin:$password".toByteArray())

    /** Every configured client id mapped to its client object, so a repeat run can repair settings. */
    private fun existingClientObjects(ep: AdGuardEndpointCore.Endpoint, auth: String): Map<String, JSONObject> = runCatching {
        val text = get(ep, "/control/clients", auth) ?: return emptyMap()
        val clients = JSONObject(text).optJSONArray("clients") ?: return emptyMap()
        val out = HashMap<String, JSONObject>()
        for (i in 0 until clients.length()) {
            val client = clients.optJSONObject(i) ?: continue
            val ids = client.optJSONArray("ids") ?: continue
            for (j in 0 until ids.length()) out[ids.optString(j)] = client
        }
        out
    }.getOrDefault(emptyMap())

    private fun open(ep: AdGuardEndpointCore.Endpoint, path: String, auth: String): HttpURLConnection =
        (URL("${ep.baseUrl}$path").openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", auth)
            connectTimeout = 4000
            readTimeout = 4000
            // With TLS on, AdGuard's certificate is issued for the phone's tailnet name (for
            // example phone-server-p.tail3d28bc.ts.net), not for 127.0.0.1. Verify it against that
            // configured name instead of disabling verification, so a wrong certificate still fails.
            val serverName = ep.serverName
            if (this is HttpsURLConnection && serverName != null) {
                hostnameVerifier = HostnameVerifier { _, session ->
                    HttpsURLConnection.getDefaultHostnameVerifier().verify(serverName, session)
                }
            }
        }

    private fun get(ep: AdGuardEndpointCore.Endpoint, path: String, auth: String): String? {
        val c = open(ep, path, auth)
        return try {
            if (c.responseCode == 200) c.inputStream.readBytes().toString(Charsets.UTF_8) else null
        } finally {
            c.disconnect()
        }
    }

    /** Returns the HTTP status and, on an error, AdGuard's message, so a refused write is never silent. */
    private fun post(ep: AdGuardEndpointCore.Endpoint, path: String, auth: String, body: String): Pair<Int, String> {
        val c = open(ep, path, auth)
        return try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val text = runCatching {
                (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrNull().orEmpty()
            code to text
        } finally {
            c.disconnect()
        }
    }
}

