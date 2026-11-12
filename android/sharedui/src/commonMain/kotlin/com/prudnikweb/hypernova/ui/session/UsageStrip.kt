// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.data.compactCount
import com.prudnikweb.hypernova.data.groupedCount
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.wordsNow

import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.SessionUsage
import com.prudnikweb.hypernova.data.ChatRepo
import com.prudnikweb.hypernova.data.ModelWeeks
import com.prudnikweb.hypernova.data.ModelWeek
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.changes.ChangeList
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.flow.filter
import com.prudnikweb.hypernova.ui.components.glassChoice
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import com.prudnikweb.hypernova.ui.components.ModeTag
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.UsageWindow
import com.prudnikweb.hypernova.ui.components.UsageMeter
import com.prudnikweb.hypernova.data.ModelNames
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.GlyphFigure
import com.prudnikweb.hypernova.ui.components.ModelChip
import com.prudnikweb.hypernova.ui.components.UsageMeterCompact
import com.prudnikweb.hypernova.ui.components.usageSaid
import com.prudnikweb.hypernova.ui.components.StatusChip
import com.prudnikweb.hypernova.ui.fx.formatDuration
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.theme.Type
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import java.util.Locale

/** Context this full or more: the strip offers Compact. */
const val COMPACT_AT = 85

/**
 * The session's usage, asked of the Mac when the screen opens and again a moment after the
 * transcript settles ([key] changes with every new line), so a reply streaming in costs one
 * request, not one per word. The last answer stays while a new one is on its way or fails.
 */
@Composable
internal fun rememberSessionUsage(sessionId: String, key: String): SessionUsage? {
    val k by rememberUpdatedState(key)
    val usage by produceState<SessionUsage?>(null, sessionId) {
        var first = true
        snapshotFlow { k }.collectLatest {
            if (!first) delay(1500)
            first = false
            ChatRepo.usage(sessionId).onSuccess { u -> value = u }
        }
    }
    return usage
}

/** A burst of changes (a turn's end, an edit) settles this long first: it costs one ask. */
private const val GIT_SETTLE_MS = 1_500L

/** In a turn, the changes route is asked at most this often, however many files it edits. */
private const val GIT_TURN_GAP_MS = 60_000L

/**
 * The git item's answer ([sheetGit]), only while the owner has it on: with it off the route isn't
 * called at all. Null until it answers, outside a repository and when the route fails, so the bar
 * then draws nothing and says no error.
 *
 * Asked at calm moments only, never on a timer ([GitMoment.asksAgainAfter]): the chat opening (or
 * the item turning on), an edit tool finishing in a turn, at most once a minute, a turn ending, and
 * the link coming back. The route isn't cheap (daemon/src/changes.ts): every ask spawns five to
 * seven git processes, `status -uall` walks the folder and each untracked file up to 1 MB is read to
 * count its lines; only the upstream and worktree part has a 5-second cache. The session sheet's GIT
 * part doesn't ask in a turn at all (SessionInfo.kt). This one does after edits, or a long turn's
 * `+120 −30` would stand still for as long as it ran, and it costs nothing while a turn only reads.
 * A timer would also go on with the phone in a pocket, as this composition stays alive there. What
 * Bash changes (`sed`, `git commit`) shows when the turn ends.
 */
@Composable
internal fun rememberTopBarGit(session: Session, edits: Int, linked: Boolean, load: suspend (String) -> Result<ChangeList>): SheetGit? {
    val choice by remember { TopBarPref.state() }
    val on = TopBarItem.GIT in choice.items && session.cwd != null
    val inTurn = session.phase == Phase.Working || session.phase == Phase.Starting || session.phase == Phase.NeedsYou
    val moment by rememberUpdatedState(GitMoment(inTurn, edits, session.updatedAt, linked))
    val id = session.id
    val git by produceState<SheetGit?>(null, id, on) {
        value = null
        if (!on) return@produceState
        var asked = 0L
        suspend fun ask() {
            asked = System.currentTimeMillis()
            value = load(id).getOrNull()?.let(::sheetGit)
        }
        var last = moment
        if (last.linked) ask()
        snapshotFlow { moment }
            .filter { next -> next.asksAgainAfter(last).also { last = next } }
            .collectLatest { next ->
                delay(if (next.inTurn) maxOf(GIT_SETTLE_MS, asked + GIT_TURN_GAP_MS - System.currentTimeMillis()) else GIT_SETTLE_MS)
                ask()
            }
    }
    return git
}

