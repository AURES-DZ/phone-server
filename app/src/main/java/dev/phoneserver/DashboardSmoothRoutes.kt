/**
 * DASH-R3: Smooth Phase-1 protocol endpoints (/api/smooth routes).
 * Wired into Dashboard.route() via the standard lazy-route pattern.
 * All routes are gated by authorized(r) — same as every other /api/ endpoint.
 * Design references: docs/SMOOTH-PHASE1-PAIRING-DESIGN.md, docs/PHONE-SERVER-PROTOCOL.md §5,
 * docs/PHONE-SERVER-SECURITY.md §2–5.
 *
 * Endpoints:
 *   GET  /api/smooth/pairing-ticket          — create a new pairing ticket (rate-limited)
 *   GET  /api/smooth/pairing-ticket/{id}     — retrieve ticket state
 *   POST /api/smooth/pairing-ticket/{id}/approve — approve a pending ticket
 *   POST /api/smooth/pairing-ticket/{id}/deny    — deny a pending ticket
 *   GET  /api/smooth/registrations           — list active paired-device registrations
 *   POST /api/smooth/registrations/{id}/revoke — revoke a registration
 *   POST /api/smooth/registrations/{id}/rotate  — rotate credential
 *   POST /api/smooth/connection                 — open a connection for a paired device
 *   GET  /api/smooth/connection/{deviceId}      — connection status for a paired device
 *   GET  /api/smooth/connections                — list active connections
 *   POST /api/smooth/heartbeat                  — record a heartbeat on a connection
 *   POST /api/smooth/command-result             — record a desktop CommandResult (protocol 5.11)
 *   POST /api/smooth/notification               — receive a NotificationEvent (protocol 5.8)
 *   POST /api/smooth/ack                        — record an EventAck (protocol 5.9)
 *   POST /api/smooth/commands                  — issue a phone→desktop command (validate)
 *
 * All endpoints return JSON. Unauthenticated calls receive 401 (from handle()'s
 * authorized(r) gate, which runs before route()). Unknown routes under /api/smooth/
 * fall through to the 404 in Dashboard.route().
 *
 * Audit: every state-changing action is audited via mcp.auditEvent (the same
 * hash-chained audit log used for token/account/CA lifecycle), with ids and
 * scopes only — never pairing codes, credential secrets or notification content.
 */
package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

// DASH-R3 structural split: routes for the Smooth Phase-1 contract, kept out of
// Dashboard.kt exactly like the other dashboard*Routes modules.
internal fun Dashboard.dashboardSmoothRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    // Everything under /api/smooth/* is dashboard-session gated (authorized(r) already ran).
    if (seg.firstOrNull() != "smooth") return null
    val rest = seg.drop(1)

    return when {
        // --- Create a new pairing ticket (GET) ---
        rest.firstOrNull() == "pairing-ticket" && rest.size == 1 && r.method == "GET" ->
            createTicket(r)

        // --- Retrieve a ticket state ---
        rest.size == 2 && rest[0] == "pairing-ticket" && rest[1].startsWith("pr_") && r.method == "GET" ->
            getTicket(rest[1])

        // --- Approve / deny a pairing ticket ---
        rest.size == 3 && rest[0] == "pairing-ticket" && rest[1].startsWith("pr_") &&
            rest[2] == "approve" && r.method == "POST" ->
            approveTicket(r, rest[1])
        rest.size == 3 && rest[0] == "pairing-ticket" && rest[1].startsWith("pr_") &&
            rest[2] == "deny" && r.method == "POST" ->
            denyTicket(r, rest[1])

        // --- List active paired-device registrations ---
        rest == listOf("registrations") && r.method == "GET" ->
            listRegistrations()

        // --- Revoke / rotate a registration ---
        rest.size == 3 && rest[0] == "registrations" && rest[1].startsWith("dev_") &&
            rest[2] == "revoke" && r.method == "POST" ->
            revokeRegistration(r, rest[1])
        rest.size == 3 && rest[0] == "registrations" && rest[1].startsWith("dev_") &&
            rest[2] == "rotate" && r.method == "POST" ->
            rotateRegistration(r, rest[1])

        // --- Connection status / heartbeat (protocol §5.2 / §5.4) ---
        rest == listOf("connection") && r.method == "POST" ->
            createConnection(r)
        rest.size == 2 && rest[0] == "connection" && rest[1].startsWith("dev_") &&
            r.method == "GET" ->
            getConnectionByDevice(rest[1])
        rest == listOf("connections") && r.method == "GET" ->
            listConnections()
        rest == listOf("heartbeat") && r.method == "POST" ->
            heartbeat(r)

        // --- Phone→desktop commands (protocol §5.10 DesktopCommand) ---
        rest == listOf("commands") && r.method == "POST" ->
            issueCommand(r)

        // --- Desktop command results (protocol §5.11 CommandResult) ---
        rest == listOf("command-result") && r.method == "POST" ->
            recordCommandResult(r)

        // --- Notification events / acks (protocol §5.8 / §5.9) ---
        rest == listOf("notification") && r.method == "POST" ->
            recordNotification(r)
        rest == listOf("ack") && r.method == "POST" ->
            recordAck(r)

        else -> null
    }
}

