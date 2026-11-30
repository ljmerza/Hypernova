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
    // The conversation went on with the other agent: the words wait in that session's box.
    var movedTo: String? = null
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
                    is ChatMoved -> movedTo = e.toward
                    else -> onFail(e.message.orEmpty())
                }
            }
    } finally {
        if (!sent) {
            EncloseDrafts.handBack(movedTo ?: sessionId, text)
            EncloseDrafts.putBack(movedTo ?: sessionId, files)
        }
        movedTo?.let(onSwitch)
    }
}
