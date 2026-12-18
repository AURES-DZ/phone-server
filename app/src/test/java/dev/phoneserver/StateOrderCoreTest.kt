package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Test

class StateOrderCoreTest {
    @Test fun runningComesFirstThenStartingFailingStoppedAndMissing() {
        assertEquals(StateOrderCore.RUNNING, StateOrderCore.rank("running"))
        assertEquals(StateOrderCore.STARTING, StateOrderCore.rank("starting"))
        assertEquals(StateOrderCore.FAILING, StateOrderCore.rank("backoff"))
        assertEquals(StateOrderCore.FAILING, StateOrderCore.rank("error"))
        assertEquals(StateOrderCore.FAILING, StateOrderCore.rank("failed"))
        assertEquals(StateOrderCore.STOPPED, StateOrderCore.rank("stopped"))
        assertEquals(StateOrderCore.NOT_INSTALLED, StateOrderCore.rank("running", installed = false))
        // A switched-off module is below every enabled one, even if its last state was "running".
        assertEquals(StateOrderCore.STOPPED, StateOrderCore.rank("running", enabled = false))
    }

    @Test fun servicesSortRunningFirstAndKeepNamesForEqualStates() {
        val services = listOf(
            "mariadb" to "stopped",
            "sshd" to "running",
            "caddy" to "backoff",
            "ai-llama" to "running",
            "tailscaled" to "starting",
        )
        val ordered = StateOrderCore.sort(services, { it.second }, { it.first })
            .map { it.first }
        assertEquals(listOf("ai-llama", "sshd", "tailscaled", "caddy", "mariadb"), ordered)
    }

    @Test fun modulesSortInstalledAndRunningAheadOfTheRest() {
        data class M(val name: String, val state: String?, val installed: Boolean = true, val enabled: Boolean = true)
        val modules = listOf(
            M("Jellyfin", "running", installed = false),
            M("Grafana", "running"),
            M("Aria2", "stopped"),
            M("AdGuard", "running", enabled = false),
            M("Forgejo", "stopped", installed = false),
            M("Gitea", "starting"),
        )
        val ordered = StateOrderCore.sort(modules, { it.state }, { it.name }, { it.installed }, { it.enabled })
            .map { it.name }
        assertEquals(listOf("Grafana", "Gitea", "AdGuard", "Aria2", "Forgejo", "Jellyfin"), ordered)
    }

    @Test fun unknownStatesAreTreatedAsStopped() {
        assertEquals(StateOrderCore.STOPPED, StateOrderCore.rank(null))
        assertEquals(StateOrderCore.STOPPED, StateOrderCore.rank("something-new"))
    }
}