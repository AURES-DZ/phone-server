package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Pure shaping of AdGuard Home admin API answers for the native AdGuard Home dashboard
 * (O-037 / REQ-20270102-011). Zero Android imports so every mapping is unit-tested on the JVM.
 *
 * AdGuard has answered some collections as objects and some as arrays across versions, so the
 * top-N readers accept both shapes; malformed or missing fields become safe defaults instead of
 * crashing the screen. Every function returns a fresh JSONObject with an `error` field (or null).
 */
object AdGuardDashboardCore {
    private const val TOP_N = 5

    private fun optNullable(o: JSONObject, key: String): Any =
        if (o.has(key) && !o.isNull(key)) o.opt(key) else JSONObject.NULL

    /** One decimal place, e.g. 12.3 %. */
    fun blockRate(total: Long, blocked: Long): Double {
        if (total <= 0L) return 0.0
        return (blocked.coerceAtLeast(0L).toDouble() * 1000.0 / total.toDouble()).roundToInt() / 10.0
    }

    /** Round to one decimal place. */
    fun oneDecimal(value: Double): Double =
        if (value.isFinite()) (value * 10.0).roundToInt() / 10.0 else 0.0

    private fun topList(value: Any?): JSONArray {
        val out = JSONArray()
        when (value) {
            is JSONObject -> {
                val keys = value.keys()
                val rows = mutableListOf<Pair<String, Long>>()
                while (keys.hasNext()) {
                    val k = keys.next()
                    rows.add(k to value.optLong(k, 0L))
                }
                rows.sortedByDescending { it.second }.take(TOP_N).forEach { (name, count) ->
                    out.put(JSONObject().put("name", name).put("count", count))
                }
            }
            is JSONArray -> {
                val rows = mutableListOf<Pair<String, Long>>()
                for (i in 0 until value.length()) {
                    val o = value.optJSONObject(i) ?: continue
                    val name = o.optString("domain")
                        .ifEmpty { o.optString("name").ifEmpty { o.optString("client") } }
                        .ifEmpty { o.optString("upstream") }
                    if (name.isEmpty()) continue
                    rows.add(name to o.optLong("count", 0L))
                }
                rows.sortedByDescending { it.second }.take(TOP_N).forEach { (name, count) ->
                    out.put(JSONObject().put("name", name).put("count", count))
                }
            }
        }
        return out
    }

    private fun longSeries(arr: JSONArray?): JSONArray {
        val out = JSONArray()
        if (arr == null) return out
        for (i in 0 until arr.length()) out.put(arr.optLong(i, 0L))
        return out
    }

