package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** An address block; [addr] is 4 bytes for IPv4 and 16 for IPv6, with the host bits cleared. */
class Cidr(val addr: ByteArray, val prefix: Int) {
    fun contains(ip: ByteArray): Boolean {
        if (ip.size != addr.size) return false
        for (bit in 0 until prefix) {
            val mask = 0x80 ushr (bit % 8)
            if (ip[bit / 8].toInt() and mask != addr[bit / 8].toInt() and mask) return false
        }
        return true
    }

    override fun toString() = FirewallCore.format(addr) + if (prefix == addr.size * 8) "" else "/$prefix"
}

/** Address parsing and rule evaluation for [Firewall] and the Caddy config, free of Android so it can be tested. */
object FirewallCore {
    val SCOPES = setOf("dashboard", "web", "all")
    const val MAX_RULES = 200
    private val LOOPBACK = listOf(parseCidr("127.0.0.0/8")!!, parseCidr("::1")!!)

    /** An IPv4 or IPv6 literal (zone and brackets allowed); IPv4-mapped IPv6 comes back as IPv4. */
    fun parseIp(raw: String): ByteArray? {
        val s = raw.trim().removePrefix("[").substringBefore(']').substringBefore('%')
        if (':' !in s) return parseV4(s)
        val v6 = parseV6(s) ?: return null
        val mapped = (0 until 10).all { v6[it] == 0.toByte() } && v6[10] == 0xff.toByte() && v6[11] == 0xff.toByte()
        return if (mapped) v6.copyOfRange(12, 16) else v6
    }

    private fun parseV4(s: String): ByteArray? {
        val parts = s.split('.')
        if (parts.size != 4) return null
        return ByteArray(4) { i ->
            val p = parts[i]
            // Leading zeros are ambiguous (some tools read them as octal), so refuse them.
            if (!Regex("0|[1-9][0-9]{0,2}").matches(p) || p.toInt() > 255) return null
            p.toInt().toByte()
        }
    }

    private fun parseV6(s: String): ByteArray? {
        val halves = s.split("::")
        if (halves.size > 2) return null
        // Each side is a list of 16-bit groups; an IPv4 tail counts as two.
        fun groups(part: String, last: Boolean): List<Int>? {
            if (part.isEmpty()) return emptyList()
            val items = part.split(':')
            return items.flatMapIndexed { i, g ->
                if (last && i == items.lastIndex && '.' in g) {
                    val v4 = parseV4(g) ?: return null
                    listOf((v4[0].toInt() and 0xff) shl 8 or (v4[1].toInt() and 0xff), (v4[2].toInt() and 0xff) shl 8 or (v4[3].toInt() and 0xff))
                } else {
                    if (!Regex("[0-9a-fA-F]{1,4}").matches(g)) return null
                    listOf(g.toInt(16))
                }
            }
        }
        val head = groups(halves[0], halves.size == 1) ?: return null
        val tail = if (halves.size == 2) groups(halves[1], true) ?: return null else emptyList()
        val all = if (halves.size == 2) {
            if (head.size + tail.size > 7) return null
            head + List(8 - head.size - tail.size) { 0 } + tail
        } else head
        if (all.size != 8) return null
        return ByteArray(16) { i -> (all[i / 2] shr (if (i % 2 == 0) 8 else 0)).toByte() }
    }

    /** "10.0.0.0/8", "2001:db8::/32" or a single address; host bits are cleared. */
    fun parseCidr(raw: String): Cidr? {
        val s = raw.trim()
        val ip = parseIp(s.substringBefore('/')) ?: return null
        val bits = ip.size * 8
        var prefix = bits
        if ('/' in s) {
            val p = s.substringAfter('/')
            if (!Regex("[0-9]{1,3}").matches(p)) return null
            prefix = p.toInt()
            // "::ffff:10.0.0.0/104" was parsed as IPv4, so its prefix shrinks by the 96 mapped bits.
            if (ip.size == 4 && ':' in s.substringBefore('/')) prefix -= 96
            if (prefix !in 0..bits) return null
        }
        val masked = ip.copyOf()
        for (bit in prefix until bits) masked[bit / 8] = (masked[bit / 8].toInt() and (0x80 ushr (bit % 8)).inv()).toByte()
        return Cidr(masked, prefix)
    }

