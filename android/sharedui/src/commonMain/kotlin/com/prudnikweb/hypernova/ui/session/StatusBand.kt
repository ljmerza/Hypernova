package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.LlmNames
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.ChatSpend
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.UsageWindow
import com.prudnikweb.hypernova.data.compactCount
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.ui.console.ConsoleKey
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.console.ConsolePair
import com.prudnikweb.hypernova.ui.console.ConsoleStatus
import com.prudnikweb.hypernova.ui.console.ConsoleTag
import com.prudnikweb.hypernova.ui.console.ConsoleValue
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.fx.durationWords
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.Prose

/** The chat's state as the status band's first segment says it: a reversed tag, and its words when they add to it. */
internal class BandState(
    val tag: String, val tone: Color, val filled: Boolean, val words: String, val after: String? = null,
    /** What TalkBack hears of the state: the words, or where the tag says it alone, the state in a word ("Idle"). */
    val said: String = listOfNotNull(words.takeIf { it.isNotEmpty() }, after).joinToString(" ").ifEmpty { tag },
)

/**
 * A session's status band under its top bar, the Console look (owner, 2026-11-10; docs/DESIGN.md, "The Console look"):
 * the state as a reversed tag and its words, then what Settings → Session top bar chose, in its order, as keys and
 * values (`ctx 42%`, `mode ask first`, `5h 42% ↻2h 10m`, `7d 18% ↻3d 5h`), the model and the effort by their words alone
 * (`Opus 5.5`, `high`; owner, 2026-11-10: "we don't need the word model that's obvious"), split by thin rules on one line
 * that scrolls sideways when it's too long, fading at an edge with more beyond it (ConsoleStatus; owner, 2026-11-10:
 * "don't like that the top session bar also wraps"). The whole band opens the session sheet
 * ([onOpen]); the agents at work, the blocked calls and Compact are keys of their own, 48dp to the touch, opening the
 * sheet on Agents ([onAgents]) or Permissions ([onBlocked]), or sending /compact ([onCompact]). Nothing of the usage
 * shows until the server has answered ([usage] null), as before. TalkBack hears the state, then the strip's one
 * sentence (AllowanceStrip.kt's [rememberStripFacts]) and [more], with the agents as a custom action.
 */
