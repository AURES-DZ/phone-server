package dev.phoneserver

/**
 * Where the agent (OpenCode) sees the phone's own files.
 *
 * The chosen folder is bound into the agent's workspace as `phone/` on every start, so it survives
 * a reinstall; the whole phone storage is also reachable at its real path. Android-free so the rules
 * can be unit-tested.
 *
 * Safety rule (2026-12-17 incident): the bound folder is ALWAYS a dedicated subfolder, never a
 * storage root. Binding the whole primary storage at `projects/phone/` let an agent-side
 * `rm -rf /mnt/phoneserver/projects/phone` delete the user's media library. With no saved choice
 * (or a saved choice that IS a storage root) the bound folder is `<primary>/Projects`.
 */
object AgentFolderCore {
    /** Visible folder created on the phone for the agent's own projects. */
    const val PROJECTS = "Projects"

    /** Name the phone folder has inside the agent's workspace. */
    const val GUEST_NAME = "phone"

    /** Literal storage roots that must never be bound as the agent folder, whatever the primary is. */
    private val STORAGE_ROOTS = setOf("/", "/sdcard", "/storage", "/storage/emulated", "/storage/emulated/0", "/storage/self/primary")

    private fun norm(path: String): String = path.trim().trimEnd('/').ifEmpty { "/" }

    /** True when [candidate] is a whole-storage root: the primary volume itself or a known alias of it. */
    fun isStorageRoot(candidate: String, primary: String?): Boolean {
        val c = norm(candidate)
        if (c in STORAGE_ROOTS) return true
        return primary != null && c == norm(primary)
    }

    /** A saved choice, cleaned; blank means "use the default on the primary storage". */
    fun choice(saved: String?): String? = saved?.trim()?.takeIf { it.isNotEmpty() }

    /** The saved choice when it points at a dedicated folder, or null when it is blank or a storage root. */
    private fun dedicated(chosen: String?, primary: String?): String? =
        choice(chosen)?.takeUnless { isStorageRoot(it, primary) }

    /** The folder to create: the dedicated saved choice, else `<primary>/Projects`. Never the storage root. */
    fun projectsPath(chosen: String?, primary: String?): String? =
        dedicated(chosen, primary)
            ?: primary?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }?.let { "$it/$PROJECTS" }

    /**
     * The host folder bound into the workspace, or null when there is nothing safe to bind. This is
     * the same dedicated folder as [projectsPath]: binding the whole storage is never the fallback.
     */
    fun bind(chosen: String?, primary: String?): String? = projectsPath(chosen, primary)

    /**
     * Whether saving [path] should replace an existing choice. An empty path clears it (back to the
     * default dedicated folder), and so does a storage root: picking the storage itself in the
     * folder picker means "the default", never "bind everything".
     */
    fun saved(path: String?): String? = choice(path)?.takeUnless { isStorageRoot(it, null) }
}
