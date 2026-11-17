// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.data.ChatRepo
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.ModelNames
import com.prudnikweb.hypernova.data.ModelWeek
import com.prudnikweb.hypernova.data.ModelWeeks
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionUsage
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.UsageWindow
import com.prudnikweb.hypernova.ui.components.agentName
import com.prudnikweb.hypernova.ui.home.claudeEffortTitle
import com.prudnikweb.hypernova.ui.fx.formatDuration
import com.prudnikweb.hypernova.data.groupedCount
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
