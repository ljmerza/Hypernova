package com.prudnikweb.hypernova.desktop

import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.IdentityText
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.data.AllowRule
import com.prudnikweb.hypernova.data.AlwaysDraft
import com.prudnikweb.hypernova.data.AlwaysScope
import com.prudnikweb.hypernova.data.AskDetail
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.HoldUp
import androidx.compose.ui.input.key.Key
import com.prudnikweb.hypernova.data.PastEntry
import com.prudnikweb.hypernova.data.PastSearch
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.MenuOffer
import com.prudnikweb.hypernova.data.LlmNames
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Secrets
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.TerminalAsk
import com.prudnikweb.hypernova.data.TextHit
import com.prudnikweb.hypernova.data.TextHits
import com.prudnikweb.hypernova.data.PermitRecord
import com.prudnikweb.hypernova.data.WorkingWord
import com.prudnikweb.hypernova.data.inHistory
import com.prudnikweb.hypernova.ui.fx.durationWords
import com.prudnikweb.hypernova.ui.chat.approvalSessionWord
import com.prudnikweb.hypernova.ui.home.AllHistory
import com.prudnikweb.hypernova.ui.home.HomeGroup
import com.prudnikweb.hypernova.ui.home.ServerPart
import com.prudnikweb.hypernova.ui.session.isolatedFacts
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/*
 * What a session card says and offers, as plain Kotlin for the tests; ui/SessionsScreen.kt only draws it.
 */

/**
 * What a Working card says it's doing: the to-do under way with its tally, else its activity, with the session's own
 * working word in place of "Thinking" (WorkingWord; the phone's CardNow.kt).
 */
fun doingLine(s: Chat): String {
    val t = s.todo
    val active = t?.active?.trim()
    return if (t != null && t.total > 0 && !active.isNullOrEmpty()) "$active ${t.done}/${t.total}" else WorkingWord.line(s.busyWith, s.verb, generic = "")
}

/** A row of "All servers" names its server; one that isn't linked says so, as the phone's card does ("vega offline"). */
fun serverTag(name: String, live: Boolean): String = if (live) name else DesktopStrings.getString(Str.servers_tag_offline, name)

/** The sessions' ids in the list's order, which the arrow keys walk. */
internal fun orderOf(groups: List<Pair<HomeGroup, List<Chat>>>): List<String> = orderOf(groups) { it.ref }

/** The rows' [key]s in the list's order: with "All servers" a row's key is its server's and its session's, as ids repeat across servers. */
internal fun <T> orderOf(groups: List<Pair<HomeGroup, List<T>>>, key: (T) -> String): List<String> = groups.flatMap { (_, members) -> members.map(key) }

/** Where [id]'s row is among the list's items: each group has a seam before its rows. */
internal fun itemIndexOf(groups: List<Pair<HomeGroup, List<Chat>>>, id: String): Int? = itemIndexOf(groups, id) { it.ref }

/** [itemIndexOf] for rows told apart by their [key]. */
internal fun <T> itemIndexOf(groups: List<Pair<HomeGroup, List<T>>>, id: String, key: (T) -> String): Int? {
    var index = 0
    for ((_, members) in groups) {
        index++
        val at = members.indexOfFirst { key(it) == id }
        if (at >= 0) return index + at
        index += members.size
    }
    return null
}

/** The row [step] from [from], stopping at the ends. From nothing, or a row that's gone: the first going down, the last going up. */
fun neighbour(order: List<String>, from: String?, step: Int): String? {
    val at = order.indexOf(from)
    return when {
        order.isEmpty() -> null
        at < 0 -> if (step > 0) order.first() else order.last()
        else -> order[(at + step).coerceIn(0, order.lastIndex)]
    }
}

/** Whether this key press is the search's key: Ctrl+F, or Cmd+F on a Mac. */
fun findKey(key: Key, ctrl: Boolean, alt: Boolean, meta: Boolean, mac: Boolean = System.getProperty("os.name").orEmpty().startsWith("Mac")): Boolean =
    key == Key.F && !alt && if (mac) meta && !ctrl else ctrl && !meta

