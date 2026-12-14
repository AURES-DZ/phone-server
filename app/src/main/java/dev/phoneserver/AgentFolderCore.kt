package dev.phoneserver

/**
 * Where the agent (OpenCode) sees the phone's own files.
 *
 * The chosen folder is bound into the agent's workspace as `phone/` on every start, so it survives
 * a reinstall; the whole phone storage is also reachable at its real path. Android-free so the rules
 * can be unit-tested.
 */
object AgentFolderCore {
    /** Visible folder created on the phone for the agent's own projects. */
    const val PROJECTS = "Projects"

    /** Name the phone folder has inside the agent's workspace. */
    const val GUEST_NAME = "phone"

    /** A saved choice, cleaned; blank means "use the default on the primary storage". */
    fun choice(saved: String?): String? = saved?.trim()?.takeIf { it.isNotEmpty() }

    /** The folder to create: the saved choice, else `<primary>/Projects`. */
    fun projectsPath(chosen: String?, primary: String?): String? =
        choice(chosen) ?: primary?.trim()?.takeIf { it.isNotEmpty() }?.let { "$it/$PROJECTS" }

    /** The host folder bound into the workspace, or null when there is nothing to bind. */
    fun bind(chosen: String?, primary: String?): String? = choice(chosen) ?: primary?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Whether saving [path] should replace an existing choice. An empty path clears it (back to the
     * default), which the dashboard offers as "use the phone's storage".
     */
    fun saved(path: String?): String? = choice(path)
}