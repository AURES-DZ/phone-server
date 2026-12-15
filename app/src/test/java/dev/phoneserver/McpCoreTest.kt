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

    @Test fun adbShellNeedsWriteAndShellScopeAtListingAndRuntime() {
        val tool = McpCore.TOOLS.first { it.name == "adb_shell" }
        assertTrue(tool.write)
        assertEquals("shell", tool.group)
        // Listing (toolsFor / tools): hidden without write, hidden without the shell group.
        assertFalse(McpCore.toolsFor(setOf("read"), null).any { it.name == "adb_shell" })
        assertFalse(McpCore.toolsFor(setOf("read", "write"), null).any { it.name == "adb_shell" })
        assertFalse(McpCore.toolsFor(setOf("read", "shell"), null).any { it.name == "adb_shell" })
        assertTrue(McpCore.toolsFor(setOf("read", "write", "shell"), null).any { it.name == "adb_shell" })
        assertTrue(McpCore.toolsFor(McpCore.ALL_SCOPES, null).any { it.name == "adb_shell" })
        assertFalse(McpCore.tools(false).any { it.name == "adb_shell" })
        assertTrue(McpCore.tools(true).any { it.name == "adb_shell" })
        // Runtime (toolAllowed): the identical gate, so listing can never promise a call
        // the runner would refuse, nor refuse one it would accept.
        assertFalse(McpCore.toolAllowed(tool, setOf("read"), null))
        assertFalse(McpCore.toolAllowed(tool, setOf("read", "write"), null))
        assertFalse(McpCore.toolAllowed(tool, setOf("read", "shell"), null))
        assertTrue(McpCore.toolAllowed(tool, setOf("read", "write", "shell"), null))
        assertTrue(McpCore.toolAllowed(tool, McpCore.ALL_SCOPES, null))
        // The refusal names exactly the missing scope.
        assertEquals("shell", McpCore.missingScope(tool, setOf("read", "write")))
        assertEquals("write", McpCore.missingScope(tool, setOf("read", "shell")))
    }

    @Test fun adbShellIsNeverAProjectTool() {
        val tool = McpCore.TOOLS.first { it.name == "adb_shell" }
        assertFalse(McpCore.PROJECT_TOOLS.contains("adb_shell"))
        assertEquals(7, McpCore.PROJECT_TOOLS.size)
        // The project pin is checked before scopes, so no scope set unlocks adb_shell
        // for a project token: it stays with the dashboard's main (server-wide) token.
        assertFalse(McpCore.toolAllowed(tool, McpCore.ALL_SCOPES, "site"))
        assertFalse(McpCore.toolAllowed(tool, McpCore.ScopedToken.PROJECT_SCOPES.toSet(), "site"))
        assertFalse(McpCore.toolsFor(McpCore.ALL_SCOPES, "site").any { it.name == "adb_shell" })
        assertFalse(McpCore.tools(true, "site").any { it.name == "adb_shell" })
    }

    @Test fun adbShellSchemaAndParamCaps() {
        val schema = McpCore.TOOLS.first { it.name == "adb_shell" }.schema
        assertNull(McpCore.validate(schema, JSONObject().put("command", "id")))
        assertNull(McpCore.validate(schema, JSONObject().put("command", "id").put("timeoutMs", 120_000)))
        assertNull(McpCore.validate(schema, JSONObject().put("command", "x".repeat(4096))))
        assertNotNull(McpCore.validate(schema, JSONObject()))
        assertNotNull(McpCore.validate(schema, JSONObject().put("command", "x".repeat(4097))))
        assertNotNull(McpCore.validate(schema, JSONObject().put("command", "id").put("timeoutMs", 120_001)))
        assertNotNull(McpCore.validate(schema, JSONObject().put("command", "id").put("timeoutMs", 0)))
        assertNotNull(McpCore.validate(schema, JSONObject().put("command", "id").put("extra", true)))
        // The executor-side seams: the schema cannot forbid a blank string on its own.
        assertNotNull(McpCore.adbShellCommandError(null))
        assertNotNull(McpCore.adbShellCommandError(""))
        assertNotNull(McpCore.adbShellCommandError("   "))
        assertNotNull(McpCore.adbShellCommandError("x".repeat(McpCore.ADB_SHELL_MAX_COMMAND + 1)))
        assertNull(McpCore.adbShellCommandError("pm list packages"))
        assertNull(McpCore.adbShellCommandError("x".repeat(McpCore.ADB_SHELL_MAX_COMMAND)))
        assertEquals(1L, McpCore.adbShellTimeoutMs(0L))
        assertEquals(5_000L, McpCore.adbShellTimeoutMs(5_000L))
        assertEquals(120_000L, McpCore.adbShellTimeoutMs(999_999_999L))
        assertEquals(120_000L, McpCore.ADB_SHELL_MAX_TIMEOUT_MS)
    }

    @Test fun adbShellResultNeverClaimsOkWithoutAKnownExit() {
        // Today's bridge: exit is always -1 (unknown over shell-v1) -> ok false,
        // exitKnown false, output still returned.
        val unknown = McpCore.adbShellResult(false, -1, "some output")
        assertFalse(unknown.getBoolean("ok"))
        assertFalse(unknown.getBoolean("exitKnown"))
        assertEquals(-1, unknown.getInt("exit"))
        assertEquals("some output", unknown.getString("output"))
        assertFalse(unknown.getBoolean("truncated"))
        // Once real exit codes land, ok/exitKnown follow them — derived, not hardcoded.
        val ok = McpCore.adbShellResult(true, 0, "")
        assertTrue(ok.getBoolean("ok"))
        assertTrue(ok.getBoolean("exitKnown"))
        assertEquals(0, ok.getInt("exit"))
        val failed = McpCore.adbShellResult(false, 3, "boom")
        assertFalse(failed.getBoolean("ok"))
        assertTrue(failed.getBoolean("exitKnown"))
        assertEquals(3, failed.getInt("exit"))
        assertEquals("boom", failed.getString("output"))
        // Output is clamped far below the bridge's 1 MiB, with an explicit marker field.
        val big = McpCore.adbShellResult(false, -1, "x".repeat(200_000))
        assertTrue(big.getBoolean("truncated"))
        assertTrue(big.getString("output").length > McpCore.ADB_SHELL_MAX_OUTPUT_CHARS)
        assertTrue(big.getString("output").startsWith("x".repeat(1024)))
        assertTrue(big.getString("output").contains("truncated"))
        // Exactly at the cap is kept whole.
        val atCap = McpCore.adbShellResult(false, -1, "y".repeat(McpCore.ADB_SHELL_MAX_OUTPUT_CHARS))
        assertFalse(atCap.getBoolean("truncated"))
        assertEquals(McpCore.ADB_SHELL_MAX_OUTPUT_CHARS, atCap.getString("output").length)
    }
}

