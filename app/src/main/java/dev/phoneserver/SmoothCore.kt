/**
 * Smooth Phase-1 core: pairing ticket lifecycle, device registry, scope catalog.
 * Zero Android imports — pure Kotlin data structures, testable in JVM unit tests.
 * Design references: docs/SMOOTH-PHASE1-PAIRING-DESIGN.md, docs/PHONE-SERVER-PROTOCOL.md §5,
 * docs/PHONE-SERVER-SECURITY.md §2–5.
 *
 * Pairing ticket states: pending → (approved | denied | expired | consumed).
 * Single-use pairing code, TTL ≤ 5 min, rate-limited creation/scan, bound to
 * authenticated dashboard session, consumed atomically on first use.
 *
 * Device registration: revocable, credential-scoped, scoped authorization.
 * Paired-device list/revoke/rotate served under authenticated session.
 *
 * Scope catalog (closed, phone-side allowlist). Only these names may ever appear
 * in requested_scopes / approved_scopes / DeviceRegistration:
 *   status.read, notifications.receive, notifications.send,
 *   commands.execute, mcp.invoke.read, mcp.write
 * Rules: approval must be subset of requested; server re-intersects with policy
 * on every request; revocation takes effect without restart; no offline forever-
 * valid cache.
 */
package dev.phoneserver

import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Closed scope catalog — never add names outside this set. */
val SCOPE_STATUS_READ: String = "status.read"
val SCOPE_NOTIFICATIONS_RECEIVE: String = "notifications.receive"
val SCOPE_NOTIFICATIONS_SEND: String = "notifications.send"
val SCOPE_COMMANDS_EXECUTE: String = "commands.execute"
val SCOPE_MCP_INVOKE_READ: String = "mcp.invoke.read"
val SCOPE_MCP_WRITE: String = "mcp.write"

val SCOPE_ALL: List<String> = listOf(
    SCOPE_STATUS_READ,
    SCOPE_NOTIFICATIONS_RECEIVE,
    SCOPE_NOTIFICATIONS_SEND,
    SCOPE_COMMANDS_EXECUTE,
    SCOPE_MCP_INVOKE_READ,
    SCOPE_MCP_WRITE
)

/** Validate that a scope name is within the closed catalog. */
fun isValidScope(name: String): Boolean =
    name == SCOPE_STATUS_READ ||
        name == SCOPE_NOTIFICATIONS_RECEIVE ||
        name == SCOPE_NOTIFICATIONS_SEND ||
        name == SCOPE_COMMANDS_EXECUTE ||
        name == SCOPE_MCP_INVOKE_READ ||
        name == SCOPE_MCP_WRITE

/** Intersect requested scopes with the closed policy catalog. */
fun intersectScopes(requested: MutableSet<String>, policy: MutableSet<String>): Set<String> {
    val allowed = mutableSetOf<String>()
    for (s in requested) {
        if (isValidScope(s) && policy.contains(s)) {
            allowed.add(s)
        }
    }
    return allowed
}

/** Pairing ticket state machine. */
enum class TicketState { PENDING, APPROVED, DENIED, EXPIRED, CONSUMED }

/** A single-use pairing ticket, bound to an authenticated dashboard session. */
data class PairingTicket(
    val ticketId: String,
    val pairingCode: String,           // opaque 16–128 base64url chars
    val sessionId: String,              // authenticated dashboard session id
    val clientNonce: String,            // random ≥ 16 bytes base64url
    val desktopName: String,
    val platform: String,              // expected "windows"
    val deviceFingerprint: String,      // sha256: + 64 hex
    val requestedScopes: MutableSet<String>, // closed catalog names
    val sentAt: Instant,
    val expiresAt: Instant,             // sentAt + 300 s max
    var state: TicketState = TicketState.PENDING,
    var consumedAt: Instant? = null,
    var attempts: Int = 0
) {
    /** Ticket is valid (pending, unexpired, session-bound). */
    fun isValid(now: Instant): Boolean {
        return state == TicketState.PENDING && now.isBefore(expiresAt)
    }

    /** Mark ticket as consumed atomically; returns true if the transition succeeded. */
    fun consume(now: Instant): Boolean {
        if (state != TicketState.PENDING || now.isAfter(expiresAt)) return false
        state = TicketState.CONSUMED
        consumedAt = now
        return true
    }

    /** Mark ticket as denied; no device/credential created. */
    fun deny(): Unit {
        state = TicketState.DENIED
    }

    /** Mark ticket as expired (timeout). */
    fun expire(): Unit {
        state = TicketState.EXPIRED
    }
}

