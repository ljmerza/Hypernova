package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

/**
 * A session's chat on screen ([sessionId], null when none is) is read up to its last activity, and stays read while replies come
 * in: its Completed row has no unread point. [focused]: whether the user is looking at the app; a reply that comes while it isn't
 * stays unread until it is again with that session still open. The phone's `MarkReadOnScreen` and the desktop's window both
 * call this, with the app's [storage].
 */
@Composable
fun MarkReadOnScreen(storage: Storage, hub: Station?, sessionId: String?, focused: Boolean = true) {
    val readAt = sessionId?.let { hub?.chat(it)?.touchedTime }
    LaunchedEffect(hub, sessionId, readAt, focused) {
        val server = hub?.let(ReadState::server)
        if (focused && server != null && sessionId != null && readAt != null) ReadState.mark(storage, server, sessionId, readAt)
    }
}