    /** Dotted IPv4, or IPv6 with the longest run of zero groups shortened to "::". */
    fun format(ip: ByteArray): String {
        if (ip.size == 4) return ip.joinToString(".") { (it.toInt() and 0xff).toString() }
        val g = (0 until 8).map { (ip[it * 2].toInt() and 0xff) shl 8 or (ip[it * 2 + 1].toInt() and 0xff) }
        var best = -1; var bestLen = 1
        var i = 0
        while (i < 8) {
            if (g[i] != 0) { i++; continue }
            val start = i
            while (i < 8 && g[i] == 0) i++
            if (i - start > bestLen) { best = start; bestLen = i - start }
        }
        if (best < 0) return g.joinToString(":") { it.toString(16) }
        return g.subList(0, best).joinToString(":") { it.toString(16) } + "::" +
            g.subList(best + bestLen, 8).joinToString(":") { it.toString(16) }
    }

    fun loopback(ip: ByteArray) = LOOPBACK.any { it.contains(ip) }

    /** The network ranges a home router or Tailscale hands out, used by the guided baselines. */
    private val HOME = listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")
    private val TAILNET = "100.64.0.0/10"

    class Preset(val id: String, val name: String, val note: String, val rules: List<Rule>)

    /**
     * Safe starting points. They only add Allow rules (deny always wins and is left to the user),
     * and each is written for scope `all` so the dashboard and the web sites agree.
     */
    fun presets(you: ByteArray?): List<Preset> {
        fun allow(cidr: String, note: String) = parseCidr(cidr)?.let { Rule("allow", it, "all", note) }
        val home = HOME.mapNotNull { allow(it, "Home network") }
        val tailnet = allow(TAILNET, "Tailscale")?.let(::listOf).orEmpty()
        return listOf(
            Preset("home", "Home network only",
                "Only this Wi-Fi/LAN can reach the phone; phones on mobile data use Tailscale.", home),
            Preset("tailnet", "Tailscale only",
                "Only devices signed in to your tailnet get in. Useful when the phone is on an untrusted Wi-Fi.", tailnet),
            Preset("home-tailnet", "Home network + Tailscale",
                "Both at once, so LAN devices and your tailnet work even if one address changes.", home + tailnet),
            Preset("me", "Only my current address",
                "Locks everything to the address you are using now. If your ISP changes it, use the dashboard on the phone to change the rule.",
                you?.let { listOf(Rule("allow", Cidr(it, it.size * 8), "all", "My address")) }.orEmpty()),
        )
    }

    /** What one address gets, with a plain reason that matches [allows]. */
    fun simulate(rules: List<Rule>, scope: String, ip: ByteArray?): JSONObject {
        val scoped = rules.filter { it.applies(scope) }
        val limited = scoped.any { it.action == "allow" }
        if (ip == null) return JSONObject().put("allowed", !limited).put("reason", "unknown address")
        if (loopback(ip)) return JSONObject().put("allowed", true).put("reason", "this phone is always allowed")
        val deny = scoped.firstOrNull { it.action == "deny" && it.cidr.contains(ip) }
        if (deny != null) return JSONObject().put("allowed", false)
            .put("reason", "denied by ${deny.cidr}${deny.note.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""}")
        val allow = scoped.firstOrNull { it.action == "allow" && it.cidr.contains(ip) }
        if (allow != null) return JSONObject().put("allowed", true)
            .put("reason", "allowed by ${allow.cidr}${allow.note.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""}")
        return if (limited) JSONObject().put("allowed", false).put("reason", "not in any allowed range")
        else JSONObject().put("allowed", true).put("reason", "no allow rules, so nothing else blocks it")
    }

