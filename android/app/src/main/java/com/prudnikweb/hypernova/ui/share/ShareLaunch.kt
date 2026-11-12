// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.share

import android.content.Intent
import com.prudnikweb.hypernova.data.share.NewSessionHandOff
import com.prudnikweb.hypernova.data.share.NewSessionLaunch

/** The hand-over from outside the app (a launcher shortcut, the share screen) to the app's screens. One per process. */
object ShareLaunch {
    const val ACTION_NEW_SESSION = ShareIds.ACTION_NEW_SESSION
    const val EXTRA_PROJECT = "project"

    val handOff: NewSessionHandOff = NewSessionHandOff()

    /** [handOff]'s Compose state. */
    var newSession: NewSessionLaunch?
        get() = handOff.newSession
        set(value) {
            handOff.newSession = value
        }

    /** Whether [intent] asks for the New session sheet. */
    fun owns(intent: Intent): Boolean = intent.action == ACTION_NEW_SESSION

    /** Opens the sheet on [EXTRA_PROJECT]'s folder (or null), and removes that extra so it's used once. */
    fun handle(intent: Intent) {
        val path = intent.getStringExtra(EXTRA_PROJECT)
        intent.removeExtra(EXTRA_PROJECT)
        handOff.openNewSession(path)
    }

    fun openNewSession(path: String?, sharedText: String? = null) = handOff.openNewSession(path, sharedText)

    fun takeText(): String? = handOff.takeText()
}
