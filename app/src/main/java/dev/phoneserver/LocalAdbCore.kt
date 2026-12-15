package dev.phoneserver

/**
 * Pure decision core for built-in local ADB (docs/ROADMAP.md, "Built-in local ADB — direct
 * grant once, then automatic"): the pairing/connection state machine, wire-port discovery
 * record parsing, keypair metadata storage, exec-transport routing and shell quoting. No
 * Android imports, no crypto, no sockets — the Android shell owns SPAKE2 pairing, keypair
 * generation, the adbd TLS socket and NsdManager discovery, and acts on the abstract
 * [Effect]s and transports decided here. Unit-tested in `LocalAdbCoreTest`.
 *
 * Rules, in order:
 *
 * - Pairing is a one-time, device-local ceremony (the item): generate the keypair once,
 *   open the wireless-debugging pairing service, the user enters the code and approves the
 *   trust dialog, then auto-connect. Nothing connects from [State.UNPAIRED]: an unknown or
 *   absent trust state fails closed to unpaired, never to a guessed connection.
 * - Connect failures back off deterministically: [backoffMs] doubles from
 *   [BACKOFF_BASE_MS] to the [BACKOFF_CAP_MS] ceiling and stays there (bounded, never
 *   unbounded, never zero). Retries are scheduled, not spun; an explicit connect request
 *   overrides a pending retry.
 * - Discovery: the shell reports `_adb-tls-connect._tcp` service records (instance
 *   name/port/TXT attributes as strings); [parseCandidates] keeps only plausibly-adbd
 *   records, de-duplicates them and orders them deterministically (name, then port). The
 *   shell connects to 127.0.0.1 on the candidate port — the host is never taken from mDNS.
 * - Exec routing ([route]) mirrors `PhoneControl.privilegedRun` (root first, else
 *   Shizuku) with the paired local-ADB tier inserted between them: both local ADB and
 *   Shizuku execute as the shell uid, and the roadmap's privilege ladder puts paired local
 *   ADB above Shizuku ("device-owner > paired local ADB > Shizuku shell > …"), so once
 *   ADB is connected it is preferred and Shizuku is the fallback behind the same backend.
 *   A device owner is NOT an exec transport for these operations (no arbitrary shell), so
 *   it never selects one; with only a panel fallback left the route is [Transport.PLAIN_PANEL],
 *   otherwise [Transport.NONE].
 * - Quoting mirrors the existing `quote()` in `PhoneControl`/`ShizukuBridge` exactly:
 *   single-quote wrapping, an embedded single quote becomes `'\''`, and everything else
 *   (`$`, backticks, `"`, `;`, whitespace including newlines) stays literal inside the
 *   quotes, where the shell treats it as inert data.
 *
 * Honest limits carried by this core: shell uid is not root (the [Operation] set is exactly
 * the shell-capable commands the item lists); age alone never expires a pairing (trust
 * loss surfaces as a connect failure the shell reports, then re-pairing); first pairing is
 * always on-device.
 */
object LocalAdbCore {

    // --- stable reason codes: callers map these to their own strings, never re-derive them ---

    const val REASON_OK = "ok"
    const val REASON_PAIRING_STARTED = "pairing-started"
    const val REASON_PAIRED = "paired"
    const val REASON_PAIRING_FAILED = "pairing-failed"
    const val REASON_PAIRING_CANCELLED = "pairing-cancelled"
    const val REASON_NOT_PAIRED = "not-paired"
    const val REASON_CONNECT_REQUESTED = "connect-requested"
    const val REASON_CONNECTED = "connected"
    const val REASON_ALREADY_CONNECTED = "already-connected"
    const val REASON_CONNECT_FAILED = "connect-failed"
    const val REASON_DISCONNECTED = "disconnected"
    const val REASON_RETRY_DUE = "retry-due"
    const val REASON_REVOKED = "revoked"
    const val REASON_INVALID_TRANSITION = "invalid-transition"

