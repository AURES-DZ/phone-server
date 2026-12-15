package dev.phoneserver

/**
 * Pure catalog-readiness decision: whether one catalog entry is runnable under the phone's
 * live conditions today, and if not, the single wire [Readiness.reason] naming why. No
 * Android imports: the shell (`Dashboard.modules()`) reads the live signals into
 * [Capabilities], derives [Requirements] from the catalog fields that exist today, and
 * attaches [evaluate]'s result to every catalog app as `readiness:{blocked,reason}`.
 * Unit-tested (`ModuleReadinessCoreTest`).
 *
 * Condition-based only, never a hard-coded module-id list: the same entry clears its badge
 * without an app update when conditions change (the user grants Shizuku or all-files access
 * in the permissions tour, installs a prerequisite, and so on).
 *
 * Decision order — exactly one reason is reported, the first that applies:
 * 1. `abi` — the entry declares supported architectures ([Requirements.arches]) and none of
 *    them is among the device ABIs ([Capabilities.abiList]).
 * 2. `prereq` — a declared prerequisite module ([Requirements.prerequisites]) is not in
 *    [Capabilities.installedIds].
 * 3. privilege — [Requirements.privilege] `ROOT` (a privileged shell: root, or a Shizuku
 *    shell) when neither is present reports `root`; `SHIZUKU` (Shizuku specifically) when
 *    Shizuku is not ready reports `shizuku`.
 * 4. `storage` — the entry declares it needs phone storage ([Requirements.needsPhoneStorage])
 *    and the all-files-access gate is not granted ([Capabilities.storageGranted]).
 * 5. ready — `blocked=false`, `reason=""`.
 *
 * Honesty rules, all pinned by tests:
 * - The entry's own installed state is not an input. An installed module whose runtime
 *   condition has gone unmet (its prerequisite was removed, say) reports the same blocked
 *   readiness as its catalog card; whether the badge is shown on an installed, running
 *   module is presentation, decided by the UI layer. The core never says to remove data.
 * - Unknown or absent declarations never block: empty `arches` means "all architectures"
 *   (the catalog's existing convention), empty prerequisites, [Privilege.NONE] and
 *   `needsPhoneStorage=false` declare nothing, and an empty device ABI list means the ABI
 *   condition cannot be judged, so it does not block either.
 * - [Capabilities.deviceOwner] satisfies no tier here: device owner grants no shell, and
 *   there is no `owner` wire reason. It is carried because the shell reads it alongside the
 *   other live signals (and a future owner-tier requirement can use it without reshaping
 *   [Capabilities]); today it changes no decision.
 *
 * Catalog data sources today: `Dashboard` derives `arches` from the existing
 * `AppDef.arches` (`"arches"` in `apps.json`, the same list the install gate checks). No
 * field in `apps.json`/`AppDef` today declares a privilege tier, a prerequisite module, or
 * a hard phone-storage requirement — `storageGrant` is a bind *permission* that defaults
 * to `PHONE_RW`, and modules run confined to app data without all-files access, so it is
 * not a requirement. The shell therefore passes the defaults for those conditions and they
 * never block until a catalog schema field lands; the tolerant `parse*` helpers below are
 * the entry point for such a field (unknown values parse to "absent", never to a block).
 */
object ModuleReadinessCore {

    /** Wire reason: the entry needs a privileged shell (root or Shizuku) this phone lacks. */
    const val REASON_ROOT = "root"
    /** Wire reason: the entry needs Shizuku specifically and Shizuku is not ready. */
    const val REASON_SHIZUKU = "shizuku"
    /** Wire reason: none of the entry's declared architectures matches this device. */
    const val REASON_ABI = "abi"
    /** Wire reason: a declared prerequisite module is not installed. */
    const val REASON_PREREQ = "prereq"
    /** Wire reason: the entry needs phone storage and all-files access is not granted. */
    const val REASON_STORAGE = "storage"
    /** Wire reason when ready: `blocked=false`, `reason=""`. */
    const val REASON_READY = ""

    /** The privilege tier an entry declares, if any. */
    enum class Privilege {
        /** No privilege requirement declared. */
        NONE,

        /** A privileged shell: satisfied by root or by a ready Shizuku shell. */
        ROOT,

        /** Shizuku specifically: satisfied only by a ready Shizuku shell. */
        SHIZUKU,
    }

    /**
     * What one catalog entry declares. All fields default to "nothing declared", which
     * never blocks; the shell fills only what existing catalog fields carry today.
     */
    data class Requirements(
        /** Supported registry architectures (`"arm64"`, `"amd64"`, ...); empty means all. */
        val arches: List<String> = emptyList(),
        /** Ids of modules that must be installed first. */
        val prerequisites: List<String> = emptyList(),
        /** Privilege tier required to run, if any. */
        val privilege: Privilege = Privilege.NONE,
        /** True only when the entry cannot run without phone-storage access. */
        val needsPhoneStorage: Boolean = false,
    )