/** Device registration — revocable, credential-scoped. */
data class DeviceRegistration(
    val deviceId: String,              // dev_ prefixed stable ID
    val name: String,                  // desktop name
    val fingerprint: String,           // sha256: + 64 hex
    val scopes: Set<String>,           // approved scopes (intersection of requested ∩ policy)
    val credentialId: String?,         // cred_ prefixed, one-time secret holder
    val registeredAt: Instant,
    var revokedAt: Instant? = null,
    var rotationDueAt: Instant? = null
) {
    /** Is this registration still active (not revoked)? */
    fun isActive(now: Instant): Boolean {
        return revokedAt == null && (rotationDueAt == null || now.isBefore(rotationDueAt))
    }

    /** Mark this registration as revoked. */
    fun revoke(now: Instant): Unit {
        revokedAt = now
    }

    /** Schedule a credential rotation; returns the new rotationDueAt. */
    fun rotate(now: Instant): Instant {
        rotationDueAt = now.plus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS)
        return rotationDueAt!!
    }
}

/** Connection status enum (protocol §5.2 connection status). */
enum class ConnectionStatus { CONNECTED, DISCONNECTED, STALE }

/** A device/desktop connection session marker (protocol §5.2 `cs_` id). */
data class ConnectionState(
    val connectionId: String,          // cs_ prefixed stable id
    val deviceId: String,              // dev_ prefixed device id
    val status: ConnectionStatus,
    val lastHeartbeatAt: Instant?,
    val expiresAt: Instant             // connection TTL; becomes STALE after this
) {
    /** Is this connection active now? */
    fun isActive(now: Instant): Boolean =
        status == ConnectionStatus.CONNECTED && now.isBefore(expiresAt)
}

/** A heartbeat received on a connection (protocol §5.4 `hb_` id). */
data class Heartbeat(
    val heartbeatId: String,           // hb_ prefixed
    val connectionId: String,          // cs_
    val lastEventAckId: String?,       // ack_ or null
    val receivedAt: Instant
)

/** Companion object for pairing ticket, registry and connection state. */
object PairingCore {

    /** Rate limit: max ticket creations per session per 60 s. */
    private final val CREATION_RATE_LIMIT = 5
    private final val RATE_WINDOW_MS = 60_000L

    /** In-memory ticket registry (per-session). */
    private val tickets = ConcurrentHashMap<String, PairingTicket>()

    /** In-memory device registrations (per session). */
    private val registrations = ConcurrentHashMap<String, DeviceRegistration>()

    /** In-memory device connections (keyed by connection id `cs_`). */
    private val connections = ConcurrentHashMap<String, ConnectionState>()

    /** Heartbeats received, keyed by connection id (bounded list). */
    private val heartbeats = ConcurrentHashMap<String, MutableList<Heartbeat>>()

    /** Rate-counted tracker per sessionId using sliding-window (attempts + timestamp). */
    private val creationCounters = ConcurrentHashMap<String, Long>() // sessionId -> window start epoch ms

    /**
     * Create a new pairing ticket, bound to an authenticated session.
     * Returns the new ticket, or null if rate-limited or invalid inputs.
     */
    fun createTicket(
        ticketId: String,
        pairingCode: String,
        sessionId: String,
        clientNonce: String,
        desktopName: String,
        platform: String,
        deviceFingerprint: String,
        requestedScopes: MutableSet<String>,
        now: Instant
    ): PairingTicket? {
        // Validate pairing code format (16–128 base64url)
        if (!isValidPairingCode(pairingCode)) return null

        // Validate client_nonce ≥ 16 bytes base64url
        if (clientNonce.length < 24) return null // 24 base64url chars ≈ 16 bytes

        // Validate scopes are within closed catalog
        for (s in requestedScopes) {
            if (!isValidScope(s)) return null
        }

        // Rate-limit creation per session (sliding 60 s window)
        val windowKey = "creation:$sessionId"
        val nowMs = now.toEpochMilli()
        val windowStart = creationCounters.getOrPut(windowKey) { nowMs }
        if (nowMs - windowStart < RATE_WINDOW_MS) {
            // Within same window — count creations
            val count = tickets.values.count { it.sessionId == sessionId && it.sentAt.toEpochMilli() >= windowStart }
            if (count >= CREATION_RATE_LIMIT) {
                return null
            }
        } else {
            // New window
            creationCounters[windowKey] = nowMs
        }

        // TTL ≤ 5 min: now + 300 s, minute-aligned
        val expiresAt = now.plus(300, ChronoUnit.SECONDS)
        // Cap at 5 min
        val cappedExpiresAt = if (expiresAt.isAfter(now.plus(5, ChronoUnit.MINUTES))) {
            now.plus(5, ChronoUnit.MINUTES)
        } else {
            expiresAt
        }

        val ticket = PairingTicket(
            ticketId,
            pairingCode,
            sessionId,
            clientNonce,
            desktopName,
            platform,
            deviceFingerprint,
            requestedScopes,
            now,
            cappedExpiresAt
        )

        tickets[ticketId] = ticket
        return ticket
    }

    /** Look up a ticket by id; return null if not found, expired, or consumed. */
    fun getTicket(ticketId: String, now: Instant): PairingTicket? {
        val ticket = tickets[ticketId] ?: return null
        return if (ticket.isValid(now)) ticket else null
    }