    const val REASON_ROOT_AVAILABLE = "root-available"
    const val REASON_LOCAL_ADB_CONNECTED = "local-adb-connected"
    const val REASON_SHIZUKU_READY = "shizuku-ready"
    const val REASON_PANEL_FALLBACK = "panel-fallback"
    const val REASON_NO_SHELL_TRANSPORT = "no-shell-transport"
    const val REASON_DEVICE_OWNER_NOT_SHELL = "device-owner-not-shell"
    const val REASON_UNKNOWN_OPERATION = "unknown-operation"

    // --- discovery + backoff constants ------------------------------------------------------

    /** mDNS service type adbd advertises for wireless connections once pairing exists. */
    const val CONNECT_SERVICE_TYPE = "_adb-tls-connect._tcp"

    /** mDNS service type adbd advertises while waiting for a pairing code. Shell-side only. */
    const val PAIRING_SERVICE_TYPE = "_adb-tls-pairing._tcp"

    /** On-device discovery is answered on loopback; mDNS hosts are never trusted as targets. */
    const val LOOPBACK_HOST = "127.0.0.1"

    /** First reconnect delay after a connect failure. */
    const val BACKOFF_BASE_MS = 2_000L

    /** Reconnect delays never exceed this, however many failures stack up. */
    const val BACKOFF_CAP_MS = 60_000L

    /** Longest device name kept in the metadata record. */
    const val MAX_DEVICE_NAME_LENGTH = 128

    // --- pairing/connection state machine ---------------------------------------------------

    /** Pairing/connection state. [UNKNOWN]-style input parses to [UNPAIRED] (fail closed). */
    enum class State(val wireName: String) {
        /** No completed pairing: no key is trusted, nothing may connect. */
        UNPAIRED("unpaired"),
        /** Pairing service open; waiting for the user to enter the code and approve. */
        PAIRING_CODE_WAITING("pairing-code-waiting"),
        /** Trust established and a key stored, but no live connection right now. */
        PAIRED_DISCONNECTED("paired-disconnected"),
        /** A connect attempt is in flight (the shell drives it via events). */
        CONNECTING("connecting"),
        /** Shell exec over local ADB is live. */
        CONNECTED("connected"),
        /** Last connect failed or dropped; a retry is scheduled after the backoff delay. */
        CONNECT_FAILED_BACKOFF("connect-failed-backoff"),
    }

    /**
     * Tolerant state parser, like the other core parsers: case, surrounding spaces and
     * `_`/`-` separators are ignored. Null, blank and unknown values are [State.UNPAIRED]:
     * an unrecognised trust state must never be read as permission to connect.
     */
    fun parseState(raw: String?): State =
        when (raw?.trim()?.lowercase()?.replace('_', '-')?.replace(' ', '-')) {
            "pairing-code-waiting", "pairing", "waiting-for-code", "pairing-waiting" -> State.PAIRING_CODE_WAITING
            "paired-disconnected", "paired", "disconnected" -> State.PAIRED_DISCONNECTED
            "connecting" -> State.CONNECTING
            "connected", "online" -> State.CONNECTED
            "connect-failed-backoff", "backoff", "connect-failed", "failed" -> State.CONNECT_FAILED_BACKOFF
            else -> State.UNPAIRED
        }

    /** Events the shell feeds into [decide]; unrecognised events are never guessed. */
    enum class Event(val wireName: String) {
        START_PAIRING("start-pairing"),
        PAIRING_APPROVED("pairing-approved"),
        PAIRING_FAILED("pairing-failed"),
        PAIRING_CANCELLED("pairing-cancelled"),
        CONNECT_REQUESTED("connect-requested"),
        CONNECT_SUCCEEDED("connect-succeeded"),
        CONNECT_FAILED("connect-failed"),
        DISCONNECTED("disconnected"),
        RETRY_DUE("retry-due"),
        REVOKE("revoke"),
    }

