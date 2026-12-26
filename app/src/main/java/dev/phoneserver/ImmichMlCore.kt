package dev.phoneserver

/**
 * REQ-20261223-089 Immich ML opt-in: default OFF, explicit companion (immich-ml) required,
 * heavy-resource warning copy and honest env override. Pure and Android-free.
 */
object ImmichMlCore {
    const val APP_ID = "immich"
    const val ML_APP_ID = "immich-ml"
    const val ML_PORT = 3003
    const val ENV_ENABLED = "IMMICH_MACHINE_LEARNING_ENABLED"
    const val ENV_URL = "IMMICH_MACHINE_LEARNING_URL"

    data class Decision(
        val effective: Boolean,
        val blocked: Boolean,
        val reason: String,
        val env: Map<String, String>,
    )

    /** Resolves the persisted opt-in against the installed apps and the companion guard. */
    fun decide(enabled: Boolean, mlInstalled: Boolean, immichInstalled: Boolean = true): Decision = when {
        !enabled -> Decision(false, false, "", mapOf(ENV_ENABLED to "false"))
        !immichInstalled -> Decision(false, true, "immich-missing", mapOf(ENV_ENABLED to "false"))
        !mlInstalled -> Decision(false, true, "ml-missing", mapOf(ENV_ENABLED to "false"))
        else -> Decision(true, false, "",
            mapOf(ENV_ENABLED to "true", ENV_URL to "http://127.0.0.1:$ML_PORT"))
    }

    fun effectiveEnabled(enabled: Boolean, mlInstalled: Boolean, immichInstalled: Boolean = true): Boolean =
        decide(enabled, mlInstalled, immichInstalled).effective

    fun envOverride(effective: Boolean): Map<String, String> =
        if (effective) mapOf(ENV_ENABLED to "true", ENV_URL to "http://127.0.0.1:$ML_PORT")
        else mapOf(ENV_ENABLED to "false")

    /** Resource warning key: charging is the recommended state, battery is slower/heavier. */
    fun warningKey(batteryCharging: Boolean?): String = when (batteryCharging) {
        true -> "immich.ml.warnCharging"
        false -> "immich.ml.warnBattery"
        null -> "immich.ml.warnUnknown"
    }
}