/**
 * Whether a row found by the text inside its conversation shows what was found in place of its line. Not over a question,
 * a block, a dead job or work under way: they say more than a find does (the phone's card, HomeCards.kt, `TwoLines`).
 */
fun findShows(offer: CardOffer?, s: Chat, block: HoldUp?): Boolean =
    offer == null && block == null && !s.diedLine && (s.condition == ChatState.YourTurn || !s.occupied)

/** A row of the list's one line, and what it's about. */
data class RowLine(val text: String, val tone: Tone) {
    enum class Tone { Ask, Danger, Quiet }
}

/**
 * What a row says on its line. A row has no pills: its line can be cut, and the answers are in the pane beside it,
 * under the command itself ([CardOffer]).
 */
fun rowLine(offer: CardOffer?, s: Chat): RowLine = when {
    offer is CardOffer.Whole -> RowLine(AllowRule.oneLine(offer.text), RowLine.Tone.Ask)
    offer is CardOffer.Partial -> RowLine(offer.detail, RowLine.Tone.Ask)
    offer is CardOffer.InChat -> RowLine(inChatWords(offer), RowLine.Tone.Ask)
    s.diedLine -> RowLine(Ui.card_job_died.text(), RowLine.Tone.Danger)
    s.condition == ChatState.YourTurn -> RowLine(s.busyWith, RowLine.Tone.Ask)
    else -> RowLine(doingLine(s), RowLine.Tone.Quiet)
}

fun inChatWords(offer: CardOffer.InChat): String = if (offer.plan) Ui.desk_ask_plan.text() else Ui.desk_ask_question.text()

/** A row's quiet mark for plain background commands going on ("2 shells"): null at none, so nothing shows. */
fun shellMark(s: Chat): String? = s.plainShells.takeIf { it > 0 }?.let { DesktopStrings.quantityNamed("top_bar_shells", it).format(it) }

/** A row's mark for the pull requests that wait for review ("6 PRs", as Claude Code's list says it): null at none. */
fun reviewMark(s: Chat): String? = s.reviewPrs.takeIf { it > 0 }?.let { DesktopStrings.quantityNamed("review_prs", it).format(it) }

/** A row has a chip only for what its group's seam doesn't already say: paused, starting, an error, ended. */
fun rowHasChip(s: Chat, block: HoldUp?): Boolean = block != null || s.stage == ChatStage.Launching || s.stage == ChatStage.Broke || s.stage == ChatStage.Over

/** A line of History's list: a day's header, or a row. */
sealed interface HistoryLine {
    val key: String
    data class Day(override val key: String, val label: String) : HistoryLine
    /**
     * An ended session. In All servers, [hub] is its own server and [server] the name the row shows, and [entry]'s
     * `rowId` names the server too, so the row is chosen by it; with one server both are null and `rowId` is the
     * session's id.
     */
    class Row(val entry: PastEntry, val hit: TextHit?, val hub: Station? = null, val server: String? = null) : HistoryLine {
        override val key: String get() = entry.rowId
    }
}

/**
 * History as the list draws it, by the phone's rules (ui/home/PastTab.kt): everything /resume would offer, under the
 * days they ended on. [endedCount] is all of them, [lines] what the search and the project leave, [narrowed] the
 * project if it's still among [projects].
 */
class HistoryModel(val endedCount: Int, val projects: List<String>, val narrowed: String?, val lines: List<HistoryLine>) {
    /** The rows' keys in the list's order, which the arrow keys walk: a session's id, and in All servers its server's before it. */
    val order: List<String> = lines.mapNotNull { (it as? HistoryLine.Row)?.key }

    /** Where the row [key] is among the list's items. */
    fun indexOf(key: String): Int? = lines.indexOfFirst { it is HistoryLine.Row && it.key == key }.takeIf { it >= 0 }

