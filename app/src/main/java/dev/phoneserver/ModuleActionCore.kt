package dev.phoneserver

/**
 * REQ-140 Phase 2 contextual module primary action. One module card shows one primary action
 * derived from the same dimensions as the business cores: installed/enablement/readiness,
 * runtime from [ServiceControlCore.switchOn], and update/job state. Pure and Android-free;
 * the Android shell executes the chosen action through the existing ServerService/Jobs seam,
 * never a second service controller and never state inferred from a switch or HTTP alone.
 */
object ModuleActionCore {
    enum class Action(val wireName: String) {
        INSTALL("install"),
        TURN_ON("turn-on"),
        START("start"),
        STOP("stop"),
        OPEN("open"),
        UPDATE("update"),
        MANAGE("manage"),
        REMOVE("remove"),
    }

    data class Input(
        val installed: Boolean,
        val enabled: Boolean = true,
        val serviceState: ServiceControlCore.ServiceState = ServiceControlCore.ServiceState.UNKNOWN,
        val openable: Boolean = true,
        val updateOutdated: Boolean = false,
        val jobBusy: Boolean = false,
        val readiness: ModuleReadinessCore.Readiness = ModuleReadinessCore.READY,
        val stoppedByUser: Boolean = false,
    )

    data class Decision(
        val primary: Action,
        /** Contextual lifecycle/data controls alongside the primary action, in stable order. */
        val controls: List<Action>,
        val blocked: Boolean,
        val switchOn: Boolean,
        val readiness: ModuleReadinessCore.Readiness,
    )

    fun decide(input: Input): Decision {
        // Runtime state is resolved only through ServiceControlCore, so module-off, user-stop
        // and daemon state agree with every other surface.
        val switchOn = ServiceControlCore.switchOn(
            input.serviceState,
            moduleOff = !input.enabled,
            stoppedByUser = input.stoppedByUser,
            installed = input.installed,
        )
        val primary = when {
            !input.installed -> Action.INSTALL
            !input.enabled -> Action.TURN_ON
            input.jobBusy -> Action.MANAGE
            input.readiness.blocked -> Action.MANAGE
            input.updateOutdated -> Action.UPDATE
            !switchOn -> Action.START
            input.openable -> Action.OPEN
            else -> Action.MANAGE
        }
        val controls = buildList {
            if (input.installed) {
                if (switchOn) add(Action.STOP) else add(Action.START)
                if (input.updateOutdated) add(Action.UPDATE)
                add(Action.MANAGE)
                add(Action.REMOVE)
            } else {
                add(Action.MANAGE)
            }
        }
        val blocked = input.jobBusy || input.readiness.blocked
        return Decision(primary, controls, blocked, switchOn, input.readiness)
    }
}
