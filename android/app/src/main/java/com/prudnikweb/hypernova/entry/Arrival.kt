package com.prudnikweb.hypernova.entry

import com.prudnikweb.hypernova.data.AppOffer
import com.prudnikweb.hypernova.data.EnrolUrls
import com.prudnikweb.hypernova.data.UpgradeState

/**
 * A plain form of an arriving intent: only what the rules read.
 *
 * @property isView the action is Android's ACTION_VIEW.
 * @property fromHistory it was reopened from Recents (FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY).
 * @property isCommand it came through the app's command alias ([Commands.isCommand]).
 */
data class IntentForm(
    val action: String?,
    val dataString: String?,
    val isView: Boolean,
    val fromHistory: Boolean,
    val isCommand: Boolean,
    val session: String?,
    val server: String?,
)

/** One thing the Activity does for an arriving intent, in the order given. */
sealed interface ArrivalStep {
    /** `vm.pendingServer = null`. */
    data object ClearPendingServer : ArrivalStep
    /** `vm.pendingServer = server`. */
    data class SetPendingServer(val server: String) : ArrivalStep
    /** `vm.switchServer(server)`. */
    data class SwitchServer(val server: String) : ArrivalStep
    /** `vm.offerLink(text)`: "Add this server?". */
    data class OfferLink(val text: String?) : ArrivalStep
    /** `vm.pendingOpen = session`. */
    data class OpenSession(val session: String?) : ArrivalStep
    /** `ShareStart.handle(intent)`. */
    data object HandOverShare : ArrivalStep
    /** `AppUpgrader.start(context, update)`. */
    data class StartUpdate(val update: AppOffer) : ArrivalStep
    /** `vm.openServerSettings(server)`. */
    data class OpenServerSettings(val server: String?) : ArrivalStep
}

/** What to do with an arriving intent, and whether it is consumed afterwards (handled once only). */
data class ArrivalPlan(val steps: List<ArrivalStep>, val consumed: Boolean)

/** What an arriving intent asks for, and what is done with it. */
object Arrival {
    private val NOTHING = ArrivalPlan(emptyList(), consumed = false)

    /**
     * The plan for [intent]. [sharedOwns] (`ShareStart.owns`) and [updateOffer] (`Kernel.running?.appUpgrade`) are asked
     * only when the rules reach them; [linkKind] reads pairing links ([EnrolUrls.sortOf]).
     */
    fun plan(
        intent: IntentForm,
        allServers: Boolean,
        sharedOwns: () -> Boolean,
        updateOffer: () -> AppOffer?,
        linkKind: (String?) -> EnrolUrls.Sort? = EnrolUrls::sortOf,
    ): ArrivalPlan {
        if (intent.fromHistory) return NOTHING
        val link = intent.isView && linkKind(intent.dataString) == EnrolUrls.Sort.Enrol
        val steps = mutableListOf<ArrivalStep>()

        // First, the computer it's for: commands only, and a pairing link chooses nothing but its question.
        if (intent.isCommand && !link) steps += computerSteps(intent, allServers)

        // Then what it asks, first match.
        val consumed = when {
            link -> { steps += ArrivalStep.OfferLink(intent.dataString); true }
            !intent.isCommand -> false
            intent.action == EntryNames.ACTION_OPEN_SESSION -> { steps += ArrivalStep.OpenSession(intent.session); true }
            sharedOwns() -> { steps += ArrivalStep.HandOverShare; true }
            intent.action == EntryNames.ACTION_UPDATE -> { updateOffer()?.let { steps += ArrivalStep.StartUpdate(it) }; true }
            intent.action == EntryNames.ACTION_SERVER_UPDATE -> { steps += ArrivalStep.OpenServerSettings(intent.server); true }
            else -> false
        }
        return ArrivalPlan(steps, consumed)
    }

    private fun computerSteps(intent: IntentForm, allServers: Boolean): List<ArrivalStep> {
        val server = intent.server
        return when {
            intent.action == EntryNames.ACTION_OPEN_SESSION -> buildList {
                add(ArrivalStep.ClearPendingServer)
                if (server != null) add(if (allServers) ArrivalStep.SetPendingServer(server) else ArrivalStep.SwitchServer(server))
            }
            server == null -> emptyList()
            intent.action == EntryNames.ACTION_SERVER_UPDATE && allServers -> emptyList()
            else -> listOf(ArrivalStep.SwitchServer(server))
        }
    }

    /** What a consumed intent is left as: no data, [mainAction] (Android's ACTION_MAIN), no session or server extra. */
    fun consume(intent: IntentForm, mainAction: String): IntentForm =
        intent.copy(action = mainAction, dataString = null, isView = false, session = null, server = null)

    /** At the first creation, whatever an earlier run's update left is cleaned up only when no update is under way. */
    fun cleansUpOldUpdate(state: UpgradeState): Boolean = state == UpgradeState.Quiet
}
