package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class PhoneAdminCoreTest {
    @Test fun passwordsNeedFourToSixtyFourRealCharacters() {
        assertFalse(PhoneAdminCore.validPassword(""))
        assertFalse(PhoneAdminCore.validPassword("abc"))
        assertFalse(PhoneAdminCore.validPassword("    "))
        assertTrue(PhoneAdminCore.validPassword("1234"))
        assertTrue(PhoneAdminCore.validPassword("correct horse battery staple"))
        assertTrue(PhoneAdminCore.validPassword("x".repeat(64)))
        assertFalse(PhoneAdminCore.validPassword("x".repeat(65)))
    }

    @Test fun anEraseNeedsTheExactWord() {
        assertFalse(PhoneAdminCore.wipeConfirmed(""))
        assertFalse(PhoneAdminCore.wipeConfirmed("erase"))
        assertFalse(PhoneAdminCore.wipeConfirmed("ERAS"))
        assertTrue(PhoneAdminCore.wipeConfirmed("ERASE"))
        assertTrue(PhoneAdminCore.wipeConfirmed(" ERASE "))
    }

    @Test fun everyDangerousActionNeedsAnActiveAdministrator() {
        assertFalse(PhoneAdminCore.canLock(false))
        assertFalse(PhoneAdminCore.canWipe(false))
        assertFalse(PhoneAdminCore.canResetPassword(false))
        assertTrue(PhoneAdminCore.canLock(true))
        assertTrue(PhoneAdminCore.canWipe(true))
        assertTrue(PhoneAdminCore.canResetPassword(true))
    }

    @Test fun onlyADeviceOwnerCanBlockTheUninstall() {
        assertFalse(PhoneAdminCore.canBlockUninstall(false))
        assertTrue(PhoneAdminCore.canBlockUninstall(true))
        assertFalse(PhoneAdminCore.status(true, false, 34).getBoolean("canBlockUninstall"))
        assertTrue(PhoneAdminCore.status(true, true, 34).getBoolean("canBlockUninstall"))
    }

    @Test fun statusExplainsHowToBecomeDeviceOwner() {
        val off = PhoneAdminCore.status(false, false, 34)
        assertFalse(off.getBoolean("active"))
        assertFalse(off.getBoolean("canWipe"))
        assertEquals("ERASE", off.getString("wipeConfirmation"))
        assertTrue(off.getString("ownerNote").contains("factory-reset"))

        val on = PhoneAdminCore.status(true, true, 34)
        assertTrue(on.getBoolean("active"))
        assertTrue(on.getBoolean("owner"))
        assertTrue(on.getBoolean("canResetPassword"))
        assertEquals("This app is the device owner.", on.getString("ownerNote"))
    }
}
