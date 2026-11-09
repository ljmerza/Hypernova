package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf

/**
 * What the owner can turn off, a switch each (docs/DECISIONS.md, "Which notifications"). Every
 * [Notice.Kind] belongs to one; a new kind doesn't compile until it says which.
 */
enum class NotifyGroup(val key: String) {
    Answers("answers"),
    Finished("finished"),
    Waiting("waiting"),
    Errors("errors"),
    Limits("limits"),
    Later("later"),
    Updates("updates"),
    ;

    companion object {
        fun of(kind: Notice.Kind): NotifyGroup = when (kind) {
            Notice.Kind.Approval, Notice.Kind.Question, Notice.Kind.Plan -> Answers
            Notice.Kind.Finished -> Finished
            Notice.Kind.Waiting -> Waiting
            Notice.Kind.Error -> Errors
            // What stops the sessions from outside: a limit, the account, a Mac about to sleep.
            Notice.Kind.Limit, Notice.Kind.Account, Notice.Kind.Power, Notice.Kind.Backpack -> Limits
            Notice.Kind.Later -> Later
            Notice.Kind.Update, Notice.Kind.ServerUpdateFailed -> Updates
        }
    }
}

/**
 * Which notifications this phone posts, kept on the phone and not on the servers, the same for every
 * server. Pure: nothing here touches Android ([NotificationPrefsStore] keeps it). Only alerts follow
 * it: cards, banners in the open app and the widget show everything whatever it says.
 *
 * [master] off is nothing at all. Otherwise [off], the groups turned off, decides. Everything is on
 * until the owner says otherwise.
 */
@Immutable
data class NotificationPrefs(
    val master: Boolean = true,
    val off: Set<NotifyGroup> = emptySet(),
) {
    /** Whether [kind] may be a notification, from whichever server. */
    fun allows(kind: Notice.Kind): Boolean = master && NotifyGroup.of(kind) !in off

    fun withDefault(group: NotifyGroup, on: Boolean) = copy(off = if (on) off - group else off + group)

    /**
     * Whether going to [next] would leave prompts silent where they weren't: the confirm's test,
     * whichever switch did it. A switch turned off under a master that's already off counts too,
     * since it would stay silent once the master is back.
     */
    fun silencesAnswers(next: NotificationPrefs): Boolean =
        NotifyGroup.Answers !in off && (NotifyGroup.Answers in next.off || (master && !next.master))

    fun save(kv: KeyValue) {
        kv.put(MASTER, if (master) null else "off")
        kv.put(OFF, off.keys())
    }

    private fun Set<NotifyGroup>.keys(): String? = joinToString(",") { it.key }.ifEmpty { null }

    companion object {
        private const val MASTER = "notifyMaster"
        private const val OFF = "notifyOff"

        /** What an older build kept per server. Nothing reads it now, and it's cleared here. */
        private const val OLD_SERVERS = "notifyServers"

        fun load(kv: KeyValue): NotificationPrefs {
            kv.put(OLD_SERVERS, null)
            return NotificationPrefs(master = kv.get(MASTER) != "off", off = groups(kv.get(OFF)))
        }

        private fun groups(s: String?): Set<NotifyGroup> =
            s.orEmpty().split(',').mapNotNull { k -> NotifyGroup.entries.firstOrNull { it.key == k } }.toSet()
    }
}

/** [NotificationPrefs] on this phone, one state for the whole app: Settings follows it, each notification reads it. */
object NotificationPrefsStore {
    private var current: MutableState<NotificationPrefs>? = null

    fun state(storage: Storage): State<NotificationPrefs> = holder(storage)

    fun get(storage: Storage): NotificationPrefs = holder(storage).value

    fun set(storage: Storage, value: NotificationPrefs) {
        value.save(store(storage))
        holder(storage).value = value
    }

    private fun store(storage: Storage): KeyValue = PrefsKeyValue(storage.prefs("hypernova"))

    private fun holder(storage: Storage): MutableState<NotificationPrefs> = current
        ?: mutableStateOf(NotificationPrefs.load(store(storage))).also { current = it }
}
