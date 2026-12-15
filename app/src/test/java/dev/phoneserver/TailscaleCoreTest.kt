package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class TailscaleCoreTest {
    private fun plan(
        hasKey: Boolean = true, running: Boolean = true, hostname: String = "phone-x",
        routes: String = "", tags: String = "", exitNode: Boolean = false,
    ) = TailscaleCore.plan(hasKey, running, hostname, routes, tags, exitNode, "/tmp/authkey")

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
