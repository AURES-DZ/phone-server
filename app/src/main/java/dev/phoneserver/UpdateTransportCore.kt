package dev.phoneserver

/**
 * Pure decision logic for adaptive self-update: which install transport the phone's current
 * privileges allow, whether an automatic download may start now, the cluster rollout order,
 * and whether a staged APK may be installed at all. No Android imports: the Android shell
 * ([Updater]) reads the live signals into [TierInputs] and acts on the decisions. Unit-tested.
 *
 * Transport ladder, highest privilege first (the order [Transport] is declared in):
 * silent PackageInstaller session (device owner, or an API 31+ self-installed update whose
 * session the system commits without asking) > root shell > Shizuku shell > paired local
 * ADB shell > accessibility automation (explicit opt-in only) > the stock installer prompt.
 * [Transport.STOCK_PROMPT] is the honest last fallback: it is chosen only when no silent
 * tier's signal is present, never dressed up as silent.
 *
 * Implementation status in this codebase today: the PackageInstaller session and the
 * Shizuku `pm install` streaming already exist and are routed by [Updater]. Root, local
 * ADB and accessibility have no APK-install backend yet, so a caller finding one of those
 * tiers selected falls back to an implemented path instead of inventing an installer; the
 * core still reports the tier the privileges allow. There is likewise no live local-ADB
 * shell signal or accessibility service in the app today, so the shell passes those inputs
 * as false until those features land.
 */
object UpdateTransportCore {

    /** Install transports, declared highest-privilege-first. */
    enum class Transport {
        SILENT_PACKAGE_INSTALLER,
        SILENT_ROOT,
        SILENT_SHIZUKU,
        SILENT_ADB,
        SILENT_ACCESSIBILITY,
        STOCK_PROMPT,
        ;

        /** True for every tier except the stock prompt. */
        val silent: Boolean get() = this != STOCK_PROMPT
    }

    /** Battery floor for starting an automatic download on battery, matching HA replication. */
    const val LOW_BATTERY_PERCENT = 20

    /**
     * Live privilege/network/battery signals, read by the Android shell at check time.
     *
     * - [selfInstaller]: this app installed the version it is replacing, on API 31+, so a
     *   PackageInstaller session with `USER_ACTION_NOT_REQUIRED` commits silently. The
     *   caller only sets this on API 31+.
     * - [adbShellGranted]: reserved for the paired local-ADB tier. No live signal exists in
     *   the code yet, so the shell passes false.
     * - [accessibilityEnabled] needs [accessibilityOptIn] too: the tier is opt-in only and
     *   never selected merely because a service happens to be enabled.
     * - [canRequestInstalls] never selects a silent tier; the stock prompt handles the
     *   not-allowed case with a settings shortcut.
     * - [channelStable] is carried for the shell's reporting; channel filtering itself stays
     *   with `UpdatePrefsCore` and does not change the transport.
     * - [batteryPercent] is -1 when unknown; unknown alone does not defer a download.
     */
    data class TierInputs(
        val rootAvailable: Boolean = false,
        val shizukuReady: Boolean = false,
        val adbShellGranted: Boolean = false,
        val deviceOwner: Boolean = false,
        val accessibilityEnabled: Boolean = false,
        val accessibilityOptIn: Boolean = false,
        val selfInstaller: Boolean = false,
        val canRequestInstalls: Boolean = false,
        val meteredNetwork: Boolean = false,
        val onBatterySaverOrLow: Boolean = false,
        val batteryPercent: Int = -1,
        val charging: Boolean = false,
        val channelStable: Boolean = true,
    )

    /** The highest-privilege transport [inputs] allow; [Transport.STOCK_PROMPT] only as last resort. */
    fun selectTransport(inputs: TierInputs): Transport = when {
        inputs.deviceOwner || inputs.selfInstaller -> Transport.SILENT_PACKAGE_INSTALLER
        inputs.rootAvailable -> Transport.SILENT_ROOT
        inputs.shizukuReady -> Transport.SILENT_SHIZUKU
        inputs.adbShellGranted -> Transport.SILENT_ADB
        inputs.accessibilityEnabled && inputs.accessibilityOptIn -> Transport.SILENT_ACCESSIBILITY
        else -> Transport.STOCK_PROMPT
    }

    /**
     * Whether an automatic download may start right now.
     *
     * - Without [autoDownload] — the user's "download automatically" switch — never.
     * - On an unmetered network, yes (the default), unless the battery rule defers it.
     * - On a metered network, only when the user policy allows it ([allowMeteredDownload]).
     * - On battery, deferred while battery saver is on or the level is below
     *   [LOW_BATTERY_PERCENT]; charging overrides the deferral.
     */
    fun shouldDownloadNow(
        inputs: TierInputs,
        autoDownload: Boolean,
        allowMeteredDownload: Boolean = false,
    ): Boolean {
        if (!autoDownload) return false
        if (inputs.meteredNetwork && !allowMeteredDownload) return false
        if (!inputs.charging && onBatteryDeferred(inputs)) return false
        return true
    }

