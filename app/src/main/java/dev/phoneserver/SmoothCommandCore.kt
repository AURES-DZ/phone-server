/**
 * Pure phone-side DesktopCommand validation (protocol §5.10).
 * Zero Android imports — pure Kotlin data structures and validation, JVM tested
 * in SmoothCommandCoreTest.kt.
 *
 * Action table (closed): status.get (status.read, no params),
 * notification.dismiss (notifications.receive, param local_note_id),
 * notification.clear (notifications.receive, no params),
 * media.transport (commands.execute, param action ∈ play_pause|next|previous,
 * confirmation required),
 * taskbar.restore (commands.execute, no params, confirmation required).
 * Rules: unknown action → unknown_action; wrong/missing required_scope →
 * invalid_required_scope; device must hold the action's scope → scope_missing;
 * param schema violation → invalid_params; missing/invalid confirmation for
 * confirmed actions → missing_confirmation / invalid_confirmation; expired
 * (expires_at in the past) → expired; missing ids → invalid_input.
 */
package dev.phoneserver

import org.json.JSONObject
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap

/** A DesktopCommand as received (unvalidated). */
data class DesktopCommandInput(
    val commandId: String,
    val deviceId: String,
    val action: String,
    val requiredScope: String,
    val params: JSONObject?,
    val origin: String,
    val confirmation: JSONObject?,
    val expiresAt: Instant?
)

/** Why a DesktopCommand was rejected. */
enum class CommandRejection(val status: String) {
    INVALID_INPUT("invalid_input"),
    UNKNOWN_ACTION("unknown_action"),
    INVALID_REQUIRED_SCOPE("invalid_required_scope"),
    EXPIRED("expired"),
    SCOPE_MISSING("scope_missing"),
    INVALID_PARAMS("invalid_params"),
    MISSING_CONFIRMATION("missing_confirmation"),
    INVALID_CONFIRMATION("invalid_confirmation");

    override fun toString(): String = status
}

/** Validation outcome for a DesktopCommand. */
data class CommandCheck(
    val commandId: String,
    val deviceId: String,
    val action: String?,
    val rejection: CommandRejection?,
    val reason: String?
) {
    /** Human-readable status for API responses: "ok" or the rejection status. */
    val status: String get() = rejection?.status ?: "ok"
}

/** Closed action table (protocol §5.10). */
object DesktopCommandCore {
    data class ActionSpec(
        val action: String,
        val requiredScope: String,
        val paramNames: Set<String>,
        val requiresConfirmation: Boolean
    )

    private val ACTIONS: Map<String, ActionSpec> = mapOf(
        "status.get" to ActionSpec("status.get", SCOPE_STATUS_READ, setOf(), false),
        "notification.dismiss" to ActionSpec("notification.dismiss", SCOPE_NOTIFICATIONS_RECEIVE, setOf("local_note_id"), false),
        "notification.clear" to ActionSpec("notification.clear", SCOPE_NOTIFICATIONS_RECEIVE, setOf(), false),
        "media.transport" to ActionSpec("media.transport", SCOPE_COMMANDS_EXECUTE, setOf("action"), true),
        "taskbar.restore" to ActionSpec("taskbar.restore", SCOPE_COMMANDS_EXECUTE, setOf(), true)
    )

    /** Look up the closed action table entry; null for unknown actions. */
    fun actionSpec(action: String): ActionSpec? = ACTIONS[action]

