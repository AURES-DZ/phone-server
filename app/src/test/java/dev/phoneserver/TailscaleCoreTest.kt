package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class TailscaleCoreTest {
    private fun plan(
        hasKey: Boolean = true, running: Boolean = true, hostname: String = "phone-x",
        routes: String = "", tags: String = "", exitNode: Boolean = false,
    ) = TailscaleCore.plan(hasKey, running, hostname, routes, tags, exitNode, "/tmp/authkey")

    @Test fun reconcileReappliesWhenBackendOrInterfaceIsMissing() {
        assertEquals(TailscaleCore.Reconcile.NONE, TailscaleCore.reconcileAction("Running", true, 0))
        assertEquals(TailscaleCore.Reconcile.APPLY, TailscaleCore.reconcileAction("Running", false, TailscaleCore.REAPPLY_INTERVAL_MS))
        assertEquals(TailscaleCore.Reconcile.NONE, TailscaleCore.reconcileAction("Running", false, 1_000))
        assertEquals(TailscaleCore.Reconcile.APPLY, TailscaleCore.reconcileAction("Stopped", true, TailscaleCore.REAPPLY_INTERVAL_MS))
    }

    @Test fun plansAssertAcceptDnsOnUpAndSet() {
        assertTrue(plan(hasKey = false, running = true).args.contains("--accept-dns=true"))
        assertTrue(plan(hasKey = true, running = true).args.contains("--accept-dns=true"))
        assertTrue(plan(hasKey = false, running = false).args.contains("--accept-dns=true"))
    }

    @Test fun blankKeyWhileRunningNeverResets() {
        val p = plan(hasKey = false, running = true)
        assertEquals(TailscaleCore.Mode.SET_ONLY, p.mode)
        assertEquals("set", p.args.first())
        assertFalse(p.args.contains("--reset"))
        assertFalse(p.args.any { it.startsWith("--auth-key") })
        assertTrue(p.args.contains("--hostname=phone-x"))
        assertTrue(p.args.contains("--advertise-exit-node=false"))
    }

    @Test fun blankKeyWhileLoggedOutStartsInteractiveLogin() {
        val p = plan(hasKey = false, running = false)
        assertEquals(TailscaleCore.Mode.UP_INTERACTIVE, p.mode)
        assertTrue(p.args.contains("--reset"))
        assertTrue(p.args.contains("--timeout=5s"))
        assertFalse(p.args.any { it.startsWith("--auth-key") })
    }

    @Test fun keyUpUsesResetAndAuthFile() {
        val p = plan(hasKey = true, running = true)
        assertEquals(TailscaleCore.Mode.UP_WITH_KEY, p.mode)
        assertTrue(p.args.contains("--reset"))
        assertTrue(p.args.contains("--timeout=45s"))
        assertTrue(p.args.contains("--auth-key=file:/tmp/authkey"))
    }

    // --- last-known-good snapshot / dead-man fatal-change rules (IR-005) -------------------

    private fun snapshot(
        hostname: String = "phone-server-s", routes: String = "", tags: String = "",
        serve: String = "off", exitNode: Boolean = false, proxy: Boolean = false,
        doh: Boolean = false, enabled: Boolean = true, hasAuthKey: Boolean = true,
    ) = TailscaleCore.Snapshot(hostname, routes, tags, serve, exitNode, proxy, doh, enabled, hasAuthKey, takenAtMs = 1_000)

    @Test fun unchangedSettingsNeedNoSnapshot() {
        assertFalse(TailscaleCore.needsSnapshot(snapshot(), snapshot().copy(takenAtMs = 2_000)))
        assertFalse(TailscaleCore.isNetworkFatal(snapshot(), snapshot()))
    }

    @Test fun routesChangeSnapshotsButIsNotFatal() {
        val before = snapshot()
        val after = snapshot(routes = "192.168.1.0/24")
        assertTrue(TailscaleCore.needsSnapshot(before, after))
        assertFalse(TailscaleCore.isNetworkFatal(before, after))
    }

    @Test fun turningOffClearingKeyRenamingAndServeAreFatal() {
        val before = snapshot()
        assertTrue(TailscaleCore.isNetworkFatal(before, snapshot(enabled = false)))
        assertTrue(TailscaleCore.isNetworkFatal(before, snapshot(hasAuthKey = false)))
        assertTrue(TailscaleCore.isNetworkFatal(before, snapshot(hostname = "phone-server-x")))
        assertTrue(TailscaleCore.isNetworkFatal(before, snapshot(serve = "tailnet")))
        // Turning on / adding a key are not rollbacks waiting to happen.
        assertFalse(TailscaleCore.isNetworkFatal(snapshot(enabled = false, hasAuthKey = false), before))
    }

    @Test fun restorePlanReusesTheApplyDecision() {
        val good = snapshot(hostname = "phone-server-s", routes = "192.168.1.0/24", serve = "tailnet")
        val withKey = TailscaleCore.restorePlan(good, hasKeyFile = true, running = false, authKeyFile = "/tmp/authkey")
        assertEquals(TailscaleCore.Mode.UP_WITH_KEY, withKey.mode)
        assertTrue(withKey.args.contains("--hostname=phone-server-s"))
        assertTrue(withKey.args.contains("--advertise-routes=192.168.1.0/24"))
        // No key file left and backend running: prefs only, never a reset.
        val setOnly = TailscaleCore.restorePlan(good, hasKeyFile = false, running = true, authKeyFile = "/tmp/authkey")
        assertEquals(TailscaleCore.Mode.SET_ONLY, setOnly.mode)
        assertFalse(setOnly.args.contains("--reset"))
        // No key file and logged out: the interactive sign-in flow.
        val interactive = TailscaleCore.restorePlan(good, hasKeyFile = false, running = false, authKeyFile = "/tmp/authkey")
        assertEquals(TailscaleCore.Mode.UP_INTERACTIVE, interactive.mode)
    }

    // --- node-key watchdog parsing ------------------------------------------------------------

    @Test fun keyExpiryParsesRfc3339Shapes() {
        val now = 1_767_225_600_000L // 2026-01-01T00:00:00Z
        assertEquals(9L, TailscaleCore.keyExpiryDays("2026-01-10T00:00:00Z", now))
        assertEquals(9L, TailscaleCore.keyExpiryDays("2026-01-10T12:00:00.123456789+00:00", now) as Any?)
        assertEquals(0L, TailscaleCore.keyExpiryDays("2026-01-01T12:00:00Z", now))
        // Expired yesterday is negative; garbage/absent stays unknown.
        assertEquals(-1L, TailscaleCore.keyExpiryDays("2025-12-31T00:00:00Z", now))
        assertNull(TailscaleCore.keyExpiryDays(null, now))
        assertNull(TailscaleCore.keyExpiryDays("", now))
        assertNull(TailscaleCore.keyExpiryDays("not-a-date", now))
    }

    @Test fun keyWarningOnlyUnderSevenDays() {
        assertNull(TailscaleCore.keyWarning(null))
        assertNull(TailscaleCore.keyWarning(7))
        assertNull(TailscaleCore.keyWarning(30))
        assertTrue(TailscaleCore.keyWarning(6)!!.contains("6"))
        assertTrue(TailscaleCore.keyWarning(0)!!.contains("expires in 0"))
        assertTrue(TailscaleCore.keyWarning(-2)!!.contains("expired"))
    }

    @Test fun watchdogCombinesExpiryAuthAndDuplicates() {
        val now = 1_767_225_600_000L // 2026-01-01T00:00:00Z
        val w = TailscaleCore.watchdog(
            keyExpiryIso = "2026-01-04T00:00:00Z",
            nowMs = now,
            backendState = "Running",
            authUrl = "",
            health = listOf("some unrelated health note"),
            selfName = "phone-server-s",
            peerNames = listOf("phone-server-s-2", "laptop", "phone-server-x"),
        )
        assertEquals(3L, w.keyExpiryDays)
        assertNotNull(w.keyWarning)
        assertNull(w.authWarning)
        assertEquals(listOf("phone-server-s-2"), w.duplicateNodes)
        assertTrue(w.warnings.any { "phone-server-s-2" in it })
    }

    @Test fun watchdogFlagsSignInStatesAndAuthHealth() {
        val now = 1_767_225_600_000L
        val needsLogin = TailscaleCore.watchdog(null, now, "NeedsLogin", "https://login.tailscale.com/a/x", emptyList(), "phone-s", emptyList())
        assertTrue(needsLogin.authWarning!!.contains("sign-in"))
        assertNull(needsLogin.keyWarning)
        val machinery = TailscaleCore.watchdog(null, now, "NeedsMachineAuth", "", emptyList(), "phone-s", emptyList())
        assertTrue(machinery.authWarning!!.contains("approved"))
        val authHealth = TailscaleCore.watchdog(null, now, "Running", "", listOf("key expired for this node"), "phone-s", emptyList())
        assertTrue(authHealth.authWarning!!.contains("key"))
        val clean = TailscaleCore.watchdog("2027-01-01T00:00:00Z", now, "Running", "", listOf("all good"), "phone-s", listOf("other-phone"))
        assertNull(clean.authWarning)
        assertTrue(clean.duplicateNodes.isEmpty())
        assertTrue(clean.warnings.isEmpty())
    }

    @Test fun duplicateDetectionIgnoresUnrelatedAndSelf() {
        assertEquals(
            listOf("phone-server-s-2"),
            TailscaleCore.duplicateNodes("phone-server-s.tailnet.ts.net.", listOf("phone-server-s-2.tailnet.ts.net.", "phone.yourhome.tailnet.ts.net.")),
        )
        assertTrue(TailscaleCore.duplicateNodes("", listOf("phone-server-s-2")).isEmpty())
        assertTrue(TailscaleCore.duplicateNodes("phone-server-s", listOf("phone-server-s", "PHONE-SERVER-S")).isEmpty())
    }

    @Test fun routesTagsAndExitNodePropagate() {
        val routes = "192.168.1.0/24"
        val tags = "tag:server"
        for (p in listOf(
            plan(hasKey = true, routes = routes, tags = tags, exitNode = true),
            plan(hasKey = false, running = true, routes = routes, tags = tags, exitNode = true),
            plan(hasKey = false, running = false, routes = routes, tags = tags, exitNode = true),
        )) {
            assertTrue(p.args.contains("--advertise-routes=$routes"))
            assertTrue(p.args.contains("--advertise-tags=$tags"))
            assertTrue(p.args.any { it.startsWith("--advertise-exit-node") })
        }
    }
}
