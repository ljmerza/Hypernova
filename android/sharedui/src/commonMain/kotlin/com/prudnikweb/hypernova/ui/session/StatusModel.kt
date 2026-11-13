// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.data.AgentBoard
import com.prudnikweb.hypernova.data.AgentState
import com.prudnikweb.hypernova.data.ApprovalKind
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Secrets
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.Todo
import com.prudnikweb.hypernova.data.TodoStatus
import com.prudnikweb.hypernova.data.TurnNow
import com.prudnikweb.hypernova.data.WorkflowView

internal enum class BarTone { Working, NeedsYou, Error }

internal enum class SayKind {
    Starting, Sending, Thinking, Writing, Retrying, Working,
    Reading, ReadingMany, Searching, Editing, Creating, Running, Fetching, SearchingWeb, Agents, Planning, Tool,
    Workflow, MainAndAgents, MainWaiting, WaitingMonitors, Raw,
    WaitApprove, WaitAnswer, WaitPlan, WaitYou, WaitReply,
    Failed,
}

/** What the agent is doing, without the wording: [arg] the file, command, tool or workflow it's about; [n] a count. */
internal data class Say(val kind: SayKind, val arg: String = "", val n: Int = 0)

internal data class BarInput(
    val phase: Phase,
    val state: SessionState,
    val activity: String,
    val sending: Boolean = false,
    val agentsRunning: Int = 0,
    val pending: Item.Approval? = null,
    val todos: List<Todo> = emptyList(),
    val trailingReads: Int = 0,
    val workflow: WorkflowView? = null,
    val stoppable: Boolean = true,
    val agents: List<BarAgent> = emptyList(),
    val monitorsRunning: Int = 0,
    val reply: String? = null,
)

internal data class BarModel(
    val tone: BarTone,
    val say: Say,
    val done: Int,
    val total: Int,
    val canStop: Boolean,
    val workflow: String? = null,
    val agents: Int = 0,
    val main: Say = say,
) {
    val hasTodos: Boolean get() = total > 0 && workflow == null
    val hasWorkflow: Boolean get() = workflow != null
    val hasAgents: Boolean get() = agents > 0 && workflow == null
    val counted: Boolean get() = total > 0
    val progress: Float? get() = progress(done, total)
}

internal const val STATUS_PANEL_PERCENT = 65

internal fun statusPanelMaxPx(remaining: Int, headerPx: Int, columnTopPx: Int, foldedPx: Int, oneRowPx: Int): Int {
    val room = (remaining.toLong() + columnTopPx - headerPx).coerceAtLeast(0L)
    val clear = (remaining.toLong() - headerPx).coerceAtLeast(0L)
    val share = room * STATUS_PANEL_PERCENT / 100
    val cap = maxOf(share, minOf(foldedPx.toLong() + oneRowPx, clear))
    return when {
        cap >= foldedPx -> minOf(cap, remaining.toLong()).coerceAtLeast(0L).toInt()
        remaining >= foldedPx -> foldedPx
        else -> 0
    }
}

internal const val ERROR_SHOW_MS = 30_000L

internal fun errorFolded(expired: Boolean, kept: Boolean): Boolean = expired && !kept

internal fun progress(done: Int, total: Int): Float? =
    if (total <= 0) null else (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)