    /** Validate a DesktopCommand against the action table and the device scope set. */
    fun check(input: DesktopCommandInput, deviceScopes: Set<String>, now: Instant): CommandCheck {
        if (input.commandId.isBlank() || input.deviceId.isBlank()) {
            return CommandCheck(input.commandId, input.deviceId, null,
                CommandRejection.INVALID_INPUT, "command_id/device_id required")
        }
        val spec = actionSpec(input.action)
            ?: return CommandCheck(input.commandId, input.deviceId, null,
                CommandRejection.UNKNOWN_ACTION, "unknown action")
        if (input.requiredScope != spec.requiredScope) {
            return CommandCheck(input.commandId, input.deviceId, null,
                CommandRejection.INVALID_REQUIRED_SCOPE, "required_scope mismatch")
        }
        val expiresAt = input.expiresAt ?: now.plus(5, ChronoUnit.MINUTES)
        if (now.isAfter(expiresAt)) {
            return CommandCheck(input.commandId, input.deviceId, null,
                CommandRejection.EXPIRED, "command expired")
        }
        if (!deviceScopes.contains(spec.requiredScope)) {
            return CommandCheck(input.commandId, input.deviceId, null,
                CommandRejection.SCOPE_MISSING, "device lacks required scope")
        }
        // Params: exactly the action's param names (no unknown keys, none missing).
        val params = input.params ?: JSONObject()
        if (params.length() != spec.paramNames.size) {
            return CommandCheck(input.commandId, input.deviceId, null,
                CommandRejection.INVALID_PARAMS, "params schema violation")
        }
        for (name in spec.paramNames) {
            if (!params.has(name)) {
                return CommandCheck(input.commandId, input.deviceId, null,
                    CommandRejection.INVALID_PARAMS, "missing param $name")
            }
        }
        // Action-specific param values.
        if (input.action == "notification.dismiss") {
            val noteId = params.optString("local_note_id")
            if (noteId.isEmpty() || noteId.length > 128) {
                return CommandCheck(input.commandId, input.deviceId, null,
                    CommandRejection.INVALID_PARAMS, "invalid local_note_id")
            }
        }
        if (input.action == "media.transport") {
            val transport = params.optString("action")
            if (transport != "play_pause" && transport != "next" && transport != "previous") {
                return CommandCheck(input.commandId, input.deviceId, null,
                    CommandRejection.INVALID_PARAMS, "invalid media transport action")
            }
        }
        // Confirmation required for media.transport and taskbar.restore.
        if (spec.requiresConfirmation) {
            val c = input.confirmation
            if (c == null) {
                return CommandCheck(input.commandId, input.deviceId, null,
                    CommandRejection.MISSING_CONFIRMATION, "confirmation required")
            }
            if (!c.has("confirmed_by") || c.optString("confirmed_by").isBlank()
                || !c.has("channel") || (c.optString("channel") != "dashboard" && c.optString("channel") != "mcp")) {
                return CommandCheck(input.commandId, input.deviceId, null,
                    CommandRejection.INVALID_CONFIRMATION, "invalid confirmation")
            }
        }
        return CommandCheck(input.commandId, input.deviceId, input.action, null, null)
    }
}

/** Issued-command cache: duplicate command_id returns the cached check (idempotent). */
object CommandCore {
    private val cache = ConcurrentHashMap<String, CommandCheck>()

    /**
     * Validate (or fetch the cached result for) a DesktopCommand.
     * deviceScopes are the paired device's approved scopes.
     */
    fun check(input: DesktopCommandInput, deviceScopes: Set<String>, now: Instant): CommandCheck {
        if (input.commandId.isNotBlank() && cache.containsKey(input.commandId)) {
            return cache[input.commandId]!!
        }
        val result = DesktopCommandCore.check(input, deviceScopes, now)
        if (input.commandId.isNotBlank()) {
            cache[input.commandId] = result
        }
        return result
    }

    /** Device a previously issued command was targeted at, or null if unknown (e.g. after restart). */
    fun issuedDeviceId(commandId: String): String? = cache[commandId]?.deviceId
}

/** A CommandResult as reported by the desktop (unvalidated, protocol 5.11). */
data class CommandResultInput(
    val resultId: String,
    val commandId: String,
    val deviceId: String,
    val status: String,
    val result: JSONObject?,
    val resultPresent: Boolean,
    val error: JSONObject?,
    val durationMs: Long?,
    val completedAt: Instant?,
    val expiresAt: Instant?,
    val malformedTime: Boolean = false
)

/** Why a CommandResult was rejected. */
enum class CommandResultRejection(val status: String) {
    INVALID_INPUT("invalid_input"),
    INVALID_STATUS("invalid_status"),
    MISSING_ERROR("missing_error"),
    INVALID_ERROR("invalid_error"),
    INVALID_RESULT("invalid_result"),
    EXPIRED("expired");

    override fun toString(): String = status
}

/** Validation outcome for a CommandResult. */
data class CommandResultCheck(
    val resultId: String,
    val commandId: String,
    val deviceId: String,
    val resultStatus: String?,
    val rejection: CommandResultRejection?,
    val reason: String?
) {
    /** Human-readable status: the result status when accepted, else the rejection status. */
    val status: String get() = rejection?.status ?: resultStatus ?: "invalid_input"

    /** True when the result was accepted for recording. */
    val accepted: Boolean get() = rejection == null
}