/**
 * The slim glass strip at the top of the chat, the session's top bar: what the owner chose in
 * Settings → Session top bar, in his order ([TopBarChoice], TopBar.kt; owner, 2026-10-31). By
 * default the context ring and its share, the mode, the effort, the plan's
 * 5-hour window (only while Claude Code reports one) and the week, as compact meters
 * with their resets (ui/components/UsageMeter.kt); the model, the tokens, the agents at work
 * ([agents]), this turn's time, the week's pace, git and this model's week can be turned on. No cost (owner, 2026-10-30). "≈" marks what's
 * worked out rather than Claude Code's own number. One line: nothing drops for room, the row
 * scrolls sideways under a finger, its edges fading where there's more. A tap (not a drag) opens
 * the session sheet ([onOpen], SessionSheet.kt); a tap on the agents count opens it on its Agents
 * tab ([onAgents]). From [COMPACT_AT]% a Compact chip after it offers /compact. TalkBack hears one
 * sentence of what it shows, then [more] (the queue).
 */
/**
 * What the session's top bar shows and says ([UsageStrip], and the Console look's status band, StatusBand.kt), worked out
 * once: the parts the owner chose that have something to show ([parts]), their figures, and TalkBack's sentence ([said]).
 */
internal class StripFacts(
    val parts: List<TopBarItem>,
    val facts: TopBarFacts,
    val pct: Int?,
    val model: String,
    val mode: String,
    val effort: String?,
    val five: UsageWindow,
    val seven: UsageWindow,
    val turnMs: Long,
    val week: ModelWeek?,
    val weekWindow: UsageWindow?,
    /** The model's week's reset as a weekday and time, more than about a day off; null nearer (a countdown). */
    val weekAt: String?,
    val said: String,
)

@Composable
internal fun rememberStripFacts(hub: Hub, session: Session, usage: SessionUsage, agents: Int, git: SheetGit?, more: String): StripFacts {
    val res = wordsNow()
    val choice by remember { TopBarPref.state() }
    val pct = usage.contextPct
    val u = hub.usage
    val model = stripModel(usage, session.model, res.getString(Str.model_default))
    val plan = planShown(hub, session)
    // Up to 15 minutes old, as the Mac reads these weeks off /usage (modelWeekOf). The strip doesn't ask for a fresh look: the session sheet's Usage part does.
    val week = if (plan && TopBarItem.MODEL_WEEK in choice.items) modelWeekOf(u.models, model) else null
    // Moves when "resets in" would read differently, in step with Home's countdowns (ui/fx/Countdown.kt).
    val now = com.prudnikweb.hypernova.ui.fx.rememberCountdownNow(u.fiveHourResetAt, u.sevenDayResetAt, week?.resetsAt)
    val facts = TopBarFacts(
        codex = session.codex, effort = session.effort, tokens = usage.tokens, agents = agents, cost = usage.costUsd,
        shells = if (session.phase == com.prudnikweb.hypernova.data.Phase.Ended) 0 else session.shellsRunning,
        turnStartedAt = session.turnStartedAt, ended = session.phase == com.prudnikweb.hypernova.data.Phase.Ended,
        plan = plan, fiveHour = u.fiveHourReported,
        weekPace = weekPaceOf(session.codex, plan, u, hub.codex, now),
        git = git != null, modelWeek = week,
    )
    // This turn's time, to the minute, while it's shown.
    val turnOn = TopBarItem.TURN in choice.items && facts.inTurn(System.currentTimeMillis())
    val clock by produceState(System.currentTimeMillis(), turnOn) {
        while (turnOn) {
            value = System.currentTimeMillis()
            delay(15_000)
        }
    }
    val parts = choice.visible(facts, maxOf(clock, now))
    val five = UsageWindow.fiveHour(u, now)
    val seven = UsageWindow.sevenDay(u, now)
    val mode = modeWords(session.mode)
    val effort = session.effort?.takeIf { facts.effortShown }?.let { com.prudnikweb.hypernova.ui.home.claudeEffortTitle(it) }
    val turnMs = (maxOf(clock, now) - session.turnStartedAt).coerceAtLeast(0L)
    // The model's week as ModelWeekMeters has it: a weekday and time more than about a day off, a countdown nearer.
    val is24 = SharedUi.platform.clock.style().is24Hour
    val weekTrail = week?.let { ModelWeeks.trail(it, now) }
    val weekWindow = week?.let { UsageWindow.of(it.pct, if (weekTrail == ModelWeeks.Trail.None) 0L else it.resetsAt ?: 0L, now, limited = it.full) }
    val weekOn = weekTrail as? ModelWeeks.Trail.On
    val weekSaid = if (week != null && weekWindow != null) {
        val at = weekOn?.let { ModelWeeks.weekdayTimeSaid(it.at, is24) }?.let { (day, time) -> res.getString(Str.usage_reset_day_at, day, time) }
        usageSaid(res, res.getString(Str.usage_name_model, week.label), weekWindow, at)
    } else null
    val said = stripDescription(res, parts, usage, session, model, mode, effort, five, seven, agents, facts.shells, turnMs, facts.weekPace, git, weekSaid) + more
    return StripFacts(parts, facts, pct, model, mode, effort, five, seven, turnMs, week, weekWindow, weekOn?.let { ModelWeeks.weekdayTime(it.at, is24) }, said)
}