    /** Tolerant event parser (same normalisation as [parseState]); unknown returns null. */
    fun parseEvent(raw: String?): Event? =
        when (raw?.trim()?.lowercase()?.replace('_', '-')?.replace(' ', '-')) {
            "start-pairing", "pair", "start" -> Event.START_PAIRING
            "pairing-approved", "approved", "pairing-succeeded", "paired" -> Event.PAIRING_APPROVED
            "pairing-failed", "pairing-failure" -> Event.PAIRING_FAILED
            "pairing-cancelled", "pairing-canceled", "cancelled", "canceled" -> Event.PAIRING_CANCELLED
            "connect-requested", "connect", "request-connect" -> Event.CONNECT_REQUESTED
            "connect-succeeded", "connected", "connect-ok" -> Event.CONNECT_SUCCEEDED
            "connect-failed", "connect-failure", "connection-failed" -> Event.CONNECT_FAILED
            "disconnected", "disconnect", "dropped", "lost" -> Event.DISCONNECTED
            "retry-due", "retry", "timer-fired" -> Event.RETRY_DUE
            "revoke", "forget", "unpair" -> Event.REVOKE
            else -> null
        }

    /**
     * Abstract side effects for the shell, in the order it must perform them. [Connect] is
     * emitted exactly on transitions into [State.CONNECTING]. [GenerateKeypair] means
     * "ensure a keypair exists" (generate only when absent), so re-emitting it is safe.
     * [DeleteKeypair] is the forget/revoke cleanup of app-private key storage.
     */
    sealed class Effect {
        object GenerateKeypair : Effect()
        object OpenPairing : Effect()
        object Connect : Effect()
        object DeleteKeypair : Effect()
        object None : Effect()

        /** Wait [delayMs] (from [backoffMs]), then feed [Event.RETRY_DUE] back in. */
        data class ScheduleRetry(val delayMs: Long) : Effect()
    }

    /** One state-machine step: the new state, the effects to perform, and why. */
    data class Transition(val state: State, val effects: List<Effect>, val reason: String)

    /**
     * Reconnect delay for the [attempt]-th consecutive failure (1-based): 2s, 4s, 8s, 16s,
     * 32s, then the 60s cap forever. Attempts below 1 count as the first failure. Pure,
     * bounded and monotonic non-decreasing, so a failure loop can neither spin nor grow
     * without limit.
     */
    fun backoffMs(attempt: Int): Long {
        var delay = BACKOFF_BASE_MS
        var steps = attempt.coerceAtLeast(1) - 1
        while (steps > 0 && delay < BACKOFF_CAP_MS) {
            delay = minOf(delay * 2, BACKOFF_CAP_MS)
            steps--
        }
        return delay
    }

