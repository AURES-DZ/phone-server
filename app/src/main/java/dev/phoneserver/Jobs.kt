package dev.phoneserver

/** State of the current (or last) app install/uninstall, shown by [AppsActivity]. */
object Jobs {
    @Volatile var title: String? = null; private set
    @Volatile var running = false; private set
    @Volatile var error: String? = null; private set
    val log = LogRing(400)

    /**
     * Called when the current job starts and when it ends. `ServerPower` uses it to hold the CPU
     * wake lock for the duration of an install, update, deploy or backup, and to release it again
     * on battery when the work is done. Kept as a plain callback so this class stays Android-free.
     */
    @Volatile var onActiveChanged: ((Boolean) -> Unit)? = null

    /** Called once a job ends with its title and error; Notification Intelligence pushes it. */
    @Volatile var onFinished: ((String, String?) -> Unit)? = null

    fun begin(title: String) {
        val was = running
        this.title = title
        error = null
        running = true
        log.add("── $title")
        if (!was) notifyActive(true)
    }

    fun step(title: String) {
        this.title = title
        log.add("── $title")
    }

    fun finish(error: String?) {
        val was = running
        val doneTitle = title ?: "Job"
        this.error = error
        running = false
        log.add(if (error == null) "── done" else "── failed: $error")
        if (was) {
            notifyActive(false)
            runCatching { onFinished?.invoke(doneTitle, error) }
        }
    }

    fun line(s: String) = log.add(SensitiveDataCore.redactLog(s))

    private fun notifyActive(active: Boolean) {
        runCatching { onActiveChanged?.invoke(active) }
    }
}


