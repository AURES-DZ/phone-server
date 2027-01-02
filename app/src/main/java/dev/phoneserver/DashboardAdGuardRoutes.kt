package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Native AdGuard Home dashboard API routes (`/api/adguard/overview`, `/querylog`, `/filters`,
 * `/clients`, `/rewrites`, `/dns`, `/dhcp`, `/blocked-services`, `/safe-search`, `/system`,
 * `/protection`, `/upstream-test`). Answers are shaped by [AdGuardDashboardCore]; AdGuard's admin
 * password never leaves this package. Input validation lives in the pure core and is unit-tested.
 */
internal fun Dashboard.adguardDashboardHandle(r: Request, seg: List<String>): Response? {
    return when {
        r.method == "GET" && seg == listOf("overview") -> {
            val ctx = this.ctx
            val (status, statusErr) = AdGuardApi.getJson(ctx, "/control/status")
            val (stats, statsErr) = AdGuardApi.getJson(ctx, "/control/stats")
            val (filtering, filterErr) = AdGuardApi.getJson(ctx, "/control/filtering/status")
            val (clients, _) = AdGuardApi.getJson(ctx, "/control/clients")
            val (rewrites, _) = AdGuardApi.getArray(ctx, "/control/rewrite/list")
            val error = statusErr ?: statsErr ?: filterErr
            val out = AdGuardDashboardCore.overviewJson(
                status, stats, filtering,
                clients?.optJSONArray("clients")?.length() ?: 0,
                rewrites?.length() ?: 0,
                error,
            )
            Response.json(out)
        }
        r.method == "GET" && seg == listOf("querylog") -> {
            val limit = (r.query["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 200)
            val offset = (r.query["offset"]?.toIntOrNull() ?: 0).coerceAtLeast(0)
            val search = r.query["search"]?.trim().orEmpty()
            val status = r.query["response_status"]?.trim().orEmpty()
            val params = StringBuilder("limit=$limit&offset=$offset")
            if (search.isNotEmpty()) params.append("&search=").append(URLEncoder.encode(search, "UTF-8"))
            if (status.isNotEmpty()) params.append("&response_status=").append(URLEncoder.encode(status, "UTF-8"))
            val (raw, err) = AdGuardApi.getJson(this.ctx, "/control/querylog?$params")
            Response.json(AdGuardDashboardCore.queryLogJson(raw, err, limit, offset))
        }
        r.method == "GET" && seg == listOf("filters") -> {
            val (raw, err) = AdGuardApi.getJson(this.ctx, "/control/filtering/status")
            Response.json(AdGuardDashboardCore.filtersJson(raw, err))
        }
        r.method == "POST" && seg == listOf("filters") -> {
            val b = r.json()
            when (val action = b.optString("action")) {
                "toggle" -> {
                    val enabled = b.optBoolean("enabled", false)
                    val path = if (enabled) "/control/filtering/enable" else "/control/filtering/disable"
                    val (_, err) = AdGuardApi.postJson(this.ctx, path, JSONObject())
                    if (err != null) Response.error(502, err)
                    else Response.json(JSONObject().put("ok", true).put("action", action).put("enabled", enabled))
                }
                "add-url", "remove-url" -> {
                    val url = b.optString("url").trim()
                    val bad = AdGuardDashboardCore.validateFilterUrl(url)
                    if (bad != null) Response.error(400, bad)
                    else {
                        val whitelist = b.optBoolean("whitelist", false)
                        val path = if (action == "add-url") "/control/filtering/add_url" else "/control/filtering/remove_url"
                        val body = JSONObject().put("url", url).put("whitelist", whitelist)
                        if (action == "add-url") body.put("name", b.optString("name").trim().ifEmpty { url })
                        val (_, err) = AdGuardApi.postJson(this.ctx, path, body)
                        if (err != null) Response.error(502, err)
                        else Response.json(JSONObject().put("ok", true).put("action", action).put("url", url).put("whitelist", whitelist))
                    }
                }
                "toggle-url" -> {
                    val url = b.optString("url").trim()
                    val bad = AdGuardDashboardCore.validateFilterUrl(url)
                    if (bad != null) Response.error(400, bad)
                    else {
                        val whitelist = b.optBoolean("whitelist", false)
                        val enabled = b.optBoolean("enabled", false)
                        val name = b.optString("name").trim().ifEmpty { url }
                        val data = JSONObject().put("name", name).put("url", url).put("enabled", enabled)
                        val body = JSONObject().put("url", url).put("whitelist", whitelist).put("data", data)
                        val (_, err) = AdGuardApi.postJson(this.ctx, "/control/filtering/set_url", body)
                        if (err != null) Response.error(502, err)
                        else Response.json(JSONObject().put("ok", true).put("action", action).put("url", url).put("enabled", enabled))
                    }
                }
                "set-rules" -> {
                    val rules = b.optString("rules")
                    val bad = AdGuardDashboardCore.validateRulesText(rules)
                    if (bad != null) Response.error(400, bad)
                    else {
                        val (_, err) = AdGuardApi.postJson(this.ctx, "/control/filtering/set_rules", JSONObject().put("rules", rules))
                        if (err != null) Response.error(502, err)
                        else Response.json(JSONObject().put("ok", true).put("action", action).put("rules", rules.lines().count { it.isNotBlank() }))
                    }
                }
                else -> Response.error(400, "action must be toggle, add-url, remove-url, toggle-url or set-rules")
            }
        }
        r.method == "POST" && seg == listOf("protection") -> {
            val enabled = r.json().optBoolean("enabled", false)
            val body = JSONObject().put("enabled", enabled).put("duration", 0)
            val (_, err) = AdGuardApi.postJson(this.ctx, "/control/protection", body)
            if (err != null) Response.error(502, err) else Response.json(JSONObject().put("ok", true).put("enabled", enabled))
        }
        r.method == "GET" && seg == listOf("clients") -> {
            val (raw, err) = AdGuardApi.getJson(this.ctx, "/control/clients")
            Response.json(AdGuardDashboardCore.clientsJson(raw, err))
        }
        r.method == "GET" && seg == listOf("rewrites") -> {
            val (raw, err) = AdGuardApi.getArray(this.ctx, "/control/rewrite/list")
            Response.json(AdGuardDashboardCore.rewritesJson(raw, err))
        }
        r.method == "POST" && seg == listOf("rewrites") -> {
            val b = r.json()
            val action = b.optString("action")
            val domain = b.optString("domain").trim()
            val answer = b.optString("answer").trim()
            val bad = AdGuardDashboardCore.validateRewrite(action, domain, answer)
            if (bad != null) Response.error(400, bad)
            else {
                val path = if (action == "add") "/control/rewrite/add" else "/control/rewrite/delete"
                val (_, err) = AdGuardApi.postJson(this.ctx, path, JSONObject().put("domain", domain).put("answer", answer))
                if (err != null) Response.error(502, err)
                else Response.json(JSONObject().put("ok", true).put("action", action).put("domain", domain).put("answer", answer))
            }
        }
        r.method == "GET" && seg == listOf("dns") -> {
            val (raw, err) = AdGuardApi.getJson(this.ctx, "/control/dns_info")
            Response.json(AdGuardDashboardCore.dnsJson(raw, err))
        }
        r.method == "POST" && seg == listOf("upstream-test") -> {
            val arr = r.json().optJSONArray("upstreams")
            val list = mutableListOf<String>()
            if (arr != null) for (i in 0 until arr.length()) list.add(arr.optString(i).trim())
            val bad = AdGuardDashboardCore.validateUpstreams(list)
            if (bad != null) Response.error(400, bad)
            else {
                val body = JSONObject().put("upstream_dns", list.joinToString("\n"))
                val (raw, err) = AdGuardApi.postJson(this.ctx, "/control/test_upstream_dns", body)
                Response.json(AdGuardDashboardCore.upstreamTestJson(raw, err))
            }
        }
        r.method == "GET" && seg == listOf("dhcp") -> {
            val (raw, err) = AdGuardApi.getJson(this.ctx, "/control/dhcp/status")
            Response.json(AdGuardDashboardCore.dhcpJson(raw, err))
        }
        r.method == "POST" && seg == listOf("dhcp") -> {
            val enabled = r.json().optBoolean("enabled", false)
            val path = if (enabled) "/control/dhcp/enable" else "/control/dhcp/disable"
            val (_, err) = AdGuardApi.postJson(this.ctx, path, JSONObject())
            if (err != null) Response.error(502, err) else Response.json(JSONObject().put("ok", true).put("enabled", enabled))
        }
        r.method == "GET" && seg == listOf("blocked-services") -> {
            val (raw, err) = AdGuardApi.getJson(this.ctx, "/control/blocked_services/list")
            val (all, _) = AdGuardApi.getJson(this.ctx, "/control/blocked_services/all")
            Response.json(AdGuardDashboardCore.blockedServicesJson(raw, err, all))
        }
        r.method == "POST" && seg == listOf("blocked-services") -> {
            val arr = r.json().optJSONArray("ids")
            val ids = mutableListOf<String>()
            if (arr != null) for (i in 0 until arr.length()) ids.add(arr.optString(i))
            val bad = AdGuardDashboardCore.validateBlockedServices(ids)
            if (bad != null) Response.error(400, bad)
            else {
                val body = JSONObject().put("ids", JSONArray(ids)).put("schedule", JSONObject().put("time_zone", "Local"))
                val (_, err) = AdGuardApi.postJson(this.ctx, "/control/blocked_services/update", body)
                if (err != null) Response.error(502, err) else Response.json(JSONObject().put("ok", true).put("ids", JSONArray(ids)))
            }
        }
        r.method == "GET" && seg == listOf("safe-search") -> {
            val (ss, ssErr) = AdGuardApi.getJson(this.ctx, "/control/safesearch/status")
            val (sb, _) = AdGuardApi.getJson(this.ctx, "/control/safebrowsing/status")
            val (par, _) = AdGuardApi.getJson(this.ctx, "/control/parental/status")
            Response.json(AdGuardDashboardCore.safeSearchJson(ss, sb, par, ssErr))
        }
        r.method == "POST" && seg == listOf("safe-search") -> {
            val b = r.json()
            val kind = b.optString("kind")
            val enabled = b.optBoolean("enabled", false)
            val base = when (kind) {
                "safesearch" -> "/control/safesearch"
                "safebrowsing" -> "/control/safebrowsing"
                "parental" -> "/control/parental"
                else -> null
            }
            if (base == null) Response.error(400, "kind must be safesearch, safebrowsing or parental")
            else {
                val path = base + if (enabled) "/enable" else "/disable"
                val (_, err) = AdGuardApi.postJson(this.ctx, path, JSONObject())
                if (err != null) Response.error(502, err) else Response.json(JSONObject().put("ok", true).put("kind", kind).put("enabled", enabled))
            }
        }
        r.method == "GET" && seg == listOf("system") -> {
            val (raw, err) = AdGuardApi.getJson(this.ctx, "/control/status")
            Response.json(AdGuardDashboardCore.systemJson(raw, err))
        }
        r.method == "GET" && seg == listOf("verify") -> Response.json(AdGuardTls.verifyFiltering(this.ctx))
        else -> null
    }
}
