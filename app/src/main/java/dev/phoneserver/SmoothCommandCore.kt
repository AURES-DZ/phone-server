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
}