    /** Plain coverage facts for the page; the limits are as important as the guarantees. */
    fun scopes(dashboardPort: Int): JSONArray = JSONArray()
        .put(JSONObject().put("scope", "dashboard").put("name", "Dashboard, API and MCP")
            .put("port", dashboardPort).put("enforced", true)
            .put("covers", "Every request to the dashboard, its API and the MCP endpoint, including forwarded cluster requests.")
            .put("limits", "Only this app's own HTTP server. A block is refused before login."))
        .put(JSONObject().put("scope", "web").put("name", "Web sites served by Caddy")
            .put("port", 8080).put("enforced", true)
            .put("covers", "Domains and sites published through the managed Caddy instance.")
            .put("limits", "Needs Caddy to be the running web server; it does not apply to a manual server."))
        .put(JSONObject().put("scope", "modules").put("name", "Module ports (Jellyfin, Grafana, …)")
            .put("port", JSONObject.NULL).put("enforced", false)
            .put("covers", "Nothing here: their ports listen on the phone directly.")
            .put("limits", "Android without root cannot filter another process's sockets. Keep modules on the LAN, use Tailscale, or publish them through Caddy so the web rules apply."))
        .put(JSONObject().put("scope", "ssh").put("name", "SSH and SFTP").put("port", JSONObject.NULL).put("enforced", false)
            .put("covers", "Nothing here: the SSH daemon accepts connections directly.")
            .put("limits", "Use key-only SSH and keep the port on the LAN or tailnet; an unrooted app cannot filter it."))

    class Rule(val action: String, val cidr: Cidr, val scope: String, val note: String) {
        fun applies(s: String) = scope == "all" || scope == s
        fun toJson(): JSONObject = JSONObject().put("action", action).put("cidr", cidr.toString()).put("scope", scope).put("note", note)
    }

    /** The rule set from {"rules": [{action, cidr, scope, note}]}, or an error message. */
    fun rules(o: JSONObject): Result<List<Rule>> {
        val arr = o.optJSONArray("rules") ?: JSONArray()
        if (arr.length() > MAX_RULES) return Result.failure(IllegalArgumentException("That's more than $MAX_RULES rules"))
        val out = mutableListOf<Rule>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: return Result.failure(IllegalArgumentException("Rule ${i + 1} is not an object"))
            val action = r.optString("action")
            if (action !in setOf("allow", "deny")) return Result.failure(IllegalArgumentException("Rule ${i + 1}: action must be allow or deny"))
            val cidr = parseCidr(r.optString("cidr"))
                ?: return Result.failure(IllegalArgumentException("Rule ${i + 1}: \"${r.optString("cidr").take(60)}\" isn't an IP address or range like 192.168.1.0/24"))
            val scope = r.optString("scope", "all").ifEmpty { "all" }
            if (scope !in SCOPES) return Result.failure(IllegalArgumentException("Rule ${i + 1}: scope must be dashboard, web or all"))
            out += Rule(action, cidr, scope, r.optString("note").filter { !it.isISOControl() }.trim().take(80))
        }
        return Result.success(out)
    }

    /**
     * Deny wins; then, if the scope has any allow rules, only those addresses get in. Loopback
     * is always allowed, so the phone itself (and the tunnel, which connects from it) can't be
     * locked out; an unreadable address only gets in when nothing is allow-listed.
     */
    fun allows(rules: List<Rule>, scope: String, ip: ByteArray?): Boolean {
        val scoped = rules.filter { it.applies(scope) }
        if (ip == null) return scoped.none { it.action == "allow" }
        if (loopback(ip)) return true
        if (scoped.any { it.action == "deny" && it.cidr.contains(ip) }) return false
        val allows = scoped.filter { it.action == "allow" }
        return allows.isEmpty() || allows.any { it.cidr.contains(ip) }
    }

    /**
     * The address the dashboard judges: the socket's, unless that is loopback and the request
     * came through the Cloudflare tunnel, which names the real client in Cf-Connecting-Ip.
     * Only a local process can set that header on a loopback connection.
     */
    fun clientIp(remote: String, headers: Map<String, String>): ByteArray? {
        val ip = parseIp(remote) ?: return null
        if (!loopback(ip)) return ip
        return headers["cf-connecting-ip"]?.let(::parseIp) ?: ip
    }

    /**
     * Caddy matchers for the "web" rules (a snippet body), or null with no web rules. Behind the
     * tunnel `client_ip` is the visitor (see trusted_proxies in [DomainsCore.ensureCaddyfile]).
     */
    fun caddyRules(rules: List<Rule>): String? {
        val web = rules.filter { it.applies("web") }
        val deny = web.filter { it.action == "deny" }.map { it.cidr.toString() }.distinct()
        val allow = web.filter { it.action == "allow" }.map { it.cidr.toString() }.distinct()
        if (deny.isEmpty() && allow.isEmpty()) return null
        return buildString {
            if (deny.isNotEmpty()) {
                append("\t@ps_denied {\n\t\tclient_ip ").append(deny.joinToString(" ")).append("\n")
                append("\t\tnot client_ip 127.0.0.0/8 ::1\n\t}\n")
                append("\trespond @ps_denied \"Forbidden\" 403\n")
            }
            if (allow.isNotEmpty()) {
                append("\t@ps_unlisted not client_ip ").append((allow + listOf("127.0.0.0/8", "::1")).joinToString(" ")).append("\n")
                append("\trespond @ps_unlisted \"Forbidden\" 403\n")
            }
        }
    }
}