@Composable
internal fun ChatStatusBand(
    hub: Station, session: Chat, usage: ChatSpend?, agents: Int, git: SheetGit?, state: BandState,
    onCompact: () -> Unit, onOpen: () -> Unit, onAgents: () -> Unit, onBlocked: () -> Unit, more: String,
    look: ConsoleLook, modifier: Modifier = Modifier,
) {
    val res = wordsNow()
    val strip = usage?.let { rememberStripFacts(hub, session, it, agents, git, more) }
    val segments = mutableListOf<@Composable () -> Unit>()
    // The state: its tag, and its words beside it in its colour ("Bash 12s", "Paused"), when it has any.
    segments += {
        Row(Modifier.clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
            ConsoleTag(state.tag, state.tone, look, filled = state.filled)
            if (state.words.isNotEmpty() || state.after != null) {
                Spacer(Modifier.width(8.dp))
                Prose(listOfNotNull(state.words.takeIf { it.isNotEmpty() }, state.after).joinToString(" "), style = look.strong, color = state.tone)
            }
        }
    }
    // While calls refused without the owner wait: how many, a key that opens them in the sheet (as the Home card's count),
    // straight after the state, so it's in view on the one line that scrolls (owner, 2026-11-10).
    val blocked = session.blockedCalls
    if (blocked > 0) segments += {
        val said = pluralStringResource(Plural.blocked_mark_said, blocked, blocked)
        ConsoleKey(stringResource(Str.blocked_mark_open), onBlocked, look, lit = look.ask, wide = true, modifier = Modifier.semantics { contentDescription = said }) {
            ConsoleValue(ConsolePair(stringResource(Str.console_blocked), blocked.toString(), look.ask), look)
        }
    }
    // Only Claude Code has a /compact command, so Codex sessions get no Compact key.
    val pct = strip?.pct
    val compact: (@Composable () -> Unit)? = if (pct != null && pct >= SQUEEZE_AT && !session.codex) ({
        ConsoleKey(stringResource(Str.thread_condense), onCompact, look, lit = look.ask, wide = true) { Prose(stringResource(Str.thread_condense), style = look.strong, color = look.ask) }
    }) else null
    var compactPlaced = false
    if (strip != null && usage != null) for (part in strip.parts) {
        val segment: (@Composable () -> Unit)? = when (part) {
            TopBarItem.CONTEXT -> {
                val pct = strip.pct
                val value = pct?.let { (if (usage.windowExact) "" else "≈") + res.getString(Str.pct_value, it) } ?: "—"
                // In ink while there's room; amber from 70%, red when it's nearly full, as the ring was.
                val tone = if (pct != null && pct >= 70) haloColor(pct) else null
                val seg: @Composable () -> Unit = { Plain(ConsolePair(stringResource(Str.console_ctx), value, tone), look) }
                seg
            }
            TopBarItem.MODE -> { { Plain(ConsolePair(stringResource(Str.console_mode), strip.mode), look) } }
            TopBarItem.EFFORT -> strip.effort?.let { e -> { Plain(ConsolePair("", e.lowercase()), look) } }
            TopBarItem.FIVE_HOUR -> { { Plain(windowPair(stringResource(Str.allowance_fivehr_brief), strip.five, null, look), look) } }
            TopBarItem.SEVEN_DAY -> { { Plain(windowPair(stringResource(Str.usage_seven_short), strip.seven, null, look), look) } }
            TopBarItem.MODEL -> { { Plain(ConsolePair("", LlmNames.short(strip.model)), look) } }
            TopBarItem.TOKENS -> { { Plain(ConsolePair(stringResource(Str.console_tokens), compactCount(res, usage.units)), look) } }
            TopBarItem.COST -> { { Plain(ConsolePair(stringResource(Str.console_cost), costWords(usage)), look) } }
            TopBarItem.AGENTS -> {
                {
                    // A key of its own: a tap opens the session sheet on its Agents tab.
                    ConsoleKey(stringResource(Str.top_bar_agents_open), onAgents, look, wide = true) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (agents > 0) ConsoleValue(ConsolePair(stringResource(Str.console_agents), agents.toString(), look.live), look)
                            if (agents > 0 && strip.facts.shells > 0) Spacer(Modifier.width(12.dp))
                            if (strip.facts.shells > 0) ConsoleValue(ConsolePair(stringResource(Str.console_shells), strip.facts.shells.toString(), look.live), look)
                        }
                    }
                }
            }
            TopBarItem.TURN -> { { Plain(ConsolePair(stringResource(Str.console_turn), turnShort(strip.turnMs)), look) } }
            // Always this neutral colour, never red or amber: a meter shows facts.
            TopBarItem.WEEK_PACE -> strip.facts.weekPace?.let { p -> { Plain(ConsolePair(stringResource(Str.console_pace), stringResource(Str.top_bar_week_pace, p.day, p.figure)), look) } }
            TopBarItem.GIT -> git?.let { g ->
                {
                    Row(Modifier.clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
                        ConsoleValue(ConsolePair(stringResource(Str.console_git), g.branch ?: stringResource(Str.session_sheet_detached)), look)
                        if (g.linesChanged) {
                            val (add, del) = lineCounts(g.add, g.del)
                            Spacer(Modifier.width(6.dp))
                            Prose(add, style = look.body, color = look.live)
                            Spacer(Modifier.width(4.dp))
                            Prose(del, style = look.body, color = look.stop)
                        }
                    }
                }
            }
            TopBarItem.MODEL_WEEK -> {
                val week = strip.week
                val window = strip.weekWindow
                if (week != null && window != null) { { Plain(windowPair(week.shortLabel, window, strip.weekAt, look), look) } } else null
            }
        }
        if (segment != null) segments += segment
        if (part == TopBarItem.CONTEXT && segment != null && compact != null) { segments += compact; compactPlaced = true }
    }
    // Compact after the context's share, or after the state without it, so it's in view on one line however many parts follow.
    if (!compactPlaced && compact != null) segments.add(if (blocked > 0) 2 else 1, compact)
    val said = listOfNotNull(state.said, strip?.said).joinToString(". ")
    val agentsLabel = stringResource(Str.top_bar_agents_open)
    val showsAgents = strip != null && TopBarItem.AGENTS in strip.parts
    ConsoleStatus(
        look, segments,
        modifier.semantics {
            contentDescription = said
            if (showsAgents) customActions = listOf(CustomAccessibilityAction(agentsLabel) { onAgents(); true })
        },
        onClick = onOpen, onClickLabel = stringResource(Str.session_sheet_open),
    )
}

/** A segment read only through the band's own sentence. */
@Composable
private fun Plain(pair: ConsolePair, look: ConsoleLook) = ConsoleValue(pair, look, Modifier.clearAndSetSemantics { })

/** A window as a key and value: `5h 42% ↻2h 10m`, its share red when spent and amber from 80% (as its meter's). */
@Composable
private fun windowPair(key: String, w: UsageWindow, resetText: String?, look: ConsoleLook): ConsolePair {
    val res = wordsNow()
    val share = res.getString(Str.pct_value, kotlin.math.round(w.used * 100).toInt())
    val reset = when {
        resetText != null -> "↻$resetText"
        w.resetIn >= 0L -> "↻" + durationWords(res, w.resetIn)
        else -> null
    }
    val tone = when {
        w.full -> look.stop
        w.used >= 0.8f -> look.ask
        else -> null
    }
    return ConsolePair(key, listOfNotNull(share, reset).joinToString(" "), tone)
}
