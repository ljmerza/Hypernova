package io.github.ljmerza.nebrio.data

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * A session's chat on screen ([sessionId], null when none is) is read up to its last activity, and
 * stays read while replies come in: its Completed card on Home has no unread dot (RootScreen.kt).
 * The rule is shared with the desktop (`MarkRead.kt`).
 */
@Composable
fun MarkReadOnScreen(hub: Station?, sessionId: String?) {
    MarkReadOnScreen(LocalContext.current.storage, hub, sessionId)
}
