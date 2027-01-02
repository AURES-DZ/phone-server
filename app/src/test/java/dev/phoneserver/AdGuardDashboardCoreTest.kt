package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdGuardDashboardCoreTest {
    @Test fun blockRateRoundsToOneDecimalAndHandlesZeroTotal() {
        assertEquals(33.3, AdGuardDashboardCore.blockRate(300, 100), 0.001)
        assertEquals(0.0, AdGuardDashboardCore.blockRate(0, 5), 0.001)
        assertEquals(0.0, AdGuardDashboardCore.blockRate(100, 0), 0.001)
        assertEquals(100.0, AdGuardDashboardCore.blockRate(7, 7), 0.001)
    }

    @Test fun overviewCombinesStatusStatsFiltersAndBothTopListShapes() {
        val status = JSONObject().put("version", "v0.107.52").put("running", true)
            .put("protection_enabled", true).put("protection_disabled_until", "")
        val filters = JSONArray()
            .put(JSONObject().put("id", 1).put("enabled", true).put("name", "AdGuard DNS")
                .put("url", "https://x/f1.txt").put("rules_count", 50000).put("last_updated", "2027-01-01T00:00:00Z"))
            .put(JSONObject().put("id", 2).put("enabled", false).put("name", "AdAway")
                .put("url", "https://x/f2.txt").put("rules_count", 12000).put("last_updated", ""))
        val filtering = JSONObject().put("enabled", true).put("filters", filters)
            .put("user_rules", JSONArray().put("||ads.example^"))
        val objects = JSONObject().put("a.example", 9).put("b.example", 4).put("c.example", 1)
        val arrayShape = JSONArray()
            .put(JSONObject().put("domain", "tracker.example").put("count", 7))
            .put(JSONObject().put("domain", "ads.example").put("count", 3))
        val stats = JSONObject()
            .put("num_dns_queries", 1000).put("num_blocked_filtering", 250)
            .put("avg_processing_time", 0.0123).put("time_units", "hours")
            .put("top_queried_domains", objects)
            .put("top_blocked_domains", arrayShape)
            .put("dns_queries", JSONArray().put(10).put(20))
            .put("blocked_filtering", JSONArray().put(2).put(5))

        val out = AdGuardDashboardCore.overviewJson(status, stats, filtering, 4, 6, null)
        assertTrue(out.getBoolean("available"))
        assertEquals("v0.107.52", out.getString("version"))
        assertTrue(out.getBoolean("protectionEnabled"))
        assertEquals(1000L, out.getLong("totalQueries"))
        assertEquals(250L, out.getLong("blockedQueries"))
        assertEquals(25.0, out.getDouble("blockRate"), 0.001)
        assertEquals(12.3, out.getDouble("avgProcessingMs"), 0.001)
        assertEquals(2, out.getInt("filtersTotal"))
        assertEquals(1, out.getInt("filtersEnabled"))
        assertEquals(50000L, out.getLong("rulesTotal"))
        assertEquals(4, out.getInt("clientsCount"))
        assertEquals(6, out.getInt("rewritesCount"))
        assertEquals("a.example", out.getJSONArray("topDomains").getJSONObject(0).getString("name"))
        assertEquals(9L, out.getJSONArray("topDomains").getJSONObject(0).getLong("count"))
        assertEquals("tracker.example", out.getJSONArray("topBlocked").getJSONObject(0).getString("name"))
        assertEquals(2, out.getJSONArray("dnsQueriesSeries").length())
        assertEquals(20L, out.getJSONArray("dnsQueriesSeries").getLong(1))
    }

    @Test fun missingAdGuardAnswersProduceHonestUnavailableState() {
        val out = AdGuardDashboardCore.overviewJson(null, null, null, 0, 0, "unreachable: connection refused")
        assertFalse(out.getBoolean("available"))
        assertEquals("unreachable: connection refused", out.getString("error"))
        assertEquals(0.0, out.getDouble("blockRate"), 0.001)
        assertEquals(0, out.getInt("filtersTotal"))

        val f = AdGuardDashboardCore.filtersJson(null, "not-installed")
        assertFalse(f.getBoolean("ok"))
        assertEquals("not-installed", f.getString("error"))
        assertEquals(0, f.getJSONArray("filters").length())
    }

    @Test fun queryLogMarksBlockedEntriesAndKeepsDetailFields() {
        val raw = JSONObject().put("oldest", "2027-01-02T00:00:00Z").put("data", JSONArray()
            .put(JSONObject().put("time", "2027-01-02T10:00:00Z").put("client", "127.0.0.2")
                .put("client_proto", "dns").put("status", "NOERROR").put("reason", "FilteredBlackList")
                .put("cached", false).put("upstream", "").put("elapsedMs", 0.42)
                .put("question", JSONObject().put("name", "ads.example").put("type", "A").put("class", "IN"))
                .put("answer", JSONArray().put(JSONObject().put("value", "0.0.0.0"))))
            .put(JSONObject().put("time", "2027-01-02T10:00:01Z").put("client", "127.0.0.3")
                .put("status", "NOERROR").put("reason", "NotFilteredNotFound").put("cached", true)
                .put("upstream", "https://dns.quad9.net/dns-query").put("elapsedMs", 12.34)
                .put("question", JSONObject().put("name", "ok.example").put("type", "AAAA").put("class", "IN")))
        )
        val out = AdGuardDashboardCore.queryLogJson(raw, null)
        assertTrue(out.getBoolean("ok"))
        val list = out.getJSONArray("entries")
        assertEquals(2, list.length())
        val first = list.getJSONObject(0)
        assertTrue(first.getBoolean("blocked"))
        assertEquals("ads.example", first.getString("domain"))
        assertEquals("A", first.getString("type"))
        assertEquals("0.0.0.0", first.getJSONArray("answer").getString(0))
        assertFalse(list.getJSONObject(1).getBoolean("blocked"))
        assertEquals("AAAA", list.getJSONObject(1).getString("type"))
        assertEquals(12.3, list.getJSONObject(1).getDouble("elapsedMs"), 0.001)
    }

    @Test fun clientsRewritesDnsDhcpAndBlockedServicesAreShapedSafely() {
        val rawClients = JSONObject()
            .put("clients", JSONArray().put(JSONObject().put("name", "laptop")
                .put("ids", JSONArray().put("192.168.1.10"))
                .put("use_global_settings", false).put("filtering_enabled", true)
                .put("blocked_services", JSONArray().put("tiktok"))
                .put("upstreams", JSONArray().put("9.9.9.9")).put("tags", JSONArray().put("user_device"))
                .put("ignore_querylog", false).put("ignore_statistics", false)))
            .put("auto_clients", JSONArray().put(JSONObject().put("name", "phone").put("ip", "192.168.1.20").put("source", "dhcp")))
        val c = AdGuardDashboardCore.clientsJson(rawClients, null)
        assertTrue(c.getBoolean("ok"))
        assertEquals("laptop", c.getJSONArray("clients").getJSONObject(0).getString("name"))
        assertEquals("192.168.1.10", c.getJSONArray("clients").getJSONObject(0).getJSONArray("ids").getString(0))
        assertEquals(1, c.getInt("autoCount"))

        val r = AdGuardDashboardCore.rewritesJson(JSONArray().put(JSONObject().put("domain", "nas.home.arpa").put("answer", "192.168.1.30")), null)
        assertEquals("nas.home.arpa", r.getJSONArray("rewrites").getJSONObject(0).getString("domain"))

        val d = AdGuardDashboardCore.dnsJson(JSONObject().put("upstream_dns", JSONArray().put("https://dns.quad9.net/dns-query"))
            .put("cache_size", 4194304).put("ratelimit", 0).put("dnssec_enabled", true).put("aaaa_disabled", false), null)
        assertEquals(4194304L, d.getLong("cacheSize"))
        assertTrue(d.getBoolean("dnssecEnabled"))
        assertTrue(d.getBoolean("ipv6Enabled"))

        val dhcp = AdGuardDashboardCore.dhcpJson(JSONObject().put("enabled", true)
            .put("leases", JSONArray().put(JSONObject().put("hostname", "phone").put("ip", "192.168.1.20").put("mac", "aa:bb")))
            .put("static_leases", JSONArray()), null)
        assertTrue(dhcp.getBoolean("enabled"))
        assertEquals("phone", dhcp.getJSONArray("leases").getJSONObject(0).getString("hostname"))

        val bs = AdGuardDashboardCore.blockedServicesJson(JSONObject().put("ids", JSONArray().put("tiktok").put("facebook")), null)
        assertEquals(2, bs.getJSONArray("ids").length())

        val sys = AdGuardDashboardCore.systemJson(JSONObject().put("version", "v0.107.52").put("running", true)
            .put("dns_addresses", JSONArray().put("127.0.0.1")).put("dns_port", 1053), null)
        assertEquals(1053, sys.getInt("dnsPort"))
        assertNotNull(sys.getJSONArray("dnsAddresses"))
    }

    @Test fun queryLogPagingMetadataAndSafeSearchMapping() {
        val raw = JSONObject().put("oldest", "2027-01-02T00:00:00Z").put("data", JSONArray()
            .put(JSONObject().put("time", "t1").put("question", JSONObject().put("name", "a.example").put("type", "A")))
            .put(JSONObject().put("time", "t2").put("question", JSONObject().put("name", "b.example").put("type", "A"))))
        val page = AdGuardDashboardCore.queryLogJson(raw, null, 2, 0)
        assertTrue(page.getBoolean("hasMore"))
        assertEquals(2, page.getInt("limit"))
        assertEquals(0, page.getInt("offset"))
        val last = AdGuardDashboardCore.queryLogJson(raw, null, 50, 10)
        assertFalse(last.getBoolean("hasMore"))
        assertEquals(10, last.getInt("offset"))

        val safe = AdGuardDashboardCore.safeSearchJson(
            JSONObject().put("enabled", true).put("Google", true).put("Bing", true),
            JSONObject().put("enabled", true),
            JSONObject().put("enabled", false),
            null,
        )
        assertTrue(safe.getBoolean("ok"))
        assertTrue(safe.getBoolean("safeSearchEnabled"))
        assertTrue(safe.getBoolean("safeBrowsingEnabled"))
        assertFalse(safe.getBoolean("parentalEnabled"))
        assertTrue(safe.getJSONObject("engines").getBoolean("Google"))
        assertFalse(safe.getJSONObject("engines").getBoolean("YouTube"))
        val missing = AdGuardDashboardCore.safeSearchJson(null, null, null, "unreachable")
        assertFalse(missing.getBoolean("ok"))
        assertEquals("unreachable", missing.getString("error"))
    }

    @Test fun upstreamTestAndValidationHelpers() {
        val ok = AdGuardDashboardCore.upstreamTestJson(JSONObject().put("status", "ok"), null)
        assertTrue(ok.getBoolean("ok"))
        val bad = AdGuardDashboardCore.upstreamTestJson(JSONObject().put("status", "error").put("reason", "timeout"), null)
        assertFalse(bad.getBoolean("ok"))
        assertEquals("timeout", bad.getString("error"))
        val down = AdGuardDashboardCore.upstreamTestJson(null, "unreachable")
        assertFalse(down.getBoolean("ok"))
        assertEquals("unreachable", down.getString("error"))

        assertEquals(null, AdGuardDashboardCore.validateRewrite("add", "nas.home.arpa", "192.168.1.30"))
        assertNotNull(AdGuardDashboardCore.validateRewrite("add", "nas.home.arpa", ""))
        assertNotNull(AdGuardDashboardCore.validateRewrite("delete", "", "1.2.3.4"))
        assertNotNull(AdGuardDashboardCore.validateRewrite("move", "a", "b"))
        assertEquals(null, AdGuardDashboardCore.validateFilterUrl("https://example.org/list.txt"))
        assertNotNull(AdGuardDashboardCore.validateFilterUrl("ftp://example.org"))
        assertNotNull(AdGuardDashboardCore.validateFilterUrl("https://bad url"))
        assertEquals(null, AdGuardDashboardCore.validateRulesText("||ads.example^\n@@||ok.example^"))
        assertNotNull(AdGuardDashboardCore.validateRulesText("x".repeat(100_001)))
        assertEquals(null, AdGuardDashboardCore.validateBlockedServices(listOf("tiktok", "facebook", "youtube")))
        assertNotNull(AdGuardDashboardCore.validateBlockedServices(listOf("Bad Id")))
        assertEquals(null, AdGuardDashboardCore.validateUpstreams(listOf("https://dns.quad9.net/dns-query")))
        assertNotNull(AdGuardDashboardCore.validateUpstreams(emptyList()))
        assertNotNull(AdGuardDashboardCore.validateUpstreams(listOf("bad upstream")))
    }

    @Test fun blockedServicesIncludesCatalogAndDefaultsEmpty() {
        val all = JSONObject().put("blocked_services", JSONArray()
            .put(JSONObject().put("id", "tiktok").put("name", "TikTok").put("group", "social"))
            .put(JSONObject().put("id", "facebook").put("name", "Facebook").put("group", "social")))
        val out = AdGuardDashboardCore.blockedServicesJson(JSONObject().put("ids", JSONArray().put("tiktok")), null, all)
        assertEquals(1, out.getJSONArray("ids").length())
        assertEquals(2, out.getJSONArray("catalog").length())
        assertEquals("TikTok", out.getJSONArray("catalog").getJSONObject(0).getString("name"))
    }
}