    private fun onBatteryDeferred(inputs: TierInputs): Boolean =
        inputs.onBatterySaverOrLow ||
            (inputs.batteryPercent in 0 until LOW_BATTERY_PERCENT)

    /**
     * Cluster rollout order: followers first (stable sorted), the leader last, one member at
     * a time — the caller updates and verifies each member before starting the next, and
     * pauses HA-owned apps around their member's restart.
     *
     * [leaderId] only reorders: a leader that is not in [memberIds] is not invented, an
     * empty cluster stays empty, and a leader-only cluster is just the leader. Duplicate
     * ids collapse to one.
     */
    fun rolloutOrder(memberIds: List<String>, leaderId: String?): List<String> {
        val members = memberIds.distinct()
        if (members.isEmpty()) return emptyList()
        val followers = members.filter { it != leaderId }.sorted()
        return if (leaderId != null && leaderId in members) followers + leaderId else followers
    }

    // ===== staged-APK validation =============================================================

    /** Why a staged APK was refused; [OK] when it may be installed. Checked in this order. */
    enum class StagedRejection {
        OK,
        WRONG_PACKAGE,
        WRONG_SIGNER,
        WRONG_PATH,
        DOWNGRADE_WITHOUT_PERMIT,
    }

    /**
     * Facts about one staged APK file, read by the caller.
     *
     * [signerFingerprints] are the APK's signing-certificate fingerprints in any formatting
     * (case, colons and spaces are normalized by [validateStagedApk]). [versionCode] is -1
     * when unknown, which skips the downgrade check. [path] is the file's path as given.
     */
    data class StagedApkCheck(
        val packageName: String,
        val signerFingerprints: Set<String>,
        val path: String,
        val versionCode: Long = -1,
    )

    /**
     * Whether the staged APK in [check] may be installed by a generalized staged-file
     * installer. Pure counterpart of the checks the self-update path already makes inline
     * (same package, same signer set), extended with the staging-path and downgrade rules:
     *
     * - package: [StagedApkCheck.packageName] must equal [expectedPackage];
     * - signer: the normalized fingerprint set must equal [expectedFingerprints] (the
     *   maintainer signer for Phone Server updates), and must not be empty;
     * - path: when [allowedStagingDir] is given, the file must sit directly in or under it,
     *   with no `..` segment escaping it;
     * - downgrade: a lower versionCode than [currentVersionCode] needs [downgradePermitted].
     *
     * Checks run in [StagedRejection] declaration order after [StagedRejection.OK].
     */
    fun validateStagedApk(
        check: StagedApkCheck,
        expectedPackage: String,
        expectedFingerprints: Set<String>,
        allowedStagingDir: String?,
        currentVersionCode: Long,
        downgradePermitted: Boolean,
    ): StagedRejection {
        if (check.packageName != expectedPackage) return StagedRejection.WRONG_PACKAGE
        val actual = check.signerFingerprints.map { normalizeFingerprint(it) }.filter { it.isNotEmpty() }.toSet()
        val expected = expectedFingerprints.map { normalizeFingerprint(it) }.filter { it.isNotEmpty() }.toSet()
        if (actual.isEmpty() || actual != expected) return StagedRejection.WRONG_SIGNER
        if (allowedStagingDir != null && !inStagingDir(check.path, allowedStagingDir)) {
            return StagedRejection.WRONG_PATH
        }
        if (!downgradePermitted && check.versionCode >= 0 && currentVersionCode >= 0 &&
            check.versionCode < currentVersionCode
        ) {
            return StagedRejection.DOWNGRADE_WITHOUT_PERMIT
        }
        return StagedRejection.OK
    }

    /** A certificate fingerprint without formatting: uppercase hex only. */
    fun normalizeFingerprint(fingerprint: String): String =
        fingerprint.filter { it.isLetterOrDigit() }.uppercase()

    // ===== post-install rollback ===========================================================

    /**
     * Whether a just-installed update should be rolled back to the retained previous
     * staged APK: the install is not [healthy] (post-install verification failed — version
     * readback/self-check, or a crash loop), a previous staged version exists, and it
     * differs from what is now [installedVersion]. A healthy install is never rolled back,
     * and with nothing retained there is nothing to restore. A leading `v` is formatting,
     * not a different version. The caller ([Updater.rollbackStaged]) performs the install
     * through the same transport selection as a normal update.
     */
    fun shouldRollback(installedVersion: String, previousStagedVersion: String?, healthy: Boolean): Boolean {
        if (healthy) return false
        val previous = previousStagedVersion?.trim().orEmpty()
        if (previous.isEmpty()) return false
        return versionKey(previous) != versionKey(installedVersion)
    }

    private fun versionKey(version: String): String =
        version.trim().removePrefix("v").removePrefix("V")

    private fun inStagingDir(path: String, dir: String): Boolean {
        val cleanDir = dir.replace('\\', '/').trimEnd('/')
        if (cleanDir.isEmpty()) return false
        val cleanPath = path.replace('\\', '/')
        val segments = cleanPath.split('/')
        if (".." in segments) return false
        return cleanPath == cleanDir || cleanPath.startsWith("$cleanDir/")
    }
}