/**
 * GET /api/smooth/pairing-ticket — create a single-use pairing ticket bound to the
 * calling dashboard session. Rate-limited per session (PairingCore). The pairing
 * code is returned exactly once; it is never logged or audited.
 *
 * Query params: code? client_nonce? desktop_name? platform? device_fingerprint?
 *               requested_scopes? (comma-separated, closed catalog)
 */
private fun Dashboard.createTicket(r: Request): Response {
    val now = Instant.now()
    val sessionId = r.cookie(COOKIE) ?: r.cookie(LEGACY_COOKIE) ?: ""

    val code = r.query["code"]?.takeIf { PairingCore.isValidPairingCode(it) }
        ?: return Response.error(400, "invalid_pairing_code")
    val clientNonce = r.query["client_nonce"] ?: return Response.error(400, "invalid_client_nonce")
    val desktopName = (r.query["desktop_name"] ?: "unknown").take(64)
    val platform = (r.query["platform"] ?: "windows").take(32)
    val fingerprintRaw = r.query["device_fingerprint"] ?: return Response.error(400, "invalid_device_fingerprint")
    val fingerprint = if (fingerprintRaw.startsWith("sha256:") && fingerprintRaw.length == 71) fingerprintRaw
        else return Response.error(400, "invalid_device_fingerprint")
    val scopes = (r.query["requested_scopes"] ?: "")
        .split(',').map { it.trim() }.filter { it.isNotEmpty() }
        .toMutableSet()
    if (scopes.isEmpty()) scopes.add(SCOPE_STATUS_READ) // least privilege default

    val ticketId = "pr_".plus(uuidV4())
    val ticket = PairingCore.createTicket(
        ticketId, code, sessionId, clientNonce,
        desktopName, platform, fingerprint, scopes, now
    ) ?: return Response.error(429, "rate_limited")

    // Audit: ids/scopes only — never the pairing code itself.
    mcp.auditEvent(r.client, "dashboard", "pairing.request",
        JSONObject().put("ticket_id", ticket.ticketId)
            .put("scopes", JSONArray(ticket.requestedScopes.sorted())), null)

    return Response.json(JSONObject()
        .put("ok", true)
        .put("ticket_id", ticket.ticketId)
        .put("pairing_code", ticket.pairingCode)
        .put("expires_at", ticket.expiresAt.toString())
        .put("requested_scopes", JSONArray(ticket.requestedScopes.sorted())))
}

/** GET /api/smooth/pairing-ticket/{id} — ticket state; never returns the pairing code. */
private fun Dashboard.getTicket(ticketId: String): Response {
    val now = Instant.now()
    val ticket = PairingCore.getTicket(ticketId, now)
        ?: return Response.json(JSONObject().put("ok", false).put("error", "not_found"))

    return Response.json(JSONObject()
        .put("ok", true)
        .put("ticket_id", ticket.ticketId)
        .put("state", ticket.state.name.lowercase())
        .put("desktop_name", ticket.desktopName)
        .put("platform", ticket.platform)
        .put("device_fingerprint", ticket.deviceFingerprint)
        .put("requested_scopes", JSONArray(ticket.requestedScopes.sorted()))
        .put("expires_at", ticket.expiresAt.toString()))
}

/**
 * POST /api/smooth/pairing-ticket/{id}/approve — explicit owner approval.
 * Approval is a subset of requested scopes ∩ current policy; never broader.
 * Returns the device registration (ids only, no secret) and audits the decision.
 */
