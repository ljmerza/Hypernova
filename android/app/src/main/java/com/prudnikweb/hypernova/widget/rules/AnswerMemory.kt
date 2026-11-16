package com.prudnikweb.hypernova.widget.rules

/** Which answers given from the widget are still remembered as done. */
object AnswerMemory {
    /**
     * Only once every hub has synced ([allSynced]) does an id go, and then only when no hub still has it as a pending
     * approval's id or a session's menu's id ([stillAsked]).
     */
    fun keep(done: Set<String>, allSynced: Boolean, stillAsked: Set<String>): Set<String> =
        if (!allSynced) done else done.filterTo(LinkedHashSet()) { it in stillAsked }
}
