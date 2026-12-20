package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticsCoreTest {
    @Test
    fun worstToneWinsAndEmptyIsOk() {
        assertEquals(DiagnosticsCore.OK, DiagnosticsCore.worst(emptyList()))
        assertEquals(DiagnosticsCore.OK, DiagnosticsCore.worst(listOf("ok", "ok")))
        assertEquals(DiagnosticsCore.WARN, DiagnosticsCore.worst(listOf("ok", "warn")))
        assertEquals(DiagnosticsCore.BAD, DiagnosticsCore.worst(listOf("warn", "bad", "ok")))
    }

    @Test
    fun servicesNeedAtLeastOneRunningDaemon() {
        assertEquals(DiagnosticsCore.WARN, DiagnosticsCore.servicesTone(emptyList()))
        assertEquals(DiagnosticsCore.OK, DiagnosticsCore.servicesTone(listOf("running", "running")))
        assertEquals(DiagnosticsCore.WARN, DiagnosticsCore.servicesTone(listOf("running", "degraded")))
    }

    @Test
    fun networkToneOnlyOkWhenRunningWithoutWarnings() {
        assertEquals(DiagnosticsCore.OK, DiagnosticsCore.networkTone("Running", 0))
        assertEquals(DiagnosticsCore.WARN, DiagnosticsCore.networkTone("Running", 1))
        assertEquals(DiagnosticsCore.WARN, DiagnosticsCore.networkTone("Stopped", 0))
        assertEquals(DiagnosticsCore.WARN, DiagnosticsCore.networkTone("NeedsLogin", 0))
    }

    @Test
    fun storageToneThresholds() {
        assertEquals(DiagnosticsCore.WARN, DiagnosticsCore.storageTone(100, 0))
        assertEquals(DiagnosticsCore.OK, DiagnosticsCore.storageTone(30_000, 100_000))
        assertEquals(DiagnosticsCore.WARN, DiagnosticsCore.storageTone(8_000, 100_000))
        assertEquals(DiagnosticsCore.BAD, DiagnosticsCore.storageTone(4_000, 100_000))
    }

    @Test
    fun updatesAndPermissionsTones() {
        assertEquals(DiagnosticsCore.OK, DiagnosticsCore.updatesTone(false, false, ""))
        assertEquals(DiagnosticsCore.WARN, DiagnosticsCore.updatesTone(true, false, ""))
        assertEquals(DiagnosticsCore.WARN, DiagnosticsCore.updatesTone(false, true, ""))
        assertEquals(DiagnosticsCore.WARN, DiagnosticsCore.updatesTone(false, false, "offline"))
        assertEquals(DiagnosticsCore.OK, DiagnosticsCore.permissionsTone(true))
        assertEquals(DiagnosticsCore.WARN, DiagnosticsCore.permissionsTone(false))
    }
}
