package com.prudnikweb.hypernova.data

/*
 * Resume with nothing sent (owner, 2026-11-16; docs/DECISIONS.md, "Resume from History, idle"): an ended session starts
 * again on its own computer, ready for the next message, and costs nothing until something is sent. The server's
 * `POST /v1/sessions/{id}/resume` (docs/PROTOCOL.md) does it; [Station.reopen] asks for it. The phone's History menu and an
 * ended session's screen offer it, and the desktop's session pane.
 */
object Reopen {
    /**
     * Whether Resume is offered for [s]: it has ended, and it didn't go on in another session after switching agents
     * (that one is where the conversation is now; the server answers such a session as it is and starts nothing).
     */
    fun offered(s: Chat): Boolean = s.stage == ChatStage.Over && s.movedTo == null
}
