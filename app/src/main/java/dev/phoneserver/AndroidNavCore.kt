package dev.phoneserver

/**
 * REQ-140 Phase 2 Android navigation contract: exactly five destinations in the bottom bar
 * (Home, Devices, Apps, Activity, Settings), each owned by one activity and one label key.
 * Pure and Android-free so JVM tests and the native shell share one definition.
 */
object AndroidNavCore {
    data class Destination(
        val id: String,
        val titleKey: String,
        val activity: String,
        val icon: String,
    )

    /** Canonical order shown in the bottom navigation. */
    val DESTINATIONS = listOf(
        Destination("home", "nav_home", "MainActivity", "Home"),
        Destination("devices", "nav_devices", "ClusterActivity", "Nodes"),
        Destination("apps", "nav_apps", "AppsActivity", "Apps"),
        Destination("activity", "nav_activity", "ActivityActivity", "Logs"),
        Destination("settings", "nav_settings", "SettingsActivity", "Settings"),
    )

    /**
     * Duplicate entry points consolidated into one canonical destination/contract in Phase 2:
     * cluster owns Devices, SSH/Terminal has one destination, updates one workflow, appearance
     * one contract, and notifications one editor.
     */
    val CONSOLIDATED = mapOf(
        "cluster" to "devices",
        "terminal" to "ssh",
        "updates" to "updates",
        "appearance" to "appearance",
        "notifications" to "notifications",
    )

    /** The destination id for an activity simple name; unknown/other screens fall back to Home. */
    fun selectedId(activitySimpleName: String?): String =
        DESTINATIONS.firstOrNull { it.activity == activitySimpleName }?.id ?: "home"

    /** The destination owning an activity simple name, or the Home destination for other screens. */
    fun destination(activitySimpleName: String?): Destination =
        DESTINATIONS.firstOrNull { it.activity == activitySimpleName } ?: DESTINATIONS.first()

    fun destinationById(id: String): Destination? = DESTINATIONS.firstOrNull { it.id == id }
}
