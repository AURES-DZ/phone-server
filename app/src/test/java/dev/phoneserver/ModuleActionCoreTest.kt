package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class ModuleActionCoreTest {
    @Test fun installedStoppedStartsAndRunningOpens() {
        val stopped = ModuleActionCore.decide(ModuleActionCore.Input(
            installed = true,
            enabled = true,
            serviceState = ServiceControlCore.ServiceState.STOPPED,
        ))
        assertEquals(ModuleActionCore.Action.START, stopped.primary)
        assertFalse(stopped.switchOn)
        assertTrue(stopped.controls.contains(ModuleActionCore.Action.START))
        assertFalse(stopped.controls.contains(ModuleActionCore.Action.STOP))

        val running = ModuleActionCore.decide(ModuleActionCore.Input(
            installed = true,
            enabled = true,
            serviceState = ServiceControlCore.ServiceState.RUNNING,
            openable = true,
        ))
        assertEquals(ModuleActionCore.Action.OPEN, running.primary)
        assertTrue(running.switchOn)
        assertTrue(running.controls.contains(ModuleActionCore.Action.STOP))

        val notOpenable = ModuleActionCore.decide(ModuleActionCore.Input(
            installed = true,
            enabled = true,
            serviceState = ServiceControlCore.ServiceState.RUNNING,
            openable = false,
        ))
        assertEquals(ModuleActionCore.Action.MANAGE, notOpenable.primary)
    }

    @Test fun blockedAndBusyStayManage() {
        val blocked = ModuleActionCore.decide(ModuleActionCore.Input(
            installed = true,
            enabled = true,
            serviceState = ServiceControlCore.ServiceState.RUNNING,
            readiness = ModuleReadinessCore.Readiness(true, ModuleReadinessCore.REASON_ROOT),
        ))
        assertEquals(ModuleActionCore.Action.MANAGE, blocked.primary)
        assertTrue(blocked.blocked)

        val busy = ModuleActionCore.decide(ModuleActionCore.Input(
            installed = true,
            enabled = true,
            serviceState = ServiceControlCore.ServiceState.RUNNING,
            jobBusy = true,
        ))
        assertEquals(ModuleActionCore.Action.MANAGE, busy.primary)
        assertTrue(busy.blocked)

        val missing = ModuleActionCore.decide(ModuleActionCore.Input(
            installed = false,
            readiness = ModuleReadinessCore.Readiness(true, ModuleReadinessCore.REASON_ABI),
        ))
        assertEquals(ModuleActionCore.Action.INSTALL, missing.primary)
        assertTrue(missing.blocked)
    }

    @Test fun updateAndDisabledPrecedeRuntime() {
        val update = ModuleActionCore.decide(ModuleActionCore.Input(
            installed = true,
            enabled = true,
            serviceState = ServiceControlCore.ServiceState.RUNNING,
            updateOutdated = true,
        ))
        assertEquals(ModuleActionCore.Action.UPDATE, update.primary)
        assertTrue(update.controls.contains(ModuleActionCore.Action.UPDATE))

        val off = ModuleActionCore.decide(ModuleActionCore.Input(
            installed = true,
            enabled = false,
            serviceState = ServiceControlCore.ServiceState.RUNNING,
            updateOutdated = true,
        ))
        assertEquals(ModuleActionCore.Action.TURN_ON, off.primary)
        assertFalse(off.switchOn)
    }

    @Test fun serviceStateNeverInferredFromSwitchAlone() {
        // Module enabled and switch looks "on" to a naive UI, but the daemon is stopped.
        val enabledButStopped = ModuleActionCore.decide(ModuleActionCore.Input(
            installed = true,
            enabled = true,
            serviceState = ServiceControlCore.ServiceState.STOPPED,
        ))
        assertEquals(ModuleActionCore.Action.START, enabledButStopped.primary)
        assertFalse(enabledButStopped.switchOn)

        // User-stopped service reports off even while the daemon last said running.
        val userStopped = ModuleActionCore.decide(ModuleActionCore.Input(
            installed = true,
            enabled = true,
            serviceState = ServiceControlCore.ServiceState.RUNNING,
            stoppedByUser = true,
        ))
        assertEquals(ModuleActionCore.Action.START, userStopped.primary)
        assertFalse(userStopped.switchOn)

        // Unknown state starts conservatively instead of pretending success.
        val unknown = ModuleActionCore.decide(ModuleActionCore.Input(
            installed = true,
            enabled = true,
            serviceState = ServiceControlCore.ServiceState.UNKNOWN,
        ))
        assertEquals(ModuleActionCore.Action.START, unknown.primary)
    }
}
