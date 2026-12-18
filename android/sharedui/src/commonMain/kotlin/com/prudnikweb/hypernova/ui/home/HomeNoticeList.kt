package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.prudnikweb.hypernova.data.Callout
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.hasClaude
import com.prudnikweb.hypernova.ui.components.CalloutStore
import com.prudnikweb.hypernova.ui.link.VersionGap

/**
 * Which of the notices above Home's list are up, on the rules the phone's StartScreen.kt gives them: the offline card, the
 * account card, a deleted provider's card, the prompts whose session is gone, a provider in trouble and the blank card.
 * A search puts every one of them away but the offline card, and a card put away by hand stays away until its state moves
 * (`CalloutStore`).
 */
internal data class NoticesUp(
    /** The offline card, or the note of a server out of step with this app, is up. */
    val offline: Boolean,
    /** The server's protocol and this app's differ: nothing is known of its sessions, so there's no blank card either. */
    val outOfStep: Boolean,
    val account: Boolean,
    /** The sessions on a deleted provider, when their card is up; else empty. */
    val removed: List<Chat>,
    val lost: List<Post.Mine>,
    val troubled: List<Struggling>,
    val blank: Boolean,
)

/**
 * The notices up for [hub] now. [home] is the sessions Home lists, [now] the clock the account's limits are read against
 * (it moves by itself every so often) and [typed] whether a search narrows the list.
 */
@Composable
internal fun rememberNoticesUp(hub: Station, home: List<Chat>, now: Long, typed: Boolean): NoticesUp {
    val reach = hub.reach
    // A server out of step with this app can't be put away: an earlier dismissal never hides its update note.
    // Nor is the empty card drawn under it: nothing is known about that server's sessions.
    val outOfStep = reach.condition == ReachState.Cut && VersionGap.of(reach.issue) != null
    val offline = reach.condition == ReachState.Cut &&
        (outOfStep || CalloutStore.display("offline", unreachableCallout(reach)) != Callout.Display.Blank)
    val account = !typed && hub.hasClaude && identityCardShown(hub.identity, now) &&
        CalloutStore.display(IDENTITY_CARD, identityCallout(hub.identity, now)) != Callout.Display.Blank
    val removed = remember(hub.backends, home) { removedBackendChats(hub.backends, home) }
    val removedShown = !typed && removed.isNotEmpty() &&
        CalloutStore.display(DROPPED_CARD, removed.size.toString()) != Callout.Display.Blank
    val gone = CalloutStore.hidden
    val troubled = remember(hub.backends, hub.chats, gone, typed) {
        if (typed) emptyList() else troubledBackends(hub.backends, hub.chats).filter { t ->
            val st = t.backend.standing ?: return@filter true
            CalloutStore.display("provider:" + t.backend.ref, backendCallout(st)) != Callout.Display.Blank
        }
    }
    // State: read on every composition.
    val lost = if (typed) emptyList() else hub.strayPrompts()
    return NoticesUp(
        offline = offline,
        outOfStep = outOfStep,
        account = account,
        removed = if (removedShown) removed else emptyList(),
        lost = lost,
        troubled = troubled,
        blank = !typed && home.isEmpty() && !outOfStep,
    )
}

/**
 * The cards of [up] after the offline one, in the phone's order: the account, the deleted provider, the lost prompts, the
 * providers in trouble, the blank card. [onOpen] shows a session, [onNewSession] starts one and [onHistory] shows what ended.
 */
internal fun LazyListScope.homeNoticeItems(
    up: NoticesUp,
    hub: Station,
    onOpen: (String) -> Unit,
    onNewSession: () -> Unit,
    onHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (up.account) item(key = IDENTITY_CARD) { IdentityCard(hub, onOpen, onNewSession, modifier) }
    if (up.removed.isNotEmpty()) item(key = DROPPED_CARD) { RemovedBackendCard(up.removed, onOpen, modifier) }
    for (w in up.lost) item(key = "gone:" + w.pendingId) { LostPromptCard(hub, w, onOpen, modifier) }
    for (t in up.troubled) item(key = "provider:" + t.backend.ref) { BackendCard(t, modifier) }
    if (up.blank) item(key = "empty") { BlankCard(hub, onHistory, modifier) }
}
