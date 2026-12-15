package dev.phoneserver

import java.io.File
import java.io.IOException

/** A storage volume as reported by the system or found under a platform mount directory. */
class VolumeCandidate(
    val root: File,
    val description: String?,
    val removable: Boolean,
    val primary: Boolean,
    val usb: Boolean,
)

/** Pure rules for finding and naming storage volumes; no Android imports. */
object StorageCore {
    /** Volume states that can be browsed. Read-only media (a locked USB stick) still counts. */
    fun isUsableState(state: String?) = state == "mounted" || state == "mounted_ro"

    /**
     * Whether a volume is a USB drive. Android has no public flag for it, so this goes by
     * the description the system gives it ("USB drive", "SanDisk USB", "OTG").
     */
    fun looksLikeUsb(description: String?): Boolean {
        val d = description?.lowercase() ?: return false
        return "usb" in d || "otg" in d
    }

    /** "SD card" stays as the system names it; USB drives are always recognisable as such. */
    fun label(description: String?, usb: Boolean): String {
        val d = description?.trim().orEmpty()
        return when {
            !usb -> d.ifEmpty { "Storage" }
            d.isEmpty() -> "USB drive"
            looksLikeUsb(d) -> d
            else -> "USB drive ($d)"
        }
    }

    private val uuidName = Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}|[0-9A-Fa-f]{16}|[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}")

    /** Whether a name under /storage is a volume's UUID, not "emulated", "self" or a bind mount. */
    fun isVolumeDirName(name: String) = uuidName.matches(name)

    /** Readable, UUID-named folders directly under [storageDir]: mounted volumes the system API missed. */
    fun scanStorage(storageDir: File): List<File> =
        storageDir.listFiles()?.filter { isVolumeDirName(it.name) && it.isDirectory && it.canRead() }
            ?.sortedBy { it.name } ?: emptyList()

    /** Extracts only direct raw-storage UUIDs from Linux /proc/self/mountinfo. */
    fun rawMountNames(lines: Sequence<String>): List<String> = lines.mapNotNull { line ->
        line.split(' ', limit = 6).getOrNull(4)?.takeIf { it.startsWith("/mnt/media_rw/") }
            ?.removePrefix("/mnt/media_rw/")?.takeIf(::isVolumeDirName)
    }.distinct().toList()

    /** A known UUID can be probed even if the parent grants search but not directory listing. */
    fun scanMediaRw(mediaRwDir: File, knownNames: List<String> = emptyList(), mountNames: () -> List<String> = { emptyList() }): List<File> = try {
        val parent = mediaRwDir.canonicalFile
        val listed = parent.list()
        (listed?.toList() ?: mountNames()).plus(knownNames).asSequence()
            .filter(::isVolumeDirName).distinct().sorted().map { File(parent, it) }.filter { dir ->
                dir.isDirectory && dir.canRead() && dir.canExecute() && try { dir.canonicalFile == dir } catch (_: IOException) { false }
            }.toList()
    } catch (_: IOException) {
        emptyList()
    }

    /**
     * [declared] volumes plus any [scanned] folder not already covered at the same path.
     * Scanned extras are assumed to be removable USB drives.
     */
    fun merge(declared: List<VolumeCandidate>, scanned: List<File>, rawMounts: List<File> = emptyList()): List<VolumeCandidate> {
        val out = declared.toMutableList()
        val known = declared.map { canonical(it.root) }.toMutableSet()
        for (dir in scanned) {
            if (known.add(canonical(dir))) out += usbDrive(dir)
        }
        for (dir in rawMounts) {
            val sameVolume = out.indexOfFirst { it.removable && it.root.name.equals(dir.name, ignoreCase = true) }
            if (sameVolume == -1) {
                if (known.add(canonical(dir))) out += usbDrive(dir)
            } else {
                val declaredVolume = out[sameVolume]
                val publicRoot = declaredVolume.root
                if (!publicRoot.isDirectory || !publicRoot.canRead() || !publicRoot.canExecute()) {
                    out[sameVolume] = usbDrive(dir, declaredVolume.description)
                }
            }
        }
        return out
    }

    private fun usbDrive(dir: File, description: String? = null) =
        VolumeCandidate(dir, description, removable = true, primary = false, usb = true)

    private fun canonical(f: File) = try { f.canonicalPath } catch (_: Exception) { f.absolutePath }

    /** Guest path inside Alpine where the phone's primary storage is always mounted. */
    const val PHONE_MOUNT = "/mnt/phone"

    /** Guest path inside Alpine under which every extra volume is mounted as /mnt/phones/<name>. */
    const val PHONES_MOUNT = "/mnt/phones"

    /** One storage volume as a plain value, for [moduleBinds]. */
    data class Vol(val path: String, val removable: Boolean, val name: String)

    /**
     * The proot binds that give every module direct read/write access to the phone's storage, so a
     * module can create folders and files straight on the phone: the primary (non-removable)
     * volume is always [PHONE_MOUNT], each extra volume sits at [PHONES_MOUNT]/<safe name>.
     * Pure; [Alpine] just maps the pairs to `-b host:guest`.
     */
    /**
     * Per-module storage grant (least privilege): what phone storage a module may see.
     * Declared per catalog entry as `storageGrant`; undeclared defaults to [PHONE_RW] so
     * existing modules keep today's binds. [PHONE_RO] currently binds read-write too —
     * proot has no read-only bind flag, so the distinction is recorded on the module
     * card until enforcement lands; the None/OwnData/Projects tiers already bind nothing.
     */
    enum class Grant { NONE, OWN_DATA, PROJECTS, PHONE_RO, PHONE_RW }

    fun parseGrant(raw: String?): Grant = when (raw?.trim()?.lowercase()?.replace('_', '-')) {
        "none" -> Grant.NONE
        "own-data" -> Grant.OWN_DATA
        "projects" -> Grant.PROJECTS
        "phone-ro" -> Grant.PHONE_RO
        else -> Grant.PHONE_RW
    }

    /** Binds for one module under its [grant]: phone volumes only for PHONE_* grants. */
    fun moduleBinds(volumes: List<Vol>, grant: Grant): List<Pair<String, String>> =
        if (grant == Grant.PHONE_RO || grant == Grant.PHONE_RW) moduleBinds(volumes) else emptyList()

    fun moduleBinds(volumes: List<Vol>): List<Pair<String, String>> {
        if (volumes.isEmpty()) return emptyList()
        val primary = volumes.firstOrNull { !it.removable } ?: volumes.first()
        return buildList {
            add(primary.path to PHONE_MOUNT)
            for (v in volumes) {
                if (v.path == primary.path) continue
                add(v.path to "$PHONES_MOUNT/${safeDirName(v.name)}")
            }
        }
    }

    /**
     * A folder-safe name for a volume mount point: bounded, no separators. A FAT volume serial
     * (XXXX-XXXX hex, e.g. 0032-C5D5) keeps its canonical uppercase form; anything else is
     * lowercased with runs of other characters collapsed to '-' ("SD Card 1" -> "sd-card-1").
     */
    fun safeDirName(name: String): String {
        val t = name.trim()
        if (Regex("^[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}$").matches(t)) return t.uppercase()
        val out = buildString {
            var lastDash = false
            for (c in t.lowercase()) {
                if (c in 'a'..'z' || c in '0'..'9') { append(c); lastDash = false }
                else if (!lastDash && isNotEmpty()) { append('-'); lastDash = true }
            }
        }.trim('-').take(40)
        return out.ifEmpty { "volume" }
    }
}

