package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.data.WorkerBoard
import com.prudnikweb.hypernova.data.WorkerState
import com.prudnikweb.hypernova.data.WorkerView
import com.prudnikweb.hypernova.data.PermitKind
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Secrets
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.Task
import com.prudnikweb.hypernova.data.TaskStatus
import com.prudnikweb.hypernova.data.TurnNow
import com.prudnikweb.hypernova.data.PipelineView
import com.prudnikweb.hypernova.data.spokenHours

// What the chat's working panel says: pure rules and data, no drawing. ChatTopLine.kt draws it.

/** The panel's tone: at work, needing the owner, stopped on an error. */
internal enum class WpTone { Working, NeedsYou, Error }

/** What a tap on the head line opens (the first that applies), or nothing. */
internal enum class WpOpen { Agents, Main, Question, Details, Todos, None }

/**
 * One agent at work, as the panel shows it: [title] its label (or its type when the label is blank), [kind] its type when
 * that says more than the title, [doing] its activity in the panel's words, [asks] whether it is waiting for the owner.
 */
internal data class WpAgent(
    val id: String,
    val title: String,
    val kind: String?,
    val doing: String?,
    val startedAt: Long,
    val tokens: Long?,
    val asks: Boolean,
)

/** Everything the rules read, gathered from the session, the chat's items, the to-do list and the hub's board. */
internal data class WpInput(
    val phase: ChatStage,
    val state: ChatState,
    val activity: String,
    val sending: Boolean,
    val agentsRunning: Int,
    val ask: Post.Permit?,
    val todos: List<Task>,
    val trailingReads: Int,
    val workflow: PipelineView?,
    val canStop: Boolean,
    val agents: List<WpAgent>,
    val askingIds: Set<String>,
    val monitorsRunning: Int,
    val monitorSince: Long?,
    val reply: String?,
    val turnStartedAt: Long,
    val turn: TurnNow?,
    val codex: Boolean,
    val verb: String? = null,
)

/**
 * What the panel says. [says] the head line's words; [said] the same as a screen reader hears them; [mainDoing] what the main
 * agent is doing (its row when opened); [mainBusy] whether that is work of its own; [stop] whether Stop shows; [question]
 * the question the turn ended on; [workflowOnly] whether the head line says only the workflow's name; [mainVerb] whether
 * [mainDoing] is the agent's own word (drawn whole, never held to a number of lines).
 */
internal data class WpStatus(
    val shown: Boolean,
    val tone: WpTone,
    val says: String,
    val said: String,
    val mainDoing: String,
    val mainBusy: Boolean,
    val stop: Boolean,
    val done: Int,
    val total: Int,
    val agentCount: Int,
    val question: String?,
    val workflowOnly: Boolean,
    val mainVerb: Boolean = false,
)

/** The time shown on the head line, and as it is heard. */
internal data class WpTime(val shown: String, val heard: String)

/** The turn's details: what it's doing ([command] when that's a shell command), the turn's time, tokens, the step's time, commands at once. */
internal data class WpDetails(
    val doing: String?,
    val command: Boolean,
    val turnMs: Long?,
    val tokens: Long?,
    val stepMs: Long?,
    val atOnce: Int?,
)

// ---------------------------------------------------------------------------------------------------------------------
// Gathering

/** The pending ask: the last approval in [items] still waiting. */
internal fun wpPendingAsk(items: List<Post>): Post.Permit? =
    items.lastOrNull { it is Post.Permit && it.settled == null } as Post.Permit?

/** How many Read tool rows end [items], not counting the agent's thinking between them. */
internal fun wpTrailingReads(items: List<Post>): Int {
    var n = 0
    for (i in items.indices.reversed()) {
        val item = items[i]
        if (item is Post.Musing) continue
        if (item is Post.Call && item.action == "Read") n++ else break
    }
    return n
}

/** The last workflow in [items] that is still running. */
internal fun wpRunningWorkflow(items: List<Post>): PipelineView? =
    items.lastOrNull { it is Post.PipelineCard && it.pipeline.condition == WorkerState.InFlight }?.let { (it as Post.PipelineCard).pipeline }

/** The ids of agents asking the owner: a card's agent when it or one of its nested agents asks, and each nested one that asks. */
internal fun wpAskingIds(items: List<Post>): Set<String> {
    val ids = LinkedHashSet<String>()
    for (item in items) {
        if (item !is Post.WorkerCard) continue
        val nestedAsking = item.under.filter { it.waitsOnYou }
        if (item.worker.waitsOnYou || nestedAsking.isNotEmpty()) ids += item.worker.ref
        nestedAsking.forEach { ids += it.ref }
    }
    return ids
}