    /** The row [key] names, or null. */
    fun row(key: String): HistoryLine.Row? = lines.firstNotNullOfOrNull { line -> (line as? HistoryLine.Row)?.takeIf { it.key == key } }
}

fun historyModel(sessions: List<Chat>, query: String, project: String?, hits: TextHits?, now: Long, zone: ZoneId = ZoneId.systemDefault()): HistoryModel {
    val ended = sessions.filter { it.inHistory }
    val projects = PastSearch.workspaces(ended)
    // A chosen project whose sessions have all aged out is ignored, so the list isn't left empty.
    val narrowed = project?.takeIf { it in projects }
    val rows = PastSearch.rows(ended, query, narrowed, hits).map { HistoryLine.Row(it, hits?.of(it.chat.ref)) }
    return HistoryModel(ended.size, projects, narrowed, byDay(rows, now, zone))
}

/** [historyModel] with "All servers": every server's ended sessions in one list, by the phone's rules ([AllHistory]). */
fun allHistoryModel(parts: List<ServerPart<Station>>, query: String, project: String?, now: Long, zone: ZoneId = ZoneId.systemDefault()): HistoryModel {
    val projects = AllHistory.projects(parts)
    val narrowed = project?.takeIf { it in projects }
    val rows = AllHistory.rows(parts, query, narrowed).map { item ->
        // The row's id names its server too, as ids repeat across servers; the list chooses and marks by it.
        HistoryLine.Row(PastEntry(item.key, item.session), item.hit, item.hub, item.name?.let { serverTag(it, item.live) })
    }
    return HistoryModel(AllHistory.endedCount(parts), projects, narrowed, byDay(rows, now, zone))
}

/** [rows], most recent first as they come, under a header for each day they ended on. */
private fun byDay(rows: List<HistoryLine.Row>, now: Long, zone: ZoneId): List<HistoryLine> = buildList {
    val today = PastSearch.dateOf(now, zone)
    var lastDay: java.time.LocalDate? = null
    for (row in rows) {
        val day = PastSearch.dateOf(row.entry.chat.touchedTime, zone)
        if (day != lastDay) {
            lastDay = day
            add(HistoryLine.Day("day:$day", PastSearch.dayCaption(day, today, Ui.past_today.text(), Ui.past_yesterday.text(), DesktopStrings.locale)))
        }
        add(row)
    }
}

/**
 * What a session's menu offers in this window: [MenuOffer], but no Rename in History: the server types /rename into the
 * session (daemon/src/http.ts), and writing in an ended one resumes it. A session in History starts nothing here.
 */
fun deskMenuOffer(s: Chat): MenuOffer = MenuOffer.of(s).let { if (s.inHistory) it.copy(rename = false) else it }

/** A permission mode's name where it's chosen ("Ask first"), and Codex's. */
fun paneModeTitle(mode: String): String = when (mode) {
    "acceptEdits" -> Ui.level_heading_take
    "plan" -> Ui.level_heading_plan
    "auto" -> Ui.level_heading_auto
    "bypassPermissions" -> Ui.level_heading_bypass
    EngineKind.READ_ONLY -> Ui.engine_level_look_only
    EngineKind.WORKSPACE_WRITE -> Ui.engine_level_can_amend
    else -> Ui.level_heading_standard
}.text()

/** What a mode does, in one line. No line for Bypass: it isn't offered here. */
fun paneModeLine(mode: String): String = when (mode) {
    "acceptEdits" -> Ui.level_take_blurb
    "plan" -> Ui.level_plan_blurb
    "auto" -> Ui.level_auto_blurb
    "bypassPermissions" -> Ui.level_bypass_blurb
    EngineKind.READ_ONLY -> Ui.engine_level_look_only_blurb
    EngineKind.WORKSPACE_WRITE -> Ui.engine_level_can_amend_blurb
    else -> Ui.level_standard_blurb
}.text()

