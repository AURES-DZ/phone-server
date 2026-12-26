package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class PermissionAuditCoreTest {

    @Test fun catalogHas36Entries() {
        assertEquals(36, PermissionAuditCore.CATALOG.size)
        assertTrue(PermissionAuditCore.verifyCatalogSize())
    }

    @Test fun runtimeCoreHasCorrectPermissions() {
        val names = PermissionAuditCore.RUNTIME_CORE.map { it.name }.toSet()
        val expected = setOf(
            "android.permission.CAMERA",
            "android.permission.RECORD_AUDIO",
            "android.permission.FOREGROUND_SERVICE_CAMERA",
            "android.permission.FOREGROUND_SERVICE_MICROPHONE",
            "android.permission.CHANGE_WIFI_STATE",
            "android.permission.NEARBY_WIFI_DEVICES",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.CHANGE_WIFI_MULTICAST_STATE",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.BLUETOOTH_CONNECT",
            "android.permission.USE_BIOMETRIC",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.READ_CALL_LOG",
            "android.permission.READ_SMS",
            "android.permission.RECEIVE_SMS",
            "android.permission.SEND_SMS",
            "android.permission.CALL_PHONE",
            "android.permission.READ_PHONE_STATE",
        )
        assertEquals(expected, names)
    }

    @Test fun specialCoreHasCorrectPermissions() {
        val names = PermissionAuditCore.SPECIAL_CORE.map { it.name }.toSet()
        val expected = setOf(
            "android.permission.USE_FULL_SCREEN_INTENT",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.MANAGE_EXTERNAL_STORAGE",
            "android.permission.PACKAGE_USAGE_STATS",
            "android.permission.SYSTEM_ALERT_WINDOW",
        )
        assertEquals(expected, names)
    }

    @Test fun applicableChecksSdkBounds() {
        // FOREGROUND_SERVICE_CAMERA: minSdk=31
        val cameraFs = PermissionAuditCore.CATALOG.first { it.name == "android.permission.FOREGROUND_SERVICE_CAMERA" }
        assertFalse(PermissionAuditCore.applicable(cameraFs, 30))
        assertTrue(PermissionAuditCore.applicable(cameraFs, 31))
        assertTrue(PermissionAuditCore.applicable(cameraFs, 34))

        // NEARBY_WIFI_DEVICES: minSdk=33
        val nearby = PermissionAuditCore.CATALOG.first { it.name == "android.permission.NEARBY_WIFI_DEVICES" }
        assertFalse(PermissionAuditCore.applicable(nearby, 32))
        assertTrue(PermissionAuditCore.applicable(nearby, 33))
        assertTrue(PermissionAuditCore.applicable(nearby, 34))

        // BLUETOOTH_CONNECT: minSdk=31
        val btConnect = PermissionAuditCore.CATALOG.first { it.name == "android.permission.BLUETOOTH_CONNECT" }
        assertFalse(PermissionAuditCore.applicable(btConnect, 30))
        assertTrue(PermissionAuditCore.applicable(btConnect, 31))

        // WRITE_EXTERNAL_STORAGE: maxSdk=29
        val writeExt = PermissionAuditCore.CATALOG.first { it.name == "android.permission.WRITE_EXTERNAL_STORAGE" }
        assertTrue(PermissionAuditCore.applicable(writeExt, 28))
        assertTrue(PermissionAuditCore.applicable(writeExt, 29))
        assertFalse(PermissionAuditCore.applicable(writeExt, 30))

        // ACCESS_FINE_LOCATION: maxSdk=32
        val fineLoc = PermissionAuditCore.CATALOG.first { it.name == "android.permission.ACCESS_FINE_LOCATION" }
        assertTrue(PermissionAuditCore.applicable(fineLoc, 31))
        assertTrue(PermissionAuditCore.applicable(fineLoc, 32))
        assertFalse(PermissionAuditCore.applicable(fineLoc, 33))

        // POST_NOTIFICATIONS: minSdk=33
        val postNotif = PermissionAuditCore.CATALOG.first { it.name == "android.permission.POST_NOTIFICATIONS" }
        assertFalse(PermissionAuditCore.applicable(postNotif, 32))
        assertTrue(PermissionAuditCore.applicable(postNotif, 33))

        // USE_FULL_SCREEN_INTENT: minSdk=34
        val fullScreen = PermissionAuditCore.CATALOG.first { it.name == "android.permission.USE_FULL_SCREEN_INTENT" }
        assertFalse(PermissionAuditCore.applicable(fullScreen, 33))
        assertTrue(PermissionAuditCore.applicable(fullScreen, 34))
    }

    @Test fun missingReturnsUnmatchedRuntimePermissions() {
        val runtimeGranted = setOf("android.permission.CAMERA", "android.permission.RECORD_AUDIO")
        val specialChecks = mapOf<String, Boolean>()
        val sdk = 34

        val missing = PermissionAuditCore.missing(runtimeGranted, specialChecks, sdk)

        // Should include runtime permissions not in granted set
        val names = missing.map { it.name }.toSet()
        assertTrue(names.contains("android.permission.CHANGE_WIFI_STATE"))
        assertTrue(names.contains("android.permission.POST_NOTIFICATIONS"))
        assertTrue(names.contains("android.permission.NEARBY_WIFI_DEVICES"))
        // Should not include already granted
        assertFalse(names.contains("android.permission.CAMERA"))
        assertFalse(names.contains("android.permission.RECORD_AUDIO"))
    }

    @Test fun missingExcludesNormalAndSpecialFromRuntimeCheck() {
        val runtimeGranted = setOf<String>()
        val specialChecks = mapOf<String, Boolean>()
        val sdk = 34

        val missing = PermissionAuditCore.missing(runtimeGranted, specialChecks, sdk)

        val names = missing.map { it.name }.toSet()
        // NORMAL permissions should not be in missing (they don't need runtime grant)
        assertFalse(names.contains("android.permission.INTERNET"))
        assertFalse(names.contains("android.permission.ACCESS_NETWORK_STATE"))
        // SPECIAL permissions handled separately via specialChecks
        assertFalse(names.contains("android.permission.MANAGE_EXTERNAL_STORAGE"))
    }

    @Test fun missingIncludesSpecialWhenNotGranted() {
        val runtimeGranted = setOf<String>()
        val specialChecks = mapOf(
            "android.permission.MANAGE_EXTERNAL_STORAGE" to false,
            "android.permission.PACKAGE_USAGE_STATS" to false,
        )
        val sdk = 34

        val missing = PermissionAuditCore.missing(runtimeGranted, specialChecks, sdk)

        val names = missing.map { it.name }.toSet()
        assertTrue(names.contains("android.permission.MANAGE_EXTERNAL_STORAGE"))
        assertTrue(names.contains("android.permission.PACKAGE_USAGE_STATS"))
    }

    @Test fun missingExcludesSpecialWhenGranted() {
        val runtimeGranted = setOf<String>()
        val specialChecks = mapOf(
            "android.permission.MANAGE_EXTERNAL_STORAGE" to true,
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" to false,
        )
        val sdk = 34

        val missing = PermissionAuditCore.missing(runtimeGranted, specialChecks, sdk)

        val names = missing.map { it.name }.toSet()
        assertFalse(names.contains("android.permission.MANAGE_EXTERNAL_STORAGE"))
        assertTrue(names.contains("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
    }

    @Test fun decideReturnsDisabledWhenDisabled() {
        val missing = listOf(PermissionAuditCore.Entry("android.permission.CAMERA", PermissionAuditCore.Kind.RUNTIME, true))
        val decision = PermissionAuditCore.decide(missing, false, null, 1000)
        assertEquals(PermissionAuditCore.Decision.DISABLED, decision.decision)
    }

    @Test fun decideReturnsDisabledWhenNoMissing() {
        val decision = PermissionAuditCore.decide(emptyList(), true, null, 1000)
        assertEquals(PermissionAuditCore.Decision.DISABLED, decision.decision)
    }

    @Test fun decideReturnsNotifyWhenEnabledAndMissingAndNeverNotified() {
        val missing = listOf(PermissionAuditCore.Entry("android.permission.CAMERA", PermissionAuditCore.Kind.RUNTIME, true))
        val decision = PermissionAuditCore.decide(missing, true, null, 1000)
        assertEquals(PermissionAuditCore.Decision.NOTIFY, decision.decision)
        assertEquals(1, decision.missingCount)
    }

    @Test fun decideReturnsSuppressWhenAlreadyNotifiedToday() {
        val missing = listOf(PermissionAuditCore.Entry("android.permission.CAMERA", PermissionAuditCore.Kind.RUNTIME, true))
        val decision = PermissionAuditCore.decide(missing, true, 1000, 1000)
        assertEquals(PermissionAuditCore.Decision.SUPPRESS, decision.decision)
    }

    @Test fun decideReturnsNotifyWhenNotifiedYesterday() {
        val missing = listOf(PermissionAuditCore.Entry("android.permission.CAMERA", PermissionAuditCore.Kind.RUNTIME, true))
        val decision = PermissionAuditCore.decide(missing, true, 999, 1000)
        assertEquals(PermissionAuditCore.Decision.NOTIFY, decision.decision)
    }

    @Test fun fingerprintIsStable() {
        val missing = listOf(
            PermissionAuditCore.Entry("android.permission.CAMERA", PermissionAuditCore.Kind.RUNTIME, true),
            PermissionAuditCore.Entry("android.permission.RECORD_AUDIO", PermissionAuditCore.Kind.RUNTIME, true),
        )
        val fp1 = PermissionAuditCore.fingerprint(missing)
        val fp2 = PermissionAuditCore.fingerprint(missing)
        assertEquals(fp1, fp2)
    }

    @Test fun fingerprintChangesWhenMissingChanges() {
        val missing1 = listOf(PermissionAuditCore.Entry("android.permission.CAMERA", PermissionAuditCore.Kind.RUNTIME, true))
        val missing2 = listOf(
            PermissionAuditCore.Entry("android.permission.CAMERA", PermissionAuditCore.Kind.RUNTIME, true),
            PermissionAuditCore.Entry("android.permission.RECORD_AUDIO", PermissionAuditCore.Kind.RUNTIME, true),
        )
        assertNotEquals(PermissionAuditCore.fingerprint(missing1), PermissionAuditCore.fingerprint(missing2))
    }

    @Test fun epochDayIsNonZero() {
        assertTrue(PermissionAuditCore.epochDay() > 0)
    }

    @Test fun toJsonProducesValidJson() {
        val json = PermissionAuditCore.toJson()
        assertTrue(json.contains("catalog"))
        assertTrue(json.contains("count"))
        assertTrue(json.contains("36"))
    }

    @Test fun corePermissionsIdentifiedCorrectly() {
        // Verify core flags for key permissions
        val catalog = PermissionAuditCore.CATALOG
        val camera = catalog.first { it.name == "android.permission.CAMERA" }
        assertTrue(camera.core)

        val internet = catalog.first { it.name == "android.permission.INTERNET" }
        assertTrue(internet.core)

        val fullScreen = catalog.first { it.name == "android.permission.USE_FULL_SCREEN_INTENT" }
        assertTrue(fullScreen.core)

        val manageStorage = catalog.first { it.name == "android.permission.MANAGE_EXTERNAL_STORAGE" }
        assertTrue(manageStorage.core)

        val batteryOpt = catalog.first { it.name == "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" }
        assertTrue(batteryOpt.core)

        // NORMAL permission that's not core (e.g., BLUETOOTH maxSdk=30)
        val bluetooth = catalog.first { it.name == "android.permission.BLUETOOTH" }
        assertTrue(bluetooth.core) // It's core for legacy support
    }
}