@Composable
internal fun UsageStrip(
    hub: Hub, session: Session, usage: SessionUsage, agents: Int, git: SheetGit?, onCompact: () -> Unit, onOpen: () -> Unit, onAgents: () -> Unit, more: String,
    modifier: Modifier = Modifier,
) {
    val res = wordsNow()
    val strip = rememberStripFacts(hub, session, usage, agents, git, more)
    val parts = strip.parts
    val facts = strip.facts
    val pct = strip.pct
    val model = strip.model
    val mode = strip.mode
    val effort = strip.effort
    val five = strip.five
    val seven = strip.seven
    val turnMs = strip.turnMs
    val week = strip.week
    val weekWindow = strip.weekWindow
    val said = strip.said
    val agentsLabel = stringResource(Str.top_bar_agents_open)
    val scroll = rememberScrollState()
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // The kit's card, one tap to the session sheet; TalkBack hears the strip as one sentence, the agents as an action.
        Card(
            Modifier
                .weight(1f)
                .heightIn(min = 40.dp)
                .semantics {
                    contentDescription = said
                    if (TopBarItem.AGENTS in parts) customActions = listOf(CustomAccessibilityAction(agentsLabel) { onAgents(); true })
                },
            onClick = onOpen, onClickLabel = stringResource(Str.session_sheet_open),
        ) {
            Row(
                Modifier
                    // The card's 10dp above and below are inside the 40dp: the strip's line sits in the middle of the rest.
                    .heightIn(min = 20.dp)
                    .clearAndSetSemantics { }
                    .fadedEdges(scroll)
                    .horizontalScroll(scroll),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (part in parts) when (part) {
                    TopBarItem.CONTEXT -> Row(verticalAlignment = Alignment.CenterVertically) {
                        ContextRing(pct, size = 16.dp)
                        Spacer(Modifier.width(7.dp))
                        HText(
                            pct?.let { (if (usage.contextExact) "" else "≈") + res.getString(Str.percent, it) } ?: "—",
                            style = Type.monoSmall, color = ringColor(pct), maxLines = 1,
                        )
                    }
                    TopBarItem.MODE -> ModeTag(session.mode, mode, color = HN.inkMuted)
                    TopBarItem.EFFORT -> HText(effort?.lowercase().orEmpty(), style = Type.monoSmall, color = HN.inkMuted, maxLines = 1)
                    TopBarItem.FIVE_HOUR -> UsageMeterCompact(stringResource(Str.usage_five_short), five, barWidth = 32.dp)
                    TopBarItem.SEVEN_DAY -> UsageMeterCompact(stringResource(Str.usage_seven_short), seven, barWidth = 32.dp)
                    TopBarItem.MODEL -> ModelChip(ModelNames.chip(model))
                    TopBarItem.TOKENS -> GlyphFigure(Glyph.Token, compactCount(res, usage.tokens))
                    TopBarItem.COST -> HText(costWords(usage), style = Type.monoSmall, color = HN.inkMuted, maxLines = 1)
                    TopBarItem.AGENTS -> Box(
                        Modifier
                            .heightIn(min = 26.dp)
                            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onAgents),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (agents > 0) HText(pluralStringResource(Plural.top_bar_agents, agents, agents), style = Type.monoSmall, color = HN.accentDim, maxLines = 1)
                            if (facts.shells > 0) HText(pluralStringResource(Plural.top_bar_shells, facts.shells, facts.shells), style = Type.monoSmall, color = HN.accentDim, maxLines = 1)
                        }
                    }
                    TopBarItem.TURN -> GlyphFigure(Glyph.Timer, turnShort(turnMs))
                    // Always this neutral colour, never red or amber: a meter shows facts (docs/DECISIONS.md).
                    TopBarItem.WEEK_PACE -> facts.weekPace?.let { HText(stringResource(Str.top_bar_week_pace, it.day, it.figure), style = Type.monoSmall, color = HN.inkMuted, maxLines = 1) }
                    TopBarItem.GIT -> git?.let { GitFigure(it) }
                    TopBarItem.MODEL_WEEK -> if (week != null && weekWindow != null) {
                        UsageMeterCompact(week.shortLabel, weekWindow, barWidth = 32.dp, resetText = strip.weekAt)
                    }
                }
            }
        }
        // /compact is Claude Code's: a Codex session has no Compact.
        if (pct != null && pct >= COMPACT_AT && !session.codex) {
            Spacer(Modifier.width(8.dp))
            CompactChip(onCompact)
        }
    }
}

