package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifyPolicyCoreTest {

    private fun decide(
        service: String? = "jellyfin",
        category: NotifyPolicyCore.Category = NotifyPolicyCore.Category.SERVICE,
        severity: NotifyPolicyCore.Severity = NotifyPolicyCore.Severity.INFO,
        policy: NotifyPolicyCore.Policy = NotifyPolicyCore.Policy.ALL,
        silentMode: Boolean = false,
        critical: Boolean = false,
    ) = NotifyPolicyCore.decide(NotifyPolicyCore.Input(
        service = service, category = category, severity = severity,
        policy = policy, silentMode = silentMode, critical = critical,
    ))

    // ===== parsers =========================================================================

    @Test fun parsePolicyIsTolerantAndDefaultsToAll() {
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.parsePolicy("all"))
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.parsePolicy(" ALL "))
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.parsePolicy("everything"))
        assertEquals(NotifyPolicyCore.Policy.ERRORS_ONLY, NotifyPolicyCore.parsePolicy("errors"))
        assertEquals(NotifyPolicyCore.Policy.ERRORS_ONLY, NotifyPolicyCore.parsePolicy("errors-only"))
        assertEquals(NotifyPolicyCore.Policy.ERRORS_ONLY, NotifyPolicyCore.parsePolicy("ERRORS_ONLY"))
        assertEquals(NotifyPolicyCore.Policy.ERRORS_ONLY, NotifyPolicyCore.parsePolicy("error"))
        assertEquals(NotifyPolicyCore.Policy.NEVER, NotifyPolicyCore.parsePolicy("never"))
        assertEquals(NotifyPolicyCore.Policy.NEVER, NotifyPolicyCore.parsePolicy(" NEVER "))
        assertEquals(NotifyPolicyCore.Policy.NEVER, NotifyPolicyCore.parsePolicy("none"))
        assertEquals(NotifyPolicyCore.Policy.NEVER, NotifyPolicyCore.parsePolicy("off"))
        assertEquals(NotifyPolicyCore.Policy.NEVER, NotifyPolicyCore.parsePolicy("muted"))
        // Defaults: null, blank and unknown keep today's notify-everything behaviour.
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.parsePolicy(null))
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.parsePolicy(""))
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.parsePolicy("sometimes"))
        for (p in NotifyPolicyCore.Policy.entries) {
            assertEquals(p, NotifyPolicyCore.parsePolicy(p.wireName))
        }
    }

    @Test fun parseSeverityIsTolerantAndDefaultsToInfo() {
        assertEquals(NotifyPolicyCore.Severity.INFO, NotifyPolicyCore.parseSeverity("info"))
        assertEquals(NotifyPolicyCore.Severity.WARNING, NotifyPolicyCore.parseSeverity("warning"))
        assertEquals(NotifyPolicyCore.Severity.WARNING, NotifyPolicyCore.parseSeverity("WARN"))
        assertEquals(NotifyPolicyCore.Severity.CRITICAL, NotifyPolicyCore.parseSeverity("critical"))
        assertEquals(NotifyPolicyCore.Severity.CRITICAL, NotifyPolicyCore.parseSeverity("error"))
        assertEquals(NotifyPolicyCore.Severity.CRITICAL, NotifyPolicyCore.parseSeverity("failed"))
        assertEquals(NotifyPolicyCore.Severity.INFO, NotifyPolicyCore.parseSeverity(null))
        assertEquals(NotifyPolicyCore.Severity.INFO, NotifyPolicyCore.parseSeverity(""))
        assertEquals(NotifyPolicyCore.Severity.INFO, NotifyPolicyCore.parseSeverity("bogus"))
        assertTrue(NotifyPolicyCore.Severity.CRITICAL.rank > NotifyPolicyCore.Severity.WARNING.rank)
        assertTrue(NotifyPolicyCore.Severity.WARNING.rank > NotifyPolicyCore.Severity.INFO.rank)
        // Ids line up with NotifyCore.Severity, so a known event parses identically in both.
        for (s in NotifyPolicyCore.Severity.entries) {
            assertEquals(s, NotifyPolicyCore.parseSeverity(s.wireName))
        }
    }

    // ===== category, channel, importance ===================================================

    @Test fun categoryOfMapsEventFamiliesInFixedOrder() {
        assertEquals(NotifyPolicyCore.Category.UPDATES, NotifyPolicyCore.categoryOf("updates.available"))
        assertEquals(NotifyPolicyCore.Category.UPDATES, NotifyPolicyCore.categoryOf("UPDATES.AVAILABLE"))
        // Progress inside an update/backup/cluster family stays with its owning family rules:
        // only a bare progress id (no backup/cluster) is the progress category.
        assertEquals(NotifyPolicyCore.Category.PROGRESS, NotifyPolicyCore.categoryOf("updates.progress"))
        assertEquals(NotifyPolicyCore.Category.PROGRESS, NotifyPolicyCore.categoryOf("download.progress"))
        assertEquals(NotifyPolicyCore.Category.BACKUP, NotifyPolicyCore.categoryOf("backup.failed"))
        assertEquals(NotifyPolicyCore.Category.BACKUP, NotifyPolicyCore.categoryOf("backup.progress"))
        assertEquals(NotifyPolicyCore.Category.CLUSTER, NotifyPolicyCore.categoryOf("cluster.member.down"))
        assertEquals(NotifyPolicyCore.Category.POWER, NotifyPolicyCore.categoryOf("battery.low"))
        assertEquals(NotifyPolicyCore.Category.POWER, NotifyPolicyCore.categoryOf("power.connected"))
        assertEquals(NotifyPolicyCore.Category.CAMERA, NotifyPolicyCore.categoryOf("camera.motion"))
        assertEquals(NotifyPolicyCore.Category.SERVICE, NotifyPolicyCore.categoryOf("server.started"))
        assertEquals(NotifyPolicyCore.Category.SERVICE, NotifyPolicyCore.categoryOf("job.failed"))
        assertEquals(NotifyPolicyCore.Category.SERVICE, NotifyPolicyCore.categoryOf("module.down"))
        assertEquals(NotifyPolicyCore.Category.SERVICE, NotifyPolicyCore.categoryOf("service.jellyfin.down"))
        assertEquals(NotifyPolicyCore.Category.OTHER, NotifyPolicyCore.categoryOf(null))
        assertEquals(NotifyPolicyCore.Category.OTHER, NotifyPolicyCore.categoryOf(""))
        assertEquals(NotifyPolicyCore.Category.OTHER, NotifyPolicyCore.categoryOf("weird"))
    }

    @Test fun channelIdsReuseExistingOnesAndSlugPerServiceChannels() {
        assertEquals("updates", NotifyPolicyCore.channelId(NotifyPolicyCore.Category.UPDATES))
        assertEquals("updates_progress", NotifyPolicyCore.channelId(NotifyPolicyCore.Category.PROGRESS))
        assertEquals("backup", NotifyPolicyCore.channelId(NotifyPolicyCore.Category.BACKUP))
        assertEquals("cluster", NotifyPolicyCore.channelId(NotifyPolicyCore.Category.CLUSTER))
        assertEquals("power", NotifyPolicyCore.channelId(NotifyPolicyCore.Category.POWER))
        assertEquals("camera", NotifyPolicyCore.channelId(NotifyPolicyCore.Category.CAMERA))
        assertEquals("other", NotifyPolicyCore.channelId(NotifyPolicyCore.Category.OTHER))
        assertEquals("service-jellyfin", NotifyPolicyCore.channelId(NotifyPolicyCore.Category.SERVICE, "jellyfin"))
        assertEquals("service-jelly-fin", NotifyPolicyCore.channelId(NotifyPolicyCore.Category.SERVICE, " Jelly Fin! "))
        assertEquals("service", NotifyPolicyCore.channelId(NotifyPolicyCore.Category.SERVICE, null))
        assertEquals("service", NotifyPolicyCore.channelId(NotifyPolicyCore.Category.SERVICE, "  "))
    }

    @Test fun importanceTableMatchesExistingChannels() {
        // Progress never exceeds LOW, even at warning severity.
        assertEquals(
            NotifyPolicyCore.Importance.LOW,
            NotifyPolicyCore.importance(NotifyPolicyCore.Category.PROGRESS, NotifyPolicyCore.Severity.WARNING),
        )
        assertEquals(
            NotifyPolicyCore.Importance.HIGH,
            NotifyPolicyCore.importance(NotifyPolicyCore.Category.UPDATES, NotifyPolicyCore.Severity.CRITICAL),
        )
        assertEquals(
            NotifyPolicyCore.Importance.HIGH,
            NotifyPolicyCore.importance(NotifyPolicyCore.Category.SERVICE, NotifyPolicyCore.Severity.CRITICAL),
        )
        assertEquals(
            NotifyPolicyCore.Importance.DEFAULT,
            NotifyPolicyCore.importance(NotifyPolicyCore.Category.UPDATES, NotifyPolicyCore.Severity.WARNING),
        )
        assertEquals(
            NotifyPolicyCore.Importance.LOW,
            NotifyPolicyCore.importance(NotifyPolicyCore.Category.SERVICE, NotifyPolicyCore.Severity.INFO),
        )
    }

    @Test fun criticalListIsExplicitAndTolerant() {
        assertTrue(NotifyPolicyCore.isCriticalEvent("job.failed"))
        assertTrue(NotifyPolicyCore.isCriticalEvent(" JOB.FAILED "))
        assertFalse(NotifyPolicyCore.isCriticalEvent("updates.available"))
        assertFalse(NotifyPolicyCore.isCriticalEvent(null))
        assertFalse(NotifyPolicyCore.isCriticalEvent(""))
        assertEquals(setOf("job.failed"), NotifyPolicyCore.CRITICAL_EVENTS)
    }

    // ===== the silent x policy x severity decision matrix ==================================

    @Test fun globalSilentSuppressesEverythingButKeepsTheRecord() {
        val info = decide(silentMode = true)
        assertEquals(NotifyPolicyCore.Outcome.SUPPRESS_SILENT, info.outcome)
        assertEquals(NotifyPolicyCore.REASON_SILENT_MODE, info.reason)
        assertFalse(info.notify)
        assertTrue(info.logInApp)

        // Global silent outranks per-service policy, whatever the severity.
        val never = decide(
            severity = NotifyPolicyCore.Severity.WARNING,
            policy = NotifyPolicyCore.Policy.NEVER, silentMode = true,
        )
        assertEquals(NotifyPolicyCore.Outcome.SUPPRESS_SILENT, never.outcome)
        assertEquals(NotifyPolicyCore.REASON_SILENT_MODE, never.reason)

        val errorsOnlyCritical = decide(
            severity = NotifyPolicyCore.Severity.CRITICAL,
            policy = NotifyPolicyCore.Policy.ERRORS_ONLY, silentMode = true,
        )
        assertEquals(NotifyPolicyCore.Outcome.SUPPRESS_SILENT, errorsOnlyCritical.outcome)
        assertTrue(errorsOnlyCritical.logInApp)
    }

    @Test fun criticalEventsUnderSilentAreLoggedNotInterrupting() {
        val flagged = decide(
            severity = NotifyPolicyCore.Severity.CRITICAL, silentMode = true, critical = true,
        )
        assertEquals(NotifyPolicyCore.Outcome.SUPPRESS_SILENT, flagged.outcome)
        assertEquals(NotifyPolicyCore.REASON_SILENT_CRITICAL, flagged.reason)
        assertFalse(flagged.notify)
        assertTrue(flagged.logInApp)

        // Through the event-id overload, job.failed is on the critical list automatically.
        val listed = NotifyPolicyCore.decide(
            "jellyfin", "job.failed", NotifyPolicyCore.Severity.CRITICAL,
            NotifyPolicyCore.Policy.ALL, silentMode = true,
        )
        assertEquals(NotifyPolicyCore.REASON_SILENT_CRITICAL, listed.reason)
        assertEquals(NotifyPolicyCore.Category.SERVICE, listed.category)
        assertEquals("service-jellyfin", listed.channelId)

        val unlisted = NotifyPolicyCore.decide(
            "jellyfin", "updates.available", NotifyPolicyCore.Severity.WARNING,
            NotifyPolicyCore.Policy.ALL, silentMode = true,
        )
        assertEquals(NotifyPolicyCore.REASON_SILENT_MODE, unlisted.reason)
        assertEquals("updates", unlisted.channelId)
    }

    @Test fun policyNeverSuppressesEvenCriticalButStillLogs() {
        val muted = decide(
            severity = NotifyPolicyCore.Severity.CRITICAL,
            policy = NotifyPolicyCore.Policy.NEVER, critical = true,
        )
        assertEquals(NotifyPolicyCore.Outcome.SUPPRESS_POLICY, muted.outcome)
        assertEquals(NotifyPolicyCore.REASON_POLICY_NEVER, muted.reason)
        assertFalse(muted.notify)
        assertTrue(muted.logInApp)

        val mutedInfo = decide(policy = NotifyPolicyCore.Policy.NEVER)
        assertEquals(NotifyPolicyCore.Outcome.SUPPRESS_POLICY, mutedInfo.outcome)
    }

    @Test fun errorsOnlySuppressesInfoAndPassesWarningsUp() {
        val info = decide(policy = NotifyPolicyCore.Policy.ERRORS_ONLY)
        assertEquals(NotifyPolicyCore.Outcome.SUPPRESS_POLICY, info.outcome)
        assertEquals(NotifyPolicyCore.REASON_POLICY_ERRORS_ONLY, info.reason)
        assertTrue(info.logInApp)

        val warning = decide(
            severity = NotifyPolicyCore.Severity.WARNING, policy = NotifyPolicyCore.Policy.ERRORS_ONLY,
        )
        assertEquals(NotifyPolicyCore.Outcome.NOTIFY, warning.outcome)
        assertEquals(NotifyPolicyCore.REASON_OK, warning.reason)

        val critical = decide(
            severity = NotifyPolicyCore.Severity.CRITICAL, policy = NotifyPolicyCore.Policy.ERRORS_ONLY,
        )
        assertEquals(NotifyPolicyCore.Outcome.NOTIFY, critical.outcome)
    }

    @Test fun allPolicyNotifiesAtEverySeverityWithChannelAndImportance() {
        val info = decide()
        assertEquals(NotifyPolicyCore.Outcome.NOTIFY, info.outcome)
        assertEquals(NotifyPolicyCore.REASON_OK, info.reason)
        assertTrue(info.notify)
        assertTrue(info.logInApp)
        assertEquals("service-jellyfin", info.channelId)
        assertEquals(NotifyPolicyCore.Importance.LOW, info.importance)

        val warning = decide(severity = NotifyPolicyCore.Severity.WARNING)
        assertEquals(NotifyPolicyCore.Importance.DEFAULT, warning.importance)

        val critical = decide(severity = NotifyPolicyCore.Severity.CRITICAL)
        assertEquals(NotifyPolicyCore.Importance.HIGH, critical.importance)

        val progress = decide(
            category = NotifyPolicyCore.Category.PROGRESS, severity = NotifyPolicyCore.Severity.WARNING,
        )
        assertEquals(NotifyPolicyCore.Outcome.NOTIFY, progress.outcome)
        assertEquals("updates_progress", progress.channelId)
        assertEquals(NotifyPolicyCore.Importance.LOW, progress.importance)
    }

    @Test fun fullMatrixWithoutSilentMode() {
        // service x silent(false) x critical(false): policy alone decides, by severity.
        val expected = listOf(
            Triple(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.Severity.INFO, NotifyPolicyCore.Outcome.NOTIFY),
            Triple(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.Severity.WARNING, NotifyPolicyCore.Outcome.NOTIFY),
            Triple(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.Severity.CRITICAL, NotifyPolicyCore.Outcome.NOTIFY),
            Triple(
                NotifyPolicyCore.Policy.ERRORS_ONLY, NotifyPolicyCore.Severity.INFO,
                NotifyPolicyCore.Outcome.SUPPRESS_POLICY,
            ),
            Triple(
                NotifyPolicyCore.Policy.ERRORS_ONLY, NotifyPolicyCore.Severity.WARNING,
                NotifyPolicyCore.Outcome.NOTIFY,
            ),
            Triple(
                NotifyPolicyCore.Policy.ERRORS_ONLY, NotifyPolicyCore.Severity.CRITICAL,
                NotifyPolicyCore.Outcome.NOTIFY,
            ),
            Triple(
                NotifyPolicyCore.Policy.NEVER, NotifyPolicyCore.Severity.INFO,
                NotifyPolicyCore.Outcome.SUPPRESS_POLICY,
            ),
            Triple(
                NotifyPolicyCore.Policy.NEVER, NotifyPolicyCore.Severity.WARNING,
                NotifyPolicyCore.Outcome.SUPPRESS_POLICY,
            ),
            Triple(
                NotifyPolicyCore.Policy.NEVER, NotifyPolicyCore.Severity.CRITICAL,
                NotifyPolicyCore.Outcome.SUPPRESS_POLICY,
            ),
        )
        for ((policy, severity, outcome) in expected) {
            val d = decide(policy = policy, severity = severity)
            assertEquals(outcome, d.outcome)
            assertEquals(outcome == NotifyPolicyCore.Outcome.NOTIFY, d.notify)
            assertTrue(d.logInApp)
        }
    }

    // ===== per-service policy lookup ========================================================

    @Test fun policiesFromNormalisesKeysDeterministically() {
        val parsed = NotifyPolicyCore.policiesFrom(mapOf(
            " Jellyfin " to "never",
            "adguard" to "errors_only",
            "" to "never",
            "tailscale" to "bogus",
        ))
        assertEquals(NotifyPolicyCore.Policy.NEVER, parsed["jellyfin"])
        assertEquals(NotifyPolicyCore.Policy.ERRORS_ONLY, parsed["adguard"])
        assertEquals(NotifyPolicyCore.Policy.ALL, parsed["tailscale"])
        assertFalse("" in parsed)
        assertEquals(listOf("adguard", "jellyfin", "tailscale"), parsed.keys.toList())
    }

    @Test fun silencingOneServiceLeavesOtherServicesIntact() {
        val policies = NotifyPolicyCore.policiesFrom(mapOf(
            "jellyfin" to "never",
            "adguard" to "all",
        ))
        assertEquals(NotifyPolicyCore.Policy.NEVER, NotifyPolicyCore.policyFor("jellyfin", policies))
        assertEquals(NotifyPolicyCore.Policy.NEVER, NotifyPolicyCore.policyFor(" Jellyfin ", policies))
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.policyFor("adguard", policies))
        // Unconfigured services keep today's behaviour.
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.policyFor("tailscale", policies))
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.policyFor(null, policies))
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.policyFor("  ", policies))
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.policyFor("jellyfin", emptyMap()))

        val silenced = decide(service = "jellyfin", policy = NotifyPolicyCore.policyFor("jellyfin", policies))
        assertEquals(NotifyPolicyCore.Outcome.SUPPRESS_POLICY, silenced.outcome)

        val intact = decide(service = "adguard", policy = NotifyPolicyCore.policyFor("adguard", policies))
        assertEquals(NotifyPolicyCore.Outcome.NOTIFY, intact.outcome)
        assertEquals("service-adguard", intact.channelId)
    }

    @Test fun decideRawToleratesBrokenSeverityAndPolicyStrings() {
        val defaults = NotifyPolicyCore.decideRaw("jellyfin", "server.started", "bogus", "bogus", silentMode = false)
        assertEquals(NotifyPolicyCore.Outcome.NOTIFY, defaults.outcome)
        assertEquals(NotifyPolicyCore.Category.SERVICE, defaults.category)

        val muted = NotifyPolicyCore.decideRaw("jellyfin", "server.started", "info", "never", silentMode = false)
        assertEquals(NotifyPolicyCore.Outcome.SUPPRESS_POLICY, muted.outcome)
        assertEquals(NotifyPolicyCore.REASON_POLICY_NEVER, muted.reason)

        val errorPasses = NotifyPolicyCore.decideRaw(
            "jellyfin", "job.failed", "error", "errors-only", silentMode = false,
        )
        assertEquals(NotifyPolicyCore.Outcome.NOTIFY, errorPasses.outcome)
        assertEquals(NotifyPolicyCore.Importance.HIGH, errorPasses.importance)

        val silentRaw = NotifyPolicyCore.decideRaw("jellyfin", "job.done", null, null, silentMode = true)
        assertEquals(NotifyPolicyCore.Outcome.SUPPRESS_SILENT, silentRaw.outcome)
        assertTrue(silentRaw.logInApp)
    }

    @Test fun outcomeAndReasonStringsAreStable() {
        assertEquals("notify", NotifyPolicyCore.Outcome.NOTIFY.wireName)
        assertEquals("suppress-silent", NotifyPolicyCore.Outcome.SUPPRESS_SILENT.wireName)
        assertEquals("suppress-policy", NotifyPolicyCore.Outcome.SUPPRESS_POLICY.wireName)
        assertEquals("ok", NotifyPolicyCore.REASON_OK)
        assertEquals("silent-mode", NotifyPolicyCore.REASON_SILENT_MODE)
        assertEquals("silent-critical", NotifyPolicyCore.REASON_SILENT_CRITICAL)
        assertEquals("policy-never", NotifyPolicyCore.REASON_POLICY_NEVER)
        assertEquals("policy-errors-only", NotifyPolicyCore.REASON_POLICY_ERRORS_ONLY)
        assertEquals("all", NotifyPolicyCore.Policy.ALL.wireName)
        assertEquals("errors", NotifyPolicyCore.Policy.ERRORS_ONLY.wireName)
        assertEquals("never", NotifyPolicyCore.Policy.NEVER.wireName)
    }
}
