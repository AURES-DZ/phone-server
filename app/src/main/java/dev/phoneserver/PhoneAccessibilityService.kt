package dev.phoneserver

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Optional accessibility service for the adaptive-update tier (opt-in; owner must enable it in
 * Android settings). It observes window-state changes only and never reads, stores or logs
 * notification or screen content; no accessibility action is performed.
 */
class PhoneAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Metadata-only signal; content is intentionally ignored.
    }

    override fun onInterrupt() {
        // Nothing to clean up: no actions or stored events.
    }
}
