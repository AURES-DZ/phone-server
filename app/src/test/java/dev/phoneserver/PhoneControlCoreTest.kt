package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlCoreTest {

    @Test fun aPlainActionWorksWithoutAnythingExtra() {
        val rows = PhoneControlCore.matrix(shizukuReady = false, deviceOwner = false, adminActive = false)
        val open = row(rows, "open")
        assertTrue(open.getBoolean("available"))
        assertEquals(PhoneControlCore.PLAIN, open.getString("mode"))
        assertTrue(open.isNull("reason"))
    }

    @Test fun aStopNeedsShizukuAndSaysSo() {
        val off = row(PhoneControlCore.matrix(false, false, false), "stop")
        assertFalse(off.getBoolean("available"))
        assertEquals(PhoneControlCore.NONE, off.getString("mode"))
        assertEquals("phone.cap.needRootOrShizuku", off.getString("reason"))

        val on = row(PhoneControlCore.matrix(true, false, false), "stop")
        assertTrue(on.getBoolean("available"))
        assertEquals(PhoneControlCore.SHIZUKU, on.getString("mode"))
        assertTrue(on.isNull("reason"))

        // A rooted phone can force-stop without Shizuku, and says so.
        val root = row(PhoneControlCore.matrix(false, false, false, rootReady = true), "stop")
        assertTrue(root.getBoolean("available"))
        assertEquals(PhoneControlCore.ROOT, root.getString("mode"))
    }

    @Test fun networkTogglesAreHonestPanelsWithoutPrivilege() {
        // Wi-Fi/Bluetooth/etc. without Shizuku or root only open a settings panel.
        val off = row(PhoneControlCore.matrix(false, false, false), "network")
        assertTrue(off.getBoolean("available"))
        assertEquals(PhoneControlCore.PANEL, off.getString("mode"))
        assertTrue(off.isNull("reason"))
        val shizuku = row(PhoneControlCore.matrix(true, false, false), "network")
        assertEquals(PhoneControlCore.SHIZUKU, shizuku.getString("mode"))
        val root = row(PhoneControlCore.matrix(false, false, false, rootReady = true), "network")
        assertEquals(PhoneControlCore.ROOT, root.getString("mode"))
        val hotspot = row(PhoneControlCore.matrix(false, false, false), "hotspot")
        assertEquals(PhoneControlCore.PANEL, hotspot.getString("mode"))
    }

    @Test fun lockNeedsTheAdministratorNotShizuku() {
        val off = row(PhoneControlCore.matrix(true, false, false), "lock")
        assertFalse("Shizuku cannot lock the screen", off.getBoolean("available"))
        assertEquals("phone.cap.needAdmin", off.getString("reason"))

        val on = row(PhoneControlCore.matrix(false, false, true), "lock")
        assertTrue(on.getBoolean("available"))
        assertEquals(PhoneControlCore.PLAIN, on.getString("mode"))
    }

    @Test fun deviceOwnerUnlocksTheOwnerColumn() {
        val ownerOnly = PhoneControlCore.matrix(shizukuReady = false, deviceOwner = true, adminActive = false)
        for (row in 0 until ownerOnly.length()) {
            val r = ownerOnly.getJSONObject(row)
            val id = r.getString("id")
            // Owner-only actions stay honest; the ones wired through Shizuku stay disabled.
            if (id == "open") assertTrue(r.getBoolean("available"))
            if (id == "stop") assertFalse(r.getBoolean("available"))
        }
    }

    @Test fun everyMatrixRowHasAGroupAndAKnownMode() {
        val rows = PhoneControlCore.matrix(true, true, true)
        assertTrue(rows.length() >= 12)
        val known = setOf(PhoneControlCore.PLAIN, PhoneControlCore.PANEL, PhoneControlCore.SHIZUKU, PhoneControlCore.OWNER, PhoneControlCore.ROOT, PhoneControlCore.NONE)
        for (i in 0 until rows.length()) {
            val r = rows.getJSONObject(i)
            assertTrue(r.getString("group") in setOf("apps", "device", "admin", "advanced"))
            assertTrue(r.getString("mode") in known)
        }
    }

    @Test fun aRealPackageNameIsRequiredAndDuplicatesAreDropped() {
        assertTrue(PhoneControlCore.validPackage("com.android.chrome"))
        assertTrue(PhoneControlCore.validPackage("dev.phoneserver"))
        assertFalse(PhoneControlCore.validPackage(""))
        assertFalse(PhoneControlCore.validPackage("nodots"))
        assertFalse(PhoneControlCore.validPackage("com.android;rm -rf /"))
        assertFalse(PhoneControlCore.validPackage("1bad.name"))

        assertEquals(
            listOf("com.a.b", "dev.phoneserver"),
            PhoneControlCore.cleanPackages(listOf(" com.a.b ", "com.a.b", "bad", "dev.phoneserver", ""))
        )
    }

    @Test fun bulkActionsAreClosedAndGoThroughShizuku() {
        for (a in PhoneControlCore.BULK_ACTIONS) {
            assertTrue(PhoneControlCore.validBulkAction(a))
            assertTrue(PhoneControlCore.bulkNeedsShizuku(a))
        }
        assertFalse(PhoneControlCore.validBulkAction("wipe"))
        assertFalse(PhoneControlCore.validBulkAction(""))
    }

    @Test fun nonBulkActionsDoNotClaimTheBulkShizukuGate() {
        // bulkNeedsShizuku must be a closed set: only real bulk actions need the privilege.
        // Invalid/unknown actions (and non-bulk "open") must not claim it.
        assertFalse(PhoneControlCore.bulkNeedsShizuku("open"))
        assertFalse(PhoneControlCore.bulkNeedsShizuku("wipe"))
        assertFalse(PhoneControlCore.bulkNeedsShizuku("garbage"))
        assertFalse(PhoneControlCore.bulkNeedsShizuku(""))
    }

    @Test fun limitBulkActionNeedsShizukuOrRootAndIsInMatrix() {
        // limit is a bulk action (sets standby bucket), so it needs Shizuku or root.
        assertTrue(PhoneControlCore.validBulkAction("limit"))
        assertTrue(PhoneControlCore.bulkNeedsShizuku("limit"))

        // Matrix should have an entry for limit with Shizuku/root mechanisms.
        val rows = PhoneControlCore.matrix(shizukuReady = false, deviceOwner = false, adminActive = false)
        val limitOff = row(rows, "limit")
        assertFalse(limitOff.getBoolean("available"))
        assertEquals(PhoneControlCore.NONE, limitOff.getString("mode"))
        assertEquals("phone.cap.needRootOrShizuku", limitOff.getString("reason"))

        val limitShizuku = row(PhoneControlCore.matrix(true, false, false), "limit")
        assertTrue(limitShizuku.getBoolean("available"))
        assertEquals(PhoneControlCore.SHIZUKU, limitShizuku.getString("mode"))

        val limitRoot = row(PhoneControlCore.matrix(false, false, false, rootReady = true), "limit")
        assertTrue(limitRoot.getBoolean("available"))
        assertEquals(PhoneControlCore.ROOT, limitRoot.getString("mode"))
    }

    @Test fun deviceValuesAreClampedToWhatAndroidAccepts() {
        assertEquals(0, PhoneControlCore.clampBrightness(-5))
        assertEquals(128, PhoneControlCore.clampBrightness(128))
        assertEquals(255, PhoneControlCore.clampBrightness(999))
        assertEquals(0, PhoneControlCore.clampVolume(-1))
        assertEquals(100, PhoneControlCore.clampVolume(250))
        assertEquals(5_000L, PhoneControlCore.clampTimeout(1))
        assertEquals(30L * 60_000L, PhoneControlCore.clampTimeout(9_999_999))
        assertEquals(30_000L, PhoneControlCore.clampTimeout(30_000))
        for (m in 0..3) assertTrue(PhoneControlCore.validDnd(m))
        assertFalse(PhoneControlCore.validDnd(-1))
        assertFalse(PhoneControlCore.validDnd(4))
    }

    @Test fun permissionGroupsCoverTheCommonDangerousPermissions() {
        assertEquals("camera", PhoneControlCore.permissionGroup("android.permission.CAMERA"))
        assertEquals("microphone", PhoneControlCore.permissionGroup("android.permission.RECORD_AUDIO"))
        assertEquals("location", PhoneControlCore.permissionGroup("android.permission.ACCESS_FINE_LOCATION"))
        assertEquals("sms", PhoneControlCore.permissionGroup("android.permission.SEND_SMS"))
        assertEquals("other", PhoneControlCore.permissionGroup("android.permission.INTERNET"))
    }

    private fun row(rows: org.json.JSONArray, id: String): JSONObject {
        for (i in 0 until rows.length()) {
            val r = rows.getJSONObject(i)
            if (r.getString("id") == id) return r
        }
        throw AssertionError("matrix row $id is missing")
    }
}
