package io.github.ljmerza.nebrio.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import io.github.ljmerza.nebrio.data.Callout
import io.github.ljmerza.nebrio.data.ClaudeStatusBook
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.hasClaude
import io.github.ljmerza.nebrio.ui.components.CalloutAction
import io.github.ljmerza.nebrio.ui.components.CalloutCard
import io.github.ljmerza.nebrio.ui.components.CalloutStore
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.platform.pluralStringResource
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.settings.ClaudeStatusClock
import io.github.ljmerza.nebrio.ui.settings.SettingsLink
import io.github.ljmerza.nebrio.ui.theme.Hue

/*
 * Home's notice that a server's Claude Code reports problems in its own /status, which HomeScreen places among its notices
 * (home-screen CHANGE-5). What's read is the shared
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
    val failed = stringResource(Str.ccs_failed_unknown)
    for (h in hubs) {
        key(ClaudeStatusBook.keyOf(h)) {
            val ready = h.reach.condition == ReachState.Open && h.hasClaude
            LaunchedEffect(h, ready) {
                val now = ClaudeStatusClock.now()
                if (ready && ClaudeStatusBook.due(h, now)) ClaudeStatusBook.look(h, fresh = false, now = now) { e -> e.message ?: failed }
            }
        }
    }
    return hubs.filter { h ->
        val s = ClaudeStatusBook.of(h)?.status ?: return@filter false
        s.installed && s.hasProblems && CalloutStore.display(claudeStatusCard(h), s.problemsKey) != Callout.Display.Blank
    }
}

/**
 * The notice in Home's style: how many problems Claude Code on [hub]'s server reports, and Show, which opens that server's page
 * at its Claude Code part ([SettingsLink], as the phone's Settings tab reads it) or, where [onShow] is given, what a system that has no
 * such link does instead. Swiped away it stays away, with an Undo, until the problems change.
 */
@Composable
internal fun ClaudeStatusNotice(hub: Station, modifier: Modifier = Modifier, onShow: (() -> Unit)? = null) {
    val s = ClaudeStatusBook.of(hub)?.status ?: return
    if (!s.hasProblems) return
    val server = ClaudeStatusBook.keyOf(hub)
    val open = onShow ?: { SettingsLink.request(SettingsLink.CLAUDE_CODE, server) }
    CalloutCard(
        id = claudeStatusCard(hub),
        state = s.problemsKey,
        tone = Hue.caution,
        glyph = Mark.Wrench,
        title = pluralStringResource(Plural.ccs_notice_title, s.problemCount, s.problemCount, hub.computer.name),
        line = stringResource(Str.ccs_notice_line),
        action = CalloutAction(stringResource(Str.ccs_notice_open), open),
        onClick = open,
        modifier = modifier,
    )
}
