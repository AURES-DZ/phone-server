package dev.phoneserver

/**
 * One order for every list of services and modules: **what runs comes first**, then what is coming
 * up, then what needs attention, then what is stopped, and never-installed modules last. Android-free
 * so the web dashboard's order and the app's order are decided in one place and can be tested.
 */
object StateOrderCore {
    const val RUNNING = 0
    const val STARTING = 1
    const val FAILING = 2
    const val STOPPED = 3
    const val NOT_INSTALLED = 4

    /** Lower is shown first. [enabled] is the module's on/off switch, [installed] the catalog state. */
    fun rank(state: String?, installed: Boolean = true, enabled: Boolean = true): Int = when {
        !installed -> NOT_INSTALLED
        !enabled -> STOPPED
        state == "running" -> RUNNING
        state == "starting" -> STARTING
        state == "backoff" || state == "error" || state == "failed" -> FAILING
        else -> STOPPED
    }

    /** Stable order: rank first, then the (case-insensitive) name so equal states keep a fixed place. */
    fun <T> sort(
        items: List<T>,
        state: (T) -> String?,
        name: (T) -> String,
        installed: (T) -> Boolean = { true },
        enabled: (T) -> Boolean = { true },
    ): List<T> = items.sortedWith(
        compareBy({ rank(state(it), installed(it), enabled(it)) }, { name(it).lowercase() })
    )
}