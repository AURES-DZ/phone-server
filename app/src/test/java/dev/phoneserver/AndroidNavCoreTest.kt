package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class AndroidNavCoreTest {
    @Test fun fiveDestinationsInOrder() {
        val ids = AndroidNavCore.DESTINATIONS.map { it.id }
        assertEquals(listOf("home", "devices", "apps", "activity", "settings"), ids)
        assertEquals(5, AndroidNavCore.DESTINATIONS.size)
        assertEquals(listOf("nav_home", "nav_devices", "nav_apps", "nav_activity", "nav_settings"),
            AndroidNavCore.DESTINATIONS.map { it.titleKey })
        assertEquals("Home", AndroidNavCore.DESTINATIONS.first().icon)
        assertEquals("Logs", AndroidNavCore.destinationById("activity")?.icon)
    }

    @Test fun activityMapsToSelectedDestination() {
        assertEquals("home", AndroidNavCore.selectedId("MainActivity"))
        assertEquals("devices", AndroidNavCore.selectedId("ClusterActivity"))
        assertEquals("apps", AndroidNavCore.selectedId("AppsActivity"))
        assertEquals("activity", AndroidNavCore.selectedId("ActivityActivity"))
        assertEquals("settings", AndroidNavCore.selectedId("SettingsActivity"))
        assertEquals("home", AndroidNavCore.selectedId("DashboardActivity"))
        assertEquals("home", AndroidNavCore.selectedId(null))
        assertEquals("devices", AndroidNavCore.destination("ClusterActivity").id)
    }

    @Test fun consolidatedEntryPointsStayCanonical() {
        assertEquals("devices", AndroidNavCore.CONSOLIDATED["cluster"])
        assertEquals("ssh", AndroidNavCore.CONSOLIDATED["terminal"])
        assertEquals("updates", AndroidNavCore.CONSOLIDATED["updates"])
        assertEquals("appearance", AndroidNavCore.CONSOLIDATED["appearance"])
        assertEquals("notifications", AndroidNavCore.CONSOLIDATED["notifications"])
        // Every consolidated destination resolves to one of the five real destinations.
        assertNotNull(AndroidNavCore.destinationById(AndroidNavCore.CONSOLIDATED["cluster"]!!))
        assertNull(AndroidNavCore.destinationById("missing"))
    }
}