/**
 * Named firewall presets (MISSION-003 exposure policy: public exposure denied by default).
 * Every preset compiles down to ordinary [FirewallCore.Rule]s over the existing model — no new
 * rule engine — and is applied by replacing the whole rule set through the same durable save as
 * manual rules. Applying a preset never widens access to the public internet: home/tailnet
 * presets are allow lists over private ranges (anything else is refused once an allow rule
 * exists), and lockdown denies every non-loopback address. Loopback always passes in
 * [FirewallCore.allows], so the phone itself is never locked out by any preset.
 *
 * The catalog is deliberately separate from the guided starting points in
 * [FirewallCore.presets] (kept for the dashboard page): ids here are [LOCKDOWN], [HOME],
 * [TAILNET_ONLY], [HOME_TAILNET] and [CUSTOM]. "custom" is whatever rule set the user saved by
 * hand; applying it changes nothing. A temporary "maintenance" preset is intentionally absent:
 * it would need an auto-expire mechanism this model does not have.
 */
object FirewallPresetCore {
    const val LOCKDOWN = "lockdown"
    const val HOME = "home"
    const val TAILNET_ONLY = "tailnet-only"
    const val HOME_TAILNET = "home-tailnet"
    const val CUSTOM = "custom"

    val IDS = listOf(LOCKDOWN, HOME, TAILNET_ONLY, HOME_TAILNET, CUSTOM)

    private const val TAILNET = "100.64.0.0/10"
    private val HOME_RANGES = listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")

    private fun allow(cidr: String, note: String) =
        FirewallCore.parseCidr(cidr)?.let { FirewallCore.Rule("allow", it, "all", note) }

    private fun deny(cidr: String, note: String) =
        FirewallCore.parseCidr(cidr)?.let { FirewallCore.Rule("deny", it, "all", note) }

    private fun homeRules() = HOME_RANGES.mapNotNull { allow(it, "Home network") }
    private fun tailnetRules() = allow(TAILNET, "Tailscale")?.let(::listOf).orEmpty()

