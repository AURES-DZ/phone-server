package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class ShizukuShellCoreTest {
    private fun ok(cmd: String) {
        val v = ShizukuShellCore.validate(cmd)
        assertTrue("expected accept for [$cmd], got ${v.reason}", v.ok)
    }
    private fun no(cmd: String, reason: String? = null) {
        val v = ShizukuShellCore.validate(cmd)
        assertFalse("expected refuse for [$cmd]", v.ok)
        assertNull(v.command)
        if (reason != null) assertEquals("for [$cmd]", reason, v.reason)
    }

    @Test fun pmFormsAccepted() {
        ok("pm install -r -d /sdcard/Download/app.apk")
        ok("pm install /storage/emulated/0/Download/app.apk")
        ok("pm uninstall com.example.app")
        ok("pm uninstall -k com.example.app")
        ok("pm path com.example.app")
        ok("pm list packages")
        ok("pm list packages -f -3")
    }

    @Test fun pmFormsRefused() {
        no("pm clear com.example.app", "pm-subcommand-not-allowlisted")
        no("pm install --bypass /sdcard/app.apk", "pm-install-flag-not-allowlisted")
        no("pm install -r -r /sdcard/app.apk", "pm-install-flag-duplicated")
        no("pm install /data/local/tmp/app.apk", "pm-install-path-not-shared-apk")
        no("pm install /sdcard/app.zip", "pm-install-path-not-shared-apk")
        no("pm uninstall not-a-package", "pm-package-shape")
        no("pm list", "pm-list-not-packages")
        no("pm list packages -a", "pm-list-flag-not-allowlisted")
    }

    @Test fun amFormsAccepted() {
        ok("am start -n com.example.app/.ui.MainActivity")
        ok("am start -W -n com.example.app/com.example.app.ui.MainActivity")
        ok("am start -a android.intent.action.VIEW content://media/external/images/1")
        ok("am force-stop com.example.app")
    }

    @Test fun amFormsRefused() {
        no("am broadcast -a com.example.X", "am-subcommand-not-allowlisted")
        no("am start", "am-start-target-missing")
        no("am start -n MainActivity", "am-start-component-shape")
        no("am start com.example.app", "am-start-data-not-allowed")
        no("am force-stop com.example.app extra", "am-force-stop-package-shape")
    }

    @Test fun logcatFormsAccepted() {
        ok("logcat -d")
        ok("logcat -d -t 200")
        ok("logcat -d ActivityManager:I")
        ok("logcat -d -s mytag")
        ok("logcat -d -t 50 mytag:E")
    }

    @Test fun logcatFormsRefused() {
        no("logcat", "logcat-requires-dump-flag")
        no("logcat -c", "logcat-requires-dump-flag")
        no("logcat -d -c", "logcat-arg-not-allowlisted")
        no("logcat -d -t 0", "logcat-lines-range")
        no("logcat -d -t 99999", "logcat-lines-range")
        no("logcat -d tag:X", "logcat-filter-shape")
        no("logcat -d -b all", "logcat-arg-not-allowlisted")
    }

    @Test fun dumpsysUiautomatorScreencapAccepted() {
        ok("dumpsys package com.example.app")
        ok("dumpsys activity")
        ok("dumpsys activity top")
        ok("uiautomator dump")
        ok("uiautomator dump /sdcard/window.xml")
        ok("screencap -p /sdcard/screen.png")
    }

    @Test fun dumpsysUiautomatorScreencapRefused() {
        no("dumpsys battery", "dumpsys-service-not-allowlisted")
        no("dumpsys package", "dumpsys-package-shape")
        no("uiautomator runtest", "uiautomator-subcommand-not-allowlisted")
        no("uiautomator dump /sdcard/window.txt", "uiautomator-path-not-allowed")
        no("screencap /sdcard/screen.png", "screencap-requires-png-path")
        no("screencap -p /data/data/com.example/screen.png", "screencap-path-not-allowed")
    }

    @Test fun metacharsAndUnknownCommandsRefused() {
        no("", "empty-command")
        no("rm -rf /", "command-not-allowlisted")
        no("id", "command-not-allowlisted")
        no("pm list packages | head", "shell-metachar")
        no("pm list packages; rm -rf /", "shell-metachar")
        no("screencap -p /sdcard/a.png > /sdcard/b.png", "shell-metachar")
        no("logcat -d " + '$' + "(id)", "shell-metachar")
        no("logcat -d `id`", "shell-metachar")
        no("pm path com.example.app && id", "shell-metachar")
        no("uiautomator dump '/sdcard/a b.xml'", "shell-metachar")
        no("dumpsys package com.example.app\\nrm", null)
    }

    @Test fun acceptedCommandIsRebuiltCanonically() {
        val v = ShizukuShellCore.validate("  pm   list\tpackages  ")
        assertTrue(v.ok)
        assertEquals("pm list packages", v.command)
    }

    @Test fun sharedApkPathNormalization() {
        assertEquals("/storage/emulated/0/Download/app.apk",
            ShizukuShellCore.normalizeSharedApkPath("/sdcard/Download/app.apk"))
        assertEquals("/storage/emulated/0/app.apk",
            ShizukuShellCore.normalizeSharedApkPath("/storage/emulated/0/app.apk"))
        assertNull(ShizukuShellCore.normalizeSharedApkPath("/sdcard/../app.apk"))
        assertEquals("/storage/emulated/0/app.apk/extra.apk",
            ShizukuShellCore.normalizeSharedApkPath("/sdcard/app.apk/extra.apk"))
        assertNull(ShizukuShellCore.normalizeSharedApkPath("app.apk"))
        assertNull(ShizukuShellCore.normalizeSharedApkPath("/data/local/tmp/app.apk"))
        assertNull(ShizukuShellCore.normalizeSharedApkPath("/sdcard/app.APK"))
    }

    @Test fun packageShape() {
        assertTrue(ShizukuShellCore.isPackage("com.example.app"))
        assertFalse(ShizukuShellCore.isPackage("com.example"))
        assertFalse(ShizukuShellCore.isPackage("1com.example.app"))
        assertFalse(ShizukuShellCore.isPackage("com.example.app;rm"))
    }
}