/**
 * "⎇ main +120 −30": the branch glyph, the name in mono cut short in its middle as the session sheet's
 * is, then the lines changed in What changed's colours (`+` mint, `−` red; docs/DESIGN.md) once there
 * are any. A worktree is left to TalkBack: the bar has room for one name.
 */
@Composable
private fun GitFigure(g: SheetGit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        BranchMark(HN.inkDim)
        Spacer(Modifier.width(4.dp))
        HText(
            g.branch ?: stringResource(Str.session_sheet_detached), style = Type.monoSmall, color = HN.inkMuted, maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = 120.dp),
        )
        if (g.linesChanged) {
            val (add, del) = lineCounts(g.add, g.del)
            Spacer(Modifier.width(6.dp))
            HText(add, style = Type.monoSmall, color = HN.accent, maxLines = 1)
            Spacer(Modifier.width(4.dp))
            HText(del, style = Type.monoSmall, color = HN.danger, maxLines = 1)
        }
    }
}

/**
 * The row's content fades out at an edge it can scroll past ([scroll]), so a bar wider than the
 * phone says there's more; the glass under it stays as it is.
 */
private fun Modifier.fadedEdges(scroll: ScrollState): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        val fade = 18.dp.toPx().coerceAtMost(size.width / 3f)
        if (scroll.value > 0) drawRect(
            Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX = 0f, endX = fade),
            size = Size(fade, size.height), blendMode = BlendMode.DstIn,
        )
        if (scroll.value < scroll.maxValue) drawRect(
            Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = size.width - fade, endX = size.width),
            topLeft = Offset(size.width - fade, 0f), size = Size(fade, size.height), blendMode = BlendMode.DstIn,
        )
    }

/** The session runs on the subscription's own provider: the plan's windows are about it. */
internal fun builtIn(hub: Hub, session: Session): Boolean =
    hub.providers.firstOrNull { it.id == (session.providerId ?: "anthropic") }?.builtIn ?: (session.providerId == null || session.providerId == "anthropic")

/**
 * The model the strip names: the usage's own name while it is about the model the session runs
 * now, else the session's, which follows a switch at once (/model in its terminal, the chat's
 * Model row) while the usage is asked for again. [unknown]: the session's word for a model nobody
 * has named yet.
 */
internal fun stripModel(usage: SessionUsage, sessionModel: String, unknown: String): String {
    val own = usage.modelName ?: usage.model ?: return sessionModel
    return if (sessionModel == unknown || usage.model == null || ModelNames.same(usage.model, sessionModel)) own else sessionModel
}

/** "Compact": sends /compact, so Claude Code folds the conversation into a summary and carries on. */
@Composable
private fun CompactChip(onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .clip(CircleShape)
                .glassChoice(true, color = HN.amber)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HText(stringResource(Str.chat_compact), style = Type.small.copy(fontWeight = FontWeight(600)), color = HN.amber, maxLines = 1)
        }
    }
}

/**
 * "2 BLOCKED" after the strip while calls refused without the owner wait (as the Home card's chip),
 * now that they live in the session sheet's Permissions part, not over the chat; a tap opens them
 * there ([onClick]).
 */
