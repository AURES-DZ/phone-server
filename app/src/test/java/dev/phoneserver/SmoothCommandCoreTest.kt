/**
 * JVM unit tests for SmoothCommandCore.kt — pure DesktopCommand validation (protocol §5.10).
 * Zero Android imports; org.json only.
 */
package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class SmoothCommandCoreTest {

    private val now = Instant.now()

    private fun input(
        commandId: String,
        action: String,
        requiredScope: String,
        params: JSONObject?,
        confirmation: JSONObject? = null,
        expiresAt: Instant? = null
    ): DesktopCommandInput {
        return DesktopCommandInput(commandId, "dev_test_001", action, requiredScope, params, "phone_dashboard", confirmation, expiresAt)
    }

    @Test fun statusGetOk() {
        val cmd = input("cmd_1", "status.get", SCOPE_STATUS_READ, JSONObject())
        val check = DesktopCommandCore.check(cmd, setOf(SCOPE_STATUS_READ), now)
        assertNull(check.rejection)
        assertEquals("ok", check.status)
        assertEquals("status.get", check.action)
    }

    @Test fun unknownAction() {
        val cmd = input("cmd_2", "bogus.action", SCOPE_STATUS_READ, JSONObject())
        val check = DesktopCommandCore.check(cmd, setOf(SCOPE_STATUS_READ), now)
        assertEquals(CommandRejection.UNKNOWN_ACTION, check.rejection)
        assertEquals("unknown_action", check.status)
    }

    @Test fun invalidRequiredScope() {
        val cmd = input("cmd_3", "status.get", SCOPE_COMMANDS_EXECUTE, JSONObject())
        val check = DesktopCommandCore.check(cmd, setOf(SCOPE_STATUS_READ), now)
        assertEquals(CommandRejection.INVALID_REQUIRED_SCOPE, check.rejection)
    }

    @Test fun scopeMissing() {
        val cmd = input("cmd_4", "status.get", SCOPE_STATUS_READ, JSONObject())
        val check = DesktopCommandCore.check(cmd, setOf(), now)
        assertEquals(CommandRejection.SCOPE_MISSING, check.rejection)
    }

    @Test fun invalidParams_missingParam() {
        val cmd = input("cmd_5", "notification.dismiss", SCOPE_NOTIFICATIONS_RECEIVE, JSONObject())
        val check = DesktopCommandCore.check(cmd, setOf(SCOPE_NOTIFICATIONS_RECEIVE), now)
        assertEquals(CommandRejection.INVALID_PARAMS, check.rejection)
    }

    @Test fun invalidParams_badTransport() {
        val params = JSONObject().put("action", "bogus_transport")
        val cmd = input("cmd_6", "media.transport", SCOPE_COMMANDS_EXECUTE, params)
        val check = DesktopCommandCore.check(cmd, setOf(SCOPE_COMMANDS_EXECUTE), now)
        assertEquals(CommandRejection.INVALID_PARAMS, check.rejection)
    }

    @Test fun missingConfirmation() {
        val params = JSONObject().put("action", "next")
        val cmd = input("cmd_7", "media.transport", SCOPE_COMMANDS_EXECUTE, params)
        val check = DesktopCommandCore.check(cmd, setOf(SCOPE_COMMANDS_EXECUTE), now)
        assertEquals(CommandRejection.MISSING_CONFIRMATION, check.rejection)
    }

    @Test fun invalidConfirmation() {
        val params = JSONObject().put("action", "next")
        val confirmation = JSONObject().put("confirmed_by", "owner").put("channel", "carrier_pigeon")
        val cmd = input("cmd_8", "media.transport", SCOPE_COMMANDS_EXECUTE, params, confirmation)
        val check = DesktopCommandCore.check(cmd, setOf(SCOPE_COMMANDS_EXECUTE), now)
        assertEquals(CommandRejection.INVALID_CONFIRMATION, check.rejection)
    }

    @Test fun expired() {
        val cmd = input("cmd_9", "status.get", SCOPE_STATUS_READ, JSONObject(), null, now.minusSeconds(10))
        val check = DesktopCommandCore.check(cmd, setOf(SCOPE_STATUS_READ), now)
        assertEquals(CommandRejection.EXPIRED, check.rejection)
    }

    @Test fun invalidInput_missingIds() {
        val cmd = input("", "status.get", SCOPE_STATUS_READ, JSONObject())
        val check = DesktopCommandCore.check(cmd, setOf(SCOPE_STATUS_READ), now)
        assertEquals(CommandRejection.INVALID_INPUT, check.rejection)
    }

    @Test fun commandCoreIdempotent() {
        val cmd = input("cmd_dup", "status.get", SCOPE_STATUS_READ, JSONObject())
        val first = CommandCore.check(cmd, setOf(SCOPE_STATUS_READ), now)
        assertEquals("ok", first.status)
        // Same command_id, different (invalid) payload: cached result returned.
        val second = CommandCore.check(input("cmd_dup", "bogus", SCOPE_STATUS_READ, JSONObject()), setOf(SCOPE_STATUS_READ), now)
        assertEquals(first, second)
    }
}