internal fun statusBar(i: BarInput): BarModel? {
    val run = i.workflow?.takeIf { it.state == AgentState.Running }
    val done = run?.finished ?: i.todos.count { it.status == TodoStatus.Done }
    val total = run?.agentCount ?: i.todos.size
    val n = if (run != null) 0 else maxOf(i.agentsRunning, i.agents.size)

    fun model(tone: BarTone, say: Say, canStop: Boolean, main: Say = say) =
        BarModel(tone, say, done, total, canStop, run?.name, n, main)

    fun working(m: Say, canStop: Boolean): BarModel = when {
        run != null -> model(BarTone.Working, Say(SayKind.Workflow, run.name), canStop, m)
        n > 0 -> model(
            BarTone.Working, Say(SayKind.MainAndAgents, n = n), canStop,
            if (m.kind == SayKind.Agents) Say(SayKind.MainWaiting) else m,
        )
        else -> model(BarTone.Working, m, canStop)
    }

    val needsYou = i.state == SessionState.NeedsYou || i.phase == Phase.NeedsYou
    return when {
        i.phase == Phase.Ended -> null
        i.phase == Phase.Error -> model(BarTone.Error, Say(SayKind.Failed), false)
        i.pending == null && !i.reply.isNullOrBlank() && needsYou ->
            model(BarTone.NeedsYou, Say(SayKind.WaitReply, i.reply.trim()), false)
        i.pending != null || needsYou ->
            if (run == null && n == 0 && done == total) null
            else model(BarTone.NeedsYou, waitWords(i.pending, i.activity), false)
        i.state == SessionState.Working || i.phase == Phase.Starting || i.sending ->
            working(workWords(i), i.stoppable)
        n > 0 || run != null -> working(Say(SayKind.MainWaiting), false)
        i.monitorsRunning > 0 -> model(BarTone.Working, Say(SayKind.WaitingMonitors, n = i.monitorsRunning), false)
        else -> null
    }
}

private const val WANTS_TO = "wants to "

private fun waitWords(pending: Item.Approval?, activity: String): Say {
    if (pending != null) return when (pending.kind) {
        ApprovalKind.Question -> Say(SayKind.WaitAnswer)
        ApprovalKind.Plan -> Say(SayKind.WaitPlan)
        ApprovalKind.Tool -> Say(SayKind.WaitApprove, approvalTarget(pending.tool, pending.detail))
    }
    if (activity.startsWith(WANTS_TO)) {
        val rest = activity.substring(WANTS_TO.length).trim()
        if (rest.isNotBlank()) return Say(SayKind.WaitApprove, rest)
    }
    return Say(SayKind.WaitYou)
}

private fun workWords(i: BarInput): Say {
    val line = i.activity.trim()
    return when {
        i.sending && i.phase != Phase.Working -> Say(SayKind.Sending)
        i.phase == Phase.Starting -> Say(SayKind.Starting)
        line.startsWith("$ ") -> Say(SayKind.Running, line.substring(2).trim())
        line.equals("Thinking", ignoreCase = true) -> Say(SayKind.Thinking)
        line.equals("Writing", ignoreCase = true) -> Say(SayKind.Writing)
        line.startsWith("Retrying", ignoreCase = true) -> Say(SayKind.Retrying, line)
        else -> toolWords(line, i.trailingReads, i.agentsRunning)
    }
}

/** The tool's name of a line: the text before its first colon when that is at index 1 to 40. */
private fun lineTool(line: String): String? {
    val c = line.indexOf(':')
    return if (c in 1..40) line.substring(0, c) else null
}

private fun toolWords(line: String, reads: Int, agents: Int): Say {
    val name = lineTool(line)
    if (name == null || name.contains(' ')) return Say(SayKind.Working)
    val rest = line.substring(name.length + 1).trim()
    return when (name) {
        "Read" -> if (reads >= 2) Say(SayKind.ReadingMany, n = reads) else Say(SayKind.Reading, baseName(rest))
        "Grep", "Glob", "LS", "ToolSearch" -> Say(SayKind.Searching, rest)
        "Edit", "MultiEdit", "NotebookEdit" -> Say(SayKind.Editing, baseName(rest))
        "Write" -> Say(SayKind.Creating, baseName(rest))
        "Bash", "BashOutput", "PowerShell" -> Say(SayKind.Running, rest)
        "WebFetch" -> Say(SayKind.Fetching, rest)
        "WebSearch" -> Say(SayKind.SearchingWeb, rest)
        "Task", "Agent", "Workflow" -> Say(SayKind.Agents, n = maxOf(agents, 1))
        "TodoWrite", "TaskCreate", "TaskUpdate" -> Say(SayKind.Planning)
        else -> Say(SayKind.Tool, toolName(name))
    }
}

private val SHELL_TOOLS = setOf("Bash", "BashOutput", "PowerShell")

