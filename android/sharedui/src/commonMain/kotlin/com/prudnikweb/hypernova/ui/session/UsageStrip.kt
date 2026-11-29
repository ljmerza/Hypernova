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
import com.prudnikweb.hypernova.data.ChatCalls
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.LlmNames
import com.prudnikweb.hypernova.data.LlmWeek
import com.prudnikweb.hypernova.data.LlmWeeks
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatSpend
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

internal fun builtIn(hub: Station, session: Chat): Boolean {
    val id = session.backendRef ?: "anthropic"
    val provider = hub.backends.firstOrNull { it.ref == id }
    if (provider != null) return provider.shipped
    return session.backendRef == null || session.backendRef == "anthropic"
}

internal fun planShown(hub: Station, session: Chat): Boolean =
    builtIn(hub, session) && hub.allowance.heard && !hub.allowance.old

internal fun stripModel(usage: ChatSpend, sessionModel: String, unknown: String): String {
    val own = usage.modelCaption ?: usage.llm ?: return sessionModel
    return if (sessionModel == unknown || usage.llm == null || LlmNames.alike(usage.llm, sessionModel)) own else sessionModel
}

internal fun modelId(u: ChatSpend?, sessionModel: String, unknown: String): String? {
    val name = if (u == null) sessionModel else stripModel(u, sessionModel, unknown)
    val candidate = if (name == sessionModel) sessionModel else (u?.llm ?: sessionModel)
    return if (LlmNames.short(candidate) != candidate) candidate else null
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

internal fun costWords(u: ChatSpend): String {
    val m = money(u.dollars ?: 0.0)
    return if (u.preciseCost) m else ABOUT + m
}

// ─── The session's usage ────────────────────────────────────────────────────

@Composable
internal fun rememberSessionUsage(sessionId: String, key: String): ChatSpend? {
    var value by remember(sessionId) { mutableStateOf<ChatSpend?>(null) }
    val keyNow = rememberUpdatedState(key)
    LaunchedEffect(sessionId) {
        var latest = 0
        suspend fun ask() {
            val mine = ++latest
            val answer = try {
                ChatCalls.spend(sessionId)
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
internal fun rememberTopBarGit(session: Chat, edits: Int, linked: Boolean, load: suspend (String) -> Result<ChangeList>): SheetGit? {
    val choice = TopBarPref.state().value
    val on = TopBarItem.GIT in choice.items && session.workFolder != null
    val id = session.ref
    var value by remember(id, on) { mutableStateOf<SheetGit?>(null) }
    val inTurn = session.stage == ChatStage.Busy || session.stage == ChatStage.Launching || session.stage == ChatStage.YourTurn
    val moment = rememberUpdatedState(GitMoment(inTurn, edits, session.touchedTime, linked))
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
    val week: LlmWeek?,
    val weekWindow: UsageWindow?,
    /** The model's week's reset as a weekday and time, when it is more than about a day off; null nearer (a countdown). */
    val weekAt: String?,
    val said: String,
)

@Composable
internal fun rememberStripFacts(hub: Station, session: Chat, usage: ChatSpend, agents: Int, git: SheetGit?, more: String): StripFacts {
    val res = wordsNow()
    val u = hub.allowance
    val choice = TopBarPref.state().value
    val pct = usage.windowPercent
    val model = stripModel(usage, session.llm, stringResource(Str.model_default))
    val plan = planShown(hub, session)
    val week = if (plan && TopBarItem.MODEL_WEEK in choice.items) modelWeekOf(u.perLlm, model) else null
    val now = rememberCountdownNow(u.shortRefillTime, u.weeklyRefillTime, week?.refillTime)
    val ended = session.stage == ChatStage.Over
    val facts = TopBarFacts(
        codex = session.codex,
        effort = session.effort,
        tokens = usage.units,
        agents = agents,
        shells = if (ended) 0 else session.shellsRunning,
        turnStartedAt = session.turnStartedAt,
        ended = ended,
        plan = plan,
        fiveHour = u.fiveHourReported,
        cost = usage.dollars,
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
    val mode = modeWords(session.permissionLevel)
    val effort = if (facts.effortShown) claudeEffortTitle(session.effort) else null
    val turnMs = (later - session.turnStartedAt).coerceAtLeast(0L)

    val is24 = SharedUi.platform.clock.style().is24Hour
    var weekWindow: UsageWindow? = null
    var weekAt: String? = null
    var resetSaid: String? = null
    if (week != null) {
        val trail = LlmWeeks.tail(week, now)
        val reset = if (trail is LlmWeeks.Tail.Blank) 0L else (week.refillTime ?: 0L)
        weekWindow = UsageWindow.of(week.percentUsed, reset, now, limited = week.whole)
        if (trail is LlmWeeks.Tail.At) {
            weekAt = LlmWeeks.dayAndTime(trail.moment, is24)
            val (day, time) = LlmWeeks.dayAndTimeSpoken(trail.moment, is24)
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
    session: Chat,
    usage: ChatSpend,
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
    week: LlmWeek?,
    weekWindow: UsageWindow?,
    resetSaid: String?,
): String = when (part) {
    TopBarItem.CONTEXT -> when {
        pct == null -> res.getString(Str.chat_context_unknown_said, agentName(res, session.codex))
        usage.windowExact -> res.getString(Str.chat_context_said, pct)
        else -> res.getString(Str.chat_context_about_said, pct)
    }
    TopBarItem.MODE -> res.getString(Str.meta_mode_said, mode)
    TopBarItem.EFFORT -> if (effort != null) res.getString(Str.ns_effort_said, effort) else ""
    TopBarItem.FIVE_HOUR -> usageSaid(res, res.getString(Str.usage_name_five), five)
    TopBarItem.SEVEN_DAY -> usageSaid(res, res.getString(Str.usage_name_seven), seven)
    TopBarItem.MODEL -> res.getString(Str.meta_model_said, model)
    TopBarItem.TOKENS -> res.getString(Str.chat_tokens_said, groupedCount(usage.units))
    TopBarItem.COST -> res.getString(
        if (usage.preciseCost) Str.top_bar_cost_said else Str.top_bar_cost_about_said,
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
        usageSaid(res, res.getString(Str.usage_name_model, week.caption), weekWindow, resetSaid)
    } else ""
}
