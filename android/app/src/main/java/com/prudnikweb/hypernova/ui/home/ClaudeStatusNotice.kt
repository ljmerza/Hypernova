package com.prudnikweb.hypernova.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Callout
import com.prudnikweb.hypernova.data.ClaudeStatusBook
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.hasClaude
import com.prudnikweb.hypernova.ui.components.CalloutAction
import com.prudnikweb.hypernova.ui.components.AttentionCard
import com.prudnikweb.hypernova.ui.components.CalloutStore
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.settings.ClaudeStatusClock
import com.prudnikweb.hypernova.ui.settings.SettingsLink
import com.prudnikweb.hypernova.ui.theme.HN

/*
 * Home's notice that a server's Claude Code reports problems in its own /status (docs/DECISIONS.md, "Claude Code's status on
 * each server's page"), which HomeScreen places among its notices (home-screen CHANGE-5). What's read is the shared
 * ClaudeStatusBook's, so a read on the server's page shows here too.
 */

/** The notice's key in Home's list and for its dismissal: one per server. */
internal fun claudeStatusCard(hub: Station): String = "claude-status:" + ClaudeStatusBook.keyOf(hub)

/**
 * Of [hubs], those whose notice is to be in the list now: the last read has problems, and the notice wasn't swiped away for
 * these same problems. Asks each connected server with Claude Code now and then ([ClaudeStatusBook.HOME_EVERY_MS]); the
 * server answers from a read up to 5 minutes old, so this starts Claude Code there at most that often.
 */
@Composable
internal fun claudeStatusHubs(hubs: List<Station>): List<Station> {
    val failed = stringResource(R.string.ccs_failed_unknown)
    for (h in hubs) {
        key(ClaudeStatusBook.keyOf(h)) {
            val ready = h.reach.condition == ReachState.Connected && h.hasClaude
            LaunchedEffect(h, ready) {
                val now = ClaudeStatusClock.now()
                if (ready && ClaudeStatusBook.due(h, now)) ClaudeStatusBook.look(h, fresh = false, now = now) { e -> e.message ?: failed }
            }
        }
    }
    return hubs.filter { h ->
        val s = ClaudeStatusBook.of(h)?.status ?: return@filter false
        s.installed && s.hasProblems && CalloutStore.show(claudeStatusCard(h), s.problemsKey) != Callout.Display.Nothing
    }
}

/**
 * The notice in Home's style: how many problems Claude Code on [hub]'s server reports, and Show, which opens that server's page
 * at its Claude Code part. Swiped away it stays away, with an Undo, until the problems change.
 */
@Composable
internal fun ClaudeStatusNotice(hub: Station, modifier: Modifier = Modifier) {
    val s = ClaudeStatusBook.of(hub)?.status ?: return
    if (!s.hasProblems) return
    val server = ClaudeStatusBook.keyOf(hub)
    val open = { SettingsLink.show(SettingsLink.CLAUDE_CODE, server) }
    AttentionCard(
        id = claudeStatusCard(hub),
        state = s.problemsKey,
        tone = HN.amber,
        glyph = Glyph.Tool,
        title = pluralStringResource(R.plurals.ccs_notice_title, s.problemCount, s.problemCount, hub.computer.name),
        line = stringResource(R.string.ccs_notice_line),
        action = CalloutAction(stringResource(R.string.ccs_notice_open), open),
        onClick = open,
        modifier = modifier,
    )
}