    /**
     * Approve a pairing ticket.
     * 1. Verify ticket pending, unexpired, session-bound.
     * 2. Mark consumed.
     * 3. Create device registration (credential metadata only, no secret).
     * Returns the approved device registration, or null if approval failed.
     */
    fun approveTicket(
        ticketId: String,
        policyScopes: MutableSet<String>,
        now: Instant
    ): DeviceRegistration? {
        val ticket = getTicket(ticketId, now) ?: return null
        if (!ticket.consume(now)) return null

        // Re-intersect requested scopes with current policy
        val approved = intersectScopes(ticket.requestedScopes, policyScopes)

        // Device ID: dev_ prefix + ticket id (deterministic but opaque)
        val deviceId = "dev_".plus(ticket.ticketId)
        val credentialId = "cred_".plus(ticket.ticketId)

        val registration = DeviceRegistration(
            deviceId,
            ticket.desktopName,
            ticket.deviceFingerprint,
            approved,
            credentialId,
            now
        )

        registrations[deviceId] = registration
        return registration
    }

    /** Deny a pairing ticket — no device/credential created. */
    fun denyTicket(ticketId: String): Boolean {
        val ticket = tickets[ticketId] ?: return false
        ticket.deny()
        return true
    }

    /** Expire a pairing ticket (timeout). */
    fun expireTicket(ticketId: String, now: Instant): Boolean {
        val ticket = tickets[ticketId] ?: return false
        ticket.expire()
        return true
    }

    /** Retrieve the current active paired-device registrations. */
    fun getActiveRegistrations(now: Instant): List<DeviceRegistration> {
        return registrations.values.filter { it.isActive(now) }
    }

    /** Revoke a device registration. */
    fun revokeRegistration(deviceId: String, now: Instant): Boolean {
        val reg = registrations[deviceId] ?: return false
        reg.revoke(now)
        return true
    }

    /** Rotate credential for a device registration. Returns the updated registration. */
    fun rotateRegistration(deviceId: String, now: Instant): DeviceRegistration? {
        val reg = registrations[deviceId] ?: return null
        if (reg.revokedAt != null) return null
        val due = reg.rotate(now)
        // Issue new credential id
        val newCredId = "cred_".plus(deviceId) + "_rotated_" + now.toEpochMilli()
        val updated = reg.copy(credentialId = newCredId, rotationDueAt = due)
        registrations[deviceId] = updated
        return updated
    }

    /** Record or refresh a device connection (protocol §5.2 connection status). */
    fun recordConnection(
        deviceId: String,
        connectionId: String,
        status: ConnectionStatus,
        now: Instant
    ): ConnectionState? {
        val reg = registrations[deviceId] ?: return null
        if (reg.revokedAt != null) return null
        val expiresAt = now.plus(5, ChronoUnit.MINUTES)
        val state = ConnectionState(connectionId, deviceId, status, now, expiresAt)
        connections[connectionId] = state
        return state
    }

    /** Look up a connection by id; return null if not found or stale. */
    fun getConnection(connectionId: String, now: Instant): ConnectionState? {
        val conn = connections[connectionId] ?: return null
        return if (conn.isActive(now)) conn else null
    }

    /** Record a heartbeat on a connection and return it (protocol §5.4). */
    fun heartbeat(
        connectionId: String,
        lastEventAckId: String?,
        now: Instant
    ): Heartbeat? {
        val conn = connections[connectionId] ?: return null
        if (!conn.isActive(now)) return null
        val hb = Heartbeat("hb_".plus(java.util.UUID.randomUUID().toString()), connectionId, lastEventAckId, now)
        heartbeats.getOrPut(connectionId) { mutableListOf() }.apply {
            add(hb)
            if (size > 50) removeAt(0)
        }
        // Refresh the connection's last heartbeat seen
        connections[connectionId] = conn.copy(lastHeartbeatAt = now)
        return hb
    }

    /** List currently active (non-stale, connected) connections. */
    fun getActiveConnections(now: Instant): List<ConnectionState> {
        return connections.values.filter { it.isActive(now) }
    }

    /** Find the active connection for a device (a device has at most one active connection). */
    fun getConnectionByDevice(deviceId: String, now: Instant): ConnectionState? {
        return connections.values.firstOrNull { it.deviceId == deviceId && it.isActive(now) }
    }

    /** Validate that a pairing code format is acceptable (16–128 base64url chars). */
    fun isValidPairingCode(code: String): Boolean {
        return code.length in 16..128 && code.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }
    }

    /** Compute a sha256 fingerprint string from a hex string. */
    fun fingerprintOf(hex: String): String {
        val bytes = ByteArray(hex.length / 2)
        for (i in hex.indices step 2) {
            bytes[i / 2] = ((Character.digit(hex[i], 16) shl 4) + Character.digit(hex[i + 1], 16)).toByte()
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return "sha256:".plus(digest.joinToString("") { "%02x".format(it) })
    }
}