/** Why the subscription can't take a session now, as the phone's sheet says it ("Your subscription rests until 2:00"). */
fun whyWords(a: Identity, server: String, now: Long): String = when (a.condition) {
    Identity.SIGNED_OUT -> Ui.reason_logged_out.format(server)
    Identity.PLAN_ABSENT -> Ui.reason_no_plan.text()
    Identity.PAUSED_NOW -> Ui.reason_on_freeze.text()
    Identity.CREDIT_OUT -> Ui.reason_funds.text()
    else -> {
        val l = a.capNow(now)
        val at = l?.refillTime
        when {
            at == null -> IdentityText.caption(DesktopStrings, l)
            l.bucket == "weekly_window" -> Ui.reason_sevenday.format(IdentityText.timeText(DesktopStrings, at, now))
            else -> Ui.reason_cap.format(IdentityText.timeText(DesktopStrings, at, now))
        }
    }
}

/** A line of the pane's facts. */
/** [board]: the line opens the session's agents board. */
data class Fact(val label: String, val value: String, val board: Boolean = false)

/**
 * What's known of a session without opening it, from what the list already has, in the phone's session sheet's words
 * and rules (SessionSheet's Where it runs, SessionInfoModel's times). Nothing is fetched, so nothing can fail here.
 */
fun factsOf(s: Chat, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<Fact> = buildList {
    s.workFolder?.let { add(Fact(Ui.session_sheet_folder.text(), it)) }
    add(Fact(Ui.llm.text(), LlmNames.short(s.llm)))
    add(Fact(Ui.level.text(), modeWord(s.permissionLevel)))
    val runs = when {
        s.tty != null -> Ui.session_sheet_runs_terminal
        s.startedIn == "this_app" -> Ui.session_sheet_runs_mac
        else -> Ui.session_sheet_runs_watched
    }
    val isolation = s.isolation
    // An isolated session runs in its own container: that, its network and its folders, in the sheet's words.
    if (isolation == null) add(Fact(Ui.session_sheet_runs_in.text(), runs.text()))
    else isolatedFacts(isolation, DesktopStrings).forEach { (label, value) -> add(Fact(label, value)) }
    add(Fact(Ui.session_sheet_agent.text(), if (s.codex) Ui.engine_worker_codex.text() else Ui.anthropic_agent.text()))
    if (s.busyWorkerCount > 0 && s.stage != ChatStage.Over) add(Fact(Ui.session_sheet_agents.text(), Ui.workers_live.format(s.busyWorkerCount), board = true))
    if (s.waitingCount > 0) add(Fact(Ui.upcoming_caption.text(), Ui.upcoming.format(s.waitingCount)))
    s.contextUsedPercent?.let { add(Fact(Ui.st_top_bar_context.text(), "${it.roundToInt()}%")) }
    val ended = s.stage == ChatStage.Over
    if (s.madeTime > 0L) {
        add(Fact(Ui.session_sheet_started.text(), clockWords(s.madeTime, now, zone)))
        val ran = ((if (ended) s.touchedTime else now) - s.madeTime).coerceAtLeast(0L)
        add(Fact((if (ended) Ui.session_sheet_ran_for else Ui.session_sheet_running_for).text(), cardDuration(ran)))
    }
    val inTurn = s.stage == ChatStage.Launching || s.stage == ChatStage.Busy || s.stage == ChatStage.YourTurn
    if (inTurn && s.turnStartedAt > 0L) add(Fact(Ui.session_sheet_this_turn.text(), cardDuration((now - s.turnStartedAt).coerceAtLeast(0L))))
    if (s.touchedTime > 0L) add(Fact(Ui.session_sheet_last_activity.text(), agoWords((now - s.touchedTime).coerceAtLeast(0L))))
}

/** A permission mode in plain words, as the phone's Home says it ("ask first", "accept edits"). */
fun modeWord(mode: String): String = when (mode) {
    "default" -> Ui.level_caption_standard.text()
    "acceptEdits" -> Ui.level_caption_take.text()
    "plan" -> Ui.level_caption_plan.text()
    "auto" -> Ui.level_caption_auto.text()
    "bypassPermissions" -> Ui.level_caption_bypass.text()
    "dontAsk" -> Ui.level_caption_dont_query.text()
    "read-only" -> Ui.engine_level_caption_look_only.text()
    "workspace-write" -> Ui.engine_level_caption_can_amend.text()
    else -> mode
}

/** A clock time on this computer: today's alone, this week's with its day, older with its date. */
fun clockWords(at: Long, now: Long, zone: ZoneId): String {
    val whenThen = Instant.ofEpochMilli(at).atZone(zone)
    val days = ChronoUnit.DAYS.between(whenThen.toLocalDate(), Instant.ofEpochMilli(now).atZone(zone).toLocalDate())
    val time = DesktopStrings.timePattern(false)
    val pattern = when (days) {
        0L -> time
        in -6L..6L -> "EEE $time"
        else -> "d MMM $time"
    }
    return DateTimeFormatter.ofPattern(pattern, DesktopStrings.locale).format(whenThen)
}

/** How long, in the phone's own words for it. */
fun cardDuration(ms: Long): String = durationWords(DesktopStrings, ms)

/** How long ago, as a phone's Completed card says it. */
fun agoWords(ms: Long): String {
    val minutes = ms / 60_000
    fun said(name: String, n: Long) = DesktopStrings.quantityNamed(name, n.toInt()).format(n)
    return when {
        minutes < 1 -> Ui.facts_since_now.text()
        minutes < 60 -> said("facts_since_minutes", minutes)
        minutes < 1440 -> said("facts_since_hours", minutes / 60)
        else -> said("facts_since_days", minutes / 1440)
    }
}

/**
 * What a card offers for what its session waits on. **Deny and Allow for every tool's ask**, whole or not, as the phone's
 * alerts, widget and Home cards do (the owner, 2026-11-18, "Alerts always offer Allow", CardAsk.kt; for this card, 2026-12-18).
 * What is cut or masked can be opened in the card itself ([AskDetail], "Show all"), masked as the phone masks it, so what
 * Allow answers is what can be read there. **Always and "Allow … for this session" only beside the whole command as it will
 * run** ([AllowRule]), as before: the phone's Home card has neither. A question or a plan is answered in the chat.
 */
sealed interface CardOffer {
    val id: String

    /**
     * The whole command, unmasked and uncut ([text]): Deny and Allow, Always where the ask [always] offers it, and "Allow …
     * for this session" where the server offers it for this tool ([forChat], the phone's `canForChat`).
     */
    data class Whole(
        override val id: String, val tool: String, val text: String, val terminal: TerminalAsk? = null, val always: AlwaysOffer? = null,
        val forChat: Boolean = false,
    ) : CardOffer

    /**
     * A tool whose command can't be shown whole on the card (too long, masked, characters it can't show, or not a command: an
     * edit, an MCP tool): Deny and Allow. [detail] is its one masked line, for the row; [full] is what the card shows and can
     * open ([AskDetail]). No Always, no "for this session".
     */
    data class Partial(
        override val id: String, val tool: String, val detail: String, val terminal: TerminalAsk? = null, val full: AskDetail = AskDetail(detail),
    ) : CardOffer

    /** A question or a plan: nothing to press here, and the chat under the card has it to answer (PermitBlock, as on the phone). */
    data class InChat(override val id: String, val plan: Boolean) : CardOffer

    companion object {
        /** [a], the approval [s] waits on, else the permission dialog in its terminal. */
        fun of(a: PermitRecord?, s: Chat): CardOffer? = when {
            a != null -> of(a)
            else -> TerminalAsk.of(s)?.let { of(it) }
        }

        fun of(a: PermitRecord): CardOffer = when (a.category) {
            "call" -> AllowRule.answerable(a)?.let { Whole(a.ref, a.function, it, always = AlwaysOffer.of(a), forChat = a.canForChat) }
                ?: Partial(a.ref, a.function, masked(AllowRule.detail(a).first), full = AskDetail.of(a))
            else -> InChat(a.ref, plan = a.category == "proposal")
        }

        /** Claude Code's own dialog in the terminal: the same rule, on what it shows. */
        fun of(t: TerminalAsk): CardOffer {
            val cmd = t.command?.trim()?.takeIf { it.isNotEmpty() }
            val tool = t.tool.orEmpty()
            val whole = cmd?.let { AllowRule.exactText(it) }
            val shown = cmd ?: t.lines.lastOrNull().orEmpty()
            return if (whole != null) Whole(t.menuId, tool, whole, t) else Partial(t.menuId, tool, masked(shown), t, AskDetail.ofCommand(shown))
        }

        private fun masked(text: String): String = AllowRule.oneLine(Secrets.shown(text.trim(), command = true)).take(AllowRule.DETAIL_MAX)
    }
}

/** What Always would leave: Claude Code's own rules, where it suggests them ([rules] empty: its own "don't ask again"). */
data class AlwaysOffer(val rules: List<String>, val scope: AlwaysScope) {
    companion object {
        fun of(a: PermitRecord): AlwaysOffer? = a.takeIf { it.canRemember }?.let { AlwaysDraft.of(it.alwaysRules, it.alwaysScope) }?.let { AlwaysOffer(it.rules, it.scope) }
    }
}

/** Always's confirm: the rule and where it goes, or what Always means with no rule, then the whole command. */
fun alwaysWords(offer: CardOffer.Whole, always: AlwaysOffer): String {
    val saying = if (always.rules.isEmpty()) Ui.forever_means.text() else {
        val rules = always.rules.joinToString(", ")
        when (always.scope) {
            AlwaysScope.Session -> Ui.desk_always_session.format(rules) + "\n\n" + Ui.always_scope_session_body.text()
            AlwaysScope.Project -> Ui.desk_always_project.format(rules) + "\n\n" + Ui.always_scope_project_body.text()
            AlwaysScope.Everywhere -> Ui.desk_always_everywhere.format(rules) + "\n\n" + Ui.always_scope_everywhere_body.text()
        }
    }
    return saying + "\n\n" + offer.text
}

/** Sends a card's Always, after its confirm. True once the server has it. */
suspend fun answerAlways(hub: Station, offer: CardOffer.Whole): Boolean {
    val always = offer.always ?: return false
    return hub.answerApproval(offer.id, if (always.rules.isEmpty()) Ruling.Remember else Ruling.AlwaysAs(always.scope, always.rules))
}

/** The button's words for [tool], the phone's own: "Allow page fetches for this session". */
fun forChatWords(tool: String): String = DesktopStrings.getString(Str.let_chat, DesktopStrings.getString(approvalSessionWord(tool)))

/** What the phone's row says once it's answered ([com.prudnikweb.hypernova.data.Settlement.GrantedForChat]): "This session now allows all page fetches". */
fun forChatDoneWords(tool: String): String = DesktopStrings.getString(Str.chat_permitted, DesktopStrings.getString(approvalSessionWord(tool)))

/** Sends a card's "Allow … for this session", where it's offered. True once the server has it. */
suspend fun answerForChat(hub: Station, offer: CardOffer.Whole): Boolean =
    offer.forChat && hub.answerApproval(offer.id, Ruling.ForChat)

/** Sends a card's Allow or Deny: an approval's through the approval route, a terminal dialog's as its Yes or No. True once the server has it. */
suspend fun answerCard(hub: Station, sessionId: String, offer: CardOffer, allow: Boolean, say: (String) -> Unit): Boolean {
    val terminal = when (offer) {
        is CardOffer.Whole -> offer.terminal
        is CardOffer.Partial -> offer.terminal
        is CardOffer.InChat -> return false
    }
    if (terminal != null) {
        val r = hub.pickInDialog(sessionId, offer.id, if (allow) terminal.allow else terminal.deny)
        r.exceptionOrNull()?.message?.let(say)
        return r.isSuccess
    }
    // A refusal is said by the hub's own toast (Core.toastSink).
    return hub.answerApproval(offer.id, if (allow) Ruling.Grant else Ruling.Refuse)
}
