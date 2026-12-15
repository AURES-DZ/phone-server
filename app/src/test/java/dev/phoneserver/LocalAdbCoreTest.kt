package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAdbCoreTest {

    private val fingerprint = "0123456789abcdef".repeat(4)

    // ===== parsers =========================================================================

    @Test fun parseStateIsTolerantAndFailsClosedToUnpaired() {
        assertEquals(LocalAdbCore.State.UNPAIRED, LocalAdbCore.parseState("unpaired"))
        assertEquals(LocalAdbCore.State.PAIRING_CODE_WAITING, LocalAdbCore.parseState(" PAIRING "))
        assertEquals(LocalAdbCore.State.PAIRING_CODE_WAITING, LocalAdbCore.parseState("pairing_code_waiting"))
        assertEquals(LocalAdbCore.State.PAIRED_DISCONNECTED, LocalAdbCore.parseState("paired"))
        assertEquals(LocalAdbCore.State.PAIRED_DISCONNECTED, LocalAdbCore.parseState("disconnected"))
        assertEquals(LocalAdbCore.State.CONNECTING, LocalAdbCore.parseState("Connecting"))
        assertEquals(LocalAdbCore.State.CONNECTED, LocalAdbCore.parseState("connected"))
        assertEquals(LocalAdbCore.State.CONNECTED, LocalAdbCore.parseState("online"))
        assertEquals(LocalAdbCore.State.CONNECT_FAILED_BACKOFF, LocalAdbCore.parseState("connect-failed-backoff"))
        assertEquals(LocalAdbCore.State.CONNECT_FAILED_BACKOFF, LocalAdbCore.parseState("BACKOFF"))
        // Unknown trust states never read as permission to connect.
        assertEquals(LocalAdbCore.State.UNPAIRED, LocalAdbCore.parseState(null))
        assertEquals(LocalAdbCore.State.UNPAIRED, LocalAdbCore.parseState(""))
        assertEquals(LocalAdbCore.State.UNPAIRED, LocalAdbCore.parseState("bogus"))
        for (s in LocalAdbCore.State.entries) {
            assertEquals(s, LocalAdbCore.parseState(s.wireName))
        }
    }

    @Test fun parseEventIsTolerantAndRejectsUnknown() {
        assertEquals(LocalAdbCore.Event.START_PAIRING, LocalAdbCore.parseEvent("start_pairing"))
        assertEquals(LocalAdbCore.Event.START_PAIRING, LocalAdbCore.parseEvent(" START "))
        assertEquals(LocalAdbCore.Event.PAIRING_APPROVED, LocalAdbCore.parseEvent("pairing-approved"))
        assertEquals(LocalAdbCore.Event.PAIRING_FAILED, LocalAdbCore.parseEvent("pairing-failed"))
        assertEquals(LocalAdbCore.Event.PAIRING_CANCELLED, LocalAdbCore.parseEvent("pairing-cancelled"))
        assertEquals(LocalAdbCore.Event.CONNECT_REQUESTED, LocalAdbCore.parseEvent("connect"))
        assertEquals(LocalAdbCore.Event.CONNECT_SUCCEEDED, LocalAdbCore.parseEvent("connect_succeeded"))
        assertEquals(LocalAdbCore.Event.CONNECT_FAILED, LocalAdbCore.parseEvent("connect-failed"))
        assertEquals(LocalAdbCore.Event.DISCONNECTED, LocalAdbCore.parseEvent("dropped"))
        assertEquals(LocalAdbCore.Event.RETRY_DUE, LocalAdbCore.parseEvent("retry-due"))
        assertEquals(LocalAdbCore.Event.REVOKE, LocalAdbCore.parseEvent("forget"))
        // Ambiguous bare words are not guessed across the pairing/connect boundary.
        assertNull(LocalAdbCore.parseEvent(null))
        assertNull(LocalAdbCore.parseEvent(""))
        assertNull(LocalAdbCore.parseEvent("failed"))
        assertNull(LocalAdbCore.parseEvent("explode"))
        for (e in LocalAdbCore.Event.entries) {
            assertEquals(e, LocalAdbCore.parseEvent(e.wireName))
        }
    }

    @Test fun parseTransportAndOperationAreTolerantWithSafeDefaults() {
        assertEquals(LocalAdbCore.Transport.ROOT, LocalAdbCore.parseTransport("root"))
        assertEquals(LocalAdbCore.Transport.LOCAL_ADB, LocalAdbCore.parseTransport("local_adb"))
        assertEquals(LocalAdbCore.Transport.LOCAL_ADB, LocalAdbCore.parseTransport("adb"))
        assertEquals(LocalAdbCore.Transport.SHIZUKU, LocalAdbCore.parseTransport("Shizuku"))
        assertEquals(LocalAdbCore.Transport.PLAIN_PANEL, LocalAdbCore.parseTransport("panel"))
        assertEquals(LocalAdbCore.Transport.NONE, LocalAdbCore.parseTransport(null))
        assertEquals(LocalAdbCore.Transport.NONE, LocalAdbCore.parseTransport("bogus"))
        for (t in LocalAdbCore.Transport.entries) {
            assertEquals(t, LocalAdbCore.parseTransport(t.wireName))
        }

        assertEquals(LocalAdbCore.Operation.PM_GRANT_WRITE_SECURE_SETTINGS, LocalAdbCore.parseOperation("pm grant"))
        assertEquals(LocalAdbCore.Operation.APPOPS_SET, LocalAdbCore.parseOperation("appops"))
        assertEquals(LocalAdbCore.Operation.FORCE_STOP, LocalAdbCore.parseOperation("FORCE STOP"))
        assertEquals(LocalAdbCore.Operation.APP_START, LocalAdbCore.parseOperation("open-app"))
        assertEquals(LocalAdbCore.Operation.SVC_TOGGLE, LocalAdbCore.parseOperation("svc"))
        assertEquals(LocalAdbCore.Operation.INPUT, LocalAdbCore.parseOperation("input"))
        assertEquals(LocalAdbCore.Operation.SETTINGS_PUT, LocalAdbCore.parseOperation("settings"))
        assertEquals(LocalAdbCore.Operation.SHELL, LocalAdbCore.parseOperation("adb-shell"))
        assertNull(LocalAdbCore.parseOperation(null))
        assertNull(LocalAdbCore.parseOperation("rm -rf"))
        for (o in LocalAdbCore.Operation.entries) {
            assertEquals(o, LocalAdbCore.parseOperation(o.wireName))
        }
    }

    // ===== state machine ===================================================================

    @Test fun pairingFlowGeneratesKeyOpensPairingThenAutoConnects() {
        val start = LocalAdbCore.decide(LocalAdbCore.State.UNPAIRED, LocalAdbCore.Event.START_PAIRING)
        assertEquals(LocalAdbCore.State.PAIRING_CODE_WAITING, start.state)
        assertEquals(
            listOf(LocalAdbCore.Effect.GenerateKeypair, LocalAdbCore.Effect.OpenPairing),
            start.effects,
        )
        assertEquals(LocalAdbCore.REASON_PAIRING_STARTED, start.reason)

        val approved = LocalAdbCore.decide(start.state, LocalAdbCore.Event.PAIRING_APPROVED)
        assertEquals(LocalAdbCore.State.CONNECTING, approved.state)
        assertEquals(listOf(LocalAdbCore.Effect.Connect), approved.effects)
        assertEquals(LocalAdbCore.REASON_PAIRED, approved.reason)

        val connected = LocalAdbCore.decide(approved.state, LocalAdbCore.Event.CONNECT_SUCCEEDED)
        assertEquals(LocalAdbCore.State.CONNECTED, connected.state)
        assertEquals(listOf(LocalAdbCore.Effect.None), connected.effects)
        assertEquals(LocalAdbCore.REASON_CONNECTED, connected.reason)
    }

    @Test fun pairingFailureAndCancelReturnToUnpaired() {
        val failed = LocalAdbCore.decide(LocalAdbCore.State.PAIRING_CODE_WAITING, LocalAdbCore.Event.PAIRING_FAILED)
        assertEquals(LocalAdbCore.State.UNPAIRED, failed.state)
        assertEquals(listOf(LocalAdbCore.Effect.None), failed.effects)
        assertEquals(LocalAdbCore.REASON_PAIRING_FAILED, failed.reason)

        val cancelled = LocalAdbCore.decide(LocalAdbCore.State.PAIRING_CODE_WAITING, LocalAdbCore.Event.PAIRING_CANCELLED)
        assertEquals(LocalAdbCore.State.UNPAIRED, cancelled.state)
        assertEquals(LocalAdbCore.REASON_PAIRING_CANCELLED, cancelled.reason)
    }

    @Test fun nothingConnectsFromUnpairedAndRePairKeepsTheKey() {
        val refused = LocalAdbCore.decide(LocalAdbCore.State.UNPAIRED, LocalAdbCore.Event.CONNECT_REQUESTED)
        assertEquals(LocalAdbCore.State.UNPAIRED, refused.state)
        assertEquals(listOf(LocalAdbCore.Effect.None), refused.effects)
        assertEquals(LocalAdbCore.REASON_NOT_PAIRED, refused.reason)

        val connect = LocalAdbCore.decide(LocalAdbCore.State.PAIRED_DISCONNECTED, LocalAdbCore.Event.CONNECT_REQUESTED)
        assertEquals(LocalAdbCore.State.CONNECTING, connect.state)
        assertEquals(listOf(LocalAdbCore.Effect.Connect), connect.effects)
        assertEquals(LocalAdbCore.REASON_CONNECT_REQUESTED, connect.reason)

        // Re-pairing from a paired state reuses the stored key: OpenPairing only.
        val repair = LocalAdbCore.decide(LocalAdbCore.State.PAIRED_DISCONNECTED, LocalAdbCore.Event.START_PAIRING)
        assertEquals(LocalAdbCore.State.PAIRING_CODE_WAITING, repair.state)
        assertEquals(listOf(LocalAdbCore.Effect.OpenPairing), repair.effects)
    }

    @Test fun connectFailuresBackOffAndRetriesReconnect() {
        val failed = LocalAdbCore.decide(
            LocalAdbCore.State.CONNECTING, LocalAdbCore.Event.CONNECT_FAILED, consecutiveFailures = 0,
        )
        assertEquals(LocalAdbCore.State.CONNECT_FAILED_BACKOFF, failed.state)
        assertEquals(listOf(LocalAdbCore.Effect.ScheduleRetry(2_000L)), failed.effects)
        assertEquals(LocalAdbCore.REASON_CONNECT_FAILED, failed.reason)

        val failedAgain = LocalAdbCore.decide(
            LocalAdbCore.State.CONNECTING, LocalAdbCore.Event.CONNECT_FAILED, consecutiveFailures = 2,
        )
        assertEquals(listOf(LocalAdbCore.Effect.ScheduleRetry(8_000L)), failedAgain.effects)

        val retry = LocalAdbCore.decide(failed.state, LocalAdbCore.Event.RETRY_DUE)
        assertEquals(LocalAdbCore.State.CONNECTING, retry.state)
        assertEquals(listOf(LocalAdbCore.Effect.Connect), retry.effects)
        assertEquals(LocalAdbCore.REASON_RETRY_DUE, retry.reason)

        // An explicit request overrides a pending retry instead of waiting it out.
        val manual = LocalAdbCore.decide(failed.state, LocalAdbCore.Event.CONNECT_REQUESTED)
        assertEquals(LocalAdbCore.State.CONNECTING, manual.state)
        assertEquals(listOf(LocalAdbCore.Effect.Connect), manual.effects)
        assertEquals(LocalAdbCore.REASON_CONNECT_REQUESTED, manual.reason)
    }

    @Test fun dropsFromConnectedScheduleARetryAndSuccessIsIdempotent() {
        // Caller resets the failure count on success, so a first drop waits the base delay.
        val dropped = LocalAdbCore.decide(LocalAdbCore.State.CONNECTED, LocalAdbCore.Event.DISCONNECTED)
        assertEquals(LocalAdbCore.State.CONNECT_FAILED_BACKOFF, dropped.state)
        assertEquals(listOf(LocalAdbCore.Effect.ScheduleRetry(2_000L)), dropped.effects)
        assertEquals(LocalAdbCore.REASON_DISCONNECTED, dropped.reason)

        val droppedWhileConnecting = LocalAdbCore.decide(LocalAdbCore.State.CONNECTING, LocalAdbCore.Event.DISCONNECTED)
        assertEquals(LocalAdbCore.State.CONNECT_FAILED_BACKOFF, droppedWhileConnecting.state)
        assertEquals(listOf(LocalAdbCore.Effect.ScheduleRetry(2_000L)), droppedWhileConnecting.effects)

        val again = LocalAdbCore.decide(LocalAdbCore.State.CONNECTED, LocalAdbCore.Event.CONNECT_REQUESTED)
        assertEquals(LocalAdbCore.State.CONNECTED, again.state)
        assertEquals(listOf(LocalAdbCore.Effect.None), again.effects)
        assertEquals(LocalAdbCore.REASON_ALREADY_CONNECTED, again.reason)

        val succeededTwice = LocalAdbCore.decide(LocalAdbCore.State.CONNECTED, LocalAdbCore.Event.CONNECT_SUCCEEDED)
        assertEquals(LocalAdbCore.State.CONNECTED, succeededTwice.state)
        assertEquals(LocalAdbCore.REASON_ALREADY_CONNECTED, succeededTwice.reason)
    }

    @Test fun revokeForgetsFromEveryLiveStateButNotTwice() {
        for (state in listOf(
            LocalAdbCore.State.PAIRING_CODE_WAITING,
            LocalAdbCore.State.PAIRED_DISCONNECTED,
            LocalAdbCore.State.CONNECTING,
            LocalAdbCore.State.CONNECTED,
            LocalAdbCore.State.CONNECT_FAILED_BACKOFF,
        )) {
            val revoked = LocalAdbCore.decide(state, LocalAdbCore.Event.REVOKE)
            assertEquals(LocalAdbCore.State.UNPAIRED, revoked.state)
            assertEquals(listOf(LocalAdbCore.Effect.DeleteKeypair), revoked.effects)
            assertEquals(LocalAdbCore.REASON_REVOKED, revoked.reason)
        }
        val twice = LocalAdbCore.decide(LocalAdbCore.State.UNPAIRED, LocalAdbCore.Event.REVOKE)
        assertEquals(LocalAdbCore.State.UNPAIRED, twice.state)
        assertEquals(listOf(LocalAdbCore.Effect.None), twice.effects)
        assertEquals(LocalAdbCore.REASON_NOT_PAIRED, twice.reason)
    }

    @Test fun unlistedTransitionsStayPutWithNoEffects() {
        val cases = listOf(
            LocalAdbCore.State.UNPAIRED to LocalAdbCore.Event.CONNECT_SUCCEEDED,
            LocalAdbCore.State.UNPAIRED to LocalAdbCore.Event.RETRY_DUE,
            LocalAdbCore.State.PAIRING_CODE_WAITING to LocalAdbCore.Event.CONNECT_REQUESTED,
            LocalAdbCore.State.PAIRED_DISCONNECTED to LocalAdbCore.Event.CONNECT_SUCCEEDED,
            LocalAdbCore.State.CONNECTING to LocalAdbCore.Event.START_PAIRING,
            LocalAdbCore.State.CONNECTED to LocalAdbCore.Event.PAIRING_APPROVED,
            LocalAdbCore.State.CONNECT_FAILED_BACKOFF to LocalAdbCore.Event.CONNECT_SUCCEEDED,
        )
        for ((state, event) in cases) {
            val t = LocalAdbCore.decide(state, event)
            assertEquals(state, t.state)
            assertEquals(listOf(LocalAdbCore.Effect.None), t.effects)
            assertEquals(LocalAdbCore.REASON_INVALID_TRANSITION, t.reason)
        }
    }

    @Test fun scriptedPairConnectFailRetryDropRecoverSequence() {
        var state = LocalAdbCore.startState(null)
        assertEquals(LocalAdbCore.State.UNPAIRED, state)

        state = LocalAdbCore.decide(state, LocalAdbCore.Event.START_PAIRING).state
        assertEquals(LocalAdbCore.State.PAIRING_CODE_WAITING, state)
        state = LocalAdbCore.decide(state, LocalAdbCore.Event.PAIRING_APPROVED).state
        assertEquals(LocalAdbCore.State.CONNECTING, state)
        var failures = 0
        state = LocalAdbCore.decide(state, LocalAdbCore.Event.CONNECT_FAILED, failures).state
        failures++
        assertEquals(LocalAdbCore.State.CONNECT_FAILED_BACKOFF, state)
        state = LocalAdbCore.decide(state, LocalAdbCore.Event.RETRY_DUE, failures).state
        assertEquals(LocalAdbCore.State.CONNECTING, state)
        state = LocalAdbCore.decide(state, LocalAdbCore.Event.CONNECT_SUCCEEDED, failures).state
        assertEquals(LocalAdbCore.State.CONNECTED, state)
        failures = 0
        state = LocalAdbCore.decide(state, LocalAdbCore.Event.DISCONNECTED, failures).state
        assertEquals(LocalAdbCore.State.CONNECT_FAILED_BACKOFF, state)
        state = LocalAdbCore.decide(state, LocalAdbCore.Event.RETRY_DUE, failures).state
        state = LocalAdbCore.decide(state, LocalAdbCore.Event.CONNECT_SUCCEEDED, failures).state
        assertEquals(LocalAdbCore.State.CONNECTED, state)
    }

    @Test fun backoffScheduleIsPinnedBoundedAndMonotonic() {
        assertEquals(2_000L, LocalAdbCore.BACKOFF_BASE_MS)
        assertEquals(60_000L, LocalAdbCore.BACKOFF_CAP_MS)
        assertEquals(2_000L, LocalAdbCore.backoffMs(1))
        assertEquals(4_000L, LocalAdbCore.backoffMs(2))
        assertEquals(8_000L, LocalAdbCore.backoffMs(3))
        assertEquals(16_000L, LocalAdbCore.backoffMs(4))
        assertEquals(32_000L, LocalAdbCore.backoffMs(5))
        assertEquals(60_000L, LocalAdbCore.backoffMs(6))
        assertEquals(60_000L, LocalAdbCore.backoffMs(7))
        assertEquals(60_000L, LocalAdbCore.backoffMs(1_000))
        assertEquals(60_000L, LocalAdbCore.backoffMs(Int.MAX_VALUE))
        // Below-first attempts count as the first failure.
        assertEquals(2_000L, LocalAdbCore.backoffMs(0))
        assertEquals(2_000L, LocalAdbCore.backoffMs(-5))

        var previous = LocalAdbCore.BACKOFF_BASE_MS
        for (attempt in 0..64) {
            val delay = LocalAdbCore.backoffMs(attempt)
            assertTrue(delay in LocalAdbCore.BACKOFF_BASE_MS..LocalAdbCore.BACKOFF_CAP_MS)
            assertTrue(delay >= previous)
            previous = delay
        }
    }

    // ===== discovery =======================================================================

    @Test fun candidateNamesAcceptConnectSuffixAndBareAdbLabelsOnly() {
        assertTrue(LocalAdbCore.isValidConnectServiceName("adb-1234abcd._adb-tls-connect._tcp"))
        assertTrue(LocalAdbCore.isValidConnectServiceName("adb-1234abcd._adb-tls-connect._tcp."))
        assertTrue(LocalAdbCore.isValidConnectServiceName(" adb-1234abcd "))
        assertTrue(LocalAdbCore.isValidConnectServiceName("adb-1234abcd"))

        assertFalse(LocalAdbCore.isValidConnectServiceName(null))
        assertFalse(LocalAdbCore.isValidConnectServiceName(""))
        assertFalse(LocalAdbCore.isValidConnectServiceName("_adb-tls-connect._tcp"))
        assertFalse(LocalAdbCore.isValidConnectServiceName("adb-1234abcd._adb-tls-pairing._tcp"))
        assertFalse(LocalAdbCore.isValidConnectServiceName("adb-1234abcd._other._tcp"))
        assertFalse(LocalAdbCore.isValidConnectServiceName("random-host"))
        assertFalse(LocalAdbCore.isValidConnectServiceName("adb-"))
        assertFalse(LocalAdbCore.isValidConnectServiceName("adb-12 34"))
        assertFalse(LocalAdbCore.isValidConnectServiceName("adb-12\t34"))
    }

    @Test fun parseCandidatesValidatesPortsDedupesAndOrdersDeterministically() {
        val services = listOf(
            LocalAdbCore.DiscoveredService("adb-b._adb-tls-connect._tcp", 42_000),
            LocalAdbCore.DiscoveredService("adb-a._adb-tls-connect._tcp", 43_000),
            LocalAdbCore.DiscoveredService("adb-b._adb-tls-connect._tcp", 42_000),
            LocalAdbCore.DiscoveredService("adb-a._adb-tls-connect._tcp", 41_000),
            LocalAdbCore.DiscoveredService("adb-b", 44_000, mapOf("junk" to "not-a-port")),
            LocalAdbCore.DiscoveredService("adb-z._adb-tls-connect._tcp", 0),
            LocalAdbCore.DiscoveredService("adb-z._adb-tls-connect._tcp", 65_536),
            LocalAdbCore.DiscoveredService("adb-z._adb-tls-connect._tcp", -1),
            LocalAdbCore.DiscoveredService("adb-z._adb-tls-pairing._tcp", 40_000),
            LocalAdbCore.DiscoveredService("some-other-service", 40_000),
        )
        assertEquals(
            listOf(
                LocalAdbCore.Candidate("adb-a._adb-tls-connect._tcp", 41_000),
                LocalAdbCore.Candidate("adb-a._adb-tls-connect._tcp", 43_000),
                LocalAdbCore.Candidate("adb-b", 44_000),
                LocalAdbCore.Candidate("adb-b._adb-tls-connect._tcp", 42_000),
            ),
            LocalAdbCore.parseCandidates(services),
        )
        assertEquals(emptyList<LocalAdbCore.Candidate>(), LocalAdbCore.parseCandidates(null))
        assertEquals(emptyList<LocalAdbCore.Candidate>(), LocalAdbCore.parseCandidates(emptyList()))

        assertEquals(
            LocalAdbCore.Candidate("adb-x", 37_123),
            LocalAdbCore.candidateFor("adb-x.", 37_123),
        )
        assertEquals("127.0.0.1:37123", LocalAdbCore.candidateFor("adb-x", 37_123)?.target)
        assertNull(LocalAdbCore.candidateFor(null, 37_123))
        assertNull(LocalAdbCore.candidateFor("adb-x", 65_536))
        assertEquals("_adb-tls-connect._tcp", LocalAdbCore.CONNECT_SERVICE_TYPE)
        assertEquals("_adb-tls-pairing._tcp", LocalAdbCore.PAIRING_SERVICE_TYPE)
        assertEquals("127.0.0.1", LocalAdbCore.LOOPBACK_HOST)
    }

    // ===== keypair metadata ==================================================================

    @Test fun metadataRoundTripsAndToleratesFormatting() {
        val metadata = LocalAdbCore.KeypairMetadata(
            createdAtMs = 1_700_000_000_000L,
            fingerprintHex = fingerprint,
            pairedAtMs = 1_700_000_060_000L,
            deviceName = "Pixel = 8",
        )
        val parsed = LocalAdbCore.parseMetadata(LocalAdbCore.formatMetadata(metadata))
        assertEquals(metadata, parsed)
        assertTrue(parsed!!.paired)

        val formatted = LocalAdbCore.formatMetadata(metadata)
        assertTrue(formatted.contains("createdAt=1700000000000"))
        assertTrue(formatted.contains("pairedAt=1700000060000"))
        assertTrue(formatted.contains("deviceName=Pixel = 8"))

        // Case, colons and unknown keys are tolerated; fingerprints normalise.
        val colonUpper = fingerprint.uppercase().chunked(2).joinToString(":")
        val messy = LocalAdbCore.parseMetadata(
            "unknown=thing\nCREATEDAT=42\nfingerprint=$colonUpper\npairedAt=garbage\ndeviceName=  Vivo X90  ",
        )
        assertEquals(42L, messy!!.createdAtMs)
        assertEquals(fingerprint, messy.fingerprintHex)
        assertEquals(0L, messy.pairedAtMs)
        assertEquals("Vivo X90", messy.deviceName)
        assertFalse(messy.paired)
    }

    @Test fun metadataRejectsOnlyRecordsWithoutUsableCreationTime() {
        assertNull(LocalAdbCore.parseMetadata(null))
        assertNull(LocalAdbCore.parseMetadata(""))
        assertNull(LocalAdbCore.parseMetadata("pairedAt=5"))
        assertNull(LocalAdbCore.parseMetadata("createdAt=-1"))
        assertNull(LocalAdbCore.parseMetadata("createdAt=soon"))

        // A bad fingerprint or pairedAt degrades rather than losing the record.
        val degraded = LocalAdbCore.parseMetadata("createdAt=7\nfingerprint=not-hex\npairedAt=-9")
        assertEquals(7L, degraded!!.createdAtMs)
        assertNull(degraded.fingerprintHex)
        assertEquals(0L, degraded.pairedAtMs)

        // Negative timestamps clamp on write; control characters leave the device name.
        val nl = 10.toChar()
        val dirty = LocalAdbCore.KeypairMetadata(-3L, "bad", -1L, "a" + nl + "b")
        val reparsed = LocalAdbCore.parseMetadata(LocalAdbCore.formatMetadata(dirty))
        assertEquals(0L, reparsed!!.createdAtMs)
        assertNull(reparsed.fingerprintHex)
        assertEquals(0L, reparsed.pairedAtMs)
        assertEquals("ab", reparsed.deviceName)
    }

    @Test fun fingerprintValidationRequiresExactly64HexChars() {
        assertTrue(LocalAdbCore.isValidFingerprint(fingerprint))
        assertTrue(LocalAdbCore.isValidFingerprint(fingerprint.uppercase()))
        assertEquals(fingerprint, LocalAdbCore.normalizedFingerprint(fingerprint.uppercase()))
        assertFalse(LocalAdbCore.isValidFingerprint(null))
        assertFalse(LocalAdbCore.isValidFingerprint(""))
        assertFalse(LocalAdbCore.isValidFingerprint(fingerprint.dropLast(1)))
        assertFalse(LocalAdbCore.isValidFingerprint(fingerprint + "0"))
        assertFalse(LocalAdbCore.isValidFingerprint("g" + fingerprint.drop(1)))
        assertFalse(LocalAdbCore.isValidFingerprint("not-a-fingerprint"))
    }

    @Test fun pairingNeedAndStartStateNeverExpireByAge() {
        assertTrue(LocalAdbCore.needsPairing(null))
        assertEquals(LocalAdbCore.State.UNPAIRED, LocalAdbCore.startState(null))

        val keyOnly = LocalAdbCore.KeypairMetadata(100L, fingerprint, 0L, "Pixel")
        assertTrue(LocalAdbCore.needsPairing(keyOnly))
        assertEquals(LocalAdbCore.State.UNPAIRED, LocalAdbCore.startState(keyOnly))

        // Paired long ago is still paired: the item defines no expiry.
        val ancient = LocalAdbCore.KeypairMetadata(1L, fingerprint, 2L, "Pixel")
        assertFalse(LocalAdbCore.needsPairing(ancient))
        assertEquals(LocalAdbCore.State.PAIRED_DISCONNECTED, LocalAdbCore.startState(ancient))
    }

    // ===== exec routing ======================================================================

    private fun inputs(
        root: Boolean = false,
        shizuku: Boolean = false,
        localAdb: Boolean = false,
        owner: Boolean = false,
    ) = LocalAdbCore.TierInputs(
        rootAvailable = root, shizukuReady = shizuku, localAdbConnected = localAdb, deviceOwner = owner,
    )

    @Test fun routingPrecedenceIsRootThenLocalAdbThenShizuku() {
        val shell = LocalAdbCore.Operation.SHELL
        val root = LocalAdbCore.route(inputs(root = true, shizuku = true, localAdb = true), shell)
        assertEquals(LocalAdbCore.Transport.ROOT, root.transport)
        assertEquals(LocalAdbCore.REASON_ROOT_AVAILABLE, root.reason)
        assertTrue(root.executable)
        assertEquals(shell, root.operation)

        val adb = LocalAdbCore.route(inputs(shizuku = true, localAdb = true), shell)
        assertEquals(LocalAdbCore.Transport.LOCAL_ADB, adb.transport)
        assertEquals(LocalAdbCore.REASON_LOCAL_ADB_CONNECTED, adb.reason)
        assertTrue(adb.executable)

        val shizuku = LocalAdbCore.route(inputs(shizuku = true), shell)
        assertEquals(LocalAdbCore.Transport.SHIZUKU, shizuku.transport)
        assertEquals(LocalAdbCore.REASON_SHIZUKU_READY, shizuku.reason)
        assertTrue(shizuku.executable)

        assertEquals(
            LocalAdbCore.Transport.LOCAL_ADB,
            LocalAdbCore.chooseTransport(inputs(localAdb = true), LocalAdbCore.Operation.FORCE_STOP),
        )
    }

    @Test fun routingFallsBackToPanelOnlyWhereAPanelExists() {
        for (op in listOf(
            LocalAdbCore.Operation.FORCE_STOP,
            LocalAdbCore.Operation.APP_START,
            LocalAdbCore.Operation.SVC_TOGGLE,
        )) {
            val panel = LocalAdbCore.route(inputs(), op)
            assertEquals(LocalAdbCore.Transport.PLAIN_PANEL, panel.transport)
            assertEquals(LocalAdbCore.REASON_PANEL_FALLBACK, panel.reason)
            assertFalse(panel.executable)
        }
        for (op in listOf(
            LocalAdbCore.Operation.PM_GRANT_WRITE_SECURE_SETTINGS,
            LocalAdbCore.Operation.APPOPS_SET,
            LocalAdbCore.Operation.INPUT,
            LocalAdbCore.Operation.SETTINGS_PUT,
            LocalAdbCore.Operation.SHELL,
        )) {
            val none = LocalAdbCore.route(inputs(), op)
            assertEquals(LocalAdbCore.Transport.NONE, none.transport)
            assertEquals(LocalAdbCore.REASON_NO_SHELL_TRANSPORT, none.reason)
            assertFalse(none.executable)
        }
    }

    @Test fun deviceOwnerAloneNeverSelectsAnExecTransport() {
        val shellOnly = LocalAdbCore.route(
            inputs(owner = true), LocalAdbCore.Operation.PM_GRANT_WRITE_SECURE_SETTINGS,
        )
        assertEquals(LocalAdbCore.Transport.NONE, shellOnly.transport)
        assertEquals(LocalAdbCore.REASON_DEVICE_OWNER_NOT_SHELL, shellOnly.reason)

        val panel = LocalAdbCore.route(inputs(owner = true), LocalAdbCore.Operation.SVC_TOGGLE)
        assertEquals(LocalAdbCore.Transport.PLAIN_PANEL, panel.transport)
        assertEquals(LocalAdbCore.REASON_PANEL_FALLBACK, panel.reason)

        // Ownership does not block a real shell tier either.
        val root = LocalAdbCore.route(inputs(root = true, owner = true), LocalAdbCore.Operation.SHELL)
        assertEquals(LocalAdbCore.Transport.ROOT, root.transport)
    }

    @Test fun capabilityMatrixDeniesEverythingToNonShellTransports() {
        for (op in LocalAdbCore.Operation.entries) {
            assertTrue(LocalAdbCore.canExecute(LocalAdbCore.Transport.ROOT, op))
            assertTrue(LocalAdbCore.canExecute(LocalAdbCore.Transport.LOCAL_ADB, op))
            assertTrue(LocalAdbCore.canExecute(LocalAdbCore.Transport.SHIZUKU, op))
            assertFalse(LocalAdbCore.canExecute(LocalAdbCore.Transport.PLAIN_PANEL, op))
            assertFalse(LocalAdbCore.canExecute(LocalAdbCore.Transport.NONE, op))
        }
        assertEquals(
            LocalAdbCore.Operation.entries.toSet(),
            LocalAdbCore.supportedOperations(LocalAdbCore.Transport.LOCAL_ADB),
        )
        assertEquals(
            LocalAdbCore.Operation.entries.toSet(),
            LocalAdbCore.supportedOperations(LocalAdbCore.Transport.SHIZUKU),
        )
        assertEquals(
            emptySet<LocalAdbCore.Operation>(),
            LocalAdbCore.supportedOperations(LocalAdbCore.Transport.PLAIN_PANEL),
        )
        assertEquals(
            emptySet<LocalAdbCore.Operation>(),
            LocalAdbCore.supportedOperations(LocalAdbCore.Transport.NONE),
        )
    }

    @Test fun routeRawDeniesUnknownOperations() {
        val unknown = LocalAdbCore.routeRaw(inputs(root = true), "explode")
        assertEquals(LocalAdbCore.Transport.NONE, unknown.transport)
        assertEquals(LocalAdbCore.REASON_UNKNOWN_OPERATION, unknown.reason)
        assertNull(unknown.operation)
        assertFalse(unknown.executable)

        val parsed = LocalAdbCore.routeRaw(inputs(localAdb = true), "FORCE STOP")
        assertEquals(LocalAdbCore.Transport.LOCAL_ADB, parsed.transport)
        assertEquals(LocalAdbCore.Operation.FORCE_STOP, parsed.operation)
        assertTrue(parsed.executable)
    }

    // ===== quoting ===========================================================================

    @Test fun shellQuoteMirrorsTheExistingQuoteContract() {
        assertEquals("'plain'", LocalAdbCore.shellQuote("plain"))
        assertEquals("''", LocalAdbCore.shellQuote(""))
        assertEquals("'a b'", LocalAdbCore.shellQuote("a b"))
        // Embedded single quote: close, escaped quote, reopen — as in PhoneControl.quote.
        assertEquals("'a'\\''b'", LocalAdbCore.shellQuote("a'b"))
        assertEquals("''\\'''", LocalAdbCore.shellQuote("'"))
        // Inside single quotes these stay literal and inert in POSIX sh.
        assertEquals("'$(id)'", LocalAdbCore.shellQuote("$(id)"))
        assertEquals("'a`id`b'", LocalAdbCore.shellQuote("a`id`b"))
        assertEquals("'\"quoted\"'", LocalAdbCore.shellQuote("\"quoted\""))
        assertEquals("'a;b|c&&d'", LocalAdbCore.shellQuote("a;b|c&&d"))
        assertEquals("'a\\b'", LocalAdbCore.shellQuote("a\\b"))
        assertEquals("'*'", LocalAdbCore.shellQuote("*"))
        val nl = 10.toChar()
        assertEquals("'a" + nl + "b'", LocalAdbCore.shellQuote("a" + nl + "b"))
    }

    @Test fun shellJoinQuotesEveryPart() {
        assertEquals("", LocalAdbCore.shellJoin(emptyList()))
        assertEquals(
            "'settings' 'put' 'secure' 'x y'",
            LocalAdbCore.shellJoin(listOf("settings", "put", "secure", "x y")),
        )
        assertEquals(
            "'am' 'force-stop' 'a'\\''b'",
            LocalAdbCore.shellJoin(listOf("am", "force-stop", "a'b")),
        )
    }

    @Test fun reasonCodesAreStableStrings() {
        assertEquals("ok", LocalAdbCore.REASON_OK)
        assertEquals("pairing-started", LocalAdbCore.REASON_PAIRING_STARTED)
        assertEquals("not-paired", LocalAdbCore.REASON_NOT_PAIRED)
        assertEquals("invalid-transition", LocalAdbCore.REASON_INVALID_TRANSITION)
        assertEquals("local-adb-connected", LocalAdbCore.REASON_LOCAL_ADB_CONNECTED)
        assertEquals("device-owner-not-shell", LocalAdbCore.REASON_DEVICE_OWNER_NOT_SHELL)
        assertEquals("unknown-operation", LocalAdbCore.REASON_UNKNOWN_OPERATION)
    }

    // ===== wrapper decision points (wave 11: LocalAdbBridge drives decide() for every pair) ==

    private data class DecideRow(
        val from: LocalAdbCore.State,
        val event: LocalAdbCore.Event,
        val to: LocalAdbCore.State,
        val effects: List<LocalAdbCore.Effect>,
        val reason: String,
    )

    /**
     * The bridge feeds events the core must answer for in every state (revoke mid-connect,
     * retry timers racing manual requests, drops while CONNECTING). This pins all 6x10
     * (state, event) outcomes, so a future core edit cannot silently change a wrapper path.
     */
    @Test fun decideMatrixCoversEveryStateEventPair() {
        val unpaired = LocalAdbCore.State.UNPAIRED
        val waiting = LocalAdbCore.State.PAIRING_CODE_WAITING
        val pairedOff = LocalAdbCore.State.PAIRED_DISCONNECTED
        val connecting = LocalAdbCore.State.CONNECTING
        val connected = LocalAdbCore.State.CONNECTED
        val backoff = LocalAdbCore.State.CONNECT_FAILED_BACKOFF
        val none = listOf(LocalAdbCore.Effect.None)
        val del = listOf(LocalAdbCore.Effect.DeleteKeypair)
        val genOpen = listOf(LocalAdbCore.Effect.GenerateKeypair, LocalAdbCore.Effect.OpenPairing)
        val openOnly = listOf(LocalAdbCore.Effect.OpenPairing)
        val conn = listOf(LocalAdbCore.Effect.Connect)
        val retry2 = listOf(LocalAdbCore.Effect.ScheduleRetry(2_000L))
        val inv = LocalAdbCore.REASON_INVALID_TRANSITION

        val rows = listOf(
            // UNPAIRED: nothing connects; only START_PAIRING (and REVOKE's not-paired) move.
            DecideRow(unpaired, LocalAdbCore.Event.START_PAIRING, waiting, genOpen, LocalAdbCore.REASON_PAIRING_STARTED),
            DecideRow(unpaired, LocalAdbCore.Event.PAIRING_APPROVED, unpaired, none, inv),
            DecideRow(unpaired, LocalAdbCore.Event.PAIRING_FAILED, unpaired, none, inv),
            DecideRow(unpaired, LocalAdbCore.Event.PAIRING_CANCELLED, unpaired, none, inv),
            DecideRow(unpaired, LocalAdbCore.Event.CONNECT_REQUESTED, unpaired, none, LocalAdbCore.REASON_NOT_PAIRED),
            DecideRow(unpaired, LocalAdbCore.Event.CONNECT_SUCCEEDED, unpaired, none, inv),
            DecideRow(unpaired, LocalAdbCore.Event.CONNECT_FAILED, unpaired, none, inv),
            DecideRow(unpaired, LocalAdbCore.Event.DISCONNECTED, unpaired, none, inv),
            DecideRow(unpaired, LocalAdbCore.Event.RETRY_DUE, unpaired, none, inv),
            DecideRow(unpaired, LocalAdbCore.Event.REVOKE, unpaired, none, LocalAdbCore.REASON_NOT_PAIRED),
            // PAIRING_CODE_WAITING: approval auto-connects; failure/cancel return unpaired.
            DecideRow(waiting, LocalAdbCore.Event.START_PAIRING, waiting, none, inv),
            DecideRow(waiting, LocalAdbCore.Event.PAIRING_APPROVED, connecting, conn, LocalAdbCore.REASON_PAIRED),
            DecideRow(waiting, LocalAdbCore.Event.PAIRING_FAILED, unpaired, none, LocalAdbCore.REASON_PAIRING_FAILED),
            DecideRow(waiting, LocalAdbCore.Event.PAIRING_CANCELLED, unpaired, none, LocalAdbCore.REASON_PAIRING_CANCELLED),
            DecideRow(waiting, LocalAdbCore.Event.CONNECT_REQUESTED, waiting, none, inv),
            DecideRow(waiting, LocalAdbCore.Event.CONNECT_SUCCEEDED, waiting, none, inv),
            DecideRow(waiting, LocalAdbCore.Event.CONNECT_FAILED, waiting, none, inv),
            DecideRow(waiting, LocalAdbCore.Event.DISCONNECTED, waiting, none, inv),
            DecideRow(waiting, LocalAdbCore.Event.RETRY_DUE, waiting, none, inv),
            DecideRow(waiting, LocalAdbCore.Event.REVOKE, unpaired, del, LocalAdbCore.REASON_REVOKED),
            // PAIRED_DISCONNECTED: connect on request; re-pairing reuses the stored key.
            DecideRow(pairedOff, LocalAdbCore.Event.START_PAIRING, waiting, openOnly, LocalAdbCore.REASON_PAIRING_STARTED),
            DecideRow(pairedOff, LocalAdbCore.Event.PAIRING_APPROVED, pairedOff, none, inv),
            DecideRow(pairedOff, LocalAdbCore.Event.PAIRING_FAILED, pairedOff, none, inv),
            DecideRow(pairedOff, LocalAdbCore.Event.PAIRING_CANCELLED, pairedOff, none, inv),
            DecideRow(pairedOff, LocalAdbCore.Event.CONNECT_REQUESTED, connecting, conn, LocalAdbCore.REASON_CONNECT_REQUESTED),
            DecideRow(pairedOff, LocalAdbCore.Event.CONNECT_SUCCEEDED, pairedOff, none, inv),
            DecideRow(pairedOff, LocalAdbCore.Event.CONNECT_FAILED, pairedOff, none, inv),
            DecideRow(pairedOff, LocalAdbCore.Event.DISCONNECTED, pairedOff, none, inv),
            DecideRow(pairedOff, LocalAdbCore.Event.RETRY_DUE, pairedOff, none, inv),
            DecideRow(pairedOff, LocalAdbCore.Event.REVOKE, unpaired, del, LocalAdbCore.REASON_REVOKED),
            // CONNECTING: success connects; failure/drop back off (never straight to CONNECTED).
            DecideRow(connecting, LocalAdbCore.Event.START_PAIRING, connecting, none, inv),
            DecideRow(connecting, LocalAdbCore.Event.PAIRING_APPROVED, connecting, none, inv),
            DecideRow(connecting, LocalAdbCore.Event.PAIRING_FAILED, connecting, none, inv),
            DecideRow(connecting, LocalAdbCore.Event.PAIRING_CANCELLED, connecting, none, inv),
            DecideRow(connecting, LocalAdbCore.Event.CONNECT_REQUESTED, connecting, none, inv),
            DecideRow(connecting, LocalAdbCore.Event.CONNECT_SUCCEEDED, connected, none, LocalAdbCore.REASON_CONNECTED),
            DecideRow(connecting, LocalAdbCore.Event.CONNECT_FAILED, backoff, retry2, LocalAdbCore.REASON_CONNECT_FAILED),
            DecideRow(connecting, LocalAdbCore.Event.DISCONNECTED, backoff, retry2, LocalAdbCore.REASON_DISCONNECTED),
            DecideRow(connecting, LocalAdbCore.Event.RETRY_DUE, connecting, none, inv),
            DecideRow(connecting, LocalAdbCore.Event.REVOKE, unpaired, del, LocalAdbCore.REASON_REVOKED),
            // CONNECTED: idempotent success/request; CONNECT_FAILED is invalid (drop = DISCONNECTED).
            DecideRow(connected, LocalAdbCore.Event.START_PAIRING, connected, none, inv),
            DecideRow(connected, LocalAdbCore.Event.PAIRING_APPROVED, connected, none, inv),
            DecideRow(connected, LocalAdbCore.Event.PAIRING_FAILED, connected, none, inv),
            DecideRow(connected, LocalAdbCore.Event.PAIRING_CANCELLED, connected, none, inv),
            DecideRow(connected, LocalAdbCore.Event.CONNECT_REQUESTED, connected, none, LocalAdbCore.REASON_ALREADY_CONNECTED),
            DecideRow(connected, LocalAdbCore.Event.CONNECT_SUCCEEDED, connected, none, LocalAdbCore.REASON_ALREADY_CONNECTED),
            DecideRow(connected, LocalAdbCore.Event.CONNECT_FAILED, connected, none, inv),
            DecideRow(connected, LocalAdbCore.Event.DISCONNECTED, backoff, retry2, LocalAdbCore.REASON_DISCONNECTED),
            DecideRow(connected, LocalAdbCore.Event.RETRY_DUE, connected, none, inv),
            DecideRow(connected, LocalAdbCore.Event.REVOKE, unpaired, del, LocalAdbCore.REASON_REVOKED),
            // CONNECT_FAILED_BACKOFF: retry/manual request reconnect; re-pairing reopens pairing.
            DecideRow(backoff, LocalAdbCore.Event.START_PAIRING, waiting, openOnly, LocalAdbCore.REASON_PAIRING_STARTED),
            DecideRow(backoff, LocalAdbCore.Event.PAIRING_APPROVED, backoff, none, inv),
            DecideRow(backoff, LocalAdbCore.Event.PAIRING_FAILED, backoff, none, inv),
            DecideRow(backoff, LocalAdbCore.Event.PAIRING_CANCELLED, backoff, none, inv),
            DecideRow(backoff, LocalAdbCore.Event.CONNECT_REQUESTED, connecting, conn, LocalAdbCore.REASON_CONNECT_REQUESTED),
            DecideRow(backoff, LocalAdbCore.Event.CONNECT_SUCCEEDED, backoff, none, inv),
            DecideRow(backoff, LocalAdbCore.Event.CONNECT_FAILED, backoff, none, inv),
            DecideRow(backoff, LocalAdbCore.Event.DISCONNECTED, backoff, none, inv),
            DecideRow(backoff, LocalAdbCore.Event.RETRY_DUE, connecting, conn, LocalAdbCore.REASON_RETRY_DUE),
            DecideRow(backoff, LocalAdbCore.Event.REVOKE, unpaired, del, LocalAdbCore.REASON_REVOKED),
        )

        assertEquals(60, rows.size)
        assertEquals(60, rows.map { it.from to it.event }.toSet().size)
        for (row in rows) {
            val t = LocalAdbCore.decide(row.from, row.event)
            assertEquals("${row.from} + ${row.event}", row.to, t.state)
            assertEquals("${row.from} + ${row.event}", row.effects, t.effects)
            assertEquals("${row.from} + ${row.event}", row.reason, t.reason)
            // Wrapper invariants: Connect is emitted exactly entering CONNECTING, and every
            // scheduled retry at failures=0 is the bounded base delay.
            if (LocalAdbCore.Effect.Connect in t.effects) {
                assertEquals(LocalAdbCore.State.CONNECTING, t.state)
            }
            for (effect in t.effects) {
                if (effect is LocalAdbCore.Effect.ScheduleRetry) {
                    assertEquals(LocalAdbCore.BACKOFF_BASE_MS, effect.delayMs)
                }
            }
        }
    }

    /** The bridge's retry loop, fed exactly as LocalAdbBridge.feed() feeds it. */
    @Test fun wrapperRetryLoopGrowsBackoffToTheCapThenResetsOnSuccess() {
        var state = LocalAdbCore.State.PAIRED_DISCONNECTED
        var failures = 0
        state = LocalAdbCore.decide(state, LocalAdbCore.Event.CONNECT_REQUESTED, failures).state
        assertEquals(LocalAdbCore.State.CONNECTING, state)

        val expectedDelays = listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L)
        for (expected in expectedDelays) {
            val failed = LocalAdbCore.decide(state, LocalAdbCore.Event.CONNECT_FAILED, failures)
            assertEquals(LocalAdbCore.State.CONNECT_FAILED_BACKOFF, failed.state)
            assertEquals(listOf(LocalAdbCore.Effect.ScheduleRetry(expected)), failed.effects)
            failures++
            state = LocalAdbCore.decide(failed.state, LocalAdbCore.Event.RETRY_DUE, failures).state
            assertEquals(LocalAdbCore.State.CONNECTING, state)
        }

        // Success resets the caller's count: the next drop waits only the base delay again.
        state = LocalAdbCore.decide(state, LocalAdbCore.Event.CONNECT_SUCCEEDED, failures).state
        assertEquals(LocalAdbCore.State.CONNECTED, state)
        val dropped = LocalAdbCore.decide(state, LocalAdbCore.Event.DISCONNECTED, consecutiveFailures = 0)
        assertEquals(listOf(LocalAdbCore.Effect.ScheduleRetry(2_000L)), dropped.effects)

        // The cap and a mid-sequence count, through decide() itself (not just backoffMs).
        val capped = LocalAdbCore.decide(
            LocalAdbCore.State.CONNECTING, LocalAdbCore.Event.CONNECT_FAILED, consecutiveFailures = 10,
        )
        assertEquals(listOf(LocalAdbCore.Effect.ScheduleRetry(60_000L)), capped.effects)
        val midDrop = LocalAdbCore.decide(
            LocalAdbCore.State.CONNECTED, LocalAdbCore.Event.DISCONNECTED, consecutiveFailures = 3,
        )
        assertEquals(listOf(LocalAdbCore.Effect.ScheduleRetry(16_000L)), midDrop.effects)
    }

    @Test fun candidateEdgeCasesAtPortAndNameBoundaries() {
        // Inclusive port bounds (the rejection side is pinned above).
        assertEquals(LocalAdbCore.Candidate("adb-x", 1), LocalAdbCore.candidateFor("adb-x", 1))
        assertEquals(LocalAdbCore.Candidate("adb-x", 65_535), LocalAdbCore.candidateFor("adb-x", 65_535))

        // 255 chars is the longest accepted name; 256 is rejected, bare or suffixed.
        assertTrue(LocalAdbCore.isValidConnectServiceName("adb-" + "a".repeat(251)))
        assertFalse(LocalAdbCore.isValidConnectServiceName("adb-" + "a".repeat(252)))
        assertFalse(LocalAdbCore.isValidConnectServiceName("adb-" + "a".repeat(240) + "._adb-tls-connect._tcp"))

        // Matching is case-insensitive on the adb-/_adb-tls-connect parts (NsdServiceInfo
        // names are not guaranteed lowercase); the stored name keeps its original case.
        assertTrue(LocalAdbCore.isValidConnectServiceName("ADB-XYZ123"))
        assertTrue(LocalAdbCore.isValidConnectServiceName("ADB-X._ADB-TLS-CONNECT._TCP"))
        assertFalse(LocalAdbCore.isValidConnectServiceName("adb_x")) // separator must be '-'
        assertEquals("adb-x", LocalAdbCore.candidateFor("adb-x...", 37_123)?.name)

        // Trailing-dot and bare spellings of one endpoint de-duplicate to a single candidate.
        val deduped = LocalAdbCore.parseCandidates(
            listOf(
                LocalAdbCore.DiscoveredService("adb-x.", 37_123),
                LocalAdbCore.DiscoveredService("adb-x", 37_123),
            ),
        )
        assertEquals(listOf(LocalAdbCore.Candidate("adb-x", 37_123)), deduped)

        // Ordering is the deterministic name-then-port order even across letter case.
        val ordered = LocalAdbCore.parseCandidates(
            listOf(
                LocalAdbCore.DiscoveredService("adb-b", 100),
                LocalAdbCore.DiscoveredService("adb-A", 200),
            ),
        )
        assertEquals(
            listOf(LocalAdbCore.Candidate("adb-A", 200), LocalAdbCore.Candidate("adb-b", 100)),
            ordered,
        )

        // TXT attributes never supply the port: the resolved port field is authoritative.
        val attributed = LocalAdbCore.parseCandidates(
            listOf(LocalAdbCore.DiscoveredService("adb-x", 37_123, mapOf("port" to "9999"))),
        )
        assertEquals(listOf(LocalAdbCore.Candidate("adb-x", 37_123)), attributed)
    }

    @Test fun metadataEdgeCasesTheWrapperStorageReliesOn() {
        // createdAt=0 is a present record (the clamped form formatMetadata writes for a
        // missing/negative clock), round-tripping to an unpaired key record.
        val zero = LocalAdbCore.KeypairMetadata(0L, null, 0L, "")
        assertEquals(zero, LocalAdbCore.parseMetadata(LocalAdbCore.formatMetadata(zero)))
        assertTrue(LocalAdbCore.parseMetadata("createdAt=0") != null)
        assertTrue(LocalAdbCore.needsPairing(LocalAdbCore.parseMetadata("createdAt=0")))

        // First occurrence of a duplicated key wins (a torn/appended file must not flip trust).
        val duplicated = LocalAdbCore.parseMetadata("createdAt=5\ncreatedAt=9\npairedAt=3\npairedAt=7")
        assertEquals(5L, duplicated!!.createdAtMs)
        assertEquals(3L, duplicated.pairedAtMs)

        // CRLF files (e.g. copied via a desktop editor) parse like LF files.
        val crlf = LocalAdbCore.parseMetadata("createdAt=5\r\npairedAt=6\r\ndeviceName=X\r\n")
        assertEquals(5L, crlf!!.createdAtMs)
        assertEquals(6L, crlf.pairedAtMs)
        assertEquals("X", crlf.deviceName)

        // Hyphen-grouped fingerprints normalise in stored records too.
        val hyphenated = fingerprint.uppercase().chunked(8).joinToString("-")
        val parsed = LocalAdbCore.parseMetadata("createdAt=1\nfingerprint=$hyphenated")
        assertEquals(fingerprint, parsed!!.fingerprintHex)
        // Internal spaces are formatting, not content.
        val spaced = fingerprint.chunked(8).joinToString(" ")
        assertEquals(fingerprint, LocalAdbCore.normalizedFingerprint(spaced))

        // Over-long device names truncate at the metadata cap on write.
        val longName = LocalAdbCore.KeypairMetadata(1L, fingerprint, 0L, "a".repeat(200))
        val reparsed = LocalAdbCore.parseMetadata(LocalAdbCore.formatMetadata(longName))
        assertEquals(LocalAdbCore.MAX_DEVICE_NAME_LENGTH, reparsed!!.deviceName.length)

        // pairedAt alone carries trust: a record whose fingerprint degraded to absent is
        // still paired (the wrapper must not require a fingerprint to stay paired).
        val noFp = LocalAdbCore.parseMetadata("createdAt=1\npairedAt=2")
        assertNull(noFp!!.fingerprintHex)
        assertFalse(LocalAdbCore.needsPairing(noFp))
        assertEquals(LocalAdbCore.State.PAIRED_DISCONNECTED, LocalAdbCore.startState(noFp))
    }

    @Test fun spaceSeparatedParserVariantsTheWrapperMayFeed() {
        assertEquals(LocalAdbCore.State.PAIRING_CODE_WAITING, LocalAdbCore.parseState("pairing code waiting"))
        assertEquals(LocalAdbCore.State.CONNECT_FAILED_BACKOFF, LocalAdbCore.parseState("connect failed"))
        assertEquals(LocalAdbCore.Event.CONNECT_FAILED, LocalAdbCore.parseEvent("Connect Failed"))
        assertEquals(LocalAdbCore.Event.RETRY_DUE, LocalAdbCore.parseEvent("retry due"))
        assertEquals(
            LocalAdbCore.Operation.PM_GRANT_WRITE_SECURE_SETTINGS,
            LocalAdbCore.parseOperation("pm grant write secure settings"),
        )
    }

    @Test fun routingPrefersConnectedLocalAdbOverShizukuForEveryOperation() {
        for (op in LocalAdbCore.Operation.entries) {
            val both = LocalAdbCore.route(inputs(shizuku = true, localAdb = true), op)
            assertEquals(LocalAdbCore.Transport.LOCAL_ADB, both.transport)
            assertEquals(LocalAdbCore.REASON_LOCAL_ADB_CONNECTED, both.reason)
            // Device ownership never demotes or replaces a real shell tier.
            val owned = LocalAdbCore.route(inputs(localAdb = true, owner = true), op)
            assertEquals(LocalAdbCore.Transport.LOCAL_ADB, owned.transport)
        }
    }

    // ===== pairing discovery (wave 14: _adb-tls-pairing candidates) ===========================

    @Test fun pairingCandidateNamesAcceptPairingSuffixAndBareAdbLabelsOnly() {
        assertTrue(LocalAdbCore.isValidPairingServiceName("adb-1234abcd._adb-tls-pairing._tcp"))
        assertTrue(LocalAdbCore.isValidPairingServiceName("adb-1234abcd._adb-tls-pairing._tcp."))
        assertTrue(LocalAdbCore.isValidPairingServiceName(" adb-1234abcd "))
        assertTrue(LocalAdbCore.isValidPairingServiceName("adb-1234abcd"))

        assertFalse(LocalAdbCore.isValidPairingServiceName(null))
        assertFalse(LocalAdbCore.isValidPairingServiceName(""))
        assertFalse(LocalAdbCore.isValidPairingServiceName("_adb-tls-pairing._tcp"))
        assertFalse(LocalAdbCore.isValidPairingServiceName("._adb-tls-pairing._tcp"))
        assertFalse(LocalAdbCore.isValidPairingServiceName("adb-1234abcd._adb-tls-connect._tcp"))
        assertFalse(LocalAdbCore.isValidPairingServiceName("adb-1234abcd._other._tcp"))
        assertFalse(LocalAdbCore.isValidPairingServiceName("random-host"))
        assertFalse(LocalAdbCore.isValidPairingServiceName("adb-"))
        assertFalse(LocalAdbCore.isValidPairingServiceName("adb-12 34"))
        assertFalse(LocalAdbCore.isValidPairingServiceName("adb-12\t34"))
    }

    @Test fun parsePairingCandidatesValidatesPortsDedupesAndOrdersDeterministically() {
        val services = listOf(
            LocalAdbCore.DiscoveredService("adb-b._adb-tls-pairing._tcp", 42_000),
            LocalAdbCore.DiscoveredService("adb-a._adb-tls-pairing._tcp", 43_000),
            LocalAdbCore.DiscoveredService("adb-b._adb-tls-pairing._tcp", 42_000),
            LocalAdbCore.DiscoveredService("adb-a._adb-tls-pairing._tcp", 41_000),
            LocalAdbCore.DiscoveredService("adb-b", 44_000, mapOf("junk" to "not-a-port")),
            LocalAdbCore.DiscoveredService("adb-z._adb-tls-pairing._tcp", 0),
            LocalAdbCore.DiscoveredService("adb-z._adb-tls-pairing._tcp", 65_536),
            LocalAdbCore.DiscoveredService("adb-z._adb-tls-pairing._tcp", -1),
            // The connect type must never leak into pairing candidates (and vice versa
            // is already pinned for connect candidates above).
            LocalAdbCore.DiscoveredService("adb-z._adb-tls-connect._tcp", 40_000),
            LocalAdbCore.DiscoveredService("some-other-service", 40_000),
        )
        assertEquals(
            listOf(
                LocalAdbCore.Candidate("adb-a._adb-tls-pairing._tcp", 41_000),
                LocalAdbCore.Candidate("adb-a._adb-tls-pairing._tcp", 43_000),
                LocalAdbCore.Candidate("adb-b", 44_000),
                LocalAdbCore.Candidate("adb-b._adb-tls-pairing._tcp", 42_000),
            ),
            LocalAdbCore.parsePairingCandidates(services),
        )
        assertEquals(emptyList<LocalAdbCore.Candidate>(), LocalAdbCore.parsePairingCandidates(null))
        assertEquals(emptyList<LocalAdbCore.Candidate>(), LocalAdbCore.parsePairingCandidates(emptyList()))

        assertEquals(
            LocalAdbCore.Candidate("adb-x", 37_123),
            LocalAdbCore.pairingCandidateFor("adb-x.", 37_123),
        )
        assertEquals("127.0.0.1:37123", LocalAdbCore.pairingCandidateFor("adb-x", 37_123)?.target)
        assertNull(LocalAdbCore.pairingCandidateFor(null, 37_123))
        assertNull(LocalAdbCore.pairingCandidateFor("adb-x", 65_536))
        assertNull(LocalAdbCore.pairingCandidateFor("adb-x._adb-tls-connect._tcp", 37_123))
        assertEquals("_adb-tls-pairing._tcp", LocalAdbCore.PAIRING_SERVICE_TYPE)
    }

    @Test fun pairingCandidateEdgeCasesMirrorTheConnectRules() {
        // Inclusive port bounds (the rejection side is pinned above).
        assertEquals(LocalAdbCore.Candidate("adb-x", 1), LocalAdbCore.pairingCandidateFor("adb-x", 1))
        assertEquals(
            LocalAdbCore.Candidate("adb-x", 65_535),
            LocalAdbCore.pairingCandidateFor("adb-x", 65_535),
        )

        // 255 chars is the longest accepted name; 256 is rejected, bare or suffixed.
        // The suffixed form is instance + "." + the 21-char type, so a 233-char
        // instance ("adb-" + 229 a's) hits 255 exactly.
        assertTrue(LocalAdbCore.isValidPairingServiceName("adb-" + "a".repeat(251)))
        assertFalse(LocalAdbCore.isValidPairingServiceName("adb-" + "a".repeat(252)))
        assertTrue(LocalAdbCore.isValidPairingServiceName("adb-" + "a".repeat(229) + "._adb-tls-pairing._tcp"))
        assertFalse(LocalAdbCore.isValidPairingServiceName("adb-" + "a".repeat(230) + "._adb-tls-pairing._tcp"))

        // Matching is case-insensitive on the adb-/_adb-tls-pairing parts; the stored
        // name keeps its original case (same rule as connect candidates).
        assertTrue(LocalAdbCore.isValidPairingServiceName("ADB-XYZ123"))
        assertTrue(LocalAdbCore.isValidPairingServiceName("ADB-X._ADB-TLS-PAIRING._TCP"))
        assertFalse(LocalAdbCore.isValidPairingServiceName("adb_x")) // separator must be '-'
        assertEquals("adb-x", LocalAdbCore.pairingCandidateFor("adb-x...", 37_123)?.name)

        // Trailing-dot and bare spellings of one endpoint de-duplicate to a single
        // candidate, and ordering stays the deterministic name-then-port order.
        val deduped = LocalAdbCore.parsePairingCandidates(
            listOf(
                LocalAdbCore.DiscoveredService("adb-x.", 37_123),
                LocalAdbCore.DiscoveredService("adb-x", 37_123),
            ),
        )
        assertEquals(listOf(LocalAdbCore.Candidate("adb-x", 37_123)), deduped)

        val ordered = LocalAdbCore.parsePairingCandidates(
            listOf(
                LocalAdbCore.DiscoveredService("adb-b", 100),
                LocalAdbCore.DiscoveredService("adb-A", 200),
            ),
        )
        assertEquals(
            listOf(LocalAdbCore.Candidate("adb-A", 200), LocalAdbCore.Candidate("adb-b", 100)),
            ordered,
        )

        // TXT attributes never supply the port: the resolved port field is authoritative.
        val attributed = LocalAdbCore.parsePairingCandidates(
            listOf(LocalAdbCore.DiscoveredService("adb-x", 37_123, mapOf("port" to "9999"))),
        )
        assertEquals(listOf(LocalAdbCore.Candidate("adb-x", 37_123)), attributed)
    }
}