    /** Filters summary from `/control/filtering/status`. */
    fun filtersJson(filtering: JSONObject?, error: String?): JSONObject {
        val out = JSONObject()
        if (filtering == null) {
            return out.put("ok", false).put("error", error ?: "unavailable")
                .put("filters", JSONArray()).put("whitelist", JSONArray()).put("userRules", JSONArray())
                .put("enabledCount", 0).put("rulesTotal", 0L).put("enabled", false)
        }
        val filters = JSONArray()
        val whitelist = JSONArray()
        var enabledCount = 0
        var rulesTotal = 0L
        fun add(target: JSONArray, a: JSONArray?, countEnabled: Boolean) {
            if (a == null) return
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val enabled = o.optBoolean("enabled", false)
                val rules = o.optLong("rules_count", 0L)
                if (countEnabled && enabled) {
                    enabledCount++
                    rulesTotal += rules
                }
                target.put(JSONObject()
                    .put("id", o.optLong("id", 0L))
                    .put("enabled", enabled)
                    .put("name", o.optString("name"))
                    .put("url", o.optString("url"))
                    .put("rulesCount", rules)
                    .put("lastUpdated", o.optString("last_updated"))
                )
            }
        }
        add(filters, filtering.optJSONArray("filters"), true)
        add(whitelist, filtering.optJSONArray("whitelist_filters"), false)
        val userRules = JSONArray()
        filtering.optJSONArray("user_rules")?.let { a ->
            for (i in 0 until a.length()) userRules.put(a.optString(i))
        }
        return out.put("ok", true).put("error", JSONObject.NULL)
            .put("enabled", filtering.optBoolean("enabled", false))
            .put("filters", filters).put("whitelist", whitelist).put("userRules", userRules)
            .put("enabledCount", enabledCount).put("rulesTotal", rulesTotal)
    }

    /** Combined dashboard header + stats from `/control/status`, `/control/stats`, filtering and counts. */
    fun overviewJson(
        status: JSONObject?, stats: JSONObject?, filtering: JSONObject?,
        clientsCount: Int, rewritesCount: Int, error: String?,
    ): JSONObject {
        val f = filtersJson(filtering, null)
        val avail = error == null && (status != null || stats != null || filtering != null)
        val total = stats?.optLong("num_dns_queries", 0L) ?: 0L
        val blocked = stats?.optLong("num_blocked_filtering", 0L) ?: 0L
        val avgSec = stats?.optDouble("avg_processing_time", 0.0) ?: 0.0
        val prot = when {
            status != null && status.has("protection_enabled") -> status.optBoolean("protection_enabled", false)
            filtering != null -> filtering.optBoolean("enabled", false)
            else -> false
        }
        val timeUnits = stats?.optString("time_units").orEmpty().ifEmpty { "hours" }
        return JSONObject()
            .put("available", avail)
            .put("error", error ?: JSONObject.NULL)
            .put("version", status?.optString("version").orEmpty())
            .put("running", status?.optBoolean("running", false) ?: false)
            .put("protectionEnabled", prot)
            .put("protectionDisabledUntil", status?.optString("protection_disabled_until").orEmpty())
            .put("filteringEnabled", filtering?.optBoolean("enabled", false) ?: false)
            .put("filtersTotal", f.optJSONArray("filters")?.length() ?: 0)
            .put("filtersEnabled", f.optInt("enabledCount", 0))
            .put("rulesTotal", f.optLong("rulesTotal", 0L))
            .put("totalQueries", total)
            .put("blockedQueries", blocked)
            .put("blockRate", blockRate(total, blocked))
            .put("avgProcessingMs", oneDecimal(avgSec * 1000.0))
            .put("timeUnits", timeUnits)
            .put("dnsQueriesSeries", longSeries(stats?.optJSONArray("dns_queries")))
            .put("blockedSeries", longSeries(stats?.optJSONArray("blocked_filtering")))
            .put("topDomains", topList(stats?.opt("top_queried_domains")))
            .put("topBlocked", topList(stats?.opt("top_blocked_domains")))
            .put("topClients", topList(stats?.opt("top_clients")))
            .put("topUpstreams", topList(stats?.opt("top_upstreams_responses")))
            .put("avgUpstreams", topList(stats?.opt("top_upstreams_avg_time")))
            .put("clientsCount", clientsCount)
            .put("rewritesCount", rewritesCount)
    }

    /** Maps one `/control/querylog` answer, including paging metadata for incremental loading. */
    fun queryLogJson(raw: JSONObject?, error: String?, limit: Int = 0, offset: Int = 0): JSONObject {
        val out = JSONObject()
        val entries = JSONArray()
        if (raw == null) {
            return out.put("ok", false).put("error", error ?: "unavailable").put("entries", entries)
                .put("oldest", "").put("limit", limit).put("offset", offset).put("hasMore", false)
        }
        val data = raw.optJSONArray("data")
        if (data != null) {
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                val q = o.optJSONObject("question") ?: JSONObject()
                val name = q.optString("name")
                val reason = o.optString("reason")
                val lower = reason.lowercase()
                // "NotFilteredNotFound" contains "filtered" as a substring but is NOT blocked,
                // so only real AdGuard block reasons count.
                val blocked = lower.startsWith("filtered") || lower.startsWith("blocked") ||
                    lower.contains("safebrowsing") || lower.contains("parental") ||
                    lower.contains("browsingsecurity") || lower.contains("hostsblacklist")
                val answers = JSONArray()
                o.optJSONArray("answer")?.let { a ->
                    for (j in 0 until a.length()) {
                        val ans = a.optJSONObject(j) ?: continue
                        answers.put(ans.optString("value").ifEmpty { ans.optString("data", "") })
                    }
                }
                entries.put(JSONObject()
                    .put("domain", name)
                    .put("type", q.optString("type"))
                    .put("class", q.optString("class"))
                    .put("client", o.optString("client"))
                    .put("clientProto", o.optString("client_proto"))
                    .put("status", o.optString("status"))
                    .put("reason", reason)
                    .put("blocked", blocked)
                    .put("cached", o.optBoolean("cached", false))
                    .put("upstream", o.optString("upstream"))
                    .put("elapsedMs", oneDecimal(o.optDouble("elapsedMs", 0.0)))
                    .put("time", o.optString("time"))
                    .put("answer", answers)
                )
            }
        }
        val hasMore = limit > 0 && data != null && data.length() >= limit
        return out.put("ok", true).put("error", JSONObject.NULL)
            .put("entries", entries).put("oldest", raw.optString("oldest"))
            .put("limit", limit).put("offset", offset).put("hasMore", hasMore)
    }

    /** Maps `/control/clients`. */
    fun clientsJson(raw: JSONObject?, error: String?): JSONObject {
        val out = JSONObject()
        val clients = JSONArray()
        if (raw == null) {
            return out.put("ok", false).put("error", error ?: "unavailable")
                .put("clients", clients).put("autoClients", JSONArray()).put("autoCount", 0)
        }
        fun strings(a: JSONArray?): JSONArray {
            val r = JSONArray()
            a?.let { for (i in 0 until it.length()) r.put(it.optString(i)) }
            return r
        }
        raw.optJSONArray("clients")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                clients.put(JSONObject()
                    .put("name", o.optString("name"))
                    .put("ids", strings(o.optJSONArray("ids")))
                    .put("useGlobal", o.optBoolean("use_global_settings", false))
                    .put("filteringEnabled", o.optBoolean("filtering_enabled", false))
                    .put("blockedServices", strings(o.optJSONArray("blocked_services")))
                    .put("upstreams", strings(o.optJSONArray("upstreams")))
                    .put("tags", strings(o.optJSONArray("tags")))
                    .put("ignoreQuerylog", o.optBoolean("ignore_querylog", false))
                    .put("ignoreStatistics", o.optBoolean("ignore_statistics", false))
                )
            }
        }
        val auto = JSONArray()
        raw.optJSONArray("auto_clients")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                auto.put(JSONObject()
                    .put("name", o.optString("name"))
                    .put("ip", o.optString("ip"))
                    .put("source", o.optString("source"))
                )
            }
        }
        return out.put("ok", true).put("error", JSONObject.NULL)
            .put("clients", clients).put("autoClients", auto).put("autoCount", auto.length())
    }

    /** Maps the `/control/rewrite/list` array. */
    fun rewritesJson(raw: JSONArray?, error: String?): JSONObject {
        val out = JSONObject()
        val list = JSONArray()
        if (raw == null) return out.put("ok", false).put("error", error ?: "unavailable").put("rewrites", list)
        for (i in 0 until raw.length()) {
            val o = raw.optJSONObject(i) ?: continue
            list.put(JSONObject()
                .put("domain", o.optString("domain"))
                .put("answer", o.optString("answer"))
            )
        }
        return out.put("ok", true).put("error", JSONObject.NULL).put("rewrites", list)
    }

    /** Maps `/control/dns_info` for the settings page. */
    fun dnsJson(raw: JSONObject?, error: String?): JSONObject {
        val out = JSONObject()
        fun arr(name: String): JSONArray {
            val r = JSONArray()
            raw?.optJSONArray(name)?.let { a -> for (i in 0 until a.length()) r.put(a.optString(i)) }
            return r
        }
        if (raw == null) return out.put("ok", false).put("error", error ?: "unavailable")
            .put("upstreams", JSONArray()).put("bootstrap", JSONArray()).put("fallback", JSONArray())
        return out.put("ok", true).put("error", JSONObject.NULL)
            .put("upstreams", arr("upstream_dns"))
            .put("bootstrap", arr("bootstrap_dns"))
            .put("fallback", arr("fallback_dns"))
            .put("upstreamMode", raw.optString("upstream_mode"))
            .put("cacheSize", raw.optLong("cache_size", 0L))
            .put("cacheTtlMin", raw.optLong("cache_ttl_min", 0L))
            .put("cacheTtlMax", raw.optLong("cache_ttl_max", 0L))
            .put("ratelimit", raw.optInt("ratelimit", 0))
            .put("dnssecEnabled", raw.optBoolean("dnssec_enabled", false))
            .put("ipv6Enabled", raw.optBoolean("aaaa_disabled", false).not())
    }

    /** Maps `/control/dhcp/status`. */
    fun dhcpJson(raw: JSONObject?, error: String?): JSONObject {
        val out = JSONObject()
        val leases = JSONArray()
        val staticLeases = JSONArray()
        if (raw == null) return out.put("ok", false).put("error", error ?: "unavailable")
            .put("enabled", false).put("leases", leases).put("staticLeases", staticLeases)
        raw.optJSONArray("leases")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                leases.put(JSONObject()
                    .put("hostname", o.optString("hostname"))
                    .put("ip", o.optString("ip"))
                    .put("mac", o.optString("mac"))
                    .put("expires", o.optString("expires"))
                )
            }
        }
        raw.optJSONArray("static_leases")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                staticLeases.put(JSONObject()
                    .put("hostname", o.optString("hostname"))
                    .put("ip", o.optString("ip"))
                    .put("mac", o.optString("mac"))
                )
            }
        }
        return out.put("ok", true).put("error", JSONObject.NULL)
            .put("enabled", raw.optBoolean("enabled", false))
            .put("leases", leases).put("staticLeases", staticLeases)
    }

    /** Maps `/control/blocked_services/list`, plus optional `/control/blocked_services/all` catalog. */
    fun blockedServicesJson(raw: JSONObject?, error: String?, catalog: JSONObject? = null): JSONObject {
        val out = JSONObject()
        val ids = JSONArray()
        val all = JSONArray()
        catalog?.optJSONArray("blocked_services")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                all.put(JSONObject()
                    .put("id", o.optString("id"))
                    .put("name", o.optString("name"))
                    .put("group", o.optString("group"))
                )
            }
        }
        if (raw == null) return out.put("ok", false).put("error", error ?: "unavailable")
            .put("ids", ids).put("catalog", all)
        raw.optJSONArray("ids")?.let { a -> for (i in 0 until a.length()) ids.put(a.optString(i)) }
        return out.put("ok", true).put("error", JSONObject.NULL).put("ids", ids).put("catalog", all)
    }

    /** Maps AdGuard status for system details: version, running, protection and listening info. */
    fun systemJson(raw: JSONObject?, error: String?): JSONObject {
        val out = JSONObject()
        if (raw == null) return out.put("ok", false).put("error", error ?: "unavailable")
        val addresses = JSONArray()
        raw.optJSONArray("dns_addresses")?.let { a -> for (i in 0 until a.length()) addresses.put(a.optString(i)) }
        return out.put("ok", true).put("error", JSONObject.NULL)
            .put("version", raw.optString("version"))
            .put("running", raw.optBoolean("running", false))
            .put("protectionEnabled", raw.optBoolean("protection_enabled", false))
            .put("protectionDisabledUntil", raw.optString("protection_disabled_until"))
            .put("dnsAddresses", addresses)
            .put("dnsPort", raw.optInt("dns_port", 0))
            .put("httpPort", raw.optInt("http_port", 0))
            .put("language", raw.optString("language"))
            .put("theme", raw.optString("theme"))
    }

    /** Maps `/control/safesearch/status`, `/control/safebrowsing/status` and `/control/parental/status`. */
    fun safeSearchJson(safeSearch: JSONObject?, safeBrowsing: JSONObject?, parental: JSONObject?, error: String?): JSONObject {
        val out = JSONObject()
        if (safeSearch == null && safeBrowsing == null && parental == null) {
            return out.put("ok", false).put("error", error ?: "unavailable")
                .put("safeSearchEnabled", false).put("engines", JSONObject())
                .put("safeBrowsingEnabled", false).put("parentalEnabled", false)
        }
        val engines = JSONObject()
        for (name in listOf("Bing", "DuckDuckGo", "Ecosia", "Google", "Pixabay", "Yandex", "YouTube")) {
            engines.put(name, safeSearch?.optBoolean(name, false) ?: false)
        }
        return out.put("ok", true).put("error", error ?: JSONObject.NULL)
            .put("safeSearchEnabled", safeSearch?.optBoolean("enabled", false) ?: false)
            .put("engines", engines)
            .put("safeBrowsingEnabled", safeBrowsing?.optBoolean("enabled", false) ?: false)
            .put("parentalEnabled", parental?.optBoolean("enabled", false) ?: false)
    }

    /** Maps one `/control/test_upstream_dns` answer. */
    fun upstreamTestJson(raw: JSONObject?, error: String?): JSONObject {
        val out = JSONObject()
        if (raw == null || error != null) {
            return out.put("ok", false).put("error", error ?: "unavailable").put("status", "error").put("reason", "")
        }
        val status = raw.optString("status").ifEmpty { raw.optString("result") }
        val reason = raw.optString("reason")
        val ok = status.equals("ok", ignoreCase = true) || status.equals("success", ignoreCase = true)
        return out.put("ok", ok)
            .put("error", if (ok) JSONObject.NULL else reason.ifEmpty { status.ifEmpty { "failed" } })
            .put("status", status)
            .put("reason", reason)
    }

    /** Validation for `/api/adguard/rewrites`; returns null when valid. */
    fun validateRewrite(action: String, domain: String, answer: String): String? {
        if (action != "add" && action != "delete") return "action must be add or delete"
        if (domain.isEmpty() || domain.length > 255 || domain.any { it.isWhitespace() }) return "domain is required"
        if (action == "add" && (answer.isEmpty() || answer.length > 255 || answer.any { it.isWhitespace() })) return "answer is required"
        return null
    }

    /** Validation for filter URL add/remove/toggle actions; returns null when valid. */
    fun validateFilterUrl(url: String): String? {
        val u = url.trim()
        if (u.isEmpty()) return "url is required"
        if (u.length > 500) return "url is too long"
        if (!u.startsWith("http://") && !u.startsWith("https://")) return "url must start with http:// or https://"
        if (u.any { it.isWhitespace() }) return "url must not contain spaces"
        return null
    }

    /** Validation for custom filtering rules text; returns null when valid. */
    fun validateRulesText(rules: String): String? {
        if (rules.length > 100_000) return "rules are too long"
        return null
    }

    /** Validation for the blocked-services selection; returns null when valid. */
    fun validateBlockedServices(ids: List<String>): String? {
        if (ids.size > 200) return "too many services"
        for (id in ids) {
            if (!Regex("^[a-z0-9_-]{1,40}$").matches(id)) return "invalid service id: $id"
        }
        return null
    }

    /** Validation for the upstream connectivity test request; returns null when valid. */
    fun validateUpstreams(upstreams: List<String>): String? {
        if (upstreams.isEmpty()) return "at least one upstream is required"
        if (upstreams.size > 20) return "too many upstreams"
        for (u in upstreams) {
            val t = u.trim()
            if (t.isEmpty() || t.length > 255 || t.any { it.isWhitespace() }) return "invalid upstream: $u"
        }
        return null
    }
}
