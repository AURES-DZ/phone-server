package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdlePolicyCoreTest {

    private val now = 100 * 3_600_000L // 100 h mark; arbitrary epoch anchor

    private fun element(
        id: String = "jellyfin",
        lastActivityAtMs: Long? = now - 31 * 60_000L,
        thresholdMs: Long = IdlePolicyCore.DEFAULT_THRESHOLD_MS,
        enabled: Boolean = true,
        safeStopDeclared: Boolean = true,
        optIn: Boolean = false,
        haCritical: Boolean = false,
        pinned: Boolean = false,
        sleeping: Boolean = false,
        directPortUngated: Boolean = false,
        kind: IdlePolicyCore.ElementKind = IdlePolicyCore.ElementKind.NETWORK_DAEMON,
    ) = IdlePolicyCore.Element(
        id = id,
        kind = kind,
        lastActivityAtMs = lastActivityAtMs,
        lastActivityKind = IdlePolicyCore.ActivityKind.CLIENT_REQUEST.takeIf { lastActivityAtMs != null },
        thresholdMs = thresholdMs,
        enabled = enabled,
        safeStopDeclared = safeStopDeclared,
        optIn = optIn,
        haCritical = haCritical,
        pinned = pinned,
        sleeping = sleeping,
        directPortUngated = directPortUngated,
    )

    private fun decide(e: IdlePolicyCore.Element, blockers: IdlePolicyCore.Blockers = IdlePolicyCore.Blockers()) =
        IdlePolicyCore.decide(e, now, blockers)

    // ---- threshold normalization / parsing -------------------------------------------

    @Test fun thresholdsClampToTheRangeAndNeverStaysNever() {
        assertEquals(0L, IdlePolicyCore.normalizeThresholdMs(0L))
        assertEquals(0L, IdlePolicyCore.normalizeThresholdMs(-1L))
        assertEquals(IdlePolicyCore.MIN_THRESHOLD_MS, IdlePolicyCore.normalizeThresholdMs(1L))
        assertEquals(IdlePolicyCore.MIN_THRESHOLD_MS, IdlePolicyCore.normalizeThresholdMs(4 * 60_000L))
        assertEquals(IdlePolicyCore.MIN_THRESHOLD_MS, IdlePolicyCore.normalizeThresholdMs(IdlePolicyCore.MIN_THRESHOLD_MS))
        assertEquals(30 * 60_000L, IdlePolicyCore.normalizeThresholdMs(30 * 60_000L))
        assertEquals(IdlePolicyCore.MAX_THRESHOLD_MS, IdlePolicyCore.normalizeThresholdMs(IdlePolicyCore.MAX_THRESHOLD_MS))
        assertEquals(IdlePolicyCore.MAX_THRESHOLD_MS, IdlePolicyCore.normalizeThresholdMs(72 * 3_600_000L))
    }

    @Test fun parseThresholdHandlesNeverNumbersAndGarbage() {
        assertEquals(0L, IdlePolicyCore.parseThresholdMs("never"))
        assertEquals(0L, IdlePolicyCore.parseThresholdMs(" Never "))
        assertEquals(0L, IdlePolicyCore.parseThresholdMs("0"))
        assertEquals(0L, IdlePolicyCore.parseThresholdMs("-5"))
        assertEquals(15 * 60_000L, IdlePolicyCore.parseThresholdMs("900000"))
        assertEquals(IdlePolicyCore.MIN_THRESHOLD_MS, IdlePolicyCore.parseThresholdMs("60000"))
        assertEquals(IdlePolicyCore.DEFAULT_THRESHOLD_MS, IdlePolicyCore.parseThresholdMs("soon"))
        assertEquals(IdlePolicyCore.DEFAULT_THRESHOLD_MS, IdlePolicyCore.parseThresholdMs(null))
    }

    // ---- sleep decision table ----------------------------------------------------------

    @Test fun idlePastTheDefaultThresholdSleeps() {
        val d = decide(element())
        assertEquals(IdlePolicyCore.Decision.Kind.SLEEP, d.kind)
        assertEquals(IdlePolicyCore.REASON_IDLE, d.reason)
        assertEquals(31 * 60_000L, d.idleMs)
    }

    @Test fun idleShorterThanTheThresholdKeepsAwake() {
        val d = decide(element(lastActivityAtMs = now - 29 * 60_000L))
        assertEquals(IdlePolicyCore.Decision.Kind.KEEP_AWAKE, d.kind)
        assertEquals(IdlePolicyCore.REASON_IDLE_SHORT, d.reason)
        assertEquals(29 * 60_000L, d.idleMs)
    }

    @Test fun exactlyAtTheThresholdSleeps() {
        val d = decide(element(lastActivityAtMs = now - IdlePolicyCore.DEFAULT_THRESHOLD_MS))
        assertEquals(IdlePolicyCore.Decision.Kind.SLEEP, d.kind)
    }

    @Test fun perElementThresholdsAreHonoredAtBothEnds() {
        // 5-minute element: idle 6 minutes sleeps, idle 4 minutes does not.
        assertEquals(
            IdlePolicyCore.Decision.Kind.SLEEP,
            decide(element(thresholdMs = IdlePolicyCore.MIN_THRESHOLD_MS, lastActivityAtMs = now - 6 * 60_000L)).kind,
        )
        assertEquals(
            IdlePolicyCore.REASON_IDLE_SHORT,
            decide(element(thresholdMs = IdlePolicyCore.MIN_THRESHOLD_MS, lastActivityAtMs = now - 4 * 60_000L)).reason,
        )
        // 24-hour element: idle 23 hours is still short.
        assertEquals(
            IdlePolicyCore.REASON_IDLE_SHORT,
            decide(element(thresholdMs = IdlePolicyCore.MAX_THRESHOLD_MS, lastActivityAtMs = now - 23 * 3_600_000L)).reason,
        )
    }

    @Test fun neverThresholdDisablesSleep() {
        val d = decide(element(thresholdMs = IdlePolicyCore.NEVER_THRESHOLD_MS, lastActivityAtMs = 0L))
        assertEquals(IdlePolicyCore.Decision.Kind.KEEP_AWAKE, d.kind)
        assertEquals(IdlePolicyCore.REASON_NEVER, d.reason)
    }

    @Test fun disabledElementNeverSleeps() {
        assertEquals(IdlePolicyCore.REASON_DISABLED, decide(element(enabled = false)).reason)
    }

    @Test fun unknownActivityNeverSleeps() {
        // Conservative rule: an element that never reported activity stays awake forever.
        val d = decide(element(lastActivityAtMs = null))
        assertEquals(IdlePolicyCore.Decision.Kind.KEEP_AWAKE, d.kind)
        assertEquals(IdlePolicyCore.REASON_UNKNOWN_ACTIVITY, d.reason)
    }

    @Test fun futureActivityTimestampClampsIdleToZero() {
        val d = decide(element(lastActivityAtMs = now + 60_000L))
        assertEquals(IdlePolicyCore.REASON_IDLE_SHORT, d.reason)
        assertEquals(0L, d.idleMs)
    }

    // ---- safe-stop / opt-in ------------------------------------------------------------

    @Test fun noSafeStopAndNoOptInKeepsAwake() {
        assertEquals(
            IdlePolicyCore.REASON_NO_SAFE_STOP,
            decide(element(safeStopDeclared = false, optIn = false)).reason,
        )
    }

    @Test fun explicitOptInSleepsWithoutASafeStopDeclaration() {
        // The stateful-DB path: Forgejo/Gitea/PostgreSQL sleep only on explicit opt-in.
        val d = decide(element(id = "postgresql", safeStopDeclared = false, optIn = true))
        assertEquals(IdlePolicyCore.Decision.Kind.SLEEP, d.kind)
    }

    // ---- permanent exceptions ------------------------------------------------------------

    @Test fun hardExemptIdsNeverSleepWhateverTheThreshold() {
        for (id in listOf("adguard", "AdGuard", " dashboard ", "mcp")) {
            val d = decide(element(id = id, thresholdMs = IdlePolicyCore.MIN_THRESHOLD_MS, lastActivityAtMs = 0L))
            assertEquals("$id", IdlePolicyCore.Decision.Kind.KEEP_AWAKE, d.kind)
            assertEquals("$id", IdlePolicyCore.REASON_EXEMPT, d.reason)
        }
        assertTrue(IdlePolicyCore.isHardExempt("adguard"))
        assertFalse(IdlePolicyCore.isHardExempt("jellyfin"))
        assertFalse(IdlePolicyCore.isHardExempt(null))
    }

    @Test fun haCriticalAndPinnedNeverSleep() {
        assertEquals(IdlePolicyCore.REASON_EXEMPT, decide(element(haCritical = true)).reason)
        assertEquals(IdlePolicyCore.REASON_PINNED, decide(element(pinned = true)).reason)
        // Exemption outranks even opt-in + long idle.
        assertEquals(
            IdlePolicyCore.REASON_PINNED,
            decide(element(pinned = true, optIn = true, safeStopDeclared = false, lastActivityAtMs = 0L)).reason,
        )
    }

    @Test fun exemptionCheckCoversInputs() {
        assertFalse(IdlePolicyCore.isExempt(element()))
        assertTrue(IdlePolicyCore.isExempt(element(id = "adguard")))
        assertTrue(IdlePolicyCore.isExempt(element(haCritical = true)))
        assertTrue(IdlePolicyCore.isExempt(element(pinned = true)))
    }

    // ---- blockers ------------------------------------------------------------------------

    @Test fun activeJobBlocksSleep() {
        val d = decide(element(), IdlePolicyCore.Blockers(jobRunning = true))
        assertEquals(IdlePolicyCore.Decision.Kind.KEEP_AWAKE, d.kind)
        assertEquals(IdlePolicyCore.REASON_ACTIVE_JOB, d.reason)
    }

    @Test fun batteryAndThermalDoNotBlockSleep() {
        // Those guards defer wakes; sleeping is itself the low-power state.
        val d = decide(
            element(),
            IdlePolicyCore.Blockers(batterySaverOrLow = true, thermalThrottled = true),
        )
        assertEquals(IdlePolicyCore.Decision.Kind.SLEEP, d.kind)
    }

    @Test fun alreadySleepingIsNotSleptAgain() {
        val d = decide(element(sleeping = true))
        assertEquals(IdlePolicyCore.Decision.Kind.KEEP_AWAKE, d.kind)
        assertEquals(IdlePolicyCore.REASON_ALREADY_SLEEPING, d.reason)
    }

    @Test fun decisionOrderExemptBeatsDisabledBeatsNever() {
        // Documented order pins: exemption masks everything below it.
        assertEquals(
            IdlePolicyCore.REASON_EXEMPT,
            decide(element(id = "adguard", enabled = false)).reason,
        )
        assertEquals(
            IdlePolicyCore.REASON_DISABLED,
            decide(element(enabled = false, thresholdMs = 0L)).reason,
        )
        assertEquals(
            IdlePolicyCore.REASON_NEVER,
            decide(element(thresholdMs = 0L, safeStopDeclared = false)).reason,
        )
        assertEquals(
            IdlePolicyCore.REASON_NO_SAFE_STOP,
            decide(element(safeStopDeclared = false), IdlePolicyCore.Blockers(jobRunning = true)).reason,
        )
    }

    @Test fun backgroundJobElementsUseTheSameRule() {
        val bg = element(kind = IdlePolicyCore.ElementKind.BACKGROUND_JOB)
        assertEquals(IdlePolicyCore.Decision.Kind.SLEEP, decide(bg).kind)
        assertEquals(
            IdlePolicyCore.REASON_UNKNOWN_ACTIVITY,
            decide(bg.copy(lastActivityAtMs = null)).reason,
        )
    }

    // ---- wake decision -------------------------------------------------------------------

    @Test fun wakeProceedsByDefault() {
        val w = IdlePolicyCore.wakeDecision(element(sleeping = true), now)
        assertTrue(w.wake)
        assertEquals(IdlePolicyCore.WakeDecision.Kind.WAKE, w.kind)
    }

    @Test fun wakeBackoffDefersUntilTheRetryInstant() {
        val next = now + 60_000L
        val early = IdlePolicyCore.wakeDecision(element(sleeping = true), now, nextRetryAtMs = next)
        assertFalse(early.wake)
        assertEquals(IdlePolicyCore.REASON_WAKE_BACKOFF, early.reason)
        val due = IdlePolicyCore.wakeDecision(element(sleeping = true), next, nextRetryAtMs = next)
        assertTrue(due.wake)
    }

    @Test fun thermalThrottlingDefersWake() {
        val w = IdlePolicyCore.wakeDecision(
            element(sleeping = true), now,
            blockers = IdlePolicyCore.Blockers(thermalThrottled = true),
        )
        assertFalse(w.wake)
        assertEquals(IdlePolicyCore.REASON_THERMAL_THROTTLE, w.reason)
    }

    @Test fun lowBatteryDefersNonCriticalWakeButNotCritical() {
        val blockers = IdlePolicyCore.Blockers(batterySaverOrLow = true)
        val deferred = IdlePolicyCore.wakeDecision(element(sleeping = true), now, blockers = blockers)
        assertFalse(deferred.wake)
        assertEquals(IdlePolicyCore.REASON_BATTERY_SAVER, deferred.reason)
        // HA-critical and DNS elements always wake: answering is their whole point.
        assertTrue(
            IdlePolicyCore.wakeDecision(element(sleeping = true, haCritical = true), now, blockers = blockers).wake,
        )
        assertTrue(
            IdlePolicyCore.wakeDecision(element(id = "adguard", sleeping = true), now, blockers = blockers).wake,
        )
    }

    @Test fun retryBackoffDoublesAndCaps() {
        assertEquals(0L, IdlePolicyCore.retryBackoffMs(0))
        assertEquals(5_000L, IdlePolicyCore.retryBackoffMs(1))
        assertEquals(10_000L, IdlePolicyCore.retryBackoffMs(2))
        assertEquals(20_000L, IdlePolicyCore.retryBackoffMs(3))
        assertEquals(IdlePolicyCore.WAKE_BACKOFF_MAX_MS, IdlePolicyCore.retryBackoffMs(20))
        assertEquals(IdlePolicyCore.WAKE_BACKOFF_MAX_MS, IdlePolicyCore.retryBackoffMs(1000))
    }

    // ---- savings helpers -------------------------------------------------------------------

    @Test fun minutesBetweenFloorsAndClamps() {
        assertEquals(0L, IdlePolicyCore.minutesBetween(now, now))
        assertEquals(0L, IdlePolicyCore.minutesBetween(now, now - 1_000L))
        assertEquals(0L, IdlePolicyCore.minutesBetween(now, now + 59_999L))
        assertEquals(1L, IdlePolicyCore.minutesBetween(now, now + 60_000L))
        assertEquals(90L, IdlePolicyCore.minutesBetween(now, now + 90 * 60_000L))
    }

    @Test fun directPortUngatedBlocksSleepEvenWhenIdleAndOptedIn() {
        // Coordination safety rule (wave 17): a module reachable by direct port URL
        // outside any wake gate stays ineligible until a gateway wake path exists.
        val blocked = decide(element(directPortUngated = true, optIn = true))
        assertEquals(IdlePolicyCore.Decision.Kind.KEEP_AWAKE, blocked.kind)
        assertEquals(IdlePolicyCore.REASON_DIRECT_PORT, blocked.reason)
        // Same element without the flag sleeps (guard is the only difference).
        assertEquals(IdlePolicyCore.Decision.Kind.SLEEP, decide(element(optIn = true)).kind)
    }

    @Test fun ramHoursSavedScalesWithResidentAndDuration() {
        // 512 MB resident asleep for 2 hours ≈ 1024 MB-hours.
        assertEquals(1024.0, IdlePolicyCore.ramHoursSaved(512.0, now, now + 2 * 3_600_000L), 0.001)
        assertEquals(0.0, IdlePolicyCore.ramHoursSaved(0.0, now, now + 3_600_000L), 0.001)
        assertEquals(0.0, IdlePolicyCore.ramHoursSaved(512.0, now, now), 0.001)
        assertEquals(0.0, IdlePolicyCore.ramHoursSaved(-1.0, now, now + 3_600_000L), 0.001)
        assertEquals(0.0, IdlePolicyCore.ramHoursSaved(512.0, now + 1_000L, now), 0.001)
    }
}
