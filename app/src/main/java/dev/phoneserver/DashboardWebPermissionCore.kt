package dev.phoneserver

/** Pure decision for WebView media capture requests (no Android imports; JVM-tested). */
object DashboardWebPermissionCore {
    const val AUDIO_CAPTURE = "android.webkit.resource.AUDIO_CAPTURE"
    enum class Action { GRANT, REQUEST, DENY }

    /**
     * Only the local dashboard origin may capture the microphone, only for an AUDIO_CAPTURE
     * request with no other resource (camera, etc.), and only after Android's RECORD_AUDIO
     * runtime permission is granted.
     */
    fun decide(origin: String?, panelPort: Int, resources: Set<String>, audioGranted: Boolean): Action {
        if (origin == null || !PhoneSettings.isPanelUrl(origin, panelPort)) return Action.DENY
        if (resources != setOf(AUDIO_CAPTURE)) return Action.DENY
        return if (audioGranted) Action.GRANT else Action.REQUEST
    }
}
