package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionCoreTest {
    private val p = "android.permission."

    @Test fun theMatrixCoversEveryManifestPermissionAndTheSpecialExtras() {
        val items = PermissionCore.matrix(34)
        assertEquals(PermissionAuditCore.CATALOG.size + 3, items.size)
        for (entry in PermissionAuditCore.CATALOG) if (entry.name != "${p}SYSTEM_ALERT_WINDOW") assertTrue(entry.name, items.any { it.name == entry.name })
        for (name in listOf("special:overlay", "special:notification_listener", "special:accessibility", "special:exact_alarm"))
            assertTrue(name, items.any { it.name == name })
        // Every item names a purpose in both languages and a grant path.
        for (item in items) {
            assertTrue(item.name, item.purposeEn.isNotBlank())
            assertTrue(item.name, item.purposeAr.isNotBlank())
            assertNotNull(item.name, item.grant)
        }
    }

    @Test fun statesFollowAndroidVersionAndRealChecks() {
        assertEquals(PermissionCore.State.UNSUPPORTED, PermissionCore.stateFor(false, false, supported = false))
        assertEquals(PermissionCore.State.GRANTED, PermissionCore.stateFor(true, false, supported = true))
        assertEquals(PermissionCore.State.RESTRICTED, PermissionCore.stateFor(false, false, supported = true, restricted = true))
        assertEquals(PermissionCore.State.NOT_ASKED, PermissionCore.stateFor(false, false, supported = true))
        assertEquals(PermissionCore.State.DENIED, PermissionCore.stateFor(false, true, supported = true))
        assertEquals(PermissionCore.State.NOT_ASKED, PermissionCore.stateFor(null, false, supported = true))
        val items = PermissionCore.matrix(34, runtimeGranted = setOf("${p}POST_NOTIFICATIONS"),
            special = mapOf("${p}MANAGE_EXTERNAL_STORAGE" to false))
        assertEquals(PermissionCore.State.GRANTED, items.first { it.name == "${p}POST_NOTIFICATIONS" }.state)
        assertEquals(PermissionCore.State.NOT_ASKED, items.first { it.name == "${p}MANAGE_EXTERNAL_STORAGE" }.state)
        assertEquals(PermissionCore.State.DENIED, PermissionCore.matrix(34, asked = setOf("${p}MANAGE_EXTERNAL_STORAGE"),
            special = mapOf("${p}MANAGE_EXTERNAL_STORAGE" to false)).first { it.name == "${p}MANAGE_EXTERNAL_STORAGE" }.state)
        // Version-gated entries are honestly unsupported outside their range.
        assertEquals(PermissionCore.State.UNSUPPORTED, items.first { it.name == "${p}ACCESS_FINE_LOCATION" }.state)
        assertEquals(PermissionCore.State.UNSUPPORTED, items.first { it.name == "${p}READ_EXTERNAL_STORAGE" }.state)
        assertEquals(PermissionCore.State.UNSUPPORTED, PermissionCore.matrix(29).first { it.name == "${p}POST_NOTIFICATIONS" }.state)
    }

    @Test fun deviceControlPermissionsStayOptionalUntilTheFeatureIsEnabled() {
        val off = PermissionCore.matrix(34)
        for (name in PermissionCore.DEVICE_CONTROL) {
            val item = off.first { it.name == name }
            assertFalse(name, item.mandatory)
            assertFalse(name, item.inWizard)
        }
        val on = PermissionCore.matrix(34, features = setOf("deviceControl"))
        for (name in PermissionCore.DEVICE_CONTROL) {
            assertTrue(name, on.first { it.name == name }.mandatory)
            assertTrue(name, on.first { it.name == name }.inWizard)
        }
        // Basic operation is never gated on call/SMS access.
        assertTrue(off.first { it.name == "${p}POST_NOTIFICATIONS" }.mandatory)
        assertFalse(off.first { it.name == "${p}CAMERA" }.mandatory)
    }

    @Test fun theWizardDoesRuntimeFirstThenSpecialInGroupOrder() {
        val w = PermissionCore.wizard(PermissionCore.matrix(34))
        assertEquals("${p}POST_NOTIFICATIONS", w.first().name)
        assertTrue(w.indexOfFirst { it.runtime } < w.indexOfFirst { !it.runtime })
        assertTrue(w.none { it.state == PermissionCore.State.GRANTED || it.state == PermissionCore.State.UNSUPPORTED })
        assertTrue(w.none { it.name in PermissionCore.DEVICE_CONTROL })
        val on = PermissionCore.wizard(PermissionCore.matrix(34, features = setOf("deviceControl")))
        assertTrue(on.any { it.name == "${p}READ_SMS" })
        // Granted items leave the wizard.
        val granted = PermissionCore.wizard(PermissionCore.matrix(34, runtimeGranted = setOf("${p}POST_NOTIFICATIONS")))
        assertTrue(granted.none { it.name == "${p}POST_NOTIFICATIONS" })
    }

    @Test fun theSummaryAndStillMissingAreCountedFromTheMatrix() {
        val items = PermissionCore.matrix(34)
        val s = PermissionCore.summary(items)
        assertEquals(items.size, s.total)
        assertEquals(items.count { it.state == PermissionCore.State.GRANTED }, s.granted)
        assertEquals(items.count { it.mandatory && it.applicable && it.state != PermissionCore.State.GRANTED }, s.mandatoryMissing)
        assertEquals(items.count { it.state == PermissionCore.State.UNSUPPORTED }, s.unsupported)
        val missing = PermissionCore.stillMissing(items)
        assertTrue("${p}POST_NOTIFICATIONS" in missing)
        assertFalse("${p}CAMERA" in missing) // optional
        assertFalse("${p}ACCESS_FINE_LOCATION" in missing) // not applicable on 34
        assertFalse("${p}READ_SMS" in missing) // device control off
        assertTrue("${p}READ_SMS" in PermissionCore.stillMissing(PermissionCore.matrix(34, features = setOf("deviceControl"))))
    }

    @Test fun oemGuidanceIsHonestAboutDeepLinks() {
        val xiaomi = PermissionCore.oemGuide("Xiaomi")
        assertEquals("xiaomi", xiaomi.vendor)
        assertTrue(xiaomi.path.contains("Autostart"))
        assertTrue(xiaomi.deepLink) // OemCore has a MIUI autostart screen
        val realme = PermissionCore.oemGuide("realme")
        assertFalse(realme.deepLink) // documented path only, no vendor screen in OemCore
        assertTrue(realme.path.isNotBlank())
        // An unknown vendor is echoed honestly as normalized ("nothing"); the path stays
        // generic and there is no deep link to pretend worked.
        val other = PermissionCore.oemGuide("Nothing")
        assertEquals("nothing", other.vendor)
        assertFalse(other.deepLink)
        assertTrue(other.path.isNotBlank())
        assertEquals(7, PermissionCore.oemGuides().size)
    }

    @Test fun jsonCarriesTheItemsSummaryWizardAndOem() {
        val j = PermissionCore.toJson(PermissionCore.matrix(34), "Xiaomi")
        assertEquals(PermissionAuditCore.CATALOG.size + 3, j.getJSONArray("items").length())
        assertTrue(j.getJSONObject("summary").getInt("total") > 0)
        assertTrue(j.getJSONArray("wizard").length() > 0)
        assertTrue(j.getJSONArray("stillMissing").length() > 0)
        assertEquals("xiaomi", j.getJSONArray("oem").getJSONObject(0).getString("vendor"))
        val first = j.getJSONArray("items").getJSONObject(0)
        assertTrue(first.has("purpose"))
        assertTrue(first.getJSONObject("purpose").has("ar"))
    }
}
