package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class PhotoRecCoreTest {
    private val base = PhotoRecCore.ScanRequest(
        mode = PhotoRecCore.MODE_IMAGE, source = "/work/disk.img", outputDir = "/work/out",
        confirmed = true, freeBytes = 2_000L, sourceBytes = 1_000L,
    )

    @Test fun imageModeWithConfirmationAndSpaceIsReadOnly() {
        val d = PhotoRecCore.decide(base)
        assertTrue(d.allowed); assertEquals("ok", d.reason); assertTrue(d.readOnly)
        assertEquals(1_200L, d.requiredFreeBytes)
        val cmd = PhotoRecCore.command(base)
        assertEquals("/d", cmd[0]); assertEquals("/work/out", cmd[1]); assertEquals("/work/disk.img", cmd[3])
        assertTrue(cmd.none { it.contains("repair", ignoreCase = true) || it.contains("write", ignoreCase = true) })
    }

    @Test fun blockModeNeedsExplicitPrivilegeAndConfirmation() {
        val block = base.copy(mode = PhotoRecCore.MODE_BLOCK, source = "/dev/block/by-name/usb")
        assertEquals("privilege-required", PhotoRecCore.decide(block, privileged = false).reason)
        assertEquals("confirmation-required", PhotoRecCore.decide(block.copy(confirmed = false), privileged = true).reason)
        assertTrue(PhotoRecCore.decide(block, privileged = true).allowed)
    }

    @Test fun freeSpaceGuardAndPathAndFamilyValidationFailClosed() {
        assertEquals("insufficient-space", PhotoRecCore.decide(base.copy(freeBytes = 1_199L)).reason)
        assertEquals("same-path", PhotoRecCore.decide(base.copy(outputDir = "/work/disk.img/")).reason)
        assertEquals("missing-source", PhotoRecCore.decide(base.copy(source = " ")).reason)
        assertEquals("invalid-mode", PhotoRecCore.decide(base.copy(mode = "scan")).reason)
        assertEquals("invalid-families", PhotoRecCore.decide(base.copy(fileFamilies = listOf("exe"))).reason)
        assertEquals(0L, PhotoRecCore.requiredFreeBytes(0L))
    }
}