private fun Dashboard.approveTicket(r: Request, ticketId: String): Response {
    val now = Instant.now()
    // Current phone policy: least-privilege defaults; mcp.write additionally gated by
    // cfg.mcpAllowWrite (default false) per docs/PHONE-SERVER-SECURITY.md §2.
    val policy = mutableSetOf(SCOPE_STATUS_READ, SCOPE_NOTIFICATIONS_RECEIVE, SCOPE_COMMANDS_EXECUTE)
    if (cfg.mcpAllowWrite) {
        policy.add(SCOPE_MCP_INVOKE_READ)
        policy.add(SCOPE_MCP_WRITE)
    }

    val reg = PairingCore.approveTicket(ticketId, policy, now)
        ?: return Response.json(JSONObject().put("ok", false).put("error", "cannot_approve"), 409)

    mcp.auditEvent(r.client, "dashboard", "pairing.approve",
        JSONObject().put("ticket_id", ticketId)
            .put("device_id", reg.deviceId)
            .put("approved_scopes", JSONArray(reg.scopes.sorted())), null)

    return Response.json(JSONObject()
        .put("ok", true)
        .put("device_id", reg.deviceId)
        .put("credential_id", reg.credentialId)
        .put("approved_scopes", JSONArray(reg.scopes.sorted()))
        .put("registered_at", reg.registeredAt.toString()))
}

/** POST /api/smooth/pairing-ticket/{id}/deny — no device/credential created. */
private fun Dashboard.denyTicket(r: Request, ticketId: String): Response {
    if (!PairingCore.denyTicket(ticketId)) {
        return Response.json(JSONObject().put("ok", false).put("error", "not_found"), 404)
    }
    mcp.auditEvent(r.client, "dashboard", "pairing.deny",
        JSONObject().put("ticket_id", ticketId), null)
    return Response.json(JSONObject().put("ok", true).put("decision", "denied"))
}

/** GET /api/smooth/registrations — active paired devices (no secrets). */
private fun Dashboard.listRegistrations(): Response {
    val now = Instant.now()
    val rows = JSONArray()
    for (reg in PairingCore.getActiveRegistrations(now)) {
        rows.put(JSONObject()
            .put("device_id", reg.deviceId)
            .put("name", reg.name)
            .put("fingerprint", reg.fingerprint)
            .put("scopes", JSONArray(reg.scopes.sorted()))
            .put("registered_at", reg.registeredAt.toString())
            .put("revoked_at", reg.revokedAt?.toString())
            .put("state", if (reg.revokedAt != null) "revoked" else "connected"))
    }
    return Response.json(JSONObject().put("ok", true).put("registrations", rows))
}

/** POST /api/smooth/registrations/{id}/revoke — takes effect immediately, no restart. */
private fun Dashboard.revokeRegistration(r: Request, deviceId: String): Response {
    val now = Instant.now()
    if (!PairingCore.revokeRegistration(deviceId, now)) {
        return Response.json(JSONObject().put("ok", false).put("error", "not_found"), 404)
    }
    mcp.auditEvent(r.client, "dashboard", "device.revoke",
        JSONObject().put("device_id", deviceId), null)
    return Response.json(JSONObject().put("ok", true).put("decision", "revoked"))
}

/** POST /api/smooth/registrations/{id}/rotate — new credential id, secret once. */
private fun Dashboard.rotateRegistration(r: Request, deviceId: String): Response {
    val now = Instant.now()
    val reg = PairingCore.rotateRegistration(deviceId, now)
        ?: return Response.json(JSONObject().put("ok", false).put("error", "not_found"), 404)
    mcp.auditEvent(r.client, "dashboard", "device.rotate",
        JSONObject().put("device_id", deviceId)
            .put("credential_id", reg.credentialId), null)
    return Response.json(JSONObject()
        .put("ok", true)
        .put("device_id", reg.deviceId)
        .put("credential_id", reg.credentialId)
        .put("rotation_due_at", reg.rotationDueAt?.toString()))
}

/** POST /api/smooth/connection — open a connection for an approved device. */
private fun Dashboard.createConnection(r: Request): Response {
    val body = r.json()
    val deviceId = body.optString("device_id").takeIf { it.isNotBlank() }
        ?: return Response.json(JSONObject().put("ok", false).put("error", "missing_device_id"), 400)
    val status = if (body.optString("status") == "disconnected") {
        ConnectionStatus.DISCONNECTED
    } else {
        ConnectionStatus.CONNECTED
    }
    val now = Instant.now()
    val connectionId = "cs_".plus(uuidV4())
    val conn = PairingCore.recordConnection(deviceId, connectionId, status, now)
        ?: return Response.json(JSONObject().put("ok", false).put("error", "not_found"), 404)
    mcp.auditEvent(r.client, "dashboard", "smooth.connection",
        JSONObject().put("connection_id", connectionId)
            .put("device_id", deviceId)
            .put("status", conn.status.name.lowercase()), null)
    return Response.json(JSONObject()
        .put("ok", true)
        .put("connection_id", conn.connectionId)
        .put("device_id", conn.deviceId)
        .put("status", conn.status.name.lowercase())
        .put("last_heartbeat_at", conn.lastHeartbeatAt?.toString())
        .put("expires_at", conn.expiresAt.toString()))
}

