package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OemCoreTest {
    @Test fun thePhonesOwnVendorScreensComeFirst() {
        assertEquals("vivo", OemCore.ordered("vivo").first().vendor)
        assertEquals("samsung", OemCore.ordered("Samsung").first().vendor)
        assertTrue(OemCore.isVendor(OemCore.ordered("vivo").first(), "vivo"))
    }

    @Test fun anotherVendorIsNotOfferedFirst() {
        assertNotEquals("vivo", OemCore.ordered("samsung").first().vendor)
        assertNotEquals("samsung", OemCore.ordered("vivo").first().vendor)
    }

    @Test fun everyScreenIsAddressableAndLabelled() {
        assertEquals(OemCore.SCREENS.size, OemCore.SCREENS.map { it.id }.distinct().size)
        for (s in OemCore.SCREENS) {
            assertTrue(s.id, s.pkg.contains('.'))
            // Some vendors keep the activity in a different package than the manager app.
            assertTrue(s.id, s.cls.contains('.') && s.cls.length > s.pkg.length)
            assertTrue(s.id, s.label.isNotBlank())
            assertTrue(s.id, s.vendor.isNotBlank())
        }
    }

    @Test fun anUnknownMakerStillHasTheSystemScreens() {
        assertTrue(OemCore.ordered("unknown-maker").isNotEmpty())
        assertEquals("battery-list", OemCore.BATTERY_LIST)
        assertEquals("app-details", OemCore.APP_DETAILS)
    }
}
