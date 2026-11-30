package com.prudnikweb.hypernova.data.share

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One ask to open the New session sheet. [ref] tells two asks for the same folder apart. */
data class ChatOpening(val workspacePath: String?, val ref: Long)

/** Hands an "open the New session sheet" request (and maybe some text for its box) to the host's screen. */
@Stable
class NewSessionHandOff {
    private val lock = Any()
    private var lastId = 0L
    private var keptText: String? = null

    /** Compose state: set to open the New session sheet; the host's screen sets it back to null once it has. */
    var newSession: ChatOpening? by mutableStateOf(null)

    /** [projectPath]: the folder on the server, or null for the sheet's own choice. [sharedText]: text for the sheet's box. */
    fun openNewSession(projectPath: String?, sharedText: String? = null) {
        val id = synchronized(lock) {
            keptText = sharedText?.takeIf { it.isNotBlank() }
            ++lastId
        }
        newSession = ChatOpening(projectPath, id)
    }

    /** The text kept for the sheet's box, once: a second call gives null. */
    fun takeText(): String? = synchronized(lock) {
        val text = keptText
        keptText = null
        text
    }
}
