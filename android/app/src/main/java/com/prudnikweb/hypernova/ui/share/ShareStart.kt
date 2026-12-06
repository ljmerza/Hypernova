package com.prudnikweb.hypernova.ui.share

import com.prudnikweb.hypernova.data.share.ChatOpening
import android.content.Intent
import com.prudnikweb.hypernova.data.share.NewSessionHandOff

/**
 * The hand-over to the New session sheet, one per process: something outside the app's screens (a launcher shortcut,
 * the Share screen) asks for the sheet here, and the app's screen picks the request up when it next looks.
 */
object ShareStart {
    /** The intent action that asks for the New session sheet. */
    const val ACTION_NEW_CHAT = ShareIds.ACTION_NEW_SESSION

    /** The intent extra naming the project folder the sheet should open on. */
    const val EXTRA_WORKSPACE = "project"

    /** The process's one hand-over, which keeps the request and any words for the sheet's box. */
    val handOff: NewSessionHandOff = NewSessionHandOff()

    /** The request the app's screen watches (Compose state); the screen sets it back to null once the sheet is open. */
    var newChat: ChatOpening?
        get() = handOff.newSession
        set(value) {
            handOff.newSession = value
        }

    /** Whether [intent] is a request for the New session sheet. */
    fun claims(intent: Intent): Boolean = intent.action == ACTION_NEW_CHAT

    /**
     * Takes up a New session request: reads its folder (none: the sheet chooses), takes that extra off [intent] so
     * the same intent can't open the sheet twice, and asks for the sheet.
     */
    fun accept(intent: Intent) {
        val folder = intent.getStringExtra(EXTRA_WORKSPACE)
        intent.removeExtra(EXTRA_WORKSPACE)
        handOff.openNewSession(folder)
    }

    /** Asks for the sheet on [path] (null: the sheet's own choice), with [sharedText] for its box when given. */
    fun openNewChat(path: String?, sharedText: String? = null) {
        handOff.openNewSession(path, sharedText)
    }

    /** The words kept for the sheet's box, given once; null when there are none. */
    fun pullText(): String? = handOff.takeText()
}
