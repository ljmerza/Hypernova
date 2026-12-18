package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.prudnikweb.hypernova.data.Callout
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.LoginExpiry
import com.prudnikweb.hypernova.data.OutdatedJobs
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.hasClaude
import com.prudnikweb.hypernova.ui.components.CalloutStore
import com.prudnikweb.hypernova.ui.link.VersionGap

/**
 * Which of the notices above Home's list are up, on the rules the phone's StartScreen.kt gives them: the offline card, the
 * account card, the sign-in ending soon, Claude Code's problems, a deleted provider's card, the prompts whose session is gone, a
 * provider in trouble, jobs on an older Claude Code, the tips' note and the blank card.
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
    /** The servers whose Claude sign-in ends soon (the one server on screen, or none), and the clock their notice reads. */
    val expiry: List<Station> = emptyList(),
    val expiryNow: Long = 0L,
    /** The servers whose Claude Code reports problems. */
    val status: List<Station> = emptyList(),
    /** The open jobs on an older Claude Code. */
    val outdated: List<Chat> = emptyList(),
    /** Home's note about tips not seen yet is up. */
    val tips: Boolean = false,
) {
    /** The keys of the cards [homeNoticeItems] draws for these, in its order, so a list can tell that some came in above its first row. */
    val keys: List<String>
        get() = buildList {
            if (account) add(IDENTITY_CARD)
            for (h in expiry) add(loginExpiryCard(h))
            for (h in status) add(claudeStatusCard(h))
            if (removed.isNotEmpty()) add(DROPPED_CARD)
            for (w in lost) add("gone:" + w.pendingId)
            for (t in troubled) add("provider:" + t.backend.ref)
            if (outdated.isNotEmpty()) add(OUTDATED_CARD)
            if (tips) add(TIPS_CARD)
            if (blank) add("empty")
        }
}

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
    // Read afresh on every composition, whatever caused it; never kept from an earlier one.
    val expiryNow = LoginExpiryClock.now()
    val expiring = !typed && hub.hasClaude && LoginExpiry.notice(hub.identity, expiryNow) != null
    // State that also does the asking: called on every composition, a search or not, never remembered.
    val failing = claudeStatusHubs(listOf(hub))
    val behind = remember(home) { OutdatedJobs.of(home) }
    val tipsUp = tipsNoteShown()
    return NoticesUp(
        offline = offline,
        outOfStep = outOfStep,
        account = account,
        removed = if (removedShown) removed else emptyList(),
        lost = lost,
        troubled = troubled,
        blank = !typed && home.isEmpty() && !outOfStep,
        expiry = if (expiring) listOf(hub) else emptyList(),
        expiryNow = expiryNow,
        status = if (typed) emptyList() else failing,
        outdated = if (typed) emptyList() else behind,
        tips = !typed && tipsUp,
    )
}

/**
 * The cards of [up] after the offline one, in the phone's order: the account, the sign-in ending, Claude Code's problems, the
 * deleted provider, the lost prompts, the providers in trouble, the jobs on an older Claude Code, the tips' note, the blank card.
 * [onOpen] shows a session, [onNewSession] starts one, [onHistory] shows what ended and [onSignIn] signs a server in again.
 * [onShowStatus] and [onShowTips] are what Show does where the system has no link to those pages: null is the phone's own.
 */
internal fun LazyListScope.homeNoticeItems(
    up: NoticesUp,
    hub: Station,
    onOpen: (String) -> Unit,
    onNewSession: () -> Unit,
    onHistory: () -> Unit,
    modifier: Modifier = Modifier,
    onSignIn: (Station) -> Unit = {},
    onShowStatus: (() -> Unit)? = null,
    onShowTips: (() -> Unit)? = null,
) {
    if (up.account) item(key = IDENTITY_CARD) { IdentityCard(hub, onOpen, onNewSession, modifier) }
    for (h in up.expiry) item(key = loginExpiryCard(h)) { LoginExpiryNotice(h, up.expiryNow, onSignIn = { onSignIn(h) }, modifier = modifier) }
    for (h in up.status) item(key = claudeStatusCard(h)) { ClaudeStatusNotice(h, modifier, onShowStatus) }
    if (up.removed.isNotEmpty()) item(key = DROPPED_CARD) { RemovedBackendCard(up.removed, onOpen, modifier) }
    for (w in up.lost) item(key = "gone:" + w.pendingId) { LostPromptCard(hub, w, onOpen, modifier) }
    for (t in up.troubled) item(key = "provider:" + t.backend.ref) { BackendCard(t, modifier) }
    if (up.outdated.isNotEmpty()) item(key = OUTDATED_CARD) { OutdatedJobsCard(hub, up.outdated, modifier) }
    if (up.tips) item(key = TIPS_CARD) { TipsNoteCard(modifier, onShowTips) }
    if (up.blank) item(key = "empty") { BlankCard(hub, onHistory, modifier) }
}