    /**
     * Live signals, read by the Android shell once per `modules()` build.
     *
     * - [storageGranted] mirrors the outer all-files gate (`Storage.hasAccess` at the shell:
     *   API 30+ `Environment.isExternalStorageManager()`, older `WRITE_EXTERNAL_STORAGE`).
     * - [abiList] is the device's supported ABIs in Android names (`"arm64-v8a"`, ...);
     *   [evaluate] normalizes them to the catalog's registry names before comparing.
     *   Empty means unknown, and unknown never blocks.
     * - [deviceOwner] is carried for completeness; it satisfies no tier (see the KDoc).
     */
    data class Capabilities(
        val rootAvailable: Boolean = false,
        val shizukuReady: Boolean = false,
        val deviceOwner: Boolean = false,
        val abiList: List<String> = emptyList(),
        val installedIds: Set<String> = emptySet(),
        val storageGranted: Boolean = false,
    )

    /** The verdict for one entry: blocked with the first applicable reason, or ready. */
    data class Readiness(val blocked: Boolean, val reason: String)

    /** The ready verdict: `blocked=false`, `reason=""`. */
    val READY = Readiness(blocked = false, reason = REASON_READY)

    /**
     * The entry's readiness under [caps], in the decision order pinned in the class KDoc:
     * `abi` > `prereq` > privilege (`root`/`shizuku`) > `storage` > ready.
     */
    fun evaluate(requirements: Requirements, caps: Capabilities): Readiness {
        if (abiBlocked(requirements, caps)) return blocked(REASON_ABI)
        if (prereqBlocked(requirements, caps)) return blocked(REASON_PREREQ)
        privilegeReason(requirements, caps)?.let { return blocked(it) }
        if (requirements.needsPhoneStorage && !caps.storageGranted) return blocked(REASON_STORAGE)
        return READY
    }

    private fun blocked(reason: String) = Readiness(blocked = true, reason = reason)

    private fun abiBlocked(requirements: Requirements, caps: Capabilities): Boolean {
        val declared = requirements.arches.map(::normalizeArch).filter { it.isNotEmpty() }.toSet()
        if (declared.isEmpty()) return false
        val device = caps.abiList.map(::normalizeArch).filter { it.isNotEmpty() }.toSet()
        if (device.isEmpty()) return false
        return declared.intersect(device).isEmpty()
    }

    private fun prereqBlocked(requirements: Requirements, caps: Capabilities): Boolean {
        val installed = caps.installedIds.map { it.trim() }.toSet()
        return parsePrerequisites(requirements.prerequisites).any { it !in installed }
    }

    private fun privilegeReason(requirements: Requirements, caps: Capabilities): String? = when (requirements.privilege) {
        Privilege.NONE -> null
        Privilege.ROOT -> if (caps.rootAvailable || caps.shizukuReady) null else REASON_ROOT
        Privilege.SHIZUKU -> if (caps.shizukuReady) null else REASON_SHIZUKU
    }

    /**
     * A registry architecture name (`"arm64"`, `"amd64"`, `"arm"`) for an Android ABI or
     * registry name in any case/formatting (`"arm64-v8a"`, `"x86_64"`, `"ARM64"`); blank
     * stays blank, anything else lowercases through unchanged.
     */
    fun normalizeArch(raw: String?): String {
        val v = raw?.trim()?.lowercase().orEmpty()
        return when (v) {
            "arm64", "arm64-v8a", "aarch64" -> "arm64"
            "arm", "armeabi", "armeabi-v7a" -> "arm"
            "amd64", "x86_64", "x86-64" -> "amd64"
            else -> v
        }
    }

    /** Declared architectures, normalized like [normalizeArch]; blanks drop out. */
    fun parseArches(raw: Iterable<String>?): List<String> =
        (raw ?: emptyList()).map(::normalizeArch).filter { it.isNotEmpty() }.distinct()

    /** Declared prerequisite ids: trimmed, blanks dropped, duplicates collapsed. */
    fun parsePrerequisites(raw: Iterable<String>?): List<String> =
        (raw ?: emptyList()).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /**
     * The privilege tier a raw catalog value declares: `"root"` (also `"root-or-shizuku"` /
     * `"root/shizuku"` — the root tier already accepts either shell) or `"shizuku"`.
     * Anything unknown — null, blank, `"none"`, a typo — is [Privilege.NONE]: absent,
     * never a block.
     */
    fun parsePrivilege(raw: String?): Privilege = when (
        raw?.trim()?.lowercase()?.replace('_', '-')?.replace(' ', '-')
    ) {
        "root", "root-or-shizuku", "root/shizuku" -> Privilege.ROOT
        "shizuku" -> Privilege.SHIZUKU
        else -> Privilege.NONE
    }

    /**
     * Whether a raw catalog value declares a hard phone-storage requirement: `"true"`,
     * `"required"`, `"phone"`, `"phone-ro"` or `"phone-rw"`. Anything else — including a
     * missing value — is false: absent, never a block.
     */
    fun parseNeedsPhoneStorage(raw: String?): Boolean = when (
        raw?.trim()?.lowercase()?.replace('_', '-')
    ) {
        "true", "required", "phone", "phone-ro", "phone-rw" -> true
        else -> false
    }
}