/** Whether the session's turn can be stopped from here: it has a shared terminal, or the server's origin word says this app started it ("this_app"). */
internal fun wpCanStop(session: Chat): Boolean = session.tty != null || session.startedIn == "this_app"

/** The agents at work on [board] (those in no running workflow), oldest first, in the panel's words. */
internal fun wpAgentsAtWork(res: Strings, board: WorkerBoard, askingIds: Set<String>): List<WpAgent> =
    sheetAgents(board).loose.map { a ->
        val title = a.caption.ifBlank { a.variety }
        val kind = a.variety.takeIf { it.isNotBlank() && it != "agent" && it != title }
        val doing = a.busyWith?.trim()?.takeIf { it.isNotEmpty() }?.let { wpAgentDoing(res, it) }
        WpAgent(a.ref, title, kind, doing, a.launchTime, a.units, a.ref in askingIds)
    }

/** Gathers what the rules read. */
internal fun wpGather(res: Strings, session: Chat, items: List<Post>, sending: Boolean, todos: List<Task>, board: WorkerBoard): WpInput {
    val ask = wpPendingAsk(items)
    val asking = wpAskingIds(items)
    return WpInput(
        phase = session.stage,
        state = session.condition,
        activity = session.busyWith,
        sending = sending,
        agentsRunning = session.busyWorkerCount,
        ask = ask,
        todos = todos,
        trailingReads = wpTrailingReads(items),
        workflow = wpRunningWorkflow(items),
        canStop = wpCanStop(session),
        agents = wpAgentsAtWork(res, board, asking),
        askingIds = asking,
        monitorsRunning = session.monitorsRunning,
        monitorSince = board.shells.values.filter { it.monitor && it.running }.minOfOrNull { it.startedAt },
        reply = if (ask == null && session.dialog == null) session.questionText?.takeIf { it.isNotBlank() } else null,
        turnStartedAt = session.turnStartedAt,
        turn = session.turn,
        codex = session.codex,
        verb = wpVerbOf(session),
    )
}

/** The session's own working word ([Chat.verb]), trimmed, when something is left. */
internal fun wpVerbOf(session: Chat): String? = session.verb?.trim()?.takeIf { it.isNotEmpty() }

/** The agent count shown: none with a running workflow, else the larger of the session's count and the agents at work. */
internal fun wpAgentCount(input: WpInput): Int =
    if (input.workflow != null) 0 else maxOf(input.agentsRunning, input.agents.size)

// ---------------------------------------------------------------------------------------------------------------------
// Words

/** A path's base name: trimmed, cut before " (", its last part (trailing slashes ignored), or the cut path when that's blank. */
internal fun wpBaseName(path: String): String {
    val cut = path.trim().substringBefore(" (")
    val last = cut.trimEnd('/').substringAfterLast('/')
    return if (last.isBlank()) cut else last
}

/** A line's tool: the text before its first colon, when that's 1 to 40 characters with no space. */
private fun wpToolOf(line: String): String? {
    val colon = line.indexOf(':')
    if (colon < 1 || colon > 40) return null
    val tool = line.substring(0, colon)
    return if (tool.any { it.isWhitespace() }) null else tool
}

private val wpSearchTools = setOf("Grep", "Glob", "LS", "ToolSearch")
private val wpEditTools = setOf("Edit", "MultiEdit", "NotebookEdit")
private val wpShellTools = setOf("Bash", "BashOutput", "PowerShell")
private val wpAgentTools = setOf("Task", "Agent", "Workflow")
private val wpPlanTools = setOf("TodoWrite", "TaskCreate", "TaskUpdate")

/** What kind of words a line came to: plain, the agents-working words, or the no-tool working word. */
private enum class WpWordsKind { Plain, Agents, NoTool, Verb }

private class WpWords(val text: String, val kind: WpWordsKind)

