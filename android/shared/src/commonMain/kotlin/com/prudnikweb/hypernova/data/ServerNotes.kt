package com.prudnikweb.hypernova.data

import org.json.JSONObject

/**
 * Something the server wants the owner to know that belongs to no session (`{t:"note"}`, docs/PROTOCOL.md):
 * today a waiting message that couldn't go (`daemon/src/deferred-link.ts`).
 */
data class ServerNote(val id: String, val name: String, val text: String, val to: String) {
    companion object {
        /** Null for anything that isn't one. The wire's other keys (`automationId`, `runId`, `at`, `ask`) are ignored. */
        fun of(o: JSONObject?): ServerNote? {
            val id = o?.str("ref") ?: return null
            return ServerNote(id, o.str("handle").orEmpty(), o.str("content").orEmpty(), o.str("toward") ?: "handset")
        }
    }
}

/** A note as a banner while the app is open and a notification while it isn't, once each. */
class ServerNotes(
    private val notes: NoteNotifier,
    private val isVisible: () -> Boolean,
    private val banner: (Notice) -> Unit,
) {
    fun arrived(n: ServerNote) {
        if (n.to != "handset" || !notes.firstTime(listOf(n.id))) return
        if (isVisible()) banner(Notice("note:${n.id}", Notice.Kind.Later, null, n.name, n.text))
        else notes.post(n.id, n.name, n.text)
    }
}
