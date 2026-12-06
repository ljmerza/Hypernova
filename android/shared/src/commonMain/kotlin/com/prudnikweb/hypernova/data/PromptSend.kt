package com.prudnikweb.hypernova.data

/**
 * One prompt on its way, on both systems: [text] and [files] to the session. Went: [onSwitch] if it went on in another session. Stopped by text waiting in its
 * terminal: [onBusy]. Otherwise [onFail] with why. Whatever didn't go, cancelled too, goes back into the box it came from, or the box of the session the
 * conversation went on in, even if another session is on screen by now.
 */
suspend fun sendPrompt(
    hub: Station,
    sessionId: String,
    text: String,
    files: List<DraftDocument>,
    replace: Boolean,
    onSwitch: (String) -> Unit,
    onBusy: (String) -> Unit,
    onFail: (String) -> Unit,
) {
    var sent = false
    // Whatever doesn't go waits in this session's box: the one it was sent from, or the one the conversation went
    // on in with the other agent.
    var box = sessionId
    var carriedOn = false
    try {
        // Files picked on the server go as mentions in the words; only uploads go as attachments (data/ServerFiles.kt).
        val (words, uploads) = ServerFiles.forSend(text, files)
        hub.deliver(sessionId, words, uploads, replace)
            .onSuccess { id ->
                sent = true
                if (id != sessionId) onSwitch(id)
            }
            .onFailure { e ->
                when (e) {
                    is TtyBusy -> onBusy(e.unsentText)
                    is ChatMoved -> {
                        box = e.toward
                        carriedOn = true
                    }
                    else -> onFail(e.message.orEmpty())
                }
            }
    } finally {
        if (!sent) {
            EncloseDrafts.handBack(box, text)
            EncloseDrafts.putBack(box, files)
        }
        if (carriedOn) onSwitch(box)
    }
}