internal fun approvalTarget(tool: String, detail: String): String {
    val line = detail.trim().lineSequence().firstOrNull().orEmpty()
    if (line.isBlank()) return line.ifBlank { tool }
    if (tool == "Bash") return line
    return "$tool ${baseName(line)}"
}

internal fun runningWorkflow(items: List<Item>): WorkflowView? =
    items.lastOrNull { it is Item.WorkflowCard && it.workflow.state == AgentState.Running }
        ?.let { (it as Item.WorkflowCard).workflow }

internal fun toolName(raw: String): String {
    val part = raw.substringAfterLast("__").replace('_', ' ')
    return if (part.isBlank()) raw else part
}

internal fun baseName(path: String): String {
    val cut = path.trim().substringBefore(" (")
    val last = cut.trimEnd('/').substringAfterLast('/')
    return if (last.isBlank()) cut else last
}

internal fun trailingReads(items: List<Item>): Int {
    var count = 0
    for (k in items.indices.reversed()) {
        when (val it = items[k]) {
            is Item.Thinking -> continue
            is Item.Tool -> if (it.verb == "Read") count++ else return count
            else -> return count
        }
    }
    return count
}

internal fun clockText(ms: Long): String {
    val s = ms.coerceAtLeast(0L) / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, sec)
    else String.format(java.util.Locale.ROOT, "%d:%02d", m, sec)
}

internal fun turnClockMs(turnStartedAt: Long, turn: TurnNow?, now: Long): Long? {
    if (turnStartedAt <= 0L) return null
    var t = now - turnStartedAt
    if (turn != null) {
        t -= turn.waitedMs
        turn.waitingSince?.let { t -= (now - it).coerceAtLeast(0L) }
    }
    return t.coerceAtLeast(0L)
}

internal fun barClockMs(turnStartedAt: Long, turn: TurnNow?, agents: List<BarAgent>, shownSince: Long, now: Long): Long {
    turnClockMs(turnStartedAt, turn, now)?.let { return it }
    val oldest = agents.minOfOrNull { it.startedAt }
    val since = oldest ?: shownSince
    return (now - since).coerceAtLeast(0L)
}

internal data class BarDetails(
    val doing: String?,
    val isCommand: Boolean,
    val turnMs: Long?,
    val tokens: Long?,
    val stepMs: Long?,
    val atOnce: Int,
) {
    val any: Boolean get() = doing != null || turnMs != null || tokens != null || stepMs != null || atOnce > 0
}

private const val DOING_MAX = 4_000

internal fun barDetails(activity: String, turnStartedAt: Long, turn: TurnNow?, now: Long): BarDetails {
    val line = activity.trim()
    val name = lineTool(line)
    val command = turn?.step?.command
        ?: (if (line.startsWith("$ ")) line.substring(2).trim() else null)
        ?: (if (name != null && name in SHELL_TOOLS) line.substring(name.length + 1).trim().takeIf { it.isNotEmpty() } else null)
    val doing = when {
        command != null -> "$ " + Secrets.maskCommand(command.take(DOING_MAX))
        name != null && !name.contains(' ') -> Secrets.mask(line.take(DOING_MAX))
        else -> null
    }
    val step = turn?.step
    return BarDetails(
        doing = doing,
        isCommand = command != null,
        turnMs = turnClockMs(turnStartedAt, turn, now),
        tokens = turn?.tokens,
        stepMs = step?.let { (now - it.startedAt).coerceAtLeast(0L) },
        atOnce = step?.running?.takeIf { it >= 2 } ?: 0,
    )
}

internal fun spinnerDuration(ms: Long): String {
    val t = ms.coerceAtLeast(0L)
    if (t < 60_000L) return "${t / 1000}s"
    val total = (t + 500) / 1000
    val s = total % 60
    val m = (total / 60) % 60
    val h = (total / 3600) % 24
    val d = total / 86_400
    return when {
        d > 0 -> "${d}d ${h}h ${m}m"
        total >= 3600 -> "${total / 3600}h ${m}m ${s}s"
        else -> "${total / 60}m ${s}s"
    }
}