    /** The preset with [id] (case-insensitive), or a failure naming the known ids. [current] backs [CUSTOM]. */
    fun plan(id: String, current: List<FirewallCore.Rule>): Result<FirewallCore.Preset> {
        val key = id.trim().lowercase()
        fun preset(name: String, note: String, rules: List<FirewallCore.Rule>) =
            FirewallCore.Preset(key, name, note, rules)
        return when (key) {
            LOCKDOWN -> Result.success(preset("Lockdown",
                "Deny every address except this phone itself. The cluster link (mutual TLS on its own port) is not filtered by these rules. Undo it from the phone itself.",
                listOfNotNull(deny("0.0.0.0/0", "Lockdown"), deny("::/0", "Lockdown"))))
            HOME -> Result.success(preset("Home network only",
                "Only home/LAN networks can reach the phone; phones on mobile data use Tailscale.", homeRules()))
            TAILNET_ONLY -> Result.success(preset("Tailscale only",
                "Only devices signed in to your tailnet get in. Useful when the phone is on an untrusted Wi-Fi.", tailnetRules()))
            HOME_TAILNET -> Result.success(preset("Home network + Tailscale",
                "Both at once, so LAN devices and your tailnet work even if one address changes.", homeRules() + tailnetRules()))
            CUSTOM -> Result.success(preset("Custom (your current rules)",
                "Your current manual rules. Applying this changes nothing.", current.toList()))
            else -> Result.failure(IllegalArgumentException(
                "Unknown preset \"${id.trim().take(40)}\"; use ${IDS.joinToString(", ")}"))
        }
    }

    /** Every preset in catalog order; [CUSTOM] carries [current] verbatim. */
    fun catalog(current: List<FirewallCore.Rule>): List<FirewallCore.Preset> =
        IDS.map { plan(it, current).getOrThrow() }

    /** [rules] as (action, cidr, scope) triples: notes are labels, not part of a preset's identity. */
    private fun canonical(rules: List<FirewallCore.Rule>): Set<Triple<String, String, String>> =
        rules.map { Triple(it.action, it.cidr.toString(), it.scope) }.toSet()

    /** The fixed preset [rules] matches, or [CUSTOM] when it matches none of them. */
    fun activeId(rules: List<FirewallCore.Rule>): String {
        val wanted = canonical(rules)
        return catalog(rules).firstOrNull { it.id != CUSTOM && canonical(it.rules) == wanted }?.id ?: CUSTOM
    }

    /** The catalog as JSON for the dashboard, each entry flagged when it is the active one. */
    fun catalogJson(current: List<FirewallCore.Rule>): JSONArray {
        val active = activeId(current)
        return JSONArray(catalog(current).map { p ->
            JSONObject().put("id", p.id).put("name", p.name).put("note", p.note)
                .put("active", p.id == active)
                .put("rules", JSONArray(p.rules.map { it.toJson() }))
        })
    }
}

/**
 * IP allow and deny rules (firewall.json). "dashboard" rules are enforced by the dashboard's
 * own HTTP server; "web" rules go into the Phone Server-managed Caddy config via [onWebChange].
 */