@Composable
internal fun BlockedMark(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val said = pluralStringResource(Plural.blocked_mark_said, count, count)
    Box(
        modifier
            .heightIn(min = 44.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = stringResource(Str.blocked_mark_open), onClick = onClick)
            .clearAndSetSemantics { contentDescription = said },
        contentAlignment = Alignment.Center,
    ) {
        StatusChip(pluralStringResource(Plural.blocked_chip, count, count), HN.amber)
    }
}

/** Mint while there's room, amber from 70%, red when it's nearly full. */
internal fun ringColor(pct: Int?): Color = when {
    pct == null -> HN.inkDim
    pct >= 95 -> HN.danger
    pct >= 70 -> HN.amber
    else -> HN.accent
}

/** How full the context window is: a hairline track and an arc that fills clockwise from the top. */
@Composable
internal fun ContextRing(pct: Int?, size: Dp, stroke: Dp = 2.dp) {
    val v by animateFloatAsState((pct ?: 0) / 100f, tween(Motion.SECTION, easing = Motion.Expo), label = "ring")
    val color = ringColor(pct)
    Canvas(Modifier.size(size)) {
        val w = stroke.toPx()
        val d = this.size.minDimension - w
        val tl = Offset(w / 2, w / 2)
        drawArc(HN.lineStrong, 0f, 360f, false, tl, Size(d, d), style = Stroke(w))
        if (pct != null && v > 0f) drawArc(color, -90f, 360f * v.coerceIn(0.02f, 1f), false, tl, Size(d, d), style = Stroke(w, cap = StrokeCap.Round))
    }
}

/** The strip's cost: Claude Code's own figure, or "≈" before one worked out here, as the context's share has it. */
internal fun costWords(u: SessionUsage): String = (if (u.costExact) "" else "≈") + money(u.costUsd ?: 0.0)

/** "$0.64", "$7.86", "$142". */
internal fun money(usd: Double): String = when {
    usd < 0.01 && usd > 0 -> "<$0.01"
    usd < 100 -> String.format(Locale.ENGLISH, "$%.2f", usd)
    else -> String.format(Locale.ENGLISH, "$%,.0f", usd)
}

/** TalkBack's one sentence for the bar: each part it shows ([parts]), in its order. */
private fun stripDescription(
    res: Strings, parts: List<TopBarItem>, u: SessionUsage, s: Session, model: String, mode: String, effort: String?,
    five: UsageWindow, seven: UsageWindow, agents: Int, shells: Int, turnMs: Long, pace: WeekPace?, git: SheetGit?, modelWeek: String?,
): String = parts.joinToString(" ") { part ->
    when (part) {
        TopBarItem.CONTEXT -> {
            val pct = u.contextPct
            when {
                pct == null -> res.getString(Str.chat_context_unknown_said, com.prudnikweb.hypernova.ui.components.agentName(res, s.codex))
                u.contextExact -> res.getString(Str.chat_context_said, pct)
                else -> res.getString(Str.chat_context_about_said, pct)
            }
        }
        TopBarItem.MODE -> res.getString(Str.meta_mode_said, mode)
        TopBarItem.EFFORT -> effort?.let { res.getString(Str.ns_effort_said, it) }.orEmpty()
        TopBarItem.FIVE_HOUR -> usageSaid(res, res.getString(Str.usage_name_five), five)
        TopBarItem.SEVEN_DAY -> usageSaid(res, res.getString(Str.usage_name_seven), seven)
        TopBarItem.MODEL -> res.getString(Str.meta_model_said, model)
        TopBarItem.TOKENS -> res.getString(Str.chat_tokens_said, groupedCount(u.tokens))
        TopBarItem.COST -> res.getString(if (u.costExact) Str.top_bar_cost_said else Str.top_bar_cost_about_said, costWords(u).removePrefix("≈"))
        TopBarItem.AGENTS -> listOfNotNull(
            res.getQuantityString(Plural.session_sheet_agents_said, agents, agents).takeIf { agents > 0 },
            res.getQuantityString(Plural.session_sheet_shells_said, shells, shells).takeIf { shells > 0 },
        ).joinToString(" ")
        TopBarItem.TURN -> res.getString(Str.top_bar_turn_said, formatDuration(res, turnMs))
        TopBarItem.WEEK_PACE -> pace?.let { weekPaceSaid(res, it) }.orEmpty()
        TopBarItem.GIT -> git?.let { gitSaid(res, it) }.orEmpty()
        TopBarItem.MODEL_WEEK -> modelWeek.orEmpty()
    }
}

