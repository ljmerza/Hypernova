package com.prudnikweb.hypernova.ui.share

import android.content.Intent
import com.prudnikweb.hypernova.data.share.NewSessionHandOff
import com.prudnikweb.hypernova.data.share.ChatOpening

/** The hand-over from outside the app (a launcher shortcut, the share screen) to the app's screens. One per process. */
object ShareStart {
    const val ACTION_NEW_CHAT = ShareIds.ACTION_NEW_SESSION
    const val EXTRA_WORKSPACE = "project"

    val handOff: NewSessionHandOff = NewSessionHandOff()

    /** [handOff]'s Compose state. */
    var newChat: ChatOpening?
        get() = handOff.newSession
        set(value) {
            handOff.newSession = value
        }

    /** Whether [intent] asks for the New session sheet. */
    fun claims(intent: Intent): Boolean = intent.action == ACTION_NEW_CHAT

    /** Opens the sheet on [EXTRA_WORKSPACE]'s folder (or null), and removes that extra so it's used once. */
    fun accept(intent: Intent) {
        val path = intent.getStringExtra(EXTRA_WORKSPACE)
        intent.removeExtra(EXTRA_WORKSPACE)
        handOff.openNewSession(path)
    }

    fun openNewChat(path: String?, sharedText: String? = null) = handOff.openNewSession(path, sharedText)

    fun pullText(): String? = handOff.takeText()
}