internal data class BarAgent(
    val id: String,
    val title: String,
    val kind: String?,
    val doing: Say?,
    val startedAt: Long,
    val tokens: Long?,
    val asking: Boolean = false,
)

internal fun barAgents(board: AgentBoard, asking: Set<String> = emptySet()): List<BarAgent> =
    sheetAgents(board).loose.map { a ->
        val kind = a.type.takeUnless { it.isBlank() || it == "agent" }
        val title = if (a.label.isNotBlank()) a.label else kind ?: a.label
        BarAgent(
            id = a.id,
            title = title,
            kind = kind?.takeIf { it != title },
            doing = a.activity?.trim()?.takeIf { it.isNotEmpty() }?.let(::agentSay),
            startedAt = a.startedAt,
            tokens = a.tokens,
            asking = a.id in asking,
        )
    }

internal fun agentSay(activity: String): Say {
    val line = activity.trim()
    if (line.startsWith("$ ")) return Say(SayKind.Running, line.substring(2).trim())
    if (line.equals("Thinking", ignoreCase = true)) return Say(SayKind.Thinking)
    val s = toolWords(line, 0, 1)
    return when (s.kind) {
        SayKind.Working -> Say(SayKind.Raw, line)
        SayKind.Agents -> Say(SayKind.Raw, line.substringBefore(':'))
        else -> s
    }
}

internal fun askingAgents(items: List<Item>): Set<String> {
    val out = LinkedHashSet<String>()
    for (it in items) {
        if (it !is Item.AgentCard) continue
        if (it.agent.asking) out += it.agent.id
        for (n in it.nested) if (n.asking) out += n.id
    }
    return out
}

internal fun workflowTokens(w: WorkflowView): Long? {
    val all = w.phases.flatMap { it.agents } + w.loose
    val known = all.mapNotNull { it.tokens }
    val sum = if (known.isEmpty()) null else known.sum()
    return when {
        sum == null -> w.tokens
        w.tokens == null -> sum
        else -> maxOf(sum, w.tokens)
    }
}

internal fun ccDuration(ms: Long): String {
    val s = ms.coerceAtLeast(0L) / 1000
    return when {
        s < 60 -> "${s}s"
        s < 3600 -> String.format(java.util.Locale.ROOT, "%dm%02ds", s / 60, s % 60)
        s < 86_400 -> String.format(java.util.Locale.ROOT, "%dh%02dm", s / 3600, (s % 3600) / 60)
        else -> String.format(java.util.Locale.ROOT, "%dd%02dh", s / 86_400, (s % 86_400) / 3600)
    }
}

private val TOKEN_UNITS = charArrayOf('k', 'm', 'b', 't')

internal fun ccTokens(n: Long): String {
    if (n < 1000) return n.coerceAtLeast(0L).toString()
    var unit = 0
    var tenthDivisor = 100L // a tenth of the unit: 1000 / 10
    var tenths = (n + tenthDivisor / 2) / tenthDivisor
    while (tenths >= 10_000 && unit < TOKEN_UNITS.size - 1) {
        unit++
        tenthDivisor *= 1000
        tenths = (n + tenthDivisor / 2) / tenthDivisor
    }
    return "${tenths / 10}.${tenths % 10}${TOKEN_UNITS[unit]}"
}

internal enum class TokenScale { Units, Thousands, Millions }

internal data class SpokenTokens(val scale: TokenScale, val figure: String, val count: Int)

internal fun spokenTokens(n: Long): SpokenTokens {
    if (n < 1000) {
        val v = n.coerceAtLeast(0L).toInt()
        return SpokenTokens(TokenScale.Units, v.toString(), v)
    }
    val k = (n + 500) / 1000
    if (k < 1000) return SpokenTokens(TokenScale.Thousands, k.toString(), k.toInt())
    val tenths = (n + 50_000) / 100_000
    val whole = tenths / 10
    val figure = if (tenths % 10 == 0L) whole.toString() else "$whole.${tenths % 10}"
    return SpokenTokens(TokenScale.Millions, figure, whole.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
}