    /**
     * The one decision entry point. [consecutiveFailures] is the caller's count of
     * consecutive connect failures recorded BEFORE this event (0 for a first attempt, reset
     * by the caller on success); a failure therefore schedules [backoffMs] of
     * `consecutiveFailures + 1`. Every (state, event) pair is defined: anything not listed
     * stays in place with [Effect.None] and [REASON_INVALID_TRANSITION], never a silent
     * success. [Event.REVOKE] is global: from any paired/connecting state it returns to
     * [State.UNPAIRED] and deletes the stored key.
     */
    fun decide(state: State, event: Event, consecutiveFailures: Int = 0): Transition {
        fun stay(reason: String): Transition = Transition(state, listOf(Effect.None), reason)
        fun retry(reason: String): Transition = Transition(
            State.CONNECT_FAILED_BACKOFF,
            listOf(Effect.ScheduleRetry(backoffMs(consecutiveFailures + 1))),
            reason,
        )

        if (event == Event.REVOKE) {
            return if (state == State.UNPAIRED) stay(REASON_NOT_PAIRED)
            else Transition(State.UNPAIRED, listOf(Effect.DeleteKeypair), REASON_REVOKED)
        }

        return when (state) {
            State.UNPAIRED -> when (event) {
                Event.START_PAIRING -> Transition(
                    State.PAIRING_CODE_WAITING,
                    listOf(Effect.GenerateKeypair, Effect.OpenPairing),
                    REASON_PAIRING_STARTED,
                )
                Event.CONNECT_REQUESTED -> stay(REASON_NOT_PAIRED)
                else -> stay(REASON_INVALID_TRANSITION)
            }
            State.PAIRING_CODE_WAITING -> when (event) {
                // Trust approved: connect straight away (the item's "then automatic").
                Event.PAIRING_APPROVED -> Transition(
                    State.CONNECTING, listOf(Effect.Connect), REASON_PAIRED,
                )
                Event.PAIRING_FAILED -> Transition(
                    State.UNPAIRED, listOf(Effect.None), REASON_PAIRING_FAILED,
                )
                Event.PAIRING_CANCELLED -> Transition(
                    State.UNPAIRED, listOf(Effect.None), REASON_PAIRING_CANCELLED,
                )
                else -> stay(REASON_INVALID_TRANSITION)
            }
            State.PAIRED_DISCONNECTED -> when (event) {
                Event.CONNECT_REQUESTED -> Transition(
                    State.CONNECTING, listOf(Effect.Connect), REASON_CONNECT_REQUESTED,
                )
                // Re-pairing keeps the existing key, so no GenerateKeypair effect.
                Event.START_PAIRING -> Transition(
                    State.PAIRING_CODE_WAITING, listOf(Effect.OpenPairing), REASON_PAIRING_STARTED,
                )
                else -> stay(REASON_INVALID_TRANSITION)
            }
            State.CONNECTING -> when (event) {
                Event.CONNECT_SUCCEEDED -> Transition(
                    State.CONNECTED, listOf(Effect.None), REASON_CONNECTED,
                )
                Event.CONNECT_FAILED -> retry(REASON_CONNECT_FAILED)
                Event.DISCONNECTED -> retry(REASON_DISCONNECTED)
                else -> stay(REASON_INVALID_TRANSITION)
            }
            State.CONNECTED -> when (event) {
                Event.CONNECT_SUCCEEDED, Event.CONNECT_REQUESTED -> stay(REASON_ALREADY_CONNECTED)
                Event.DISCONNECTED -> retry(REASON_DISCONNECTED)
                else -> stay(REASON_INVALID_TRANSITION)
            }
            State.CONNECT_FAILED_BACKOFF -> when (event) {
                Event.RETRY_DUE -> Transition(
                    State.CONNECTING, listOf(Effect.Connect), REASON_RETRY_DUE,
                )
                // An explicit request (on demand / service start) overrides the timer;
                // the shell cancels any pending retry when it acts on this.
                Event.CONNECT_REQUESTED -> Transition(
                    State.CONNECTING, listOf(Effect.Connect), REASON_CONNECT_REQUESTED,
                )
                Event.START_PAIRING -> Transition(
                    State.PAIRING_CODE_WAITING, listOf(Effect.OpenPairing), REASON_PAIRING_STARTED,
                )
                else -> stay(REASON_INVALID_TRANSITION)
            }
        }
    }

    // --- keypair metadata (storage record; no crypto lives here) ----------------------------

    /**
     * The stored record beside the keypair itself. [fingerprintHex] is carried as opaque
     * lowercase hex (the shell computes it when generating the key); [pairedAtMs] 0 means
     * "never paired". Timestamps are epoch millis from the caller's clock.
     */
    data class KeypairMetadata(
        val createdAtMs: Long,
        val fingerprintHex: String?,
        val pairedAtMs: Long,
        val deviceName: String,
    ) {
        val paired: Boolean get() = pairedAtMs > 0
    }

    private fun sanitizeDeviceName(value: String): String =
        value.trim().filter { it.code >= 0x20 && it.code != 0x7F }.take(MAX_DEVICE_NAME_LENGTH)

