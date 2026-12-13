package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class McpCoreTest {
    private val ran = mutableListOf<String>()
    private val rejected = mutableListOf<String>()
    private fun server(write: Boolean = false) = McpCore.Server("1.0", { McpCore.tools(write) }, { t, a ->
        ran += t.name
        if (t.name == "get_service_logs" && a.getString("name") == "boom") throw McpCore.ToolError("no such service")
        "ok:${t.name}"
    }, { name, _, why -> rejected += "$name: $why" })

    private fun req(id: Any?, method: String, params: JSONObject? = null) = JSONObject().put("jsonrpc", "2.0").put("method", method)
        .apply { if (id != null) put("id", id); if (params != null) put("params", params) }

    private fun send(s: McpCore.Server, m: JSONObject) = JSONObject(s.handle(m.toString())!!)

    @Test fun negotiatesKnownVersionsAndFallsBackToNewest() {
        for (v in McpCore.VERSIONS) {
            val r = send(server(), req(1, "initialize", JSONObject().put("protocolVersion", v)))
            assertEquals(v, r.getJSONObject("result").getString("protocolVersion"))
        }
        val r = send(server(), req(1, "initialize", JSONObject().put("protocolVersion", "1999-01-01")))
        assertEquals("2025-06-18", r.getJSONObject("result").getString("protocolVersion"))
        assertTrue(r.getJSONObject("result").getJSONObject("capabilities").has("tools"))
        assertEquals("phone-server", r.getJSONObject("result").getJSONObject("serverInfo").getString("name"))
    }

    @Test fun advertisesResourcesAndPrompts() {
        val s = McpCore.Server(
            "1.0", { McpCore.tools(false) }, { _, _ -> "ok" },
            resources = { JSONArray().put(JSONObject().put("uri", "phoneserver://services").put("name", "Services")) },
            readResource = { uri -> if (uri == "phoneserver://services") JSONObject().put("uri", uri).put("mimeType", "application/json").put("text", "{}") else null },
            prompts = { JSONArray().put(JSONObject().put("name", "review_changes")) },
            getPrompt = { name, _ -> if (name == "review_changes") JSONObject().put("messages", JSONArray()) else null },
        )
        val caps = send(s, req(1, "initialize", JSONObject().put("protocolVersion", McpCore.VERSIONS.last())))
            .getJSONObject("result").getJSONObject("capabilities")
        assertTrue(caps.has("resources")); assertTrue(caps.has("prompts"))
        assertEquals(1, send(s, req(2, "resources/list")).getJSONObject("result").getJSONArray("resources").length())
        assertEquals("{}", send(s, req(3, "resources/read", JSONObject().put("uri", "phoneserver://services")))
            .getJSONObject("result").getJSONArray("contents").getJSONObject(0).getString("text"))
        assertTrue(send(s, req(4, "resources/read", JSONObject().put("uri", "nope"))).has("error"))
        assertEquals("review_changes", send(s, req(5, "prompts/list")).getJSONObject("result").getJSONArray("prompts").getJSONObject(0).getString("name"))
        assertTrue(send(s, req(6, "prompts/get", JSONObject().put("name", "nope"))).has("error"))
    }

    @Test fun notificationsAndClientResponsesGetNoReply() {
        assertNull(server().handle(req(null, "notifications/initialized").toString()))
        assertNull(server().handle(JSONObject().put("jsonrpc", "2.0").put("id", 3).put("result", JSONObject()).toString()))
    }

    @Test fun protocolErrors() {
        assertEquals(McpCore.PARSE_ERROR, JSONObject(server().handle("{nope")!!).getJSONObject("error").getInt("code"))
        assertEquals(McpCore.INVALID_REQUEST, JSONObject(server().handle("[]")!!).getJSONObject("error").getInt("code"))
        assertEquals(McpCore.INVALID_REQUEST, send(server(), JSONObject().put("id", 1).put("method", "ping")).getJSONObject("error").getInt("code"))
        val r = send(server(), req("a", "nope/nope"))
        assertEquals("a", r.get("id"))
        assertEquals(McpCore.METHOD_NOT_FOUND, r.getJSONObject("error").getInt("code"))
        assertEquals(0, send(server(), req(7, "ping")).getJSONObject("result").length())
    }

    @Test fun batchesAnswerOnlyRequests() {
        val batch = JSONArray().put(req(1, "ping")).put(req(null, "notifications/initialized")).put(req(2, "tools/list"))
        val out = JSONArray(server().handle(batch.toString())!!)
        assertEquals(2, out.length())
        assertNull(server().handle(JSONArray().put(req(null, "notifications/initialized")).toString()))
    }

    @Test fun writeToolsAreHiddenAndUncallableWithoutAllowWrite() {
        fun names(s: McpCore.Server) = send(s, req(1, "tools/list")).getJSONObject("result").getJSONArray("tools")
            .let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("name") } }
        assertFalse("restart_service" in names(server()))
        assertTrue("restart_service" in names(server(write = true)))
        val r = send(server(), req(1, "tools/call", JSONObject().put("name", "restart_service").put("arguments", JSONObject().put("name", "sshd"))))
        assertEquals(McpCore.INVALID_PARAMS, r.getJSONObject("error").getInt("code"))
        assertTrue(ran.isEmpty())
        assertEquals(1, rejected.size)
    }

    @Test fun toolCallsValidateArgumentsAndReportToolErrors() {
        val s = server()
        val ok = send(s, req(1, "tools/call", JSONObject().put("name", "get_status")))
        assertFalse(ok.getJSONObject("result").getBoolean("isError"))
        assertEquals("ok:get_status", ok.getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text"))
        val bad = send(s, req(2, "tools/call", JSONObject().put("name", "get_service_logs").put("arguments", JSONObject().put("name", "../etc"))))
        assertTrue(bad.getJSONObject("result").getBoolean("isError"))
        val failed = send(s, req(3, "tools/call", JSONObject().put("name", "get_service_logs").put("arguments", JSONObject().put("name", "boom"))))
        assertTrue(failed.getJSONObject("result").getBoolean("isError"))
        assertEquals("no such service", failed.getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text"))
        assertEquals(listOf("get_status", "get_service_logs"), ran)
    }

    @Test fun schemaValidation() {
        val logs = McpCore.TOOLS.first { it.name == "get_service_logs" }.schema
        assertNull(McpCore.validate(logs, JSONObject().put("name", "sshd").put("lines", 20)))
        assertNotNull(McpCore.validate(logs, JSONObject()))
        assertNotNull(McpCore.validate(logs, JSONObject().put("name", "sshd").put("lines", 500)))
        assertNotNull(McpCore.validate(logs, JSONObject().put("name", "sshd").put("lines", 1.5)))
        assertNotNull(McpCore.validate(logs, JSONObject().put("name", 5)))
        assertNotNull(McpCore.validate(logs, JSONObject().put("name", "sshd").put("extra", true)))
        val e = JSONObject().put("type", "object").put("properties", JSONObject().put("m", JSONObject().put("type", "string").put("enum", JSONArray().put("a"))))
        assertNull(McpCore.validate(e, JSONObject().put("m", "a")))
        assertNotNull(McpCore.validate(e, JSONObject().put("m", "b")))
        val run = McpCore.TOOLS.first { it.name == "run_command" }.schema
        assertNull(McpCore.validate(run, JSONObject().put("command", "pwd")))
        assertNull(McpCore.validate(run, JSONObject().put("command", "pwd").put("project", "scratch").put("timeout", 30)))
        assertNull(McpCore.validate(run, JSONObject().put("command", "pwd").put("timeoutSec", 30)))
        assertNotNull(McpCore.validate(run, JSONObject()))
        assertNotNull(McpCore.validate(run, JSONObject().put("command", "pwd").put("timeout", 0)))
    }

    @Test fun tailscaleMcpUrlUsesTheRealNodeName() {
        assertEquals("https://phone.tail1234.ts.net/mcp", McpCore.tailscaleUrl("phone.tail1234.ts.net.", "tailnet", 8800))
        assertEquals("https://phone.tail1234.ts.net/mcp", McpCore.tailscaleUrl("phone.tail1234.ts.net", "funnel", 8800))
        assertEquals("http://phone.tail1234.ts.net:8800/mcp", McpCore.tailscaleUrl("phone.tail1234.ts.net", "off", 8800))
        assertNull(McpCore.tailscaleUrl("", "tailnet", 8800))
    }

    @Test fun tokensCompareExactly() {
        val t = McpCore.newToken()
        assertTrue(Regex("ps_[0-9a-f]{64}").matches(t))
        assertTrue(McpCore.tokenMatches(t, t))
        assertFalse(McpCore.tokenMatches(t.dropLast(1), t))
        assertFalse(McpCore.tokenMatches(null, t))
        assertFalse(McpCore.tokenMatches("", ""))
    }

    @Test fun theOldTokenPrefixIsMigrated() {
        assertEquals("ps_" + "a".repeat(64), McpCore.migrateToken("hdm_" + "a".repeat(64)))
        assertEquals("ps_abc", McpCore.migrateToken("ps_abc"))
        assertNull(McpCore.migrateToken(null))
    }

    @Test fun projectTokensAreHashedAndMatchOnlyThemselves() {
        val mine = McpCore.newToken()
        val other = McpCore.newToken()
        val issued = McpCore.ScopedToken.issue("laptop", "site", mine, 42L)
        assertTrue(issued.hash.startsWith("sha256:"))
        assertFalse(issued.hash.contains(mine.removePrefix("ps_")))
        assertEquals(issued, McpCore.scopedMatch(mine, listOf(issued)))
        assertNull(McpCore.scopedMatch(other, listOf(issued)))
        assertNull(McpCore.scopedMatch(null, listOf(issued)))
        assertEquals("site", issued.json().getString("project"))
        assertEquals(issued.hash.removePrefix("sha256:").take(12), issued.json().getString("hint"))
    }

    @Test fun accessTokensCarryExpiryAddressesAndTools() {
        val token = McpCore.newToken()
        val now = 1_700_000_000_000L
        val issued = McpCore.ScopedToken.issue(
            label = "cli", project = "", token = token, created = now,
            expires = now + 60_000, ipAllow = "10.0.0.0/8, 2001:db8::/32",
            tools = "get_status,list_services", allowWrite = false,
        )
        assertNull(McpCore.unusableReason(issued, "10.4.5.6", now))
        assertNull(McpCore.unusableReason(issued, "2001:db8::5", now))
        assertEquals("not allowed from this address", McpCore.unusableReason(issued, "192.168.1.9", now))
        assertEquals("not allowed from this address", McpCore.unusableReason(issued, null, now))
        assertEquals("expired", McpCore.unusableReason(issued, "10.4.5.6", now + 60_001))
        assertEquals("revoked", McpCore.unusableReason(issued.copy(revoked = true), "10.4.5.6", now))

        val write = McpCore.TOOLS.first { it.write }
        val read = McpCore.TOOLS.first { !it.write && it.name != "get_status" && it.name != "list_services" }
        assertFalse(McpCore.toolAllowed(issued, write), "a read-only token may never write")
        assertTrue(McpCore.toolAllowed(issued, McpCore.TOOLS.first { it.name == "get_status" }))
        assertFalse(McpCore.toolAllowed(issued, read), "tools outside the list are refused")

        val open = issued.copy(allowWrite = true, tools = "")
        assertTrue(McpCore.toolAllowed(open, write))
        assertTrue(McpCore.toolAllowed(open, read))
        assertEquals(setOf("get_status", "list_services"), issued.toolSet())
        assertNull(open.toolSet())
        assertTrue(issued.json().getBoolean("expired"))
        assertFalse(issued.copy(expires = 0).json().getBoolean("expired"))
    }

    @Test fun theToolListFiltersByAnExplicitAllowList() {
        val names = McpCore.tools(true).map { it.name }.toSet()
        val only = McpCore.tools(true, allowed = setOf("get_status", "list_services")).map { it.name }.toSet()
        assertEquals(setOf("get_status", "list_services"), only)
        assertTrue(only.all { it in names })
        assertEquals(names, McpCore.tools(true, allowed = null).map { it.name }.toSet())
    }

    @Test fun projectTokensSeeOnlyProjectToolsWithoutTheProjectArgument() {
        val all = McpCore.tools(true)
        val scoped = McpCore.tools(true, "site")
        assertEquals(McpCore.PROJECT_TOOLS, scoped.map { it.name }.toSet())
        assertTrue(scoped.all { it.schema.optJSONObject("properties")?.has("project") != true })
        assertTrue(scoped.all { it.schema.optJSONArray("required")?.let { r ->
            (0 until r.length()).none { r.optString(it) == "project" } } != false })
        assertTrue(scoped.all { it.description.contains("\"site\"") })
        assertEquals(all.size, McpCore.tools(true).size)
    }

    @Test fun disabledToolsAreHiddenFromEveryToolList() {
        val off = setOf("get_status", "restart_service")
        val names = McpCore.tools(true, disabled = off).map { it.name }
        assertFalse(names.contains("get_status"))
        assertFalse(names.contains("restart_service"))
        assertTrue(names.contains("list_services"))
        assertTrue(McpCore.tools(false, disabled = off).none { it.write })
        assertEquals(McpCore.PROJECT_TOOLS, McpCore.tools(true, "site", off).map { it.name }.toSet())
    }

    @Test fun theRateLimitWindowCountsOnlyTheLastMinute() {
        val now = 1_000_000L
        assertFalse(McpCore.overLimit(emptyList(), now, 2))
        assertFalse(McpCore.overLimit(listOf(now - 1_000), now, 2))
        assertTrue(McpCore.overLimit(listOf(now - 1_000, now - 2_000), now, 2))
        assertFalse(McpCore.overLimit(listOf(now - 61_000, now - 62_000), now, 2))
        assertFalse(McpCore.overLimit(listOf(now, now, now), now, 0))
    }

    @Test fun summaryIsShort() {
        val s = McpCore.summarize(JSONObject().put("path", "x".repeat(500)).put("n", 3))
        assertTrue(s.length <= 301)
        assertTrue(s.contains("\"n\":3"))
    }

    private fun completion(content: String?, vararg calls: Pair<String, String>) = JSONObject().put("choices", JSONArray().put(JSONObject()
        .put("message", JSONObject().put("role", "assistant").put("content", content ?: JSONObject.NULL).apply {
            if (calls.isNotEmpty()) put("tool_calls", JSONArray().apply {
                calls.forEachIndexed { i, (n, a) -> put(JSONObject().put("id", "c$i").put("type", "function").put("function", JSONObject().put("name", n).put("arguments", a))) }
            })
        })))

    @Test fun agentRunsReadToolsAndQueuesWriteTools() {
        val answers = ArrayDeque(listOf(
            completion(null, "get_status" to "{}", "restart_service" to "{\"name\":\"sshd\"}", "nope" to "{}", "list_services" to "{bad"),
            completion("Battery is fine; the restart waits for you."),
        ))
        val seen = mutableListOf<JSONArray>()
        val out = McpCore.agent(JSONArray().put(JSONObject().put("role", "user").put("content", "hi")), McpCore.TOOLS,
            complete = { seen += JSONArray(it.toString()); answers.removeFirst() },
            execute = { t, _ -> "{\"battery\":80}".also { assertFalse(t.write) } },
            queue = { t, _ -> assertTrue(t.write); "p1" })
        assertEquals("Battery is fine; the restart waits for you.", out.getString("reply"))
        val calls = out.getJSONArray("toolCalls")
        assertEquals(4, calls.length())
        assertEquals("{\"battery\":80}", calls.getJSONObject(0).getString("result"))
        assertTrue(calls.getJSONObject(1).getBoolean("pending"))
        assertEquals("p1", calls.getJSONObject(1).getString("id"))
        assertTrue(calls.getJSONObject(2).has("error"))
        assertTrue(calls.getJSONObject(3).has("error"))
        // The second request carries the assistant's calls and one tool answer each.
        val second = seen[1]
        assertEquals("assistant", second.getJSONObject(1).getString("role"))
        assertEquals(4, (2 until second.length()).count { second.getJSONObject(it).getString("role") == "tool" })
    }

    @Test fun agentStopsAfterMaxRounds() {
        var n = 0
        val out = McpCore.agent(JSONArray(), McpCore.TOOLS, complete = { n++; completion(null, "get_status" to "{}") },
            execute = { _, _ -> "{}" }, queue = { _, _ -> "x" }, rounds = 3)
        assertEquals(3, n)
        assertTrue(out.getString("reply").contains("3 rounds"))
    }

    @Test fun openAiToolFormat() {
        val a = McpCore.openAiTools(McpCore.TOOLS)
        assertEquals(McpCore.TOOLS.size, a.length())
        val f = a.getJSONObject(0).getJSONObject("function")
        assertEquals("function", a.getJSONObject(0).getString("type"))
        assertEquals("object", f.getJSONObject("parameters").getString("type"))
    }
}

