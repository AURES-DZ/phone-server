package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class PermissionsTourCoreTest {

    @Test fun initialStateIsAllPendingInOrder() {
        val state = PermissionsTourCore.initialState()
        assertEquals(PermissionsTourCore.ORDER.size, state.size)
        for (i in state.indices) {
            assertEquals(PermissionsTourCore.ORDER[i], state[i].step)
            assertEquals(PermissionsTourCore.Status.PENDING, state[i].status)
        }
    }

    @Test fun doneStepsReturnsOnlyDone() {
        var state = PermissionsTourCore.initialState()
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.NOTIFICATIONS, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.BATTERY_OPTIMIZATION, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.OEM_AUTOSTART, PermissionsTourCore.Status.SKIPPED)
        val done = PermissionsTourCore.doneSteps(state)
        assertEquals(2, done.size)
        assertTrue(done.contains(PermissionsTourCore.Step.NOTIFICATIONS))
        assertTrue(done.contains(PermissionsTourCore.Step.BATTERY_OPTIMIZATION))
        assertFalse(done.contains(PermissionsTourCore.Step.OEM_AUTOSTART))
    }

    @Test fun markDoneRequiresReachable() {
        var state = PermissionsTourCore.initialState()
        // NOTIFICATIONS is reachable (first step)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.NOTIFICATIONS, PermissionsTourCore.Status.DONE)
        assertEquals(PermissionsTourCore.Status.DONE, PermissionsTourCore.statusOf(state, PermissionsTourCore.Step.NOTIFICATIONS))

        // BATTERY_OPTIMIZATION is reachable (NOTIFICATIONS is DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.BATTERY_OPTIMIZATION, PermissionsTourCore.Status.DONE)
        assertEquals(PermissionsTourCore.Status.DONE, PermissionsTourCore.statusOf(state, PermissionsTourCore.Step.BATTERY_OPTIMIZATION))

        // SHIZUKU is NOT reachable (ALL_FILES_ACCESS is still PENDING)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.SHIZUKU, PermissionsTourCore.Status.DONE)
        assertEquals(PermissionsTourCore.Status.PENDING, PermissionsTourCore.statusOf(state, PermissionsTourCore.Step.SHIZUKU))
    }

    @Test fun skippedIsTerminal() {
        var state = PermissionsTourCore.initialState()
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.NOTIFICATIONS, PermissionsTourCore.Status.SKIPPED)
        // Trying to mark as DONE later should be no-op
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.NOTIFICATIONS, PermissionsTourCore.Status.DONE)
        assertEquals(PermissionsTourCore.Status.SKIPPED, PermissionsTourCore.statusOf(state, PermissionsTourCore.Step.NOTIFICATIONS))
        // Marking SKIPPED again is also no-op
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.NOTIFICATIONS, PermissionsTourCore.Status.SKIPPED)
        assertEquals(PermissionsTourCore.Status.SKIPPED, PermissionsTourCore.statusOf(state, PermissionsTourCore.Step.NOTIFICATIONS))
    }

    @Test fun isCompleteRequiresNotificationsDone() {
        var state = PermissionsTourCore.initialState()
        // All skipped -> dismissed, not complete
        for (step in PermissionsTourCore.ORDER) {
            state = PermissionsTourCore.mark(state, step, PermissionsTourCore.Status.SKIPPED)
        }
        assertTrue(PermissionsTourCore.isDismissed(state))
        assertFalse(PermissionsTourCore.isComplete(state))

        // NOTIFICATIONS DONE, rest SKIPPED -> complete
        state = PermissionsTourCore.initialState()
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.NOTIFICATIONS, PermissionsTourCore.Status.DONE)
        for (step in PermissionsTourCore.ORDER.drop(1)) {
            state = PermissionsTourCore.mark(state, step, PermissionsTourCore.Status.SKIPPED)
        }
        assertTrue(PermissionsTourCore.isComplete(state))
        assertFalse(PermissionsTourCore.isDismissed(state))

        // All DONE -> complete
        state = PermissionsTourCore.initialState()
        for (step in PermissionsTourCore.ORDER) {
            state = PermissionsTourCore.mark(state, step, PermissionsTourCore.Status.DONE)
        }
        assertTrue(PermissionsTourCore.isComplete(state))
    }

    @Test fun deltaReturnsNewlyDoneInOrder() {
        val old = setOf(PermissionsTourCore.Step.NOTIFICATIONS, PermissionsTourCore.Step.BATTERY_OPTIMIZATION)
        val cur = setOf(
            PermissionsTourCore.Step.NOTIFICATIONS,
            PermissionsTourCore.Step.BATTERY_OPTIMIZATION,
            PermissionsTourCore.Step.ALL_FILES_ACCESS,
            PermissionsTourCore.Step.SHIZUKU,
        )
        val d = PermissionsTourCore.delta(old, cur)
        assertEquals(listOf(PermissionsTourCore.Step.ALL_FILES_ACCESS, PermissionsTourCore.Step.SHIZUKU), d)
    }

    @Test fun nextPendingReturnsFirstPending() {
        var state = PermissionsTourCore.initialState()
        assertEquals(PermissionsTourCore.Step.NOTIFICATIONS, PermissionsTourCore.nextPending(state))

        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.NOTIFICATIONS, PermissionsTourCore.Status.DONE)
        assertEquals(PermissionsTourCore.Step.BATTERY_OPTIMIZATION, PermissionsTourCore.nextPending(state))

        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.BATTERY_OPTIMIZATION, PermissionsTourCore.Status.DONE)
        assertEquals(PermissionsTourCore.Step.OEM_AUTOSTART, PermissionsTourCore.nextPending(state))

        // All done (OEM_AUTOSTART included: later steps are unreachable while it is pending)
        for (step in PermissionsTourCore.ORDER.drop(2)) {
            state = PermissionsTourCore.mark(state, step, PermissionsTourCore.Status.DONE)
        }
        assertNull(PermissionsTourCore.nextPending(state))
    }

    @Test fun autoGrantableOnlyAfterShellTier() {
        var state = PermissionsTourCore.initialState()
        assertTrue(PermissionsTourCore.autoGrantable(state).isEmpty())

        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.NOTIFICATIONS, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.BATTERY_OPTIMIZATION, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.OEM_AUTOSTART, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.ALL_FILES_ACCESS, PermissionsTourCore.Status.DONE)
        assertTrue(PermissionsTourCore.autoGrantable(state).isEmpty())

        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.SHIZUKU, PermissionsTourCore.Status.DONE)
        assertEquals(listOf("android.permission.WRITE_SECURE_SETTINGS"), PermissionsTourCore.autoGrantable(state))

        state = PermissionsTourCore.initialState()
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.NOTIFICATIONS, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.BATTERY_OPTIMIZATION, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.OEM_AUTOSTART, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.ALL_FILES_ACCESS, PermissionsTourCore.Status.DONE)
        // SHIZUKU comes before LOCAL_ADB_PAIRING in ORDER: skip it so ADB pairing is reachable
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.SHIZUKU, PermissionsTourCore.Status.SKIPPED)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.LOCAL_ADB_PAIRING, PermissionsTourCore.Status.DONE)
        assertEquals(listOf("android.permission.WRITE_SECURE_SETTINGS"), PermissionsTourCore.autoGrantable(state))
    }

    @Test fun verificationPlanGatesByPrerequisites() {
        var state = PermissionsTourCore.initialState()
        assertTrue(PermissionsTourCore.verificationPlan(state).isEmpty())

        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.NOTIFICATIONS, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.BATTERY_OPTIMIZATION, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.OEM_AUTOSTART, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.ALL_FILES_ACCESS, PermissionsTourCore.Status.DONE)
        var plan = PermissionsTourCore.verificationPlan(state)
        assertTrue(plan.contains(PermissionsTourCore.VERIFY_FILE_WRITE))
        assertFalse(plan.contains(PermissionsTourCore.VERIFY_SHELL_EXEC))
        assertFalse(plan.contains(PermissionsTourCore.VERIFY_TAILNET_DASHBOARD))

        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.SHIZUKU, PermissionsTourCore.Status.DONE)
        plan = PermissionsTourCore.verificationPlan(state)
        assertTrue(plan.contains(PermissionsTourCore.VERIFY_SHELL_EXEC))
        assertFalse(plan.contains(PermissionsTourCore.VERIFY_TAILNET_DASHBOARD))

        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.LOCAL_ADB_PAIRING, PermissionsTourCore.Status.DONE)
        // AUTO_GRANT_SWEEP sits between ADB pairing and ACCESSIBILITY: mark it so the rest is reachable
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.AUTO_GRANT_SWEEP, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.ACCESSIBILITY, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.DEVICE_OWNER, PermissionsTourCore.Status.DONE)
        state = PermissionsTourCore.mark(state, PermissionsTourCore.Step.TAILSCALE_DDNS, PermissionsTourCore.Status.DONE)
        plan = PermissionsTourCore.verificationPlan(state)
        assertTrue(plan.contains(PermissionsTourCore.VERIFY_TAILNET_DASHBOARD))
        assertTrue(plan.contains(PermissionsTourCore.VERIFY_CLUSTER_HELLO))
    }
}