/** GET /api/smooth/connection/{deviceId} — connection status for a paired device. */
private fun Dashboard.getConnectionByDevice(deviceId: String): Response {
    val now = Instant.now()
    val conn = PairingCore.getConnectionByDevice(deviceId, now)
        ?: return Response.json(JSONObject().put("ok", false).put("error", "not_found"), 404)
    return Response.json(JSONObject()
        .put("ok", true)
        .put("connection_id", conn.connectionId)
        .put("device_id", conn.deviceId)
        .put("status", conn.status.name.lowercase())
        .put("last_heartbeat_at", conn.lastHeartbeatAt?.toString())
        .put("expires_at", conn.expiresAt.toString()))
}

/** GET /api/smooth/connections — list active connections. */
private fun Dashboard.listConnections(): Response {
    val now = Instant.now()
    val rows = JSONArray()
    for (conn in PairingCore.getActiveConnections(now)) {
        rows.put(JSONObject()
            .put("connection_id", conn.connectionId)
            .put("device_id", conn.deviceId)
            .put("status", conn.status.name.lowercase())
            .put("last_heartbeat_at", conn.lastHeartbeatAt?.toString())
            .put("expires_at", conn.expiresAt.toString()))
    }
    return Response.json(JSONObject().put("ok", true).put("connections", rows))
}

/** POST /api/smooth/heartbeat — record a heartbeat on a connection. */
private fun Dashboard.heartbeat(r: Request): Response {
    val now = Instant.now()
    val body = r.json()
    val connectionId = body.optString("connection_id").takeIf { it.isNotBlank() }
        ?: return Response.json(JSONObject().put("ok", false).put("error", "missing_connection_id"), 400)
    val lastEventAckId = body.opt("last_event_ack_id") as? String
    val hb = PairingCore.heartbeat(connectionId, lastEventAckId, now)
        ?: return Response.json(JSONObject().put("ok", false).put("error", "not_found"), 404)
    mcp.auditEvent(r.client, "dashboard", "smooth.heartbeat",
        JSONObject().put("connection_id", connectionId), null)
    return Response.json(JSONObject()
        .put("ok", true)
        .put("heartbeat_id", hb.heartbeatId)
        .put("connection_id", hb.connectionId)
        .put("received_at", hb.receivedAt.toString()))
}

/**
 * POST /api/smooth/commands — issue a phone→desktop command (protocol §5.10).
 * The command is validated against the closed action table, the device's
 * approved scopes and the confirmation rules; duplicates (same command_id)
 * return the cached check. Audit records ids/status only.
 */
private fun Dashboard.issueCommand(r: Request): Response {
    val body = r.json()
    val commandId = body.optString("command_id")
    val deviceId = body.optString("device_id")
    val action = body.optString("action")
    val requiredScope = body.optString("required_scope")
    val params = body.optJSONObject("params")
    val origin = body.optString("origin")
    val confirmation = body.optJSONObject("confirmation")
    val expiresAt = if (body.has("expires_at") && !body.isNull("expires_at")) {
        try { Instant.parse(body.optString("expires_at")) } catch (e: Exception) { null }
    } else null
    val input = DesktopCommandInput(commandId, deviceId, action, requiredScope, params, origin, confirmation, expiresAt)

    val now = Instant.now()
    val reg = PairingCore.getActiveRegistrations(now).firstOrNull { it.deviceId == deviceId }
        ?: return Response.json(JSONObject().put("ok", false).put("error", "not_found"), 404)
    val check = CommandCore.check(input, reg.scopes, now)

    mcp.auditEvent(r.client, "dashboard", "command.issued",
        JSONObject().put("command_id", check.commandId)
            .put("device_id", check.deviceId)
            .put("action", check.action ?: "")
            .put("status", check.status), null)

    return Response.json(JSONObject()
        .put("ok", true)
        .put("command_id", check.commandId)
        .put("device_id", check.deviceId)
        .put("action", check.action ?: "")
        .put("status", check.status))
}