class Firewall(
    private val ctx: Context,
    private val onWebChange: () -> String?,
    /** Notified after a preset is applied and saved: (client, preset id, rule count). */
    private val onPresetApplied: ((client: String, presetId: String, ruleCount: Int) -> Unit)? = null,
) {
    private val file = File(ctx.filesDir, "firewall.json")
    @Volatile var rules: List<FirewallCore.Rule> = load()
        private set

    private fun load(): List<FirewallCore.Rule> = try {
        FirewallCore.rules(JSONObject(file.readText())).getOrDefault(emptyList())
    } catch (_: Exception) { emptyList() }

    fun allows(r: Request) = FirewallCore.allows(rules, "dashboard", FirewallCore.clientIp(r.remote, r.headers))

    fun json(r: Request): JSONObject {
        val you = FirewallCore.clientIp(r.remote, r.headers)
        return JSONObject()
            .put("rules", JSONArray(rules.map { it.toJson() }))
            .put("you", you?.let(FirewallCore::format) ?: JSONObject.NULL)
            .put("scopes", FirewallCore.scopes(Config(ctx).dashboardPort))
            .put("presets", JSONArray(FirewallCore.presets(you).map { p ->
                JSONObject().put("id", p.id).put("name", p.name).put("note", p.note)
                    .put("rules", JSONArray(p.rules.map { it.toJson() }))
            }))
    }

    fun handle(r: Request, seg: List<String>): Response {
        return when {
            r.method == "GET" && (seg.isEmpty() || seg == listOf("rules")) -> Response.json(json(r))
            r.method == "POST" && seg == listOf("simulate") -> {
                val body = r.json()
                val ip = FirewallCore.parseIp(body.optString("ip"))
                    ?: return Response.error(400, "Enter an IP address")
                val scope = body.optString("scope", "dashboard").ifEmpty { "dashboard" }
                if (scope !in FirewallCore.SCOPES) return Response.error(400, "Unknown scope")
                Response.json(FirewallCore.simulate(rules, scope, ip)
                    .put("ip", ip.let(FirewallCore::format)).put("scope", scope))
            }
            r.method == "POST" && (seg.isEmpty() || seg == listOf("rules")) -> save(r)
            r.method == "GET" && seg == listOf("presets") -> Response.json(presetsJson(r))
            r.method == "POST" && seg == listOf("presets", "apply") -> applyPreset(r)
            else -> Response.error(404, "No such firewall endpoint")
        }
    }

    /** The named-preset catalog for [FirewallPresetCore], with the active preset detected. */
    private fun presetsJson(r: Request): JSONObject {
        val you = FirewallCore.clientIp(r.remote, r.headers)
        return JSONObject()
            .put("presets", FirewallPresetCore.catalogJson(rules))
            .put("active", FirewallPresetCore.activeId(rules))
            .put("you", you?.let(FirewallCore::format) ?: JSONObject.NULL)
    }

    /**
     * Applies the preset named by {"name"} ({"id"} is accepted as an alias) by replacing the
     * rule set through [saveRules] — the same durable write, self-lockout refusal and Caddy
     * rollback as saving manual rules. "custom" re-saves the current rules unchanged.
     */
    private fun applyPreset(r: Request): Response {
        val body = r.json()
        val id = body.optString("name").ifEmpty { body.optString("id") }.trim()
        if (id.isEmpty()) {
            return Response.error(400, "Choose a preset: ${FirewallPresetCore.IDS.joinToString(", ")}")
        }
        val plan = FirewallPresetCore.plan(id, rules)
            .getOrElse { return Response.error(400, it.message ?: "Unknown preset") }
        val out = saveRules(plan.rules, r)
        if (out.status != 200) return out
        onPresetApplied?.invoke(r.client, plan.id, plan.rules.size)
        return Response.json(json(r).put("applied", plan.id).put("active", FirewallPresetCore.activeId(rules)))
    }

    @Synchronized private fun save(r: Request): Response {
        val next = FirewallCore.rules(r.json()).getOrElse { return Response.error(400, it.message ?: "Invalid rules") }
        return saveRules(next, r)
    }

    /** Persists [next] as the rule set: refuses a self-lockout, writes durably, rolls back if Caddy rejects the web rules. */
    @Synchronized private fun saveRules(next: List<FirewallCore.Rule>, r: Request): Response {
        val you = FirewallCore.clientIp(r.remote, r.headers)
        if (!FirewallCore.allows(next, "dashboard", you)) {
            return Response.error(409, "These rules would block your own address (${you?.let(FirewallCore::format) ?: r.remote}) from the dashboard")
        }
        val webChanged = FirewallCore.caddyRules(next) != FirewallCore.caddyRules(rules)
        val previous = rules
        if (!writeDurably(file, JSONObject().put("rules", JSONArray(next.map { it.toJson() })).toString(2).toByteArray())) {
            return Response.error(500, "Couldn't save the rules")
        }
        rules = next
        if (webChanged) onWebChange()?.let { error ->
            rules = previous
            writeDurably(file, JSONObject().put("rules", JSONArray(previous.map { it.toJson() })).toString(2).toByteArray())
            return Response.error(409, "Caddy rejected the web rules: $error")
        }
        return Response.json(json(r))
    }
}

