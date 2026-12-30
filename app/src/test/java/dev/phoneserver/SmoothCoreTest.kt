/**
 * JVM unit tests for SmoothCore.kt — pure Kotlin core logic, zero Android imports.
 * Tests cover: scope validation, ticket lifecycle, intersectScopes, rate
 * limiting, registration operations, revoke/rotate.
 */
package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class SmoothCoreTest {

    @Test fun scopeValidation() {
        assertTrue(isValidScope("status.read"))
        assertTrue(isValidScope("notifications.receive"))
        assertTrue(isValidScope("notifications.send"))
        assertTrue(isValidScope("commands.execute"))
        assertTrue(isValidScope("mcp.invoke.read"))
        assertTrue(isValidScope("mcp.write"))

        assertFalse(isValidScope(""))
        assertFalse(isValidScope("nonexistent"))
        assertFalse(isValidScope("admin"))
        assertFalse(isValidScope("superuser"))
    }

    @Test fun scopeIntersectionRespectsPolicy() {
        val requested = mutableSetOf("status.read", "notifications.send", "admin")
        val policy = mutableSetOf("status.read", "notifications.send")
        val allowed = intersectScopes(requested, policy)
        assertEquals(2, allowed.size)
        assertTrue(allowed.contains("status.read"))
        assertTrue(allowed.contains("notifications.send"))
        assertFalse(allowed.contains("admin"))

        val allowed2 = intersectScopes(mutableSetOf<String>(), policy)
        assertTrue(allowed2.isEmpty())
        val allowed3 = intersectScopes(mutableSetOf("status.read"), mutableSetOf<String>())
        assertTrue(allowed3.isEmpty())
    }

    @Test fun ticketLifecycle() {
        val now = Instant.now()
        val ticket = PairingTicket(
            "pr_test_001",
            "A".repeat(32),
            "session-user-1",
            "B".repeat(24),
            "Demo Desktop",
            "windows",
            "sha256:" + "0".repeat(64),
            mutableSetOf("status.read"),
            now,
            now.plusSeconds(300)
        )

        assertEquals(TicketState.PENDING, ticket.state)
        assertTrue(ticket.isValid(now))

        // Consume: atomic single-use
        assertTrue(ticket.consume(now))
        assertEquals(TicketState.CONSUMED, ticket.state)
        assertNotNull(ticket.consumedAt)
        assertFalse(ticket.consume(now)) // already consumed

        // deny/expire transitions
        ticket.expire()
        assertEquals(TicketState.EXPIRED, ticket.state)
        ticket.deny()
        assertEquals(TicketState.DENIED, ticket.state)
    }

    @Test fun pairingCodeValidation() {
        assertTrue(PairingCore.isValidPairingCode("A".repeat(16)))
        assertTrue(PairingCore.isValidPairingCode("A".repeat(128)))
        assertFalse(PairingCore.isValidPairingCode("short"))
        assertFalse(PairingCore.isValidPairingCode(""))
        assertFalse(PairingCore.isValidPairingCode("A".repeat(129)))
    }

    @Test fun deviceRegistrationLifecycle() {
        val now = Instant.now()
        val registration = DeviceRegistration(
            "dev_test_001",
            "Demo Desktop",
            "sha256:" + "0".repeat(64),
            setOf("status.read", "notifications.receive"),
            "cred_test_001",
            now
        )

        assertEquals("dev_test_001", registration.deviceId)
        assertEquals("Demo Desktop", registration.name)
        assertTrue(registration.isActive(now))

        registration.revoke(now)
        assertFalse(registration.isActive(now))

        // rotate
        val reg2 = DeviceRegistration(
            "dev_test_002", "D2", "sha256:" + "0".repeat(64), setOf(), null, now
        )
        val due = reg2.rotate(now)
        assertNotNull(due)
        assertTrue(due.isAfter(now))
    }

    @Test fun pairingCoreCreateAndGet() {
        val now = Instant.now()
        val tid = "pr_test_create_001"
        val pc = "B".repeat(32)
        val created = PairingCore.createTicket(
            tid, pc, "session-create", "C".repeat(24), "Demo Desktop", "windows",
            "sha256:" + "0".repeat(64),
            mutableSetOf("status.read"),
            now
        )
        assertNotNull(created)
        assertEquals(tid, created!!.ticketId)

        // Non-existent ticket lookup returns null
        assertNull(PairingCore.getTicket("pr_missing", now))

        // Rate limit: same session can create up to 5 within the window
        val tid2 = "pr_test_create_002"
        val created2 = PairingCore.createTicket(
            tid2, "D".repeat(32), "session-create", "C".repeat(24), "Demo Desktop", "windows",
            "sha256:" + "0".repeat(64),
            mutableSetOf("status.read"),
            now
        )
        assertNotNull(created2)

        // Invalid pairing code rejected
        val bad = PairingCore.createTicket(
            "pr_bad", "short", "session-badcode", "C".repeat(24), "D", "windows",
            "sha256:" + "0".repeat(64),
            mutableSetOf("status.read"), now
        )
        assertNull(bad)
    }

    @Test fun denyAndExpire() {
        val now = Instant.now()
        val tid = "pr_test_deny_001"
        val created = PairingCore.createTicket(
            tid, "B".repeat(32), "session-deny", "C".repeat(24), "Demo Desktop", "windows",
            "sha256:" + "0".repeat(64),
            mutableSetOf("status.read"),
            now
        )
        assertNotNull(created)
        assertTrue(PairingCore.denyTicket(tid))
        // After deny, getTicket returns null (not PENDING)
        assertNull(PairingCore.getTicket(tid, now))

        val tid2 = "pr_test_expire_001"
        val created2 = PairingCore.createTicket(
            tid2, "D".repeat(32), "session-create", "C".repeat(24), "Demo Desktop", "windows",
            "sha256:" + "0".repeat(64),
            mutableSetOf("status.read"),
            now
        )
        assertNotNull(created2)
        assertTrue(PairingCore.expireTicket(tid2, now))
        assertNull(PairingCore.getTicket(tid2, now))
    }

    @Test fun approveCreatesRegistration() {
        val now = Instant.now()
        val tid = "pr_test_approve_001"
        val created = PairingCore.createTicket(
            tid, "B".repeat(32), "session-deny", "C".repeat(24), "Demo Desktop", "windows",
            "sha256:" + "0".repeat(64),
            mutableSetOf("status.read", "notifications.send"), // second not in policy
            now
        )
        assertNotNull(created)

        val policy = mutableSetOf("status.read", "notifications.receive", "commands.execute")
        val reg = PairingCore.approveTicket(tid, policy, now)
        assertNotNull(reg)
        assertEquals("dev_" + tid, reg!!.deviceId)
        assertEquals("cred_" + tid, reg.credentialId)
        // Approval subset: only status.read survived policy intersection
        assertEquals(setOf("status.read"), reg.scopes)
        assertTrue(reg.isActive(now))

        // Ticket consumed
        assertNull(PairingCore.getTicket(tid, now))

        // Revoke registration
        assertTrue(PairingCore.revokeRegistration(reg.deviceId, now))
        assertFalse(reg.isActive(now))

        // Rotate on a revoked registration fails
        assertNull(PairingCore.rotateRegistration(reg.deviceId, now))
    }

    /** Create an approved registration through the real ticket path (unique session per call). */
    private fun registerForConnection(hint: String, now: Instant): DeviceRegistration {
        val tid = "pr_$hint"
        val ticket = PairingCore.createTicket(
            tid, "C".repeat(32), "session-$hint", "N".repeat(24),
            "Demo Desktop", "windows", "sha256:" + "0".repeat(64),
            mutableSetOf(SCOPE_STATUS_READ), now
        )
        assertNotNull(ticket)
        val reg = PairingCore.approveTicket(tid, mutableSetOf(SCOPE_STATUS_READ), now)
        assertNotNull(reg)
        return reg!!
    }

    @Test fun connectionRecordAndGet() {
        val now = Instant.now()
        val reg = registerForConnection("conn_001", now)
        val created = PairingCore.recordConnection(
            reg.deviceId, "cs_test_conn_001", ConnectionStatus.CONNECTED, now
        )
        assertNotNull(created)
        assertEquals("cs_test_conn_001", created!!.connectionId)
        assertEquals(reg.deviceId, created.deviceId)
        assertEquals(ConnectionStatus.CONNECTED, created.status)
        assertEquals(now, created.lastHeartbeatAt)
        assertTrue(created.isActive(now))

        // Get by device id
        val found = PairingCore.getConnectionByDevice(reg.deviceId, now)
        assertNotNull(found)
        assertEquals("cs_test_conn_001", found!!.connectionId)

        // Get by connection id
        val byId = PairingCore.getConnection("cs_test_conn_001", now)
        assertNotNull(byId)
        assertEquals(reg.deviceId, byId!!.deviceId)

        // Unknown connection returns null
        assertNull(PairingCore.getConnection("cs_missing", now))
        assertNull(PairingCore.getConnectionByDevice("dev_missing", now))
    }

    @Test fun connectionStaleAfterExpiry() {
        val now = Instant.now()
        val reg = registerForConnection("stale_001", now)
        val created = PairingCore.recordConnection(
            reg.deviceId, "cs_test_stale_001", ConnectionStatus.CONNECTED, now
        )
        assertNotNull(created)
        // 5 minutes later -> stale
        val later = now.plus(5, ChronoUnit.MINUTES).plusSeconds(1)
        assertNull(PairingCore.getConnectionByDevice(reg.deviceId, later))
        assertNull(PairingCore.getConnection("cs_test_stale_001", later))
    }

    @Test fun heartbeatUpdatesConnection() {
        val now = Instant.now()
        val reg = registerForConnection("hb_001", now)
        PairingCore.recordConnection(reg.deviceId, "cs_test_hb_001", ConnectionStatus.CONNECTED, now)

        val hb1 = PairingCore.heartbeat("cs_test_hb_001", null, now.plusSeconds(10))
        assertNotNull(hb1)
        assertEquals("cs_test_hb_001", hb1!!.connectionId)
        assertEquals(now.plusSeconds(10), hb1.receivedAt)
        assertTrue(hb1.heartbeatId.startsWith("hb_"))

        // Connection's lastHeartbeatAt refreshed
        val conn = PairingCore.getConnection("cs_test_hb_001", now.plusSeconds(10))
        assertNotNull(conn)
        assertEquals(now.plusSeconds(10), conn!!.lastHeartbeatAt)

        // Heartbeat on missing connection returns null
        assertNull(PairingCore.heartbeat("cs_missing", null, now))
    }

    @Test fun getActiveConnectionsFilters() {
        val now = Instant.now()
        val regActive = registerForConnection("active_001", now)
        val regDisc = registerForConnection("disc_001", now)
        val regStale = registerForConnection("stale_002", now)
        PairingCore.recordConnection(regActive.deviceId, "cs_active_001", ConnectionStatus.CONNECTED, now)
        PairingCore.recordConnection(regDisc.deviceId, "cs_disconnected_001", ConnectionStatus.DISCONNECTED, now)
        // Stale connection: expired
        PairingCore.recordConnection(regStale.deviceId, "cs_stale_001", ConnectionStatus.CONNECTED, now.minusSeconds(400))

        val active = PairingCore.getActiveConnections(now)
        assertTrue(active.any { it.deviceId == regActive.deviceId })
        assertFalse(active.any { it.deviceId == regDisc.deviceId })
        assertFalse(active.any { it.deviceId == regStale.deviceId })
    }
}