/** Closed CommandResult validation (protocol 5.11). */
object DesktopCommandResultCore {
    /** Closed result-status enum. */
    val RESULT_STATUSES: Set<String> = setOf("ok", "denied", "failed", "expired", "unsupported")

    /** Maximum serialized result-object size in bytes (bounded result, protocol 5.11). */
    const val MAX_RESULT_BYTES: Int = 8192

    /**
     * Validate a CommandResult. issuedCommandDeviceId, when known, must match the
     * reporting device; unknown issued commands are tolerated (phone restart) but a
     * known mismatch is rejected. Expired results (now past expires_at) are rejected.
     */
    fun check(input: CommandResultInput, issuedCommandDeviceId: String?, now: Instant): CommandResultCheck {
        fun reject(id: String, rejection: CommandResultRejection, reason: String) =
            CommandResultCheck(id, input.commandId, input.deviceId, null, rejection, reason)

        if (input.resultId.isBlank() || input.commandId.isBlank() || input.deviceId.isBlank()) {
            return reject(input.resultId, CommandResultRejection.INVALID_INPUT, "result_id/command_id/device_id required")
        }
        if (input.malformedTime) {
            return reject(input.resultId, CommandResultRejection.INVALID_INPUT, "malformed timestamp")
        }
        if (issuedCommandDeviceId != null && issuedCommandDeviceId != input.deviceId) {
            return reject(input.resultId, CommandResultRejection.INVALID_INPUT, "command/device mismatch")
        }
        if (input.status !in RESULT_STATUSES) {
            return reject(input.resultId, CommandResultRejection.INVALID_STATUS, "unknown result status")
        }
        val durationMs = input.durationMs
        if (durationMs != null && durationMs < 0) {
            return reject(input.resultId, CommandResultRejection.INVALID_INPUT, "duration_ms must be >= 0")
        }
        val completedAt = input.completedAt
        val expiresAt = input.expiresAt
        if (completedAt != null && expiresAt != null && expiresAt.isAfter(completedAt.plus(600, ChronoUnit.SECONDS))) {
            return reject(input.resultId, CommandResultRejection.INVALID_INPUT, "expires_at beyond completed_at + 600s")
        }
        if (expiresAt != null && now.isAfter(expiresAt)) {
            return reject(input.resultId, CommandResultRejection.EXPIRED, "result expired")
        }
        if (input.status != "ok") {
            if (input.resultPresent) {
                return reject(input.resultId, CommandResultRejection.INVALID_RESULT, "result must be null when status is not ok")
            }
            val error = input.error
                ?: return reject(input.resultId, CommandResultRejection.MISSING_ERROR, "error required when status is not ok")
            val code = error.optString("code")
            val message = error.optString("message")
            if (code.isBlank() || code.length > 64 || message.isBlank() || message.length > 256) {
                return reject(input.resultId, CommandResultRejection.INVALID_ERROR, "error code/message invalid")
            }
        } else {
            if (input.error != null) {
                return reject(input.resultId, CommandResultRejection.INVALID_ERROR, "error must be null when status is ok")
            }
            if (input.resultPresent) {
                val result = input.result
                    ?: return reject(input.resultId, CommandResultRejection.INVALID_RESULT, "result must be an object or null")
                if (result.toString().length > MAX_RESULT_BYTES) {
                    return reject(input.resultId, CommandResultRejection.INVALID_RESULT, "result object too large")
                }
            }
        }
        return CommandResultCheck(input.resultId, input.commandId, input.deviceId, input.status, null, null)
    }
}

/** Recorded-result cache: duplicate result_id returns the cached check, never re-recorded. */
object CommandResultCore {
    private val cache = ConcurrentHashMap<String, CommandResultCheck>()

    /** Validate (or fetch the cached check for) a CommandResult; accepted results are cached by result_id. */
    fun record(input: CommandResultInput, issuedCommandDeviceId: String?, now: Instant): CommandResultCheck {
        if (input.resultId.isNotBlank() && cache.containsKey(input.resultId)) {
            return cache[input.resultId]!!
        }
        val result = DesktopCommandResultCore.check(input, issuedCommandDeviceId, now)
        if (result.accepted && input.resultId.isNotBlank()) {
            cache[input.resultId] = result
        }
        return result
    }
}
