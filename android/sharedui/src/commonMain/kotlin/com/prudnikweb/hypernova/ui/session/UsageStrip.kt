// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.data.ChatRepo
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.GlyphFigure
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.ui.components.ModeTag
import com.prudnikweb.hypernova.ui.components.ModelChip
import com.prudnikweb.hypernova.data.ModelNames
import com.prudnikweb.hypernova.data.ModelWeek
import com.prudnikweb.hypernova.ui.home.ModelWeekMeters
import com.prudnikweb.hypernova.data.ModelWeeks
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionUsage
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.components.StatusChip
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.UsageMeter
import com.prudnikweb.hypernova.ui.components.UsageMeterCompact
import com.prudnikweb.hypernova.data.UsageRefresh
import com.prudnikweb.hypernova.data.UsageWindow
import com.prudnikweb.hypernova.ui.components.agentName
import com.prudnikweb.hypernova.ui.home.claudeEffortTitle
import com.prudnikweb.hypernova.data.compactCount
import com.prudnikweb.hypernova.ui.fx.formatDuration
import com.prudnikweb.hypernova.ui.components.glassChoice
import com.prudnikweb.hypernova.data.groupedCount
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.fx.rememberCountdownNow
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.components.usageSaid
import com.prudnikweb.hypernova.ui.platform.wordsNow

/** Context this full or more: Compact is offered. */
const val COMPACT_AT = 85

private const val ASK_WAIT_MS = 1_500L
private const val TURN_ASK_GAP_MS = 60_000L
private const val TURN_TICK_MS = 15_000L
private const val ABOUT = "≈"

// ─── Part 1: the rules ──────────────────────────────────────────────────────

internal fun builtIn(hub: Hub, session: Session): Boolean {
    val id = session.providerId ?: "anthropic"
    val provider = hub.providers.firstOrNull { it.id == id }
    if (provider != null) return provider.builtIn
    return session.providerId == null || session.providerId == "anthropic"
}

internal fun planShown(hub: Hub, session: Session): Boolean =
    builtIn(hub, session) && hub.usage.known && !hub.usage.stale

internal fun stripModel(usage: SessionUsage, sessionModel: String, unknown: String): String {
    val own = usage.modelName ?: usage.model ?: return sessionModel
    return if (sessionModel == unknown || usage.model == null || ModelNames.same(usage.model, sessionModel)) own else sessionModel
}

internal fun modelId(u: SessionUsage?, sessionModel: String, unknown: String): String? {
    val name = if (u == null) sessionModel else stripModel(u, sessionModel, unknown)
    val candidate = if (name == sessionModel) sessionModel else (u?.model ?: sessionModel)
    return if (ModelNames.chip(candidate) != candidate) candidate else null
}

internal fun ringColor(pct: Int?): Color = when {
    pct == null -> HN.inkDim
    pct >= 95 -> HN.danger
    pct >= 70 -> HN.amber
    else -> HN.accent
}

internal fun money(usd: Double): String = when {
    usd > 0.0 && usd < 0.01 -> "<$0.01"
    usd < 100.0 -> "$" + String.format(Locale.ENGLISH, "%.2f", usd)
    else -> "$" + String.format(Locale.ENGLISH, "%,.0f", usd)
}

internal fun costWords(u: SessionUsage): String {
    val m = money(u.costUsd ?: 0.0)
    return if (u.costExact) m else ABOUT + m
}

// ─── The session's usage ────────────────────────────────────────────────────