/** The words for an activity [a] (trimmed), from "$ " on (not the sending and starting rules). */
private fun wpActivityWords(res: Strings, a: String, reads: Int, agents: Int): WpWords {
    if (a.startsWith("$ ")) return WpWords(res.getString(Str.progress_live, a.substring(2).trim()), WpWordsKind.Plain)
    if (a.equals("Thinking", ignoreCase = true)) return WpWords(res.getString(Str.progress_musing), WpWordsKind.Plain)
    if (a == "Writing") return WpWords(res.getString(Str.progress_composing), WpWordsKind.Plain)
    if (a.startsWith("Retrying", ignoreCase = true)) return WpWords(res.getString(Str.progress_reattempting, a), WpWordsKind.Plain)
    val tool = wpToolOf(a) ?: return WpWords(res.getString(Str.progress_active), WpWordsKind.NoTool)
    val rest = a.substring(tool.length + 1).trim()
    val text = when (tool) {
        "Read" -> if (reads >= 2) res.getString(Str.progress_looking_several, reads) else res.getString(Str.progress_looking, wpBaseName(rest))
        in wpSearchTools -> res.getString(Str.progress_finding, rest)
        in wpEditTools -> res.getString(Str.progress_amending, wpBaseName(rest))
        "Write" -> res.getString(Str.progress_making, wpBaseName(rest))
        in wpShellTools -> res.getString(Str.progress_live, rest)
        "WebFetch" -> res.getString(Str.progress_loading, rest)
        "WebSearch" -> res.getString(Str.progress_finding_web, rest)
        in wpAgentTools -> {
            val n = agents.coerceAtLeast(1)
            return WpWords(res.getQuantityString(Plural.progress_workers, n, n), WpWordsKind.Agents)
        }
        in wpPlanTools -> res.getString(Str.progress_drafting)
        else -> {
            val name = tool.substringAfterLast("__").replace('_', ' ')
            res.getString(Str.progress_action, if (name.isBlank()) tool else name)
        }
    }
    return WpWords(text, WpWordsKind.Plain)
}

private fun wpWorkingWordsOf(res: Strings, activity: String, phase: ChatStage, sending: Boolean, reads: Int, agents: Int,
                             verb: String? = null): WpWords {
    if (sending && phase != ChatStage.Busy) return WpWords(res.getString(Str.progress_delivering), WpWordsKind.Plain)
    if (phase == ChatStage.Launching) return WpWords(res.getString(Str.progress_booting), WpWordsKind.Plain)
    val a = activity.trim()
    val words = wpActivityWords(res, a, reads, agents)
    // CHANGE-4: the agent's own word stands in for "Thinking" and for the no-tool "Working", and only there.
    if (verb != null && (words.kind == WpWordsKind.NoTool || a.equals("Thinking", ignoreCase = true))) {
        return WpWords(verb + WP_ELLIPSIS, WpWordsKind.Verb)
    }
    return words
}

/** The one ellipsis after the agent's own word (U+2026). */
private const val WP_ELLIPSIS = "\u2026"

/** The working words: what the main agent is doing, from its [activity] (with the session's own word [verb], when it has one). */
internal fun wpWorkingWords(res: Strings, activity: String, phase: ChatStage, sending: Boolean, trailingReads: Int, agents: Int,
                            verb: String? = null): String =
    wpWorkingWordsOf(res, activity, phase, sending, trailingReads, agents, verb).text

/** An agent's activity in the panel's words: as the main agent's, but a line with no tool says itself and an agent tool its name. */
internal fun wpAgentDoing(res: Strings, activity: String): String {
    val a = activity.trim()
    val words = wpActivityWords(res, a, 0, 1)
    return when (words.kind) {
        WpWordsKind.NoTool -> a
        WpWordsKind.Agents -> a.substringBefore(':')
        WpWordsKind.Plain, WpWordsKind.Verb -> words.text
    }
}

/** The waiting words: what the owner is asked for. */
internal fun wpWaitingWords(res: Strings, ask: Post.Permit?, activity: String): String {
    if (ask != null) {
        return when (ask.category) {
            PermitKind.Inquiry -> res.getString(Str.progress_stay_verdict)
            PermitKind.Proposal -> res.getString(Str.progress_stay_plan)
            PermitKind.Call -> {
                val line = ask.subline.lineSequence().firstOrNull().orEmpty().trim()
                val target = when {
                    line.isEmpty() -> ask.function
                    ask.function == "Bash" -> line
                    else -> ask.function + " " + wpBaseName(line)
                }
                res.getString(Str.progress_stay_grant, target)
            }
        }
    }
    val a = activity.trim()
    if (a.startsWith("wants to ")) {
        val rest = a.removePrefix("wants to ").trim()
        if (rest.isNotEmpty()) return res.getString(Str.progress_stay_grant, rest)
    }
    return res.getString(Str.progress_stay_you)
}

// ---------------------------------------------------------------------------------------------------------------------
// The table

