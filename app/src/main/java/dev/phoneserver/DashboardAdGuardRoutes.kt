package dev.phoneserver

import org.json.JSONObject
import java.net.URLEncoder

/**
 * Native AdGuard Home dashboard API routes (`/api/adguard/overview`, `/querylog`, `/filters`,
 * `/clients`, `/rewrites`, `/dns`, `/dhcp`, `/blocked-services`, `/system`, `/protection`).
 * Every answer is shaped by [AdGuardDashboardCore]; AdGuard's admin password never leaves here.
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
            Response.json(AdGuardDashboardCore.queryLogJson(raw, err))
        }
        r.method == "GET" && seg == listOf("filters") -> {
            val (raw, err) = AdGuardApi.getJson(this.ctx, "/control/filtering/status")
            Response.json(AdGuardDashboardCore.filtersJson(raw, err))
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
            if (domain.isEmpty() || domain.length > 255 || domain.any { it.isWhitespace() }) {
                Response.error(400, "domain is required")
            } else if (action == "add" && (answer.isEmpty() || answer.length > 255 || answer.any { it.isWhitespace() })) {
                Response.error(400, "answer is required")
            } else if (action != "add" && action != "delete") {
                Response.error(400, "action must be add or delete")
            } else {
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
        r.method == "GET" && seg == listOf("dhcp") -> {
            val (raw, err) = AdGuardApi.getJson(this.ctx, "/control/dhcp/status")
            Response.json(AdGuardDashboardCore.dhcpJson(raw, err))
        }
        r.method == "GET" && seg == listOf("blocked-services") -> {
            val (raw, err) = AdGuardApi.getJson(this.ctx, "/control/blocked_services/list")
            Response.json(AdGuardDashboardCore.blockedServicesJson(raw, err))
        }
        r.method == "GET" && seg == listOf("system") -> {
            val (raw, err) = AdGuardApi.getJson(this.ctx, "/control/status")
            Response.json(AdGuardDashboardCore.systemJson(raw, err))
        }
        r.method == "GET" && seg == listOf("verify") -> Response.json(AdGuardTls.verifyFiltering(this.ctx))
        else -> null
    }
}
