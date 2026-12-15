package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceControlCoreTest {

    private fun input(
        service: String = "jellyfin",
        state: ServiceControlCore.ServiceState = ServiceControlCore.ServiceState.RUNNING,
        action: ServiceControlCore.Action = ServiceControlCore.Action.START,
        surface: ServiceControlCore.Surface = ServiceControlCore.Surface.APP,
        protectedService: Boolean = false,
        hasPassword: Boolean = false,
        protectionKnown: Boolean = true,
        daemonPresent: Boolean = true,
        installed: Boolean = true,
        moduleOff: Boolean = false,
        stoppedByUser: Boolean = false,
        serverOff: Boolean = false,
        tier: ServiceControlCore.PrivilegeTier = ServiceControlCore.PrivilegeTier.PLAIN,
    ) = ServiceControlCore.Input(
        service, state, action, surface, protectedService, hasPassword, protectionKnown,
        daemonPresent, installed, moduleOff, stoppedByUser, serverOff, tier,
    )

    // ===== parsers =========================================================================

    @Test fun parseStateIsTolerantAndDefaultsToUnknown() {
        assertEquals(ServiceControlCore.ServiceState.RUNNING, ServiceControlCore.parseState("running"))
        assertEquals(ServiceControlCore.ServiceState.RUNNING, ServiceControlCore.parseState(" RUNNING "))
        assertEquals(ServiceControlCore.ServiceState.RUNNING, ServiceControlCore.parseState("up"))
        assertEquals(ServiceControlCore.ServiceState.STARTING, ServiceControlCore.parseState("starting"))
        assertEquals(ServiceControlCore.ServiceState.BACKOFF, ServiceControlCore.parseState("backoff"))
        assertEquals(ServiceControlCore.ServiceState.BACKOFF, ServiceControlCore.parseState("BACKOFF"))
        assertEquals(ServiceControlCore.ServiceState.BACKOFF, ServiceControlCore.parseState("restarting"))
        assertEquals(ServiceControlCore.ServiceState.ERROR, ServiceControlCore.parseState("error"))
        assertEquals(ServiceControlCore.ServiceState.ERROR, ServiceControlCore.parseState("failed"))
        assertEquals(ServiceControlCore.ServiceState.STOPPED, ServiceControlCore.parseState("stopped"))
        assertEquals(ServiceControlCore.ServiceState.STOPPED, ServiceControlCore.parseState("off"))
        assertEquals(ServiceControlCore.ServiceState.NOT_INSTALLED, ServiceControlCore.parseState("not-installed"))
        assertEquals(ServiceControlCore.ServiceState.NOT_INSTALLED, ServiceControlCore.parseState("not_installed"))
        // Defaults: null, blank and unknown are UNKNOWN, never a guessed live state.
        assertEquals(ServiceControlCore.ServiceState.UNKNOWN, ServiceControlCore.parseState(null))
        assertEquals(ServiceControlCore.ServiceState.UNKNOWN, ServiceControlCore.parseState(""))
        assertEquals(ServiceControlCore.ServiceState.UNKNOWN, ServiceControlCore.parseState("  "))
        assertEquals(ServiceControlCore.ServiceState.UNKNOWN, ServiceControlCore.parseState("weird"))
        for (s in ServiceControlCore.ServiceState.entries) {
            assertEquals(s, ServiceControlCore.parseState(s.wireName))
        }
    }

    @Test fun parseActionAcceptsRoadmapAndToggleSpellingsButRejectsUnknown() {
        assertEquals(ServiceControlCore.Action.START, ServiceControlCore.parseAction("start"))
        assertEquals(ServiceControlCore.Action.START, ServiceControlCore.parseAction(" START "))
        assertEquals(ServiceControlCore.Action.START, ServiceControlCore.parseAction("startNow"))
        assertEquals(ServiceControlCore.Action.START, ServiceControlCore.parseAction("start_now"))
        assertEquals(ServiceControlCore.Action.START, ServiceControlCore.parseAction("on"))
        assertEquals(ServiceControlCore.Action.START, ServiceControlCore.parseAction("enable"))
        assertEquals(ServiceControlCore.Action.STOP, ServiceControlCore.parseAction("stop"))
        assertEquals(ServiceControlCore.Action.STOP, ServiceControlCore.parseAction("stopNow"))
        assertEquals(ServiceControlCore.Action.STOP, ServiceControlCore.parseAction("off"))
        assertEquals(ServiceControlCore.Action.STOP, ServiceControlCore.parseAction("disable"))
        assertEquals(ServiceControlCore.Action.RESTART, ServiceControlCore.parseAction("restart"))
        assertEquals(ServiceControlCore.Action.RESTART, ServiceControlCore.parseAction("RESTART"))
        assertEquals(ServiceControlCore.Action.TOGGLE, ServiceControlCore.parseAction("toggle"))
        assertEquals(ServiceControlCore.Action.TOGGLE, ServiceControlCore.parseAction("switch"))
        // Unknown actions are not guessed.
        assertNull(ServiceControlCore.parseAction(null))
        assertNull(ServiceControlCore.parseAction(""))
        assertNull(ServiceControlCore.parseAction("explode"))
        assertNull(ServiceControlCore.parseAction("start-stop"))
    }

    @Test fun parseSurfaceAndTierAreTolerantWithSafeDefaults() {
        assertEquals(ServiceControlCore.Surface.APP, ServiceControlCore.parseSurface("app"))
        assertEquals(ServiceControlCore.Surface.APP, ServiceControlCore.parseSurface(null))
        assertEquals(ServiceControlCore.Surface.APP, ServiceControlCore.parseSurface("bogus"))
        assertEquals(ServiceControlCore.Surface.WEBVIEW, ServiceControlCore.parseSurface("webview"))
        assertEquals(ServiceControlCore.Surface.WEBVIEW, ServiceControlCore.parseSurface("Dashboard"))
        assertEquals(ServiceControlCore.Surface.CLUSTER, ServiceControlCore.parseSurface("cluster"))
        assertEquals(ServiceControlCore.Surface.CLUSTER, ServiceControlCore.parseSurface("member"))

        assertEquals(ServiceControlCore.PrivilegeTier.PLAIN, ServiceControlCore.parsePrivilegeTier("plain"))
        assertEquals(ServiceControlCore.PrivilegeTier.SHIZUKU, ServiceControlCore.parsePrivilegeTier("shizuku"))
        assertEquals(ServiceControlCore.PrivilegeTier.SHIZUKU, ServiceControlCore.parsePrivilegeTier("local-adb"))
        assertEquals(ServiceControlCore.PrivilegeTier.DEVICE_OWNER, ServiceControlCore.parsePrivilegeTier("device_owner"))
        assertEquals(ServiceControlCore.PrivilegeTier.ROOT, ServiceControlCore.parsePrivilegeTier("root"))
        // Raw unknown tiers fail closed to NONE.
        assertEquals(ServiceControlCore.PrivilegeTier.NONE, ServiceControlCore.parsePrivilegeTier(null))
        assertEquals(ServiceControlCore.PrivilegeTier.NONE, ServiceControlCore.parsePrivilegeTier(""))
        assertEquals(ServiceControlCore.PrivilegeTier.NONE, ServiceControlCore.parsePrivilegeTier("bogus"))
        assertTrue(ServiceControlCore.PrivilegeTier.ROOT.rank > ServiceControlCore.PrivilegeTier.PLAIN.rank)
        assertTrue(ServiceControlCore.PrivilegeTier.PLAIN.rank > ServiceControlCore.PrivilegeTier.NONE.rank)
    }

    // ===== toggle + switch state ===========================================================

    @Test fun toggleStopsALiveSwitchAndStartsEverythingElse() {
        val on = ServiceControlCore.ServiceState.RUNNING
        assertEquals(ServiceControlCore.Action.STOP, ServiceControlCore.resolveAction(ServiceControlCore.Action.TOGGLE, on))
        assertEquals(
            ServiceControlCore.Action.STOP,
            ServiceControlCore.resolveAction(ServiceControlCore.Action.TOGGLE, ServiceControlCore.ServiceState.STARTING),
        )
        // BACKOFF renders switch-on, so toggling it stops the crash loop.
        assertEquals(
            ServiceControlCore.Action.STOP,
            ServiceControlCore.resolveAction(ServiceControlCore.Action.TOGGLE, ServiceControlCore.ServiceState.BACKOFF),
        )
        assertEquals(
            ServiceControlCore.Action.START,
            ServiceControlCore.resolveAction(ServiceControlCore.Action.TOGGLE, ServiceControlCore.ServiceState.STOPPED),
        )
        assertEquals(
            ServiceControlCore.Action.START,
            ServiceControlCore.resolveAction(ServiceControlCore.Action.TOGGLE, ServiceControlCore.ServiceState.ERROR),
        )
        assertEquals(
            ServiceControlCore.Action.START,
            ServiceControlCore.resolveAction(ServiceControlCore.Action.TOGGLE, ServiceControlCore.ServiceState.UNKNOWN),
        )
        // Module-off / user-stopped render off even if the daemon last reported running.
        assertEquals(
            ServiceControlCore.Action.START,
            ServiceControlCore.resolveAction(ServiceControlCore.Action.TOGGLE, on, moduleOff = true),
        )
        assertEquals(
            ServiceControlCore.Action.START,
            ServiceControlCore.resolveAction(ServiceControlCore.Action.TOGGLE, on, stoppedByUser = true),
        )
        // Non-toggle actions pass through untouched.
        assertEquals(
            ServiceControlCore.Action.RESTART,
            ServiceControlCore.resolveAction(ServiceControlCore.Action.RESTART, ServiceControlCore.ServiceState.STOPPED),
        )
    }

    @Test fun switchOnReflectsEffectiveStateOnly() {
        assertTrue(ServiceControlCore.switchOn(ServiceControlCore.ServiceState.RUNNING))
        assertTrue(ServiceControlCore.switchOn(ServiceControlCore.ServiceState.STARTING))
        assertTrue(ServiceControlCore.switchOn(ServiceControlCore.ServiceState.BACKOFF))
        assertFalse(ServiceControlCore.switchOn(ServiceControlCore.ServiceState.STOPPED))
        assertFalse(ServiceControlCore.switchOn(ServiceControlCore.ServiceState.ERROR))
        assertFalse(ServiceControlCore.switchOn(ServiceControlCore.ServiceState.UNKNOWN))
        assertFalse(ServiceControlCore.switchOn(ServiceControlCore.ServiceState.NOT_INSTALLED))
        assertFalse(ServiceControlCore.switchOn(ServiceControlCore.ServiceState.RUNNING, moduleOff = true))
        assertFalse(ServiceControlCore.switchOn(ServiceControlCore.ServiceState.RUNNING, stoppedByUser = true))
        assertFalse(ServiceControlCore.switchOn(ServiceControlCore.ServiceState.RUNNING, installed = false))
    }

    // ===== allowed transports ==============================================================

    @Test fun appWithDaemonUsesTheDirectSeam() {
        val stop = ServiceControlCore.decide(input(action = ServiceControlCore.Action.STOP))
        assertEquals(ServiceControlCore.Kind.ALLOW, stop.kind)
        assertEquals(ServiceControlCore.Transport.DIRECT, stop.transport)
        assertEquals(ServiceControlCore.REASON_OK, stop.reason)
        assertTrue(stop.allowed)
        assertTrue(stop.switchOn)

        val start = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.STOPPED, action = ServiceControlCore.Action.START,
        ))
        assertEquals(ServiceControlCore.Kind.ALLOW, start.kind)
        assertEquals(ServiceControlCore.Transport.DIRECT, start.transport)
        assertFalse(start.switchOn)

        val restart = ServiceControlCore.decide(input(action = ServiceControlCore.Action.RESTART))
        assertEquals(ServiceControlCore.Kind.ALLOW, restart.kind)
        assertEquals(ServiceControlCore.Transport.DIRECT, restart.transport)
        assertEquals(ServiceControlCore.Action.RESTART, restart.action)
    }

    @Test fun webviewAndClusterAlwaysUseTheApiPath() {
        val web = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.STOPPED,
            action = ServiceControlCore.Action.START,
            surface = ServiceControlCore.Surface.WEBVIEW,
            daemonPresent = false,
        ))
        assertEquals(ServiceControlCore.Kind.ALLOW, web.kind)
        assertEquals(ServiceControlCore.Transport.API, web.transport)

        val cluster = ServiceControlCore.decide(input(
            action = ServiceControlCore.Action.STOP, surface = ServiceControlCore.Surface.CLUSTER,
        ))
        assertEquals(ServiceControlCore.Kind.ALLOW, cluster.kind)
        assertEquals(ServiceControlCore.Transport.API, cluster.transport)
    }

    @Test fun backoffRowsStayLiveAndToggleToStop() {
        val toggled = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.BACKOFF, action = ServiceControlCore.Action.TOGGLE,
        ))
        assertEquals(ServiceControlCore.Kind.ALLOW, toggled.kind)
        assertEquals(ServiceControlCore.Action.STOP, toggled.action)
        assertEquals(ServiceControlCore.Transport.DIRECT, toggled.transport)
        assertTrue(toggled.switchOn)

        val started = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.BACKOFF, action = ServiceControlCore.Action.START,
        ))
        assertEquals(ServiceControlCore.Kind.ALLOW, started.kind)
        assertEquals(ServiceControlCore.Action.START, started.action)
    }

    @Test fun daemonAbsentStartIsTheOneJustifiedServerRestart() {
        val fallback = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.STOPPED,
            action = ServiceControlCore.Action.START,
            daemonPresent = false,
        ))
        assertEquals(ServiceControlCore.Kind.ALLOW, fallback.kind)
        assertEquals(ServiceControlCore.Transport.SERVER_RESTART, fallback.transport)
        assertEquals(ServiceControlCore.REASON_DAEMON_ABSENT, fallback.reason)

        val unknown = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.UNKNOWN,
            action = ServiceControlCore.Action.START,
            daemonPresent = false,
        ))
        assertEquals(ServiceControlCore.Transport.SERVER_RESTART, unknown.transport)
        assertEquals(ServiceControlCore.REASON_DAEMON_ABSENT, unknown.reason)

        // Module-off names its own reason on the same fallback.
        val moduleOff = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.STOPPED,
            action = ServiceControlCore.Action.START,
            daemonPresent = false,
            moduleOff = true,
        ))
        assertEquals(ServiceControlCore.Transport.SERVER_RESTART, moduleOff.transport)
        assertEquals(ServiceControlCore.REASON_MODULE_OFF, moduleOff.reason)

        // The fallback is START-only: stopping an absent, stopped daemon is already-stopped.
        val stop = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.STOPPED,
            action = ServiceControlCore.Action.STOP,
            daemonPresent = false,
        ))
        assertEquals(ServiceControlCore.Kind.DENY, stop.kind)
        assertEquals(ServiceControlCore.REASON_ALREADY_STOPPED, stop.reason)
    }

    // ===== protection gate =================================================================

    @Test fun protectedServicesAskExactlyOnceAndNeverUseTheDirectSeam() {
        for (surface in ServiceControlCore.Surface.entries) {
            val ask = ServiceControlCore.decide(input(
                action = ServiceControlCore.Action.STOP, surface = surface, protectedService = true,
            ))
            assertEquals(ServiceControlCore.Kind.NEEDS_PASSWORD, ask.kind)
            assertEquals(ServiceControlCore.Transport.API, ask.transport)
            assertEquals(ServiceControlCore.REASON_NEEDS_PASSWORD, ask.reason)
            assertTrue(ask.needsPassword)
            assertFalse(ask.allowed)

            val allowed = ServiceControlCore.decide(input(
                action = ServiceControlCore.Action.STOP, surface = surface,
                protectedService = true, hasPassword = true,
            ))
            assertEquals(ServiceControlCore.Kind.ALLOW, allowed.kind)
            // Even after the password, the direct seam is never used for a protected service.
            assertEquals(ServiceControlCore.Transport.API, allowed.transport)
        }
        // Unprotected services are never prompted.
        val plain = ServiceControlCore.decide(input(action = ServiceControlCore.Action.STOP))
        assertEquals(ServiceControlCore.Kind.ALLOW, plain.kind)
    }

    @Test fun privilegeTierNeverDowngradesProtection() {
        val noPasswordRoot = ServiceControlCore.decide(input(
            action = ServiceControlCore.Action.STOP, protectedService = true,
            tier = ServiceControlCore.PrivilegeTier.ROOT,
        ))
        assertEquals(ServiceControlCore.Kind.NEEDS_PASSWORD, noPasswordRoot.kind)

        val withPasswordRoot = ServiceControlCore.decide(input(
            action = ServiceControlCore.Action.STOP, protectedService = true, hasPassword = true,
            tier = ServiceControlCore.PrivilegeTier.ROOT,
        ))
        assertEquals(ServiceControlCore.Kind.ALLOW, withPasswordRoot.kind)
        assertEquals(ServiceControlCore.Transport.API, withPasswordRoot.transport)
    }

    @Test fun expiredProtectionMemoryFailsClosedOnEverySurface() {
        val unknown = ServiceControlCore.decide(input(
            action = ServiceControlCore.Action.STOP, protectionKnown = false,
        ))
        assertEquals(ServiceControlCore.Kind.DENY, unknown.kind)
        assertEquals(ServiceControlCore.REASON_PROTECTION_EXPIRED, unknown.reason)
        assertEquals(ServiceControlCore.Transport.UNSUPPORTED, unknown.transport)

        // A password or a top tier does not buy past expired protection memory.
        val withPassword = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.STOPPED, protectionKnown = false,
            protectedService = true, hasPassword = true, tier = ServiceControlCore.PrivilegeTier.ROOT,
        ))
        assertEquals(ServiceControlCore.Kind.DENY, withPassword.kind)
        assertEquals(ServiceControlCore.REASON_PROTECTION_EXPIRED, withPassword.reason)

        val cluster = ServiceControlCore.decide(input(
            action = ServiceControlCore.Action.STOP, protectionKnown = false,
            surface = ServiceControlCore.Surface.CLUSTER,
        ))
        assertEquals(ServiceControlCore.Kind.DENY, cluster.kind)
        assertEquals(ServiceControlCore.REASON_PROTECTION_EXPIRED, cluster.reason)
    }

    // ===== denies with reasons =============================================================

    @Test fun stateValidityDeniesAreInlineNotSilentNoOps() {
        val alreadyRunning = ServiceControlCore.decide(input(action = ServiceControlCore.Action.START))
        assertEquals(ServiceControlCore.Kind.DENY, alreadyRunning.kind)
        assertEquals(ServiceControlCore.REASON_ALREADY_RUNNING, alreadyRunning.reason)
        assertEquals(ServiceControlCore.Transport.UNSUPPORTED, alreadyRunning.transport)

        val starting = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.STARTING, action = ServiceControlCore.Action.START,
        ))
        assertEquals(ServiceControlCore.REASON_ALREADY_RUNNING, starting.reason)

        val alreadyStopped = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.STOPPED, action = ServiceControlCore.Action.STOP,
        ))
        assertEquals(ServiceControlCore.REASON_ALREADY_STOPPED, alreadyStopped.reason)
        assertFalse(alreadyStopped.switchOn)

        val stopUnknown = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.UNKNOWN, action = ServiceControlCore.Action.STOP,
        ))
        assertEquals(ServiceControlCore.REASON_UNKNOWN_STATE, stopUnknown.reason)

        val restartStopped = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.STOPPED, action = ServiceControlCore.Action.RESTART,
        ))
        assertEquals(ServiceControlCore.REASON_NOT_RUNNING, restartStopped.reason)

        val restartUnknown = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.UNKNOWN, action = ServiceControlCore.Action.RESTART,
        ))
        assertEquals(ServiceControlCore.REASON_UNKNOWN_STATE, restartUnknown.reason)
    }

    @Test fun invalidNotInstalledServerOffAndPrivilegeDenies() {
        val blank = ServiceControlCore.decide(input(service = "  ", action = ServiceControlCore.Action.STOP))
        assertEquals(ServiceControlCore.Kind.DENY, blank.kind)
        assertEquals(ServiceControlCore.REASON_INVALID_SERVICE, blank.reason)
        assertEquals("", blank.service)

        val notInstalled = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.STOPPED, installed = false,
        ))
        assertEquals(ServiceControlCore.REASON_NOT_INSTALLED, notInstalled.reason)

        val stateSaysMissing = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.NOT_INSTALLED,
        ))
        assertEquals(ServiceControlCore.REASON_NOT_INSTALLED, stateSaysMissing.reason)

        // Remote surfaces cannot reach a powered-off target; the local app can restart it.
        val webOff = ServiceControlCore.decide(input(
            surface = ServiceControlCore.Surface.WEBVIEW, serverOff = true,
            action = ServiceControlCore.Action.STOP,
        ))
        assertEquals(ServiceControlCore.REASON_SERVER_OFF, webOff.reason)
        val clusterOff = ServiceControlCore.decide(input(
            surface = ServiceControlCore.Surface.CLUSTER, serverOff = true,
            action = ServiceControlCore.Action.STOP,
        ))
        assertEquals(ServiceControlCore.REASON_SERVER_OFF, clusterOff.reason)
        val appOff = ServiceControlCore.decide(input(
            state = ServiceControlCore.ServiceState.STOPPED, serverOff = true, daemonPresent = false,
        ))
        assertEquals(ServiceControlCore.Kind.ALLOW, appOff.kind)
        assertEquals(ServiceControlCore.Transport.SERVER_RESTART, appOff.transport)

        val noTier = ServiceControlCore.decide(input(
            action = ServiceControlCore.Action.STOP, tier = ServiceControlCore.PrivilegeTier.NONE,
        ))
        assertEquals(ServiceControlCore.Kind.DENY, noTier.kind)
        assertEquals(ServiceControlCore.REASON_PRIVILEGE_REQUIRED, noTier.reason)

        // The password gate is evaluated before the tier floor.
        val passwordFirst = ServiceControlCore.decide(input(
            action = ServiceControlCore.Action.STOP, protectedService = true,
            tier = ServiceControlCore.PrivilegeTier.NONE,
        ))
        assertEquals(ServiceControlCore.Kind.NEEDS_PASSWORD, passwordFirst.kind)
    }

    @Test fun decideRawParsesStringsAndDeniesUnknownActions() {
        val unknown = ServiceControlCore.decideRaw("jellyfin", "running", "explode", "app")
        assertEquals(ServiceControlCore.Kind.DENY, unknown.kind)
        assertEquals(ServiceControlCore.REASON_UNKNOWN_ACTION, unknown.reason)
        assertNull(unknown.action)
        assertEquals(ServiceControlCore.Transport.UNSUPPORTED, unknown.transport)
        assertTrue(unknown.switchOn)

        val stop = ServiceControlCore.decideRaw("jellyfin", "Running", "stop", "app")
        assertEquals(ServiceControlCore.Kind.ALLOW, stop.kind)
        assertEquals(ServiceControlCore.Action.STOP, stop.action)
        assertEquals(ServiceControlCore.Transport.DIRECT, stop.transport)

        val toggled = ServiceControlCore.decideRaw("jellyfin", "stopped", "toggle", "dashboard")
        assertEquals(ServiceControlCore.Kind.ALLOW, toggled.kind)
        assertEquals(ServiceControlCore.Action.START, toggled.action)
        assertEquals(ServiceControlCore.Transport.API, toggled.transport)

        val blankName = ServiceControlCore.decideRaw(null, "running", "stop", "app")
        assertEquals(ServiceControlCore.REASON_INVALID_SERVICE, blankName.reason)

        // A supplied unknown tier fails closed; no tier reported counts as the app's own PLAIN.
        val noTier = ServiceControlCore.decideRaw("jellyfin", "running", "stop", "app", rawTier = "none")
        assertEquals(ServiceControlCore.REASON_PRIVILEGE_REQUIRED, noTier.reason)
        val defaultTier = ServiceControlCore.decideRaw("jellyfin", "running", "stop", "app")
        assertEquals(ServiceControlCore.Kind.ALLOW, defaultTier.kind)
    }

    // ===== feedback contract ===============================================================

    @Test fun pendingFeedbackDisablesWithoutOfferingUndo() {
        val pending = ServiceControlCore.pendingFeedback()
        assertTrue(pending.pending)
        assertFalse(pending.revertSwitch)
        assertFalse(pending.offerUndo)
        assertEquals(ServiceControlCore.REASON_PENDING, pending.reason)
    }

    @Test fun settleSuccessOffersUndoOnlyForReversibleUnprotectedStops() {
        val undo = ServiceControlCore.settleFeedback(
            ServiceControlCore.Action.STOP, ServiceControlCore.Outcome.SUCCESS, protectedService = false,
        )
        assertFalse(undo.pending)
        assertFalse(undo.revertSwitch)
        assertTrue(undo.offerUndo)
        assertEquals(ServiceControlCore.REASON_OK, undo.reason)

        val protectedStop = ServiceControlCore.settleFeedback(
            ServiceControlCore.Action.STOP, ServiceControlCore.Outcome.SUCCESS, protectedService = true,
        )
        assertFalse(protectedStop.offerUndo)

        val irreversible = ServiceControlCore.settleFeedback(
            ServiceControlCore.Action.STOP, ServiceControlCore.Outcome.SUCCESS,
            protectedService = false, reversible = false,
        )
        assertFalse(irreversible.offerUndo)

        assertFalse(ServiceControlCore.settleFeedback(
            ServiceControlCore.Action.START, ServiceControlCore.Outcome.SUCCESS, protectedService = false,
        ).offerUndo)
        assertFalse(ServiceControlCore.settleFeedback(
            ServiceControlCore.Action.RESTART, ServiceControlCore.Outcome.SUCCESS, protectedService = false,
        ).offerUndo)
        // An unresolved toggle or unparseable action never offers Undo.
        assertFalse(ServiceControlCore.settleFeedback(
            ServiceControlCore.Action.TOGGLE, ServiceControlCore.Outcome.SUCCESS, protectedService = false,
        ).offerUndo)
        assertFalse(ServiceControlCore.settleFeedback(
            null, ServiceControlCore.Outcome.SUCCESS, protectedService = false,
        ).offerUndo)
    }

    @Test fun settleFailureAndCancelRevertTheSwitch() {
        val failed = ServiceControlCore.settleFeedback(
            ServiceControlCore.Action.STOP, ServiceControlCore.Outcome.FAILURE, protectedService = false,
        )
        assertFalse(failed.pending)
        assertTrue(failed.revertSwitch)
        assertFalse(failed.offerUndo)
        assertEquals(ServiceControlCore.REASON_FAILED, failed.reason)

        val cancelled = ServiceControlCore.settleFeedback(
            ServiceControlCore.Action.START, ServiceControlCore.Outcome.CANCELLED, protectedService = true,
        )
        assertTrue(cancelled.revertSwitch)
        assertFalse(cancelled.offerUndo)
        assertEquals(ServiceControlCore.REASON_CANCELLED, cancelled.reason)
    }

    @Test fun undoTargetIsStartOnlyForAnUndoableStop() {
        assertEquals(
            ServiceControlCore.Action.START,
            ServiceControlCore.undoTarget(ServiceControlCore.Action.STOP, protectedService = false),
        )
        assertNull(ServiceControlCore.undoTarget(ServiceControlCore.Action.STOP, protectedService = true))
        assertNull(ServiceControlCore.undoTarget(
            ServiceControlCore.Action.STOP, protectedService = false, reversible = false,
        ))
        assertNull(ServiceControlCore.undoTarget(ServiceControlCore.Action.START, protectedService = false))
        assertNull(ServiceControlCore.undoTarget(null, protectedService = false))
    }

    @Test fun reasonCodesAreStableStrings() {
        assertEquals("ok", ServiceControlCore.REASON_OK)
        assertEquals("needs-password", ServiceControlCore.REASON_NEEDS_PASSWORD)
        assertEquals("protection-expired", ServiceControlCore.REASON_PROTECTION_EXPIRED)
        assertEquals("daemon-absent", ServiceControlCore.REASON_DAEMON_ABSENT)
        assertEquals("module-off", ServiceControlCore.REASON_MODULE_OFF)
        assertEquals("privilege-required", ServiceControlCore.REASON_PRIVILEGE_REQUIRED)
        assertEquals("unknown-action", ServiceControlCore.REASON_UNKNOWN_ACTION)
        assertEquals("pending", ServiceControlCore.REASON_PENDING)
    }
}