    /**
     * Canonical fingerprint form: formatting (case, colons, hyphens, spaces) removed, then
     * must be exactly 64 lowercase hex chars. Null for anything malformed — never a
     * partially-kept fingerprint.
     */
    fun normalizedFingerprint(raw: String?): String? {
        val stripped = raw?.trim()?.lowercase()
            ?.replace(":", "")?.replace("-", "")?.replace(" ", "") ?: return null
        return if (stripped.length == 64 && stripped.all { it in '0'..'9' || it in 'a'..'f' }) stripped else null
    }

    fun isValidFingerprint(raw: String?): Boolean = normalizedFingerprint(raw) != null

    /**
     * Serialises [metadata] as `key=value` lines (the house plain-text storage style, cf.
     * `EmergencyCore`): negative timestamps clamp to 0, an invalid fingerprint writes as
     * absent, and the device name is sanitised to a single line.
     */
    fun formatMetadata(metadata: KeypairMetadata): String = listOf(
        "createdAt=${metadata.createdAtMs.coerceAtLeast(0)}",
        "fingerprint=${normalizedFingerprint(metadata.fingerprintHex).orEmpty()}",
        "pairedAt=${metadata.pairedAtMs.coerceAtLeast(0)}",
        "deviceName=${sanitizeDeviceName(metadata.deviceName)}",
    ).joinToString("\n")