@Composable
internal fun rememberSessionUsage(sessionId: String, key: String): SessionUsage? {
    var value by remember(sessionId) { mutableStateOf<SessionUsage?>(null) }
    val keyNow = rememberUpdatedState(key)
    LaunchedEffect(sessionId) {
        var latest = 0
        suspend fun ask() {
            val mine = ++latest
            val answer = try {
                ChatRepo.usage(sessionId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            // A slower, older answer never overwrites a newer one.
            if (mine == latest) answer.onSuccess { value = it }
        }
        launch { ask() }
        var waiting: Job? = null
        var first = true
        snapshotFlow { keyNow.value }.collect {
            if (first) {
                first = false
            } else {
                waiting?.cancel()
                waiting = launch {
                    delay(ASK_WAIT_MS)
                    ask()
                }
            }
        }
    }
    return value
}

// ─── The strip's git item ───────────────────────────────────────────────────

@Composable
internal fun rememberTopBarGit(session: Session, edits: Int, linked: Boolean, load: suspend (String) -> Result<ChangeList>): SheetGit? {
    val choice = TopBarPref.state().value
    val on = TopBarItem.GIT in choice.items && session.cwd != null
    val id = session.id
    var value by remember(id, on) { mutableStateOf<SheetGit?>(null) }
    val inTurn = session.phase == Phase.Working || session.phase == Phase.Starting || session.phase == Phase.NeedsYou
    val moment = rememberUpdatedState(GitMoment(inTurn, edits, session.updatedAt, linked))
    val loadNow = rememberUpdatedState(load)
    LaunchedEffect(id, on) {
        if (!on) return@LaunchedEffect
        coroutineScope {
            var latest = 0
            var gap: Job? = null
            var waiting: Job? = null
            fun ask() {
                val mine = ++latest
                // The minute since this ask began, for asks in a turn.
                gap = launch { delay(TURN_ASK_GAP_MS) }
                launch {
                    val answer = try {
                        loadNow.value(id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    if (mine == latest) value = answer.getOrNull()?.let { sheetGit(it) }
                }
            }
            var before: GitMoment? = null
            snapshotFlow { moment.value }.collect { m ->
                val prev = before
                if (prev == null) {
                    if (m.linked) ask()
                } else if (m.asksAgainAfter(prev)) {
                    waiting?.cancel()
                    val sinceAsk = gap
                    waiting = launch {
                        if (m.inTurn && sinceAsk != null) {
                            // The larger of 1.5 s and what's left of the minute since the last ask began.
                            coroutineScope {
                                launch { delay(ASK_WAIT_MS) }
                                sinceAsk.join()
                            }
                        } else {
                            delay(ASK_WAIT_MS)
                        }
                        ask()
                    }
                }
                before = m
            }
        }
    }
    return if (on) value else null
}

// ─── What the strip shows and says ──────────────────────────────────────────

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
    /** The model's week's reset as a weekday and time, when it is more than about a day off; null nearer (a countdown). */
    val weekAt: String?,
    val said: String,
)

@Composable
internal fun rememberStripFacts(hub: Hub, session: Session, usage: SessionUsage, agents: Int, git: SheetGit?, more: String): StripFacts {
    val res = wordsNow()
    val u = hub.usage
    val choice = TopBarPref.state().value
    val pct = usage.contextPct
    val model = stripModel(usage, session.model, stringResource(Str.model_default))
    val plan = planShown(hub, session)
    val week = if (plan && TopBarItem.MODEL_WEEK in choice.items) modelWeekOf(u.models, model) else null
    val now = rememberCountdownNow(u.fiveHourResetAt, u.sevenDayResetAt, week?.resetsAt)
    val ended = session.phase == Phase.Ended
    val facts = TopBarFacts(
        codex = session.codex,
        effort = session.effort,
        tokens = usage.tokens,
        agents = agents,
        shells = if (ended) 0 else session.shellsRunning,
        turnStartedAt = session.turnStartedAt,
        ended = ended,
        plan = plan,
        fiveHour = u.fiveHourReported,
        cost = usage.costUsd,
        weekPace = weekPaceOf(session.codex, plan, u, hub.codex, now),
        git = git != null,
        modelWeek = week,
    )

    // The turn's clock: moves every 15 s while the turn's time is chosen and a turn runs.
    val ticking = TopBarItem.TURN in choice.items && facts.inTurn(System.currentTimeMillis())
    val clock = remember(ticking) { mutableLongStateOf(if (ticking) System.currentTimeMillis() else 0L) }
    LaunchedEffect(ticking) {
        if (ticking) {
            while (true) {
                delay(TURN_TICK_MS)
                clock.longValue = System.currentTimeMillis()
            }
        }
    }
    val later = if (ticking) max(clock.longValue, now) else now

    val parts = choice.visible(facts, later)
    val five = UsageWindow.fiveHour(u, now)
    val seven = UsageWindow.sevenDay(u, now)
    val mode = modeWords(session.mode)
    val effort = if (facts.effortShown) claudeEffortTitle(session.effort) else null
    val turnMs = (later - session.turnStartedAt).coerceAtLeast(0L)

    val is24 = SharedUi.platform.clock.style().is24Hour
    var weekWindow: UsageWindow? = null
    var weekAt: String? = null
    var resetSaid: String? = null
    if (week != null) {
        val trail = ModelWeeks.trail(week, now)
        val reset = if (trail is ModelWeeks.Trail.None) 0L else (week.resetsAt ?: 0L)
        weekWindow = UsageWindow.of(week.pct, reset, now, limited = week.full)
        if (trail is ModelWeeks.Trail.On) {
            weekAt = ModelWeeks.weekdayTime(trail.at, is24)
            val (day, time) = ModelWeeks.weekdayTimeSaid(trail.at, is24)
            resetSaid = res.getString(Str.usage_reset_day_at, day, time)
        }
    }

    val sentence = parts.joinToString(" ") { part ->
        phrase(part, res, session, usage, pct, mode, effort, five, seven, model, agents, facts, turnMs, git, week, weekWindow, resetSaid)
    }
    return StripFacts(
        parts = parts,
        facts = facts,
        pct = pct,
        model = model,
        mode = mode,
        effort = effort,
        five = five,
        seven = seven,
        turnMs = turnMs,
        week = week,
        weekWindow = weekWindow,
        weekAt = weekAt,
        said = sentence + more,
    )
}

private fun phrase(
    part: TopBarItem,
    res: Strings,
    session: Session,
    usage: SessionUsage,
    pct: Int?,
    mode: String,
    effort: String?,
    five: UsageWindow,
    seven: UsageWindow,
    model: String,
    agents: Int,
    facts: TopBarFacts,
    turnMs: Long,
    git: SheetGit?,
    week: ModelWeek?,
    weekWindow: UsageWindow?,
    resetSaid: String?,
): String = when (part) {
    TopBarItem.CONTEXT -> when {
        pct == null -> res.getString(Str.chat_context_unknown_said, agentName(res, session.codex))
        usage.contextExact -> res.getString(Str.chat_context_said, pct)
        else -> res.getString(Str.chat_context_about_said, pct)
    }
    TopBarItem.MODE -> res.getString(Str.meta_mode_said, mode)
    TopBarItem.EFFORT -> if (effort != null) res.getString(Str.ns_effort_said, effort) else ""
    TopBarItem.FIVE_HOUR -> usageSaid(res, res.getString(Str.usage_name_five), five)
    TopBarItem.SEVEN_DAY -> usageSaid(res, res.getString(Str.usage_name_seven), seven)
    TopBarItem.MODEL -> res.getString(Str.meta_model_said, model)
    TopBarItem.TOKENS -> res.getString(Str.chat_tokens_said, groupedCount(usage.tokens))
    TopBarItem.COST -> res.getString(
        if (usage.costExact) Str.top_bar_cost_said else Str.top_bar_cost_about_said,
        costWords(usage).removePrefix(ABOUT),
    )
    TopBarItem.AGENTS -> listOfNotNull(
        if (agents > 0) res.getQuantityString(Plural.session_sheet_agents_said, agents, agents) else null,
        if (facts.shells > 0) res.getQuantityString(Plural.session_sheet_shells_said, facts.shells, facts.shells) else null,
    ).joinToString(" ")
    TopBarItem.TURN -> res.getString(Str.top_bar_turn_said, formatDuration(res, turnMs))
    TopBarItem.WEEK_PACE -> {
        val pace = facts.weekPace
        when {
            pace == null -> ""
            pace.points > 0 -> res.getQuantityString(Plural.top_bar_week_pace_over_said, abs(pace.points), pace.day, abs(pace.points))
            pace.points < 0 -> res.getQuantityString(Plural.top_bar_week_pace_under_said, abs(pace.points), pace.day, abs(pace.points))
            else -> res.getString(Str.top_bar_week_pace_even_said, pace.day)
        }
    }
    TopBarItem.GIT -> if (git == null) "" else listOfNotNull(
        if (git.branch != null) res.getString(Str.session_sheet_branch_said, git.branch) else res.getString(Str.session_sheet_detached_said),
        git.worktree?.let { res.getString(Str.top_bar_git_worktree_said, it) },
        if (git.linesChanged) res.getQuantityString(Plural.top_bar_git_lines_said, git.add, git.add, git.del) else null,
    ).joinToString(" ")
    TopBarItem.MODEL_WEEK -> if (week != null && weekWindow != null) {
        usageSaid(res, res.getString(Str.usage_name_model, week.label), weekWindow, resetSaid)
    } else ""
}

// ─── The strip ──────────────────────────────────────────────────────────────

@Composable
internal fun UsageStrip(
    hub: Hub, session: Session, usage: SessionUsage, agents: Int, git: SheetGit?, onCompact: () -> Unit, onOpen: () -> Unit, onAgents: () -> Unit, more: String,
    modifier: Modifier = Modifier,
) {
    val f = rememberStripFacts(hub, session, usage, agents, git, more)
    val res = wordsNow()
    val agentsLabel = stringResource(Str.top_bar_agents_open)
    val agentsShown = TopBarItem.AGENTS in f.parts
    val onAgentsNow by rememberUpdatedState(onAgents)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Card(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 40.dp)
                .semantics {
                    contentDescription = f.said
                    if (agentsShown) {
                        customActions = listOf(CustomAccessibilityAction(agentsLabel) { onAgentsNow(); true })
                    }
                },
            onClick = onOpen,
            onClickLabel = stringResource(Str.session_sheet_open),
        ) {
            val scroll = rememberScrollState()
            Row(
                Modifier
                    .heightIn(min = 20.dp)
                    .clearAndSetSemantics {}
                    .edgeFade(scroll)
                    .horizontalScroll(scroll),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (part in f.parts) {
                    StripItem(part, f, session, usage, agents, git, res, onAgents)
                }
            }
        }
        val pct = f.pct
        if (pct != null && pct >= COMPACT_AT && !session.codex) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .heightIn(min = 44.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onCompact,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                // The kit's rule: the glass lives on the pill, the tap on the box around it.
                Row(
                    Modifier
                        .clip(CircleShape)
                        .glassChoice(true, color = HN.amber)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HText(
                        stringResource(Str.chat_compact),
                        style = Type.small.copy(fontWeight = FontWeight(600)),
                        color = HN.amber,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Fades the content out at an edge it can scroll past. */
private fun Modifier.edgeFade(scroll: ScrollState): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val w = size.width
        val fade = min(18.dp.toPx(), w / 3f)
        if (fade <= 0f) return@drawWithContent
        if (scroll.value > 0) {
            drawRect(
                brush = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = fade),
                topLeft = Offset.Zero,
                size = Size(fade, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
        if (scroll.value < scroll.maxValue) {
            drawRect(
                brush = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = w - fade, endX = w),
                topLeft = Offset(w - fade, 0f),
                size = Size(fade, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
    }

@Composable
private fun StripItem(
    part: TopBarItem,
    f: StripFacts,
    session: Session,
    usage: SessionUsage,
    agents: Int,
    git: SheetGit?,
    res: Strings,
    onAgents: () -> Unit,
) {
    when (part) {
        TopBarItem.CONTEXT -> Row(verticalAlignment = Alignment.CenterVertically) {
            ContextRing(f.pct, size = 16.dp)
            Spacer(Modifier.width(7.dp))
            val pct = f.pct
            val share = if (pct != null) {
                (if (usage.contextExact) "" else ABOUT) + stringResource(Str.percent, pct)
            } else "—"
            HText(share, style = Type.monoSmall, color = ringColor(pct), maxLines = 1)
        }
        TopBarItem.MODE -> ModeTag(session.mode, f.mode, color = HN.inkMuted)
        TopBarItem.EFFORT -> HText(f.effort?.lowercase().orEmpty(), style = Type.monoSmall, color = HN.inkMuted, maxLines = 1)
        TopBarItem.FIVE_HOUR -> UsageMeterCompact(stringResource(Str.usage_five_short), f.five, barWidth = 32.dp)
        TopBarItem.SEVEN_DAY -> UsageMeterCompact(stringResource(Str.usage_seven_short), f.seven, barWidth = 32.dp)
        TopBarItem.MODEL -> ModelChip(ModelNames.chip(f.model))
        TopBarItem.TOKENS -> GlyphFigure(Glyph.Token, compactCount(res, usage.tokens))
        TopBarItem.COST -> HText(costWords(usage), style = Type.monoSmall, color = HN.inkMuted, maxLines = 1)
        TopBarItem.AGENTS -> Box(
            Modifier
                .heightIn(min = 26.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onAgents,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (agents > 0) {
                    HText(pluralStringResource(Plural.top_bar_agents, agents, agents), style = Type.monoSmall, color = HN.accentDim, maxLines = 1)
                }
                val shells = f.facts.shells
                if (shells > 0) {
                    HText(pluralStringResource(Plural.top_bar_shells, shells, shells), style = Type.monoSmall, color = HN.accentDim, maxLines = 1)
                }
            }
        }
        TopBarItem.TURN -> GlyphFigure(Glyph.Timer, turnShort(f.turnMs))
        TopBarItem.WEEK_PACE -> {
            val pace = f.facts.weekPace
            if (pace != null) {
                HText(stringResource(Str.top_bar_week_pace, pace.day, pace.figure), style = Type.monoSmall, color = HN.inkMuted, maxLines = 1)
            }
        }
        TopBarItem.GIT -> if (git != null) GitFigure(git)
        TopBarItem.MODEL_WEEK -> {
            val week = f.week
            val window = f.weekWindow
            if (week != null && window != null) {
                UsageMeterCompact(week.shortLabel, window, barWidth = 32.dp, resetText = f.weekAt)
            }
        }
    }
}

@Composable
private fun GitFigure(g: SheetGit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        BranchMark(HN.inkDim)
        Spacer(Modifier.width(4.dp))
        HText(
            g.branch ?: stringResource(Str.session_sheet_detached),
            Modifier.widthIn(max = 120.dp),
            style = Type.monoSmall,
            color = HN.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        if (g.linesChanged) {
            val (added, removed) = lineCounts(g.add, g.del)
            Spacer(Modifier.width(6.dp))
            HText(added, style = Type.monoSmall, color = HN.accent, maxLines = 1)
            Spacer(Modifier.width(4.dp))
            HText(removed, style = Type.monoSmall, color = HN.danger, maxLines = 1)
        }
    }
}

@Composable
private fun BranchMark(color: Color) {
    Canvas(Modifier.size(12.dp)) {
        val w = size.width
        val h = size.height
        val px = 1.1.dp.toPx()
        val stroke = Stroke(width = px, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val r = 0.09f * w
        drawCircle(color, r, Offset(0.3f * w, 0.2f * h), style = stroke)
        drawCircle(color, r, Offset(0.3f * w, 0.8f * h), style = stroke)
        drawCircle(color, r, Offset(0.72f * w, 0.32f * h), style = stroke)
        drawLine(color, Offset(0.3f * w, 0.29f * h), Offset(0.3f * w, 0.71f * h), strokeWidth = px, cap = StrokeCap.Round)
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(-0.12f * w, 0.11f * h),
            size = Size(0.84f * w, 0.6f * h),
            style = stroke,
        )
    }
}

// ─── Small pieces ───────────────────────────────────────────────────────────

@Composable
internal fun ContextRing(pct: Int?, size: Dp, stroke: Dp = 2.dp) {
    val shown by animateFloatAsState(
        targetValue = (pct ?: 0) / 100f,
        animationSpec = tween(durationMillis = Motion.SECTION, easing = Motion.Expo),
    )
    Canvas(Modifier.size(size)) {
        val w = stroke.toPx()
        val d = min(this.size.width, this.size.height) - w
        val topLeft = Offset(w / 2f, w / 2f)
        val box = Size(d, d)
        drawArc(HN.lineStrong, 0f, 360f, useCenter = false, topLeft = topLeft, size = box, style = Stroke(width = w))
        if (pct != null && shown > 0f) {
            drawArc(
                ringColor(pct),
                -90f,
                360f * shown.coerceIn(0.02f, 1f),
                useCenter = false,
                topLeft = topLeft,
                size = box,
                style = Stroke(width = w, cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
internal fun BlockedMark(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val said = pluralStringResource(Plural.blocked_mark_said, count, count)
    Box(
        modifier
            .heightIn(min = 44.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = stringResource(Str.blocked_mark_open),
                role = Role.Button,
                onClick = onClick,
            )
            .clearAndSetSemantics { contentDescription = said },
        contentAlignment = Alignment.Center,
    ) {
        StatusChip(pluralStringResource(Plural.blocked_chip, count, count), HN.amber)
    }
}

@Composable
internal fun UsageDetails(hub: Hub) {
    LaunchedEffect(Unit) { UsageRefresh.ask() }
    val u = hub.usage
    val now = rememberCountdownNow(u.fiveHourResetAt, u.sevenDayResetAt)
    Column {
        if (u.fiveHourReported) {
            val five = UsageWindow.fiveHour(u, now)
            UsageMeter(stringResource(Str.five_hours), five, usageSaid(stringResource(Str.usage_name_five), five))
            Spacer(Modifier.height(12.dp))
        }
        val seven = UsageWindow.sevenDay(u, now)
        UsageMeter(stringResource(Str.seven_days), seven, usageSaid(stringResource(Str.usage_name_seven), seven))
        ModelWeekMeters(u.models, now, gap = 12.dp)
        Spacer(Modifier.height(6.dp))
        HText(stringResource(Str.chat_plan_note), style = Type.small, color = HN.inkDim)
    }
}
