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
}