    /**
     * Tolerant inverse of [formatMetadata]: unknown keys are ignored, the first occurrence
     * of a key wins, keys are case-insensitive, and the device name keeps any `=` after the
     * first one. Returns null only when no usable `createdAt` (>= 0) is present — a record
     * the shell must treat as absent. A malformed fingerprint degrades to absent, a
     * malformed `pairedAt` to 0 (never paired), rather than losing the whole record.
     */
    fun parseMetadata(raw: String?): KeypairMetadata? {
        if (raw.isNullOrBlank()) return null
        val fields = LinkedHashMap<String, String>()
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            val eq = trimmed.indexOf('=')
            if (eq <= 0) continue
            val key = trimmed.substring(0, eq).trim().lowercase()
            if (key !in fields) fields[key] = trimmed.substring(eq + 1).trim()
        }
        val createdAt = fields["createdat"]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val pairedAt = fields["pairedat"]?.toLongOrNull()?.coerceAtLeast(0) ?: 0L
        return KeypairMetadata(
            createdAtMs = createdAt,
            fingerprintHex = normalizedFingerprint(fields["fingerprint"]),
            pairedAtMs = pairedAt,
            deviceName = sanitizeDeviceName(fields["devicename"].orEmpty()),
        )
    }

    /**
     * Whether the pairing ceremony still needs doing: no record, or a key that was never
     * paired. Age is deliberately NOT an input — the item defines no expiry, and trust
     * loss (e.g. revoking USB-debugging authorizations) surfaces as a connect failure the
     * shell reports, after which re-pairing starts from [State.UNPAIRED].
     */
    fun needsPairing(metadata: KeypairMetadata?): Boolean = metadata == null || !metadata.paired

    /** Boot state from the stored record: paired keys rest at [State.PAIRED_DISCONNECTED]. */
    fun startState(metadata: KeypairMetadata?): State =
        if (metadata != null && metadata.paired) State.PAIRED_DISCONNECTED else State.UNPAIRED

    // --- mDNS discovery records -------------------------------------------------------------

    /** One discovered service as the shell read it: name, port and TXT attributes (strings). */
    data class DiscoveredService(
        val name: String,
        val port: Int,
        val attributes: Map<String, String> = emptyMap(),
    )

    /**
     * A connectable wireless-debugging endpoint. The host is always [LOOPBACK_HOST] (the
     * shell connects on-device); [target] is the ready `host:port` string. mDNS supplies
     * only the port — and the instance name, kept for logging/dedup.
     */
    data class Candidate(val name: String, val port: Int) {
        val target: String get() = "${LocalAdbCore.LOOPBACK_HOST}:$port"
    }

    /**
     * Whether [raw] plausibly names an adbd connect service: either the full form ending
     * in [CONNECT_SERVICE_TYPE] with a non-empty instance before it (an optional trailing
     * dot is allowed), or the bare instance label `NsdServiceInfo.getServiceName()`
     * returns, which Android names `adb-…`. The bare type alone, the pairing type, other
     * dotted names, whitespace/control characters and over-long names are rejected.
     * TXT attributes play no part in this check.
     */
    fun isValidConnectServiceName(raw: String?): Boolean {
        val clean = raw?.trim()?.trimEnd('.').orEmpty()
        if (clean.isEmpty() || clean.length > 255) return false
        if (clean.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) return false
        val lower = clean.lowercase()
        return when {
            lower.endsWith(CONNECT_SERVICE_TYPE) ->
                clean.dropLast(CONNECT_SERVICE_TYPE.length).trimEnd('.').isNotEmpty()
            '.' in clean -> false
            else -> lower.startsWith("adb-") && clean.length > 4
        }
    }

    /** Validates one record into a [Candidate], or null when name or port is unusable. */
    fun candidateFor(name: String?, port: Int): Candidate? {
        if (port !in 1..65535 || !isValidConnectServiceName(name)) return null
        return Candidate(name = name!!.trim().trimEnd('.'), port = port)
    }

    /**
     * All connectable candidates from [services]: invalid records dropped tolerantly
     * (null/empty input is an empty list, never an exception), exact (name, port) pairs
     * de-duplicated, then ordered by name ascending, port ascending — a total order, so
     * every caller tries the same sequence. Attributes are ignored: adbd needs none of
     * them to connect, and unknown keys must not break discovery.
     */
    fun parseCandidates(services: List<DiscoveredService>?): List<Candidate> {
        if (services.isNullOrEmpty()) return emptyList()
        return services.mapNotNull { candidateFor(it.name, it.port) }
            .distinct()
            .sortedWith(compareBy<Candidate> { it.name }.thenBy { it.port })
    }

    /**
     * Whether [raw] plausibly names an adbd pairing service: the pairing analogue of
     * [isValidConnectServiceName] (appended for wave 14; the connect rules above are
     * unchanged). Either the full form ending in [PAIRING_SERVICE_TYPE] with a non-empty
     * instance before it (an optional trailing dot is allowed), or the bare instance
     * label `NsdServiceInfo.getServiceName()` returns, which Android names `adb-…`.
     * The bare type alone, the connect type, other dotted names, whitespace/control
     * characters and over-long names are rejected. TXT attributes play no part.
     */
    fun isValidPairingServiceName(raw: String?): Boolean {
        val clean = raw?.trim()?.trimEnd('.').orEmpty()
        if (clean.isEmpty() || clean.length > 255) return false
        if (clean.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) return false
        val lower = clean.lowercase()
        return when {
            lower.endsWith(PAIRING_SERVICE_TYPE) ->
                clean.dropLast(PAIRING_SERVICE_TYPE.length).trimEnd('.').isNotEmpty()
            '.' in clean -> false
            else -> lower.startsWith("adb-") && clean.length > 4
        }
    }

    /** Validates one pairing record into a loopback [Candidate], or null when unusable. */
    fun pairingCandidateFor(name: String?, port: Int): Candidate? {
        if (port !in 1..65535 || !isValidPairingServiceName(name)) return null
        return Candidate(name = name!!.trim().trimEnd('.'), port = port)
    }

    /**
     * All pairing candidates from [services]: the pairing analogue of [parseCandidates]
     * with the same validation (port range, name rules above), exact (name, port)
     * de-duplication, and name-then-port ordering. Null/empty input is an empty list.
     * Hosts stay loopback-only via [Candidate.target]; attributes are ignored.
     */
    fun parsePairingCandidates(services: List<DiscoveredService>?): List<Candidate> {
        if (services.isNullOrEmpty()) return emptyList()
        return services.mapNotNull { pairingCandidateFor(it.name, it.port) }
            .distinct()
            .sortedWith(compareBy<Candidate> { it.name }.thenBy { it.port })
    }

    // --- exec routing -----------------------------------------------------------------------

    /**
     * How a shell command may execute. Declaration order is the precedence [route] applies:
     * root, then the paired local-ADB shell, then Shizuku; [PLAIN_PANEL] (open a settings
     * panel instead of executing) and [NONE] are the honest fallbacks, never dressed up as
     * execution.
     */
    enum class Transport(val wireName: String) {
        ROOT("root"),
        LOCAL_ADB("local-adb"),
        SHIZUKU("shizuku"),
        PLAIN_PANEL("plain-panel"),
        NONE("none"),
    }

    /** Tolerant transport parser; unknown values fail closed to [Transport.NONE]. */
    fun parseTransport(raw: String?): Transport =
        when (raw?.trim()?.lowercase()?.replace('_', '-')) {
            "root", "su" -> Transport.ROOT
            "local-adb", "localadb", "adb" -> Transport.LOCAL_ADB
            "shizuku" -> Transport.SHIZUKU
            "plain-panel", "panel", "plain" -> Transport.PLAIN_PANEL
            else -> Transport.NONE
        }

    /**
     * The shell-capable operations this core routes (exactly the item's list, plus the
     * generic shell behind `PhoneControl.shell`/`ShizukuBridge.exec`). [panelFallback] is
     * true only where a manual settings-panel equivalent genuinely exists (app info for
     * force-stop/start, the connectivity panels for `svc`); granting permissions, appops,
     * `input` and arbitrary `settings put` have no panel equivalent.
     */
    enum class Operation(val wireName: String, val panelFallback: Boolean) {
        PM_GRANT_WRITE_SECURE_SETTINGS("pm-grant-write-secure-settings", panelFallback = false),
        APPOPS_SET("appops-set", panelFallback = false),
        FORCE_STOP("force-stop", panelFallback = true),
        APP_START("app-start", panelFallback = true),
        SVC_TOGGLE("svc-toggle", panelFallback = true),
        INPUT("input", panelFallback = false),
        SETTINGS_PUT("settings-put", panelFallback = false),
        SHELL("shell", panelFallback = false),
    }

    /** Tolerant operation parser (same normalisation); unknown operations return null. */
    fun parseOperation(raw: String?): Operation? =
        when (raw?.trim()?.lowercase()?.replace('_', '-')?.replace(' ', '-')) {
            "pm-grant-write-secure-settings", "grant-write-secure-settings", "pm-grant", "write-secure-settings" ->
                Operation.PM_GRANT_WRITE_SECURE_SETTINGS
            "appops-set", "appops", "app-ops" -> Operation.APPOPS_SET
            "force-stop", "forcestop", "am-force-stop" -> Operation.FORCE_STOP
            "app-start", "start-app", "launch-app", "open-app" -> Operation.APP_START
            "svc", "svc-toggle", "service-toggle" -> Operation.SVC_TOGGLE
            "input", "input-command" -> Operation.INPUT
            "settings", "settings-put", "settings-write" -> Operation.SETTINGS_PUT
            "shell", "adb-shell", "shell-exec", "exec" -> Operation.SHELL
            else -> null
        }

    /**
     * Live tier signals, read by the Android shell. [localAdbConnected] means a paired
     * local-ADB connection is live right now (not merely paired). [deviceOwner] is carried
     * because callers report it, but see [route]: it selects no exec transport.
     */
    data class TierInputs(
        val rootAvailable: Boolean = false,
        val shizukuReady: Boolean = false,
        val localAdbConnected: Boolean = false,
        val deviceOwner: Boolean = false,
    )

    /** The routing result. [executable] is true exactly for the three shell transports. */
    data class ExecDecision(val transport: Transport, val operation: Operation?, val reason: String) {
        val executable: Boolean
            get() = transport == Transport.ROOT || transport == Transport.LOCAL_ADB || transport == Transport.SHIZUKU
    }

    /**
     * Chooses the transport for [operation] under [inputs], strongest first: root (as in
     * `PhoneControl.privilegedRun`), then connected local ADB (shell uid, built in — the
     * roadmap ladder ranks paired local ADB above Shizuku), then Shizuku (same shell uid
     * behind the same backend). With no shell tier, an operation with a genuine panel
     * equivalent routes to [Transport.PLAIN_PANEL]; anything else is [Transport.NONE] —
     * [REASON_DEVICE_OWNER_NOT_SHELL] when device owner is the only tier present, because
     * device ownership grants APIs (lock, silent install), never a shell.
     */
    fun route(inputs: TierInputs, operation: Operation): ExecDecision {
        val (transport, reason) = when {
            inputs.rootAvailable -> Transport.ROOT to REASON_ROOT_AVAILABLE
            inputs.localAdbConnected -> Transport.LOCAL_ADB to REASON_LOCAL_ADB_CONNECTED
            inputs.shizukuReady -> Transport.SHIZUKU to REASON_SHIZUKU_READY
            operation.panelFallback -> Transport.PLAIN_PANEL to REASON_PANEL_FALLBACK
            inputs.deviceOwner -> Transport.NONE to REASON_DEVICE_OWNER_NOT_SHELL
            else -> Transport.NONE to REASON_NO_SHELL_TRANSPORT
        }
        return ExecDecision(transport, operation, reason)
    }

    /** Raw-string entry point: an unparseable operation is a [REASON_UNKNOWN_OPERATION] deny. */
    fun routeRaw(inputs: TierInputs, rawOperation: String?): ExecDecision {
        val operation = parseOperation(rawOperation)
            ?: return ExecDecision(Transport.NONE, null, REASON_UNKNOWN_OPERATION)
        return route(inputs, operation)
    }

    /** The chosen transport alone, for callers that already hold a typed [Operation]. */
    fun chooseTransport(inputs: TierInputs, operation: Operation): Transport =
        route(inputs, operation).transport

    /**
     * Whether [transport] may execute [operation] at all. All [Operation]s are shell-uid
     * capable by construction (that is the item's list), so the three shell transports run
     * every one of them — local ADB and Shizuku identically, root as a superset for any
     * future root-only operation. [Transport.PLAIN_PANEL] and [Transport.NONE] execute
     * nothing: a panel is guidance for a human tap, not execution.
     */
    fun canExecute(transport: Transport, operation: Operation): Boolean = when (transport) {
        Transport.ROOT, Transport.LOCAL_ADB, Transport.SHIZUKU -> true
        Transport.PLAIN_PANEL, Transport.NONE -> false
    }

    /** Every operation [transport] may execute; empty for the non-shell transports. */
    fun supportedOperations(transport: Transport): Set<Operation> =
        Operation.entries.filter { canExecute(transport, it) }.toSet()

    // --- shell quoting (mirrors PhoneControl.quote / ShizukuBridge.quote) -------------------

    /**
     * Wraps [value] as one POSIX single-quoted shell argument: an embedded `'` becomes
     * `'\''`, and everything else — `$`, backticks, `"`, `\`, `;`, `|`, glob characters
     * and even newlines — stays literal and inert inside the quotes, exactly as the
     * existing `quote()` helpers behave. Callers still validate the value itself (package
     * names via `PhoneControlCore.validPackage`) before quoting it into a command.
     */
    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** [shellQuote] applied to every part, joined for one command line. */
    fun shellJoin(parts: Iterable<String>): String = parts.joinToString(" ") { shellQuote(it) }
}
