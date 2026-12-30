/**
 * JVM unit tests for CommandResult validation in SmoothCommandCore.kt (protocol 5.11).
 * Zero Android imports; org.json only.
 */
package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class SmoothCommandResultCoreTest {

    private val base: Instant = Instant.parse("2026-12-26T14:02:01Z")

    private fun input(
        resultId: String,
        commandId: String = "cmd_test_001",
        deviceId: String = "dev_test_001",
        status: String = "ok",
        result: JSONObject? = null,
        resultPresent: Boolean = false,
        error: JSONObject? = null,
        durationMs: Long? = null,
        completedAt: Instant? = null,
        expiresAt: Instant? = null,
        malformedTime: Boolean = false
    ): CommandResultInput {
        return CommandResultInput(
            resultId, commandId, deviceId, status, result, resultPresent,
            error, durationMs, completedAt, expiresAt, malformedTime
        )
    }

    private fun error(code: String, message: String): JSONObject =
        JSONObject().put("code", code).put("message", message)

    @Test fun okAccepted() {
        val completed = base.minusSeconds(1)
        val cmd = input(
            "res_ok_1", status = "ok",
            result = JSONObject().put("dismissed", true), resultPresent = true,
            durationMs = 4, completedAt = completed,
            expiresAt = completed.plus(600, ChronoUnit.SECONDS)
        )
        val check = DesktopCommandResultCore.check(cmd, "dev_test_001", base)
        assertTrue(check.accepted)
        assertEquals("ok", check.status)
    }

    @Test fun deniedWithErrorAccepted() {
        val cmd = input("res_denied_1", status = "denied", error = error("scope_denied", "confirmation required"))
        val check = DesktopCommandResultCore.check(cmd, null, base)
        assertTrue(check.accepted)
        assertEquals("denied", check.status)
    }

    @Test fun deniedMissingError() {
        val cmd = input("res_denied_noerr", status = "denied")
        val check = DesktopCommandResultCore.check(cmd, null, base)
        assertEquals(CommandResultRejection.MISSING_ERROR, check.rejection)
    }

    @Test fun deniedWithResultRejected() {
        val cmd = input(
            "res_denied_result", status = "denied",
            result = JSONObject().put("dismissed", true), resultPresent = true,
            error = error("scope_denied", "confirmation required")
        )
        val check = DesktopCommandResultCore.check(cmd, null, base)
        assertEquals(CommandResultRejection.INVALID_RESULT, check.rejection)
    }

    @Test fun okWithErrorRejected() {
        val cmd = input("res_ok_error", status = "ok", error = error("x", "y"))
        val check = DesktopCommandResultCore.check(cmd, null, base)
        assertEquals(CommandResultRejection.INVALID_ERROR, check.rejection)
    }

    @Test fun invalidStatus() {
        val cmd = input("res_bad_status", status = "bogus")
        val check = DesktopCommandResultCore.check(cmd, null, base)
        assertEquals(CommandResultRejection.INVALID_STATUS, check.rejection)
    }

    @Test fun negativeDuration() {
        val cmd = input("res_neg_dur", durationMs = -1)
        val check = DesktopCommandResultCore.check(cmd, null, base)
        assertEquals(CommandResultRejection.INVALID_INPUT, check.rejection)
    }

    @Test fun expiresBeyondWindow() {
        val cmd = input(
            "res_exp600", completedAt = base,
            expiresAt = base.plus(601, ChronoUnit.SECONDS)
        )
        val check = DesktopCommandResultCore.check(cmd, null, base)
        assertEquals(CommandResultRejection.INVALID_INPUT, check.rejection)
    }

    @Test fun expiredResult() {
        val cmd = input(
            "res_expired_1", completedAt = base.minusSeconds(2),
            expiresAt = base.minusSeconds(1)
        )
        val check = DesktopCommandResultCore.check(cmd, null, base)
        assertEquals(CommandResultRejection.EXPIRED, check.rejection)
    }

    @Test fun commandDeviceMismatch() {
        val cmd = input("res_mismatch_1")
        val check = DesktopCommandResultCore.check(cmd, "dev_other", base)
        assertEquals(CommandResultRejection.INVALID_INPUT, check.rejection)
    }

    @Test fun malformedTime() {
        val cmd = input("res_malformed_1", malformedTime = true)
        val check = DesktopCommandResultCore.check(cmd, null, base)
        assertEquals(CommandResultRejection.INVALID_INPUT, check.rejection)
    }

    @Test fun oversizedResult() {
        val cmd = input(
            "res_big_result", status = "ok",
            result = JSONObject().put("blob", "x".repeat(9000)), resultPresent = true
        )
        val check = DesktopCommandResultCore.check(cmd, null, base)
        assertEquals(CommandResultRejection.INVALID_RESULT, check.rejection)
    }

    @Test fun blankIds() {
        val cmd = input("", status = "ok")
        val check = DesktopCommandResultCore.check(cmd, null, base)
        assertEquals(CommandResultRejection.INVALID_INPUT, check.rejection)
    }

    @Test fun recordIdempotent() {
        val first = CommandResultCore.record(input("res_dup_1", status = "ok"), null, base)
        assertTrue(first.accepted)
        assertEquals("ok", first.status)
        // Same result_id, different (invalid) payload: cached check returned.
        val second = CommandResultCore.record(input("res_dup_1", status = "bogus"), null, base)
        assertEquals(first, second)
    }
}
