package com.prudnikweb.hypernova.entry

/** How the system treats the service after its process dies (Service.START_STICKY / START_NOT_STICKY). */
enum class Restart { Sticky, NotSticky }

/** What `onStartCommand` does: Core.disconnect() first when [disconnect], stopSelf() when [stop], and its reply. */
data class StartReply(val disconnect: Boolean, val stop: Boolean, val restart: Restart)

/** The connection service's decisions. */
object ServiceLife {
    /** For a start with [action] (null after a restart by the system); [wanted] is `Core.wantsService()`. */
    fun onStartCommand(action: String?, wanted: () -> Boolean): StartReply =
        if (action == EntryNames.ACTION_DISCONNECT) {
            StartReply(disconnect = true, stop = true, restart = Restart.NotSticky)
        } else {
            StartReply(disconnect = false, stop = !wanted(), restart = Restart.Sticky)
        }
}

/** What to do when the followed summary changes. */
sealed interface FollowStep {
    /** Nothing to hold, or the background link isn't wanted: stopSelf(). */
    data object Stop : FollowStep
    /** Post the notification again with this summary. */
    data class Post(val summary: Summary) : FollowStep
    /** The same as the last posted: nothing. */
    data object Nothing : FollowStep
}

/** Follows the summary, remembering what was last posted, starting from the notification the service went foreground with. */
class SummaryFollower(posted: Summary) {
    private var last: Summary = posted

    fun next(summary: Summary?, wanted: Boolean): FollowStep = when {
        summary == null || !wanted -> FollowStep.Stop
        summary == last -> FollowStep.Nothing
        else -> {
            last = summary
            FollowStep.Post(summary)
        }
    }
}