/**
 * POST /api/smooth/command-result — record a desktop CommandResult (protocol 5.11).
 * Validated by CommandResultCore; duplicate result_id returns the cached check and
 * is never re-recorded. Audit (accepted results only, ids/status only, never the
 * result payload): ok writes command.executed, denied writes command.denied,
 * other accepted statuses write command.result.
 */
private fun Dashboard.recordCommandResult(r: Request): Response {
    val body = r.json()
    val now = Instant.now()
    val deviceId = body.optString("device_id")
    val reg = PairingCore.getActiveRegistrations(now).firstOrNull { it.deviceId == deviceId }
        ?: return Response.json(JSONObject().put("ok", false).put("error", "not_found"), 404)

    var malformedTime = false
    fun parseInstant(key: String): Instant? {
        if (!body.has(key) || body.isNull(key)) return null
        val raw = body.optString(key)
        if (raw.isBlank()) return null
        return try { Instant.parse(raw) } catch (e: Exception) { malformedTime = true; null }
    }
    val resultPresent = body.has("result") && !body.isNull("result")
    val resultObj = if (resultPresent) body.optJSONObject("result") else null
    // A present-but-non-object error becomes an empty object so the core rejects it as invalid_error.
    val errorObj = if (body.has("error") && !body.isNull("error")) {
        body.optJSONObject("error") ?: JSONObject()
    } else null
    val durationMs = if (body.has("duration_ms") && !body.isNull("duration_ms")) {
        body.optLong("duration_ms", -1L)
    } else null
    val input = CommandResultInput(
        resultId = body.optString("result_id"),
        commandId = body.optString("command_id"),
        deviceId = deviceId,
        status = body.optString("status"),
        result = resultObj,
        resultPresent = resultPresent,
        error = errorObj,
        durationMs = durationMs,
        completedAt = parseInstant("completed_at"),
        expiresAt = parseInstant("expires_at"),
        malformedTime = malformedTime
    )
    val issuedDeviceId = CommandCore.issuedDeviceId(input.commandId)
    val check = CommandResultCore.record(input, issuedDeviceId, now)

    if (check.accepted) {
        val tool = when (check.resultStatus) {
            "ok" -> "command.executed"
            "denied" -> "command.denied"
            else -> "command.result"
        }
        val args = JSONObject().put("result_id", check.resultId)
            .put("command_id", check.commandId)
            .put("device_id", check.deviceId)
            .put("status", check.status)
        if (durationMs != null) args.put("duration_ms", durationMs)
        mcp.auditEvent(r.client, "dashboard", tool, args, null)
    }

    return Response.json(JSONObject()
        .put("ok", true)
        .put("result_id", check.resultId)
        .put("command_id", check.commandId)
        .put("device_id", check.deviceId)
        .put("status", check.status))
}

/**
 * POST /api/smooth/notification — receive a NotificationEvent (protocol 5.8).
 * Default-deny: accepted only when receiver_opt_in, mode != off, redacted rule, fresh
 * dedup key, no secret, and no loop. Audit records ids/modes/reasons only — never the
 * title/body/package content.
 */
