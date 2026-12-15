package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateTransportCoreTest {
    private fun inputs(block: UpdateTransportCore.TierInputs.() -> UpdateTransportCore.TierInputs) =
        UpdateTransportCore.TierInputs().block()

    // ===== transport selection: highest privilege first =====================================

    @Test fun noSignalsFallsBackToTheStockPromptHonestly() {
        val t = UpdateTransportCore.selectTransport(UpdateTransportCore.TierInputs())
        assertEquals(UpdateTransportCore.Transport.STOCK_PROMPT, t)
        assertFalse(t.silent)
    }

    @Test fun deviceOwnerWinsOverEveryOtherTier() {
        val t = UpdateTransportCore.selectTransport(inputs {
            copy(
                deviceOwner = true, rootAvailable = true, shizukuReady = true,
                adbShellGranted = true, accessibilityEnabled = true, accessibilityOptIn = true,
            )
        })
        assertEquals(UpdateTransportCore.Transport.SILENT_PACKAGE_INSTALLER, t)
        assertTrue(t.silent)
    }

    @Test fun selfInstallerWinsOverRootAndShizuku() {
        val t = UpdateTransportCore.selectTransport(inputs {
            copy(selfInstaller = true, rootAvailable = true, shizukuReady = true)
        })
        assertEquals(UpdateTransportCore.Transport.SILENT_PACKAGE_INSTALLER, t)
    }

    @Test fun rootWinsOverShizukuAdbAndAccessibility() {
        val t = UpdateTransportCore.selectTransport(inputs {
            copy(
                rootAvailable = true, shizukuReady = true, adbShellGranted = true,
                accessibilityEnabled = true, accessibilityOptIn = true,
            )
        })
        assertEquals(UpdateTransportCore.Transport.SILENT_ROOT, t)
    }

    @Test fun shizukuWinsOverAdbAndAccessibility() {
        val t = UpdateTransportCore.selectTransport(inputs {
            copy(shizukuReady = true, adbShellGranted = true, accessibilityEnabled = true, accessibilityOptIn = true)
        })
        assertEquals(UpdateTransportCore.Transport.SILENT_SHIZUKU, t)
    }

    @Test fun pairedAdbWinsOverAccessibility() {
        val t = UpdateTransportCore.selectTransport(inputs {
            copy(adbShellGranted = true, accessibilityEnabled = true, accessibilityOptIn = true)
        })
        assertEquals(UpdateTransportCore.Transport.SILENT_ADB, t)
    }

    @Test fun accessibilityNeedsBothEnabledAndOptedIn() {
        assertEquals(
            UpdateTransportCore.Transport.SILENT_ACCESSIBILITY,
            UpdateTransportCore.selectTransport(
                inputs { copy(accessibilityEnabled = true, accessibilityOptIn = true) },
            ),
        )
        // Enabled but never opted in: accessibility alone must not be chosen.
        assertEquals(
            UpdateTransportCore.Transport.STOCK_PROMPT,
            UpdateTransportCore.selectTransport(inputs { copy(accessibilityEnabled = true) }),
        )
        assertEquals(
            UpdateTransportCore.Transport.STOCK_PROMPT,
            UpdateTransportCore.selectTransport(inputs { copy(accessibilityOptIn = true) }),
        )
    }

    @Test fun canRequestInstallsAloneDoesNotMakeAnythingSilent() {
        val t = UpdateTransportCore.selectTransport(inputs { copy(canRequestInstalls = true) })
        assertEquals(UpdateTransportCore.Transport.STOCK_PROMPT, t)
        assertFalse(t.silent)
    }

    @Test fun meteredBatteryAndChannelDoNotChangeTheTransport() {
        val t = UpdateTransportCore.selectTransport(inputs {
            copy(shizukuReady = true, meteredNetwork = true, onBatterySaverOrLow = true, channelStable = false)
        })
        assertEquals(UpdateTransportCore.Transport.SILENT_SHIZUKU, t)
    }

    // ===== download policy ===================================================================

    @Test fun noAutoDownloadSwitchMeansNoDownload() {
        assertFalse(UpdateTransportCore.shouldDownloadNow(UpdateTransportCore.TierInputs(charging = true), autoDownload = false))
    }

    @Test fun unmeteredNetworkDownloadsByDefault() {
        assertTrue(UpdateTransportCore.shouldDownloadNow(UpdateTransportCore.TierInputs(charging = true), autoDownload = true))
        assertTrue(
            UpdateTransportCore.shouldDownloadNow(
                UpdateTransportCore.TierInputs(batteryPercent = 80), autoDownload = true,
            ),
        )
    }

    @Test fun meteredNetworkNeedsTheUserPolicy() {
        val metered = UpdateTransportCore.TierInputs(meteredNetwork = true, charging = true)
        assertFalse(UpdateTransportCore.shouldDownloadNow(metered, autoDownload = true))
        assertTrue(UpdateTransportCore.shouldDownloadNow(metered, autoDownload = true, allowMeteredDownload = true))
    }

    @Test fun lowBatteryOnBatteryDefersButChargingOverrides() {
        val low = UpdateTransportCore.TierInputs(batteryPercent = 10)
        assertFalse(UpdateTransportCore.shouldDownloadNow(low, autoDownload = true))
        assertTrue(UpdateTransportCore.shouldDownloadNow(low.copy(charging = true), autoDownload = true))
        // Exactly at the floor is enough; one below is not.
        assertTrue(
            UpdateTransportCore.shouldDownloadNow(
                UpdateTransportCore.TierInputs(batteryPercent = UpdateTransportCore.LOW_BATTERY_PERCENT),
                autoDownload = true,
            ),
        )
        assertFalse(
            UpdateTransportCore.shouldDownloadNow(
                UpdateTransportCore.TierInputs(batteryPercent = UpdateTransportCore.LOW_BATTERY_PERCENT - 1),
                autoDownload = true,
            ),
        )
    }

    @Test fun batterySaverDefersEvenAtAHighLevelUnlessCharging() {
        val saver = UpdateTransportCore.TierInputs(onBatterySaverOrLow = true, batteryPercent = 90)
        assertFalse(UpdateTransportCore.shouldDownloadNow(saver, autoDownload = true))
        assertTrue(UpdateTransportCore.shouldDownloadNow(saver.copy(charging = true), autoDownload = true))
    }

    @Test fun unknownBatteryLevelAloneDoesNotDefer() {
        assertTrue(
            UpdateTransportCore.shouldDownloadNow(
                UpdateTransportCore.TierInputs(batteryPercent = -1), autoDownload = true,
            ),
        )
    }

    // ===== cluster rollout order =============================================================

    @Test fun followersFirstSortedLeaderLast() {
        assertEquals(
            listOf("bravo", "charlie", "delta", "alpha"),
            UpdateTransportCore.rolloutOrder(listOf("delta", "alpha", "charlie", "bravo"), leaderId = "alpha"),
        )
    }

    @Test fun leaderOnlyClusterIsJustTheLeader() {
        assertEquals(listOf("alpha"), UpdateTransportCore.rolloutOrder(listOf("alpha"), leaderId = "alpha"))
    }

    @Test fun emptyClusterStaysEmpty() {
        assertEquals(emptyList<String>(), UpdateTransportCore.rolloutOrder(emptyList(), leaderId = "alpha"))
        assertEquals(emptyList<String>(), UpdateTransportCore.rolloutOrder(emptyList(), leaderId = null))
    }

    @Test fun leaderNotInTheClusterIsNotInvented() {
        assertEquals(
            listOf("bravo", "charlie"),
            UpdateTransportCore.rolloutOrder(listOf("charlie", "bravo"), leaderId = "alpha"),
        )
    }

    @Test fun noLeaderMeansEveryMemberSortedAndDuplicatesCollapse() {
        assertEquals(
            listOf("alpha", "bravo"),
            UpdateTransportCore.rolloutOrder(listOf("bravo", "alpha", "bravo"), leaderId = null),
        )
    }

    // ===== staged-APK validation =============================================================

    private val pkg = "dev.phoneserver"
    private val cert = "AA:BB:CC:DD"
    private val stageDir = "/data/user/0/dev.phoneserver/files/updates"

    private fun staged(
        packageName: String = pkg,
        fingerprints: Set<String> = setOf(cert),
        path: String = "$stageDir/update.apk",
        versionCode: Long = 200,
    ) = UpdateTransportCore.StagedApkCheck(packageName, fingerprints, path, versionCode)

    private fun validate(
        check: UpdateTransportCore.StagedApkCheck,
        expectedFingerprints: Set<String> = setOf(cert),
        dir: String? = stageDir,
        currentVersionCode: Long = 100,
        downgradePermitted: Boolean = false,
    ) = UpdateTransportCore.validateStagedApk(
        check, expectedPackage = pkg, expectedFingerprints = expectedFingerprints,
        allowedStagingDir = dir, currentVersionCode = currentVersionCode,
        downgradePermitted = downgradePermitted,
    )

    @Test fun stagedApkPassesWhenEverythingMatches() {
        assertEquals(UpdateTransportCore.StagedRejection.OK, validate(staged()))
    }

    @Test fun stagedApkRejectsTheWrongPackageBeforeTheSigner() {
        assertEquals(
            UpdateTransportCore.StagedRejection.WRONG_PACKAGE,
            validate(staged(packageName = "dev.other", fingerprints = setOf("11:22"))),
        )
    }

    @Test fun stagedApkRejectsAWrongSignerAndAnUnsignedApk() {
        assertEquals(
            UpdateTransportCore.StagedRejection.WRONG_SIGNER,
            validate(staged(fingerprints = setOf("11:22:33"))),
        )
        assertEquals(
            UpdateTransportCore.StagedRejection.WRONG_SIGNER,
            validate(staged(fingerprints = emptySet())),
        )
    }

    @Test fun signerFormattingDoesNotMatter() {
        assertEquals(
            UpdateTransportCore.StagedRejection.OK,
            validate(staged(fingerprints = setOf("aabbccdd")), expectedFingerprints = setOf("AA:BB:CC:DD")),
        )
        assertEquals(
            UpdateTransportCore.StagedRejection.OK,
            validate(staged(fingerprints = setOf("AA BB CC DD")), expectedFingerprints = setOf("aabbccdd")),
        )
    }

    @Test fun stagedApkRejectsPathsOutsideTheStagingDir() {
        assertEquals(
            UpdateTransportCore.StagedRejection.WRONG_PATH,
            validate(staged(path = "/data/local/tmp/update.apk")),
        )
        assertEquals(
            UpdateTransportCore.StagedRejection.WRONG_PATH,
            validate(staged(path = "$stageDir/../update.apk")),
        )
        // A sibling sharing the prefix is still outside.
        assertEquals(
            UpdateTransportCore.StagedRejection.WRONG_PATH,
            validate(staged(path = "$stageDir-evil/update.apk")),
        )
        // Inside a subdirectory of the staging dir is fine.
        assertEquals(
            UpdateTransportCore.StagedRejection.OK,
            validate(staged(path = "$stageDir/nested/update.apk")),
        )
        // Without a staging dir constraint the path check is skipped.
        assertEquals(
            UpdateTransportCore.StagedRejection.OK,
            validate(staged(path = "/anywhere/update.apk"), dir = null),
        )
    }

    @Test fun stagedApkRejectsADowngradeWithoutAPermit() {
        assertEquals(
            UpdateTransportCore.StagedRejection.DOWNGRADE_WITHOUT_PERMIT,
            validate(staged(versionCode = 50)),
        )
        assertEquals(
            UpdateTransportCore.StagedRejection.OK,
            validate(staged(versionCode = 50), downgradePermitted = true),
        )
        // Same version and upgrade are fine without a permit.
        assertEquals(UpdateTransportCore.StagedRejection.OK, validate(staged(versionCode = 100)))
        assertEquals(UpdateTransportCore.StagedRejection.OK, validate(staged(versionCode = 101)))
        // Unknown version code skips the downgrade check.
        assertEquals(UpdateTransportCore.StagedRejection.OK, validate(staged(versionCode = -1)))
    }
}