/** "Branch main. In worktree topbar-items. 120 lines added and 30 removed." */
private fun gitSaid(res: Strings, g: SheetGit): String = listOfNotNull(
    g.branch?.let { res.getString(Str.session_sheet_branch_said, it) } ?: res.getString(Str.session_sheet_detached_said),
    g.worktree?.let { res.getString(Str.top_bar_git_worktree_said, it) },
    if (g.linesChanged) res.getQuantityString(Plural.top_bar_git_lines_said, g.add, g.add, g.del) else null,
).joinToString(" ")

/** "Day 2 of 7, 10 points over an even week.", "… 8 points under an even week.", "… level with an even week." */
private fun weekPaceSaid(res: Strings, p: WeekPace): String {
    val n = kotlin.math.abs(p.points)
    return when {
        p.points > 0 -> res.getQuantityString(Plural.top_bar_week_pace_over_said, n, p.day, n)
        p.points < 0 -> res.getQuantityString(Plural.top_bar_week_pace_under_said, n, p.day, n)
        else -> res.getString(Str.top_bar_week_pace_even_said, p.day)
    }
}

/**
 * The model's full id when it says more than its chip (not "Opus 5.5 · claude-opus-5-5"): the
 * usage's while it is about the model the session runs, else the session's. Null when the chip is it.
 */
internal fun modelId(u: SessionUsage?, sessionModel: String, unknown: String): String? {
    val name = if (u == null) sessionModel else stripModel(u, sessionModel, unknown)
    return (if (name == sessionModel) sessionModel else u?.model ?: sessionModel).takeIf { ModelNames.chip(it) != it }
}

/**
 * The session sheet's Usage part: the plan's windows, as on Home (owner, 2026-10-30: not the
 * context, the tokens or the cost; the strip has the context, and a cost is no use on a plan).
 * Only for a session on the subscription's own provider while the windows are known
 * ([planShown]).
 */
@Composable
internal fun UsageDetails(hub: Hub) {
    // The plan's per-model weeks below are read off /usage every 15 minutes: a fresh look now (data/UsageRefresh.kt).
    LaunchedEffect(Unit) { com.prudnikweb.hypernova.data.UsageRefresh.ask() }
    val usage = hub.usage
    val now = com.prudnikweb.hypernova.ui.fx.rememberCountdownNow(usage.fiveHourResetAt, usage.sevenDayResetAt)
    // The 5-hour window only while Claude Code reports one (owner, 2026-10-31: Max has none).
    if (usage.fiveHourReported) {
        val five = UsageWindow.fiveHour(usage, now)
        UsageMeter(stringResource(Str.five_hours), five, usageSaid(stringResource(Str.usage_name_five), five))
        Spacer(Modifier.height(12.dp))
    }
    val seven = UsageWindow.sevenDay(usage, now)
    UsageMeter(stringResource(Str.seven_days), seven, usageSaid(stringResource(Str.usage_name_seven), seven))
    com.prudnikweb.hypernova.ui.home.ModelWeekMeters(usage.models, now, gap = 12.dp)
    Spacer(Modifier.height(6.dp))
    HText(stringResource(Str.chat_plan_note), style = Type.small, color = HN.inkDim)
}

/** The plan's windows are about [session] and known: the strip's meters and the sheet's Usage part show. */
internal fun planShown(hub: Hub, session: Session): Boolean = builtIn(hub, session) && hub.usage.known && !hub.usage.stale

/** The git branch mark in the strip, in the set's hairline stroke. */
@Composable
private fun BranchMark(color: Color) {
    Canvas(Modifier.size(12.dp)) {
        val w = size.width
        val h = size.height
        val st = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(x * w, y * h)
        drawCircle(color, .09f * w, p(.3f, .2f), style = st)
        drawCircle(color, .09f * w, p(.3f, .8f), style = st)
        drawCircle(color, .09f * w, p(.72f, .32f), style = st)
        drawLine(color, p(.3f, .29f), p(.3f, .71f), st.width, StrokeCap.Round)
        drawArc(color, 0f, 90f, false, topLeft = p(.3f - .42f, .41f - .3f), size = Size(.84f * w, .6f * h), style = st)
    }
}