private fun Dashboard.recordNotification(r: Request): Response {
    val body = r.json()
    val now = Instant.now()
    val deviceId = body.optString("device_id")
    val reg = PairingCore.getActiveRegistrations(now).firstOrNull { it.deviceId == deviceId }
        ?: return Response.json(JSONObject().put("ok", false).put("error", "not_found"), 404)

    var malformedTime = false
    fun parseInstant(key: String): Instant? {
        if (!body.has(key) || body.isNull(key)) return null
        val raw = body.optString(key)
        if (raw.isBlank()) return null
        return try { Instant.parse(raw) } catch (e: Exception) { malformedTime = true; null }
    }
    val privacyObj = if (body.has("privacy") && !body.isNull("privacy")) body.optJSONObject("privacy") else JSONObject()
    val redactionObj = if (body.has("redaction") && !body.isNull("redaction")) body.optJSONObject("redaction") else null
    val actionObj = if (body.has("action") && !body.isNull("action")) body.optJSONObject("action") else null
    val expiresAt = parseInstant("expires_at")
    val postedAt = parseInstant("posted_at")
    val input = NotificationEventInput(
        eventId = body.optString("event_id"),
        deviceId = deviceId,
        origin = body.optString("origin"),
        hop = if (body.has("hop") && !body.isNull("hop")) body.optInt("hop", -1) else null,
        maxHops = if (body.has("max_hops") && !body.isNull("max_hops")) body.optInt("max_hops", -1) else null,
        source = body.optString("source"),
        privacy = privacyObj,
        packageName = body.optString("package"),
        appName = body.optString("app_name"),
        title = body.optString("title"),
        body = body.optString("body"),
        priority = body.optString("priority"),
        postedAt = postedAt,
        dedupKey = body.optString("dedup_key"),
        link = if (body.has("link") && !body.isNull("link")) body.optString("link") else null,
        action = actionObj,
        redaction = redactionObj,
        receiverOptIn = if (body.has("receiver_opt_in") && !body.isNull("receiver_opt_in")) body.optBoolean("receiver_opt_in") else null,
        expiresAt = expiresAt,
        malformedTime = malformedTime
    )
    // Idempotent event_id: duplicate delivery returns duplicate without re-recording.
    val cached = NotificationEventCoreCache.get(body.optString("event_id"))
    if (cached != null) {
        return Response.json(JSONObject()
            .put("ok", true)
            .put("event_id", cached.eventId)
            .put("device_id", cached.deviceId)
            .put("origin", cached.origin ?: "")
            .put("status", "duplicate"))
    }
    val check = NotificationEventCore.check(input, null, now)
    if (!check.accepted) {
        return Response.json(JSONObject()
            .put("ok", true)
            .put("event_id", check.eventId)
            .put("device_id", check.deviceId)
            .put("origin", check.origin ?: "")
            .put("status", check.status))
    }
    // Dedup on the accepted event's key.
    if (!NotificationEventCore.acceptDedup(NotificationDedup.seen, input.dedupKey ?: "", now.toEpochMilli())) {
        return Response.json(JSONObject()
            .put("ok", true)
            .put("event_id", check.eventId)
            .put("device_id", check.deviceId)
            .put("origin", check.origin ?: "")
            .put("status", "duplicate"))
    }
    NotificationEventCoreCache.put(input.eventId, check)
    val privacy = privacyObj.optString("mode").takeIf { it.isNotEmpty() } ?: "off"
    mcp.auditEvent(r.client, "dashboard", "notification.event",
        JSONObject().put("event_id", check.eventId)
            .put("device_id", check.deviceId)
            .put("origin", check.origin ?: "")
            .put("mode", privacy)
            .put("policy", privacyObj.optString("policy"))
            .put("priority", input.priority)
            .put("status", check.status), null)
    return Response.json(JSONObject()
        .put("ok", true)
        .put("event_id", check.eventId)
        .put("device_id", check.deviceId)
        .put("origin", check.origin ?: "")
        .put("status", check.status))
}

/**
 * POST /api/smooth/ack — record an EventAck (protocol 5.9).
 * Duplicate ack_id returns the cached check and is never re-recorded. Audit ids/status
 * only — never event content.
 */
private fun Dashboard.recordAck(r: Request): Response {
    val body = r.json()
    val now = Instant.now()
    var malformedTime = false
    fun parseInstant(key: String): Instant? {
        if (!body.has(key) || body.isNull(key)) return null
        val raw = body.optString(key)
        if (raw.isBlank()) return null
        return try { Instant.parse(raw) } catch (e: Exception) { malformedTime = true; null }
    }
    val input = EventAckInput(
        ackId = body.optString("ack_id"),
        eventId = if (body.has("event_id") && !body.isNull("event_id")) body.optString("event_id") else null,
        refMessageId = if (body.has("ref_message_id") && !body.isNull("ref_message_id")) body.optString("ref_message_id") else null,
        status = body.optString("status"),
        receivedAt = parseInstant("received_at"),
        expiresAt = parseInstant("expires_at"),
        errorCode = if (body.has("error_code") && !body.isNull("error_code")) body.optString("error_code") else null,
        malformedTime = malformedTime
    )
    val check = EventAckCore.record(input, now)
    if (check.accepted) {
        mcp.auditEvent(r.client, "dashboard", "event.ack",
            JSONObject().put("ack_id", check.ackId)
                .put("event_id", check.eventId ?: "")
                .put("status", check.status), null)
    }
    return Response.json(JSONObject()
        .put("ok", true)
        .put("ack_id", check.ackId)
        .put("event_id", check.eventId ?: "")
        .put("status", check.status))
}

/** Stable prefixed UUIDv4 message/entity id, same shape as docs/PHONE-SERVER-PROTOCOL.md §4.1. */
private fun uuidV4(): String = java.util.UUID.randomUUID().toString()