/** What the panel says for [input]: shown or not, its tone, its words. */
internal fun wpStatusOf(res: Strings, input: WpInput): WpStatus {
    val wf = input.workflow
    val count = wpAgentCount(input)
    val done = wf?.finished ?: input.todos.count { it.standing == TaskStatus.Finished }
    val total = wf?.workerCount ?: input.todos.size
    val needsOwner = input.state == ChatState.YourTurn || input.phase == ChatStage.YourTurn
    val working = input.state == ChatState.Busy || input.phase == ChatStage.Launching || input.sending

    fun make(shown: Boolean, tone: WpTone, says: String, said: String = says, mainDoing: String = says, mainBusy: Boolean = false,
             stop: Boolean = false, question: String? = null, workflowOnly: Boolean = false, mainVerb: Boolean = false) =
        WpStatus(shown, tone, says, said, mainDoing, mainBusy, stop, done, total, count, question, workflowOnly, mainVerb)

    /** The working rows: the workflow's name, or main + N agents, or the working words themselves. */
    fun working(words: WpWords, stop: Boolean): WpStatus {
        val agentsWords = words.kind == WpWordsKind.Agents
        val main = if (agentsWords && (wf != null || count > 0)) res.getString(Str.status_main_waiting) else words.text
        val busy = !(agentsWords && (wf != null || count > 0))
        val verb = words.kind == WpWordsKind.Verb
        return when {
            wf != null -> make(true, WpTone.Working, res.getString(Str.status_workflow, wf.name), mainDoing = main, mainBusy = busy,
                stop = stop, workflowOnly = true, mainVerb = verb)
            count > 0 -> make(true, WpTone.Working, res.getQuantityString(Plural.status_main_agents, count, count),
                said = res.getQuantityString(Plural.status_main_agents_said, count, count), mainDoing = main, mainBusy = busy, stop = stop,
                mainVerb = verb)
            else -> make(true, WpTone.Working, words.text, mainBusy = true, stop = stop, mainVerb = verb)
        }
    }

    return when {
        input.phase == ChatStage.Over -> make(false, WpTone.Working, "")
        input.phase == ChatStage.Broke -> make(true, WpTone.Error, res.getString(Str.progress_broke))
        input.ask == null && input.reply != null && needsOwner -> {
            val q = input.reply.trim()
            make(true, WpTone.NeedsYou, res.getString(Str.status_wait_reply), said = res.getString(Str.status_wait_reply_said, q), question = q)
        }
        input.ask != null || needsOwner -> {
            val shown = !(wf == null && count == 0 && done == total)
            make(shown, WpTone.NeedsYou, wpWaitingWords(res, input.ask, input.activity))
        }
        working -> working(wpWorkingWordsOf(res, input.activity, input.phase, input.sending, input.trailingReads, count, input.verb), input.canStop)
        count > 0 || wf != null -> working(WpWords(res.getString(Str.status_main_waiting), WpWordsKind.Agents), false)
        input.monitorsRunning > 0 -> make(true, WpTone.Working,
            res.getQuantityString(Plural.status_waiting_monitors, input.monitorsRunning, input.monitorsRunning))
        else -> make(false, WpTone.Working, "")
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Figures

private fun wpTwo(n: Long): String = if (n < 10) "0$n" else n.toString()

/** A terse duration: 12s, 4m05s, 2h05m, 3d04h. */
internal fun wpTerseDuration(ms: Long): String {
    val s = ms.coerceAtLeast(0L) / 1000
    return when {
        s < 60 -> "${s}s"
        s < 3_600 -> "${s / 60}m${wpTwo(s % 60)}s"
        s < 86_400 -> "${s / 3_600}h${wpTwo(s % 3_600 / 60)}m"
        else -> "${s / 86_400}d${wpTwo(s % 86_400 / 3_600)}h"
    }
}

private val wpTokenUnits = listOf("k" to 1_000L, "m" to 1_000_000L, "b" to 1_000_000_000L, "t" to 1_000_000_000_000L)

/** Tokens terse: as they are under 1,000, else in tenths of k, m, b or t (half up), moving up while 10,000 tenths or more. */
internal fun wpTerseTokens(n: Long): String {
    if (n < 1_000) return n.toString()
    var u = 0
    var tenths = 0L
    while (true) {
        val step = wpTokenUnits[u].second / 10
        tenths = (n + step / 2) / step
        if (tenths < 10_000 || u == wpTokenUnits.lastIndex) break
        u++
    }
    return "${tenths / 10}.${tenths % 10}${wpTokenUnits[u].first}"
}

/** A spinner's duration: 12s, 4m 5s, 2h 5m 3s, 3d 4h 5m (rounded to the second). */
internal fun wpSpinner(ms: Long): String {
    val s = (ms.coerceAtLeast(0L) + 500) / 1000
    return when {
        s < 60 -> "${s}s"
        s < 3_600 -> "${s / 60}m ${s % 60}s"
        s < 86_400 -> "${s / 3_600}h ${s % 3_600 / 60}m ${s % 60}s"
        else -> "${s / 86_400}d ${s % 86_400 / 3_600}h ${s % 3_600 / 60}m"
    }
}

/** The turn's clock: m:ss, or h:mm:ss from an hour. */
internal fun wpClock(ms: Long): String {
    val s = ms.coerceAtLeast(0L) / 1000
    return if (s < 3_600) "${s / 60}:${wpTwo(s % 60)}" else "${s / 3_600}:${wpTwo(s % 3_600 / 60)}:${wpTwo(s % 60)}"
}

/** A duration spoken. */
internal fun wpSpokenDuration(res: Strings, ms: Long): String {
    val clamped = ms.coerceAtLeast(0L)
    if (clamped < 60_000) {
        val s = (clamped / 1000).toInt()
        return res.getQuantityString(Plural.status_seconds_said, s, s)
    }
    return spokenHours(res, clamped)
}

/** Tokens spoken. */
internal fun wpSpokenTokens(res: Strings, n: Long): String = when {
    n < 1_000 -> n.toInt().let { res.getQuantityString(Plural.status_tokens_said_units, it, it) }
    n < 1_000_000 -> res.getString(Str.status_tokens_said_thousands, ((n + 500) / 1_000).toString())
    else -> {
        val tenths = (n + 50_000) / 100_000
        val words = if (tenths % 10 == 0L) (tenths / 10).toString() else "${tenths / 10}.${tenths % 10}"
        res.getString(Str.status_tokens_said_millions, words)
    }
}

/** A workflow's agents: those in its phases, then its loose ones. */
internal fun wpWorkflowAgents(wf: PipelineView): List<WorkerView> = wf.stages.flatMap { it.workers } + wf.unstaged

/** A workflow's tokens: its agents' known tokens summed, or its own count when larger, or whichever is known. */
internal fun wpWorkflowTokens(wf: PipelineView): Long? {
    val known = wpWorkflowAgents(wf).mapNotNull { it.units }
    val sum = if (known.isEmpty()) null else known.sum()
    return when {
        sum != null && wf.units != null -> maxOf(sum, wf.units)
        else -> sum ?: wf.units
    }
}

/** Progress, within 0 and 1, when there is a total. */
internal fun wpProgress(done: Int, total: Int): Float? =
    if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null

// ---------------------------------------------------------------------------------------------------------------------
// Time

/**
 * The turn's clock in ms: from the turn's start less its waits; else since the oldest agent at work started; else since the
 * earliest running Monitor started; else since the panel appeared ([appearedAt], null until it's on screen). Never negative.
 */
internal fun wpTurnMs(input: WpInput, now: Long, appearedAt: Long?): Long {
    val since = when {
        input.turnStartedAt > 0 -> {
            val turn = input.turn
            val waiting = turn?.waitingSince?.let { (now - it).coerceAtLeast(0L) } ?: 0L
            return (now - input.turnStartedAt - (turn?.waitedMs ?: 0L) - waiting).coerceAtLeast(0L)
        }
        input.agents.isNotEmpty() -> input.agents.minOf { it.startedAt }
        input.monitorSince != null -> input.monitorSince
        else -> appearedAt ?: now
    }
    return (now - since).coerceAtLeast(0L)
}

/** The time on the head line: a running workflow's run time (and tokens), else the turn's clock. */
internal fun wpTimeShown(res: Strings, input: WpInput, now: Long, appearedAt: Long?): WpTime {
    val wf = input.workflow
    if (wf != null) {
        val ms = (now - wf.launchTime).coerceAtLeast(0L)
        val tokens = wpWorkflowTokens(wf)
        val shown = wpTerseDuration(ms) + (tokens?.let { " · " + res.getString(Str.status_tokens_short, wpTerseTokens(it)) } ?: "")
        val heard = res.getString(Str.status_run_said, wpSpokenDuration(res, ms)) + (tokens?.let { ", " + wpSpokenTokens(res, it) } ?: "")
        return WpTime(shown, heard)
    }
    val clock = wpClock(wpTurnMs(input, now, appearedAt))
    return WpTime(clock, clock)
}

// ---------------------------------------------------------------------------------------------------------------------
// Details

private const val WP_DOING_MAX = 4_000

/** The turn's details, each only when known; null when none is. */
internal fun wpDetails(input: WpInput, now: Long): WpDetails? {
    val a = input.activity.trim()
    val step = input.turn?.step
    val tool = wpToolOf(a)
    var command = true
    val doing = when {
        step?.command != null -> "$ " + Secrets.maskCommand(step.command.take(WP_DOING_MAX))
        a.startsWith("$ ") -> "$ " + Secrets.maskCommand(a.substring(2).trim().take(WP_DOING_MAX))
        tool != null && tool in wpShellTools -> "$ " + Secrets.maskCommand(a.substring(tool.length + 1).trim().take(WP_DOING_MAX))
        tool != null -> { command = false; Secrets.mask(a.take(WP_DOING_MAX)) }
        else -> { command = false; null }
    }
    val turnMs = if (input.turnStartedAt > 0) wpTurnMs(input, now, null) else null
    val tokens = input.turn?.tokens
    val stepMs = step?.let { (now - it.startedAt).coerceAtLeast(0L) }
    val atOnce = step?.running?.takeIf { it >= 2 }
    if (doing == null && turnMs == null && tokens == null && stepMs == null && atOnce == null) return null
    return WpDetails(doing, command, turnMs, tokens, stepMs, atOnce)
}

// ---------------------------------------------------------------------------------------------------------------------
// Opening, and the sentence

/** What a tap opens: the workflow's agents, the main agent and its agents, the question, the details, or the to-do list. */
internal fun wpOpenKind(input: WpInput, status: WpStatus, details: WpDetails?): WpOpen {
    val wf = input.workflow
    return when {
        wf != null && wpWorkflowAgents(wf).isNotEmpty() -> WpOpen.Agents
        wf == null && status.agentCount > 0 -> WpOpen.Main
        status.question != null -> WpOpen.Question
        status.tone == WpTone.Working && details != null && input.todos.isEmpty() -> WpOpen.Details
        input.todos.isNotEmpty() -> WpOpen.Todos
        else -> WpOpen.None
    }
}

/** The head line's click label for [kind], open or folded. */
internal fun wpClickLabel(res: Strings, kind: WpOpen, open: Boolean): String? = when (kind) {
    WpOpen.Agents -> res.getString(if (open) Str.status_fold_agents else Str.status_expand_agents)
    WpOpen.Main -> res.getString(if (open) Str.status_fold_main else Str.status_expand_main)
    WpOpen.Question -> res.getString(if (open) Str.status_fold_question else Str.status_expand_question)
    WpOpen.Details -> res.getString(if (open) Str.status_fold_details else Str.status_expand_details)
    WpOpen.Todos -> res.getString(if (open) Str.progress_tuck else Str.progress_grow)
    WpOpen.None -> null
}

/** Whether the head line's tally is the to-do list's (with the word To-do): a to-do list and no workflow. */
internal fun wpTodoTally(input: WpInput): Boolean = input.workflow == null && input.todos.isNotEmpty()

/** The sentence a screen reader hears for the head line; [away] stands for what it says while the link is down. */
internal fun wpSentence(res: Strings, input: WpInput, status: WpStatus, timeHeard: String, away: String?): String {
    val said = away ?: status.said
    val wf = input.workflow
    return when {
        wf != null && status.workflowOnly && away == null ->
            res.getString(Str.status_desc_workflow_only, wf.name, status.done, status.total, timeHeard)
        wf != null -> res.getString(Str.status_desc_workflow, said, wf.name, status.done, status.total, timeHeard)
        wpTodoTally(input) -> res.getString(Str.progress_blurb_tasks, said, status.done, status.total, timeHeard)
        else -> res.getString(Str.progress_blurb_bare, said, timeHeard)
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Room

/**
 * The most the panel may take, in px, of [room] (the offered height): 65% of room + [columnTop] − [header] (at least 0), or
 * at least the folded panel and one row when there's room for it; [folded] when only that fits; 0 when not even that.
 */
internal fun wpRoomCap(room: Int, header: Int, columnTop: Int, folded: Int, row: Int): Int {
    val share = (0.65f * (room + columnTop - header)).toInt().coerceAtLeast(0)
    val cap = maxOf(share, minOf(folded + row, (room - header).coerceAtLeast(0)))
    return when {
        cap >= folded -> minOf(cap, room)
        room >= folded -> folded
        else -> 0
    }
}
