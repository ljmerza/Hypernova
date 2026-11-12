// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data


/** How an approval ended, as the server reported it. */
data class Resolved(val decision: String, val by: String?)

object Items {

    // ---------------------------------------------------------------- ports

    private val LOCAL_WORDS = listOf("localhost", "127.0.0.1", "0.0.0.0", "[::1]")
    private val OWN_PORTS = setOf(47321, 47322, 47323)
    private const val MAX_PORTS = 3

    fun ports(text: String?): List<Int> {
        if (text.isNullOrEmpty()) return emptyList()
        if (LOCAL_WORDS.none { text.contains(it) }) return emptyList()
        val found = ArrayList<Int>(MAX_PORTS)
        var i = 0
        val n = text.length
        while (i < n && found.size < MAX_PORTS) {
            for (word in LOCAL_WORDS) {
                if (!text.startsWith(word, i)) continue
                val colon = i + word.length
                if (colon < n && text[colon] == ':') {
                    var end = colon + 1
                    while (end < n && text[end] in '0'..'9') end++
                    val count = end - (colon + 1)
                    if (count >= 2) {
                        val digits = text.substring(colon + 1, colon + 1 + minOf(count, 5))
                        val port = digits.toInt()
                        if (port in 1..65535 && port !in OWN_PORTS && port !in found) found.add(port)
                    }
                }
                break
            }
            i += 1
        }
        return found
    }

    // ---------------------------------------------------------------- paths and names

    fun shortPath(path: String, cwd: String?): String {
        if (cwd != null && cwd.length > 1) {
            val base = cwd.trimEnd('/')
            if (base.isNotEmpty() && path.length > base.length && path.startsWith(base) && path[base.length] == '/') {
                return path.substring(base.length + 1)
            }
        }
        val home = "/Users/"
        if (path.startsWith(home)) {
            val slash = path.indexOf('/', home.length)
            if (slash > home.length) return "~/" + path.substring(slash + 1)
        }
        return path
    }

    fun mcpServer(name: String): String? {
        val prefix = "mcp__"
        if (!name.startsWith(prefix)) return null
        val rest = name.substring(prefix.length)
        val end = rest.indexOf("__")
        if (end < 0) return null
        val server = rest.substring(0, end)
        return if (server.isBlank()) null else server
    }

    private fun verbOf(name: String): String = name.substringAfterLast("__")

    // ---------------------------------------------------------------- diffs for approvals

    private const val CONTEXT = 2

    fun change(tool: String, input: Map<String, String>, edits: List<Pair<String, String>>): List<DiffLine>? {
        val result: List<DiffLine> = when (tool) {
            "Edit" -> {
                val new = input["new_string"] ?: return null
                replaced(input["old_string"] ?: "", new)
            }
            "MultiEdit" -> {
                if (edits.isEmpty()) return null
                val out = ArrayList<DiffLine>()
                edits.forEachIndexed { i, (old, new) ->
                    if (i > 0) out.add(DiffLine('~', ""))
                    out.addAll(replaced(old, new))
                }
                out
            }
            "Write" -> allNew(input["content"] ?: return null)
            "NotebookEdit" -> allNew(input["new_source"] ?: return null)
            else -> return null
        }
        return result.ifEmpty { null }
    }

    private fun allNew(text: String): List<DiffLine> = text.trimEnd('\n').lines().map { DiffLine('+', it) }

    fun replaced(old: String, new: String): List<DiffLine> {
        val a = if (old.isEmpty()) emptyList() else old.lines()
        val b = if (new.isEmpty()) emptyList() else new.lines()
        val most = minOf(a.size, b.size)
        var head = 0
        while (head < most && a[head] == b[head]) head++
        var tail = 0
        while (tail < most - head && a[a.size - 1 - tail] == b[b.size - 1 - tail]) tail++
        val out = ArrayList<DiffLine>()
        for (i in maxOf(0, head - CONTEXT) until head) out.add(DiffLine(' ', a[i]))
        for (i in head until a.size - tail) out.add(DiffLine('-', a[i]))
        for (i in head until b.size - tail) out.add(DiffLine('+', b[i]))
        val tailStart = a.size - tail
        for (i in tailStart until minOf(a.size, tailStart + CONTEXT)) out.add(DiffLine(' ', a[i]))
        return out
    }

    // ---------------------------------------------------------------- cache

    /** Reuses rows between calls for one session. */
    class Cache() {
        internal class Entry(val event: WEvent, val row: Item?)

        internal val entries = HashMap<String, Entry>()
        internal var cwd: String? = null
        internal var active: Boolean = true
    }

    // ---------------------------------------------------------------- build

    private const val TERMINAL_MAX_LINES = 400
    private const val DIFF_MAX_LINES = 120
    private const val THINK_MIN_MS = 1_000L
    private const val THINK_MAX_MS = 1_800_000L
    private const val CLOSE_AFTER_MS = 4_000L
    private const val ORPHAN_WAIT_MS = 10_000L
    private const val CACHE_SLACK = 64

    fun build(
        events: List<WEvent>,
        approvals: Map<String, WApproval>,
        resolved: Map<String, Resolved>,
        answered: Map<String, Resolution>,
        sessionId: String,
        cwd: String?,
        now: Long,
        settled: Boolean = false,
        cache: Cache? = null,
        active: Boolean = true,
        board: AgentBoard = AgentBoard.Empty,
        orphans: Boolean = true,
    ): List<Item> {
        if (cache != null && (cache.cwd != cwd || cache.active != active)) {
            cache.entries.clear()
            cache.cwd = cwd
            cache.active = active
        }

        // Approvals of this session still waiting for an answer.
        val waiting = approvals.values.filter {
            it.sessionId == sessionId && it.id !in resolved && it.id !in answered
        }
        val boardEmpty = board.isEmpty()
        val asking: Set<String> =
            if (boardEmpty) emptySet() else waiting.mapNotNullTo(HashSet()) { it.agentId }

        // 5.8: command output folded under its user row.
        val userIds = HashSet<String>()
        for (e in events) if (e is WEvent.User) userIds.add(e.id)
        val outputs = HashMap<String, MutableList<CommandOutput>>()
        for (e in events) {
            if (e is WEvent.Notice && e.command != null && e.command in userIds) {
                outputs.getOrPut(e.command) { ArrayList() }.add(CommandOutput(e.id, e.text, tone(e.tone)))
            }
        }

        // 5.7: the last running tool event matching each waiting main-agent approval is hidden.
        val hidden = hiddenTools(events, waiting)

        val namedApprovals = HashSet<String>()
        for (e in events) if (e is WEvent.Approval) namedApprovals.add(e.approvalId)

        val rows = ArrayList<Item>(events.size + 4)
        val stillWaiting = ArrayList<Item>()
        val placedAgents = HashSet<String>()
        val placedWorkflows = HashSet<String>()

        for ((index, e) in events.withIndex()) {
            when (e) {
                is WEvent.Approval -> {
                    val a = approvals[e.approvalId]
                    val r = resolved[e.approvalId]
                    val mine = answered[e.approvalId]
                    val unknown = e.resolution == null && a == null && r == null && mine == null
                    val closed = unknown && settled && now - e.ts > CLOSE_AFTER_MS
                    val row = approvalRow(e.id, e.approvalId, if (closed) "closed" else e.resolution, e.summary, a, r, mine)
                    if (row.resolved == null) stillWaiting.add(row) else rows.add(row)
                }
                is WEvent.Notice -> {
                    if (e.command != null && e.command in userIds) continue
                    cachedRow(cache, e, cwd, active, now)?.let { rows.add(it) }
                }
                is WEvent.Tool -> {
                    if (index in hidden) continue
                    if (!boardEmpty) {
                        val card = card(e, board, asking, placedAgents, placedWorkflows)
                        if (card != null) {
                            rows.add(card); continue
                        }
                    }
                    cachedRow(cache, e, cwd, active, now)?.let { rows.add(it) }
                }
                is WEvent.Thinking -> {
                    val base = cachedRow(cache, e, cwd, active, now) as Item.Thinking
                    val ongoing = active && index == events.lastIndex
                    val prev = if (index > 0) events[index - 1] else null
                    val took = if (prev is WEvent.User) (e.ts - prev.ts).takeIf { it in THINK_MIN_MS..THINK_MAX_MS } else null
                    rows.add(if (base.ongoing == ongoing && base.tookMs == took) base else base.copy(ongoing = ongoing, tookMs = took))
                }
                is WEvent.User -> {
                    val base = cachedRow(cache, e, cwd, active, now) as Item.User
                    val out = outputs[e.id]
                    rows.add(if (out == null) base else base.copy(output = out))
                }
                else -> cachedRow(cache, e, cwd, active, now)?.let { rows.add(it) }
            }
        }

        // Group 2: running agents and workflows whose call isn't among the events.
        if (orphans && !boardEmpty) {
            board.agents.values
                .filter {
                    it.running && it.id !in placedAgents && it.parentAgentId == null && it.workflowId == null &&
                        !(it.toolUseId == null && now - it.startedAt < ORPHAN_WAIT_MS)
                }
                .sortedBy { it.startedAt }
                .forEach { rows.add(Item.AgentCard("agent:${it.id}", it.view(it.id in asking), board.nested(it.id, asking))) }
            board.workflows.values
                .filter { it.running && it.id !in placedWorkflows }
                .sortedBy { it.startedAt }
                .forEach { rows.add(Item.WorkflowCard("workflow:${it.id}", board.workflowView(it, asking))) }
        }

        // Group 3: approvals with an event, still waiting.
        rows.addAll(stillWaiting)

        // Group 4: waiting approvals of this session with no event yet.
        for (a in approvals.values) {
            if (a.sessionId != sessionId || a.id in namedApprovals) continue
            rows.add(approvalRow("approval-${a.id}", a.id, null, a.summary, a, resolved[a.id], answered[a.id]))
        }

        if (cache != null && cache.entries.size > events.size + CACHE_SLACK) {
            val ids = HashSet<String>(events.size * 2)
            for (e in events) ids.add(e.id)
            cache.entries.keys.retainAll(ids)
        }
        return rows
    }

    private fun hiddenTools(events: List<WEvent>, waiting: List<WApproval>): Set<Int> {
        val mainAgent = waiting.filter { it.agentId == null }
        if (mainAgent.isEmpty()) return emptySet()
        val names = mainAgent.mapTo(HashSet()) { it.toolName }
        val running = HashMap<String, MutableList<Int>>()
        for ((i, e) in events.withIndex()) {
            if (e is WEvent.Tool && e.status == "running" && e.name in names) running.getOrPut(e.name) { ArrayList() }.add(i)
        }
        val hidden = HashSet<Int>()
        for (a in mainAgent) {
            val candidates = running[a.toolName] ?: continue
            val wanted = a.input["command"]
            for (k in candidates.indices.reversed()) {
                val i = candidates[k]
                val have = (events[i] as WEvent.Tool).input["command"]
                if (wanted == null || have == null || wanted == have) {
                    hidden.add(i); break
                }
            }
        }
        return hidden
    }

    private fun card(
        e: WEvent.Tool,
        board: AgentBoard,
        asking: Set<String>,
        placedAgents: MutableSet<String>,
        placedWorkflows: MutableSet<String>,
    ): Item? {
        val call = e.toolUseId ?: e.id
        when (e.name) {
            "Agent", "Task" -> {
                val agent = board.byCall[call] ?: return null
                placedAgents.add(agent.id)
                return Item.AgentCard(e.id, agent.view(agent.id in asking), board.nested(agent.id, asking))
            }
            "Workflow" -> {
                val wf = board.workflowByCall[call] ?: return null
                placedWorkflows.add(wf.id)
                return Item.WorkflowCard(e.id, board.workflowView(wf, asking))
            }
        }
        return null
    }

    /** The row of 5.1 to 5.4 for an event, reused from the cache when it's the same event object. */
    private fun cachedRow(cache: Cache?, e: WEvent, cwd: String?, active: Boolean, now: Long): Item? {
        if (cache == null) return row(e, cwd, active, now)
        val hit = cache.entries[e.id]
        if (hit != null && hit.event === e) return hit.row
        val row = row(e, cwd, active, now)
        // A running command without a duration shows a clock that moves with `now`: never kept.
        val clock = e is WEvent.Tool && e.name == "Bash" && e.status == "running" && active && e.durationMs == null
        if (clock) cache.entries.remove(e.id) else cache.entries[e.id] = Cache.Entry(e, row)
        return row
    }

    private fun row(e: WEvent, cwd: String?, active: Boolean, now: Long): Item? = when (e) {
        is WEvent.User -> Item.User(e.id, e.text, files = e.files, command = e.command)
        is WEvent.Assistant ->
            if (e.text.isBlank() && !e.streaming) null else Item.Assistant(e.id, e.text, e.streaming, ports(e.text))
        is WEvent.Thinking -> Item.Thinking(e.id, e.chars)
        is WEvent.Result -> Item.Result(e.id, e.ok, e.durationMs, e.costUsd, e.turns, e.error)
        is WEvent.Notice -> Item.Notice(e.id, e.text, tone(e.tone), e.command, e.blocker)
        is WEvent.Unknown -> if (e.text.isNullOrBlank()) null else Item.Notice(e.id, e.text, Tone.Info)
        is WEvent.Tool -> toolRow(e, cwd, active, now)
        is WEvent.Approval -> null
    }

    private fun tone(tone: String): Tone = when (tone) {
        "warn" -> Tone.Warn
        "error" -> Tone.Error
        else -> Tone.Info
    }

    private fun toolRow(e: WEvent.Tool, cwd: String?, active: Boolean, now: Long): Item {
        val isRunning = e.status == "running"
        if (e.name == "Bash") return terminal(e, isRunning && active, isRunning && !active, now)
        val verb = verbOf(e.name)
        if (e.diff != null && e.status != "error") return diffRow(e, cwd, verb)

        val server = mcpServer(e.name)
        val summary = e.summary
        val target = when {
            e.path != null -> shortPath(e.path, cwd)
            server != null -> {
                val s = summary?.trim() ?: ""
                if (s == server || s == e.name.removePrefix("mcp__").replace("__", " · ")) "" else s
            }
            !summary.isNullOrBlank() -> summary.removePrefix("${e.name}: ").removePrefix("$verb: ")
            else -> listOf("file_path", "pattern", "url", "query", "description").firstNotNullOfOrNull { e.input[it] } ?: ""
        }
        val failed = e.status == "error"
        val error = if (failed && e.output != null) {
            e.output.removePrefix("…\n").trim().lines().filter { it.isNotBlank() }.take(3).joinToString("\n")
        } else null
        return Item.Tool(
            e.id, verb, target, path = e.path, running = isRunning && active, failed = failed, error = error,
            ports = ports(e.output), server = server,
        )
    }

    private fun terminal(e: WEvent.Tool, running: Boolean, stopped: Boolean, now: Long): Item.Terminal {
        val command = e.input["command"] ?: e.summary?.removePrefix("Bash: ") ?: ""
        val lines = e.output?.trimEnd()?.lines()?.takeLast(TERMINAL_MAX_LINES) ?: emptyList()
        val exitCode = when {
            running || stopped -> null
            e.exitCode != null -> e.exitCode
            e.status == "error" -> 1
            else -> 0
        }
        val elapsed = e.durationMs ?: if (running) maxOf(0L, now - e.ts) else 0L
        return Item.Terminal(
            e.id, command, lines, running, exitCode, elapsed,
            startedAt = if (running) e.ts else null, ports = ports(e.output), stopped = stopped,
        )
    }

    private fun diffRow(e: WEvent.Tool, cwd: String?, verb: String): Item.Diff {
        val diff = e.diff!!
        val lines = ArrayList<DiffLine>()
        diff.hunks.forEachIndexed { i, hunk ->
            if (i > 0) lines.add(DiffLine('~', ""))
            for (l in hunk.lines) {
                lines.add(
                    when {
                        l.isEmpty() -> DiffLine(' ', "")
                        l[0] == '+' || l[0] == '-' || l[0] == ' ' -> DiffLine(l[0], l.substring(1))
                        else -> DiffLine(' ', l)
                    }
                )
            }
        }
        val shown = if (lines.size > DIFF_MAX_LINES) {
            lines.subList(0, DIFF_MAX_LINES).toMutableList().also { it.add(DiffLine('…', (lines.size - DIFF_MAX_LINES).toString())) }
        } else lines
        val path = diff.path.ifBlank { e.path ?: "" }
        return Item.Diff(
            e.id, shortPath(path, cwd), diff.added, diff.removed, shown,
            path = path.ifBlank { null }, verb = verb,
        )
    }

    // ---------------------------------------------------------------- approvals

    private fun approvalRow(
        key: String,
        approvalId: String,
        eventResolution: String?,
        givenSummary: String?,
        a: WApproval?,
        r: Resolved?,
        mine: Resolution?,
    ): Item.Approval {
        val kind = when (a?.kind) {
            "question" -> ApprovalKind.Question
            "plan" -> ApprovalKind.Plan
            else -> ApprovalKind.Tool
        }
        val decision = r?.decision ?: eventResolution
        val resolution: Resolution? = when {
            mine != null -> mine
            decision == null -> null
            decision == "closed" -> Resolution.Closed
            decision == "elsewhere" -> Resolution.AnsweredElsewhere
            decision == "terminal" || decision == "unknown" || r?.by == "terminal" -> Resolution.AnsweredOnMac
            decision == "timeout" || r?.by == "timeout" -> Resolution.TimedOut
            decision == "allow" || decision == "always" -> when (kind) {
                ApprovalKind.Question -> Resolution.Answered
                ApprovalKind.Plan -> Resolution.PlanApproved
                ApprovalKind.Tool -> if (decision == "always") Resolution.AllowedAlways else Resolution.Allowed
            }
            else -> if (kind == ApprovalKind.Plan) Resolution.KeptPlanning else Resolution.Denied
        }
        val summary = if (a != null && a.summary.isNotBlank()) a.summary else givenSummary ?: ""
        val tool = a?.toolName ?: summary.substringBefore(':', "").ifBlank { "Tool" }
        val detail = a?.input?.get("command") ?: if (summary.startsWith("$tool: ")) summary.substring(tool.length + 2) else summary
        val agent = when {
            a?.agentLabel != null -> a.agentLabel
            a?.agentId != null -> ""
            else -> null
        }
        return Item.Approval(
            key = key,
            tool = tool,
            detail = detail,
            reason = a?.reason ?: "",
            resolved = resolution,
            approvalId = approvalId,
            kind = kind,
            canAlways = a?.canAlways ?: false,
            canSession = a?.canSession ?: false,
            questions = a?.questions ?: emptyList(),
            plan = a?.plan,
            expiresAt = a?.expiresAt,
            by = r?.by,
            partial = a == null,
            agent = agent,
            change = if (a != null) change(a.toolName, a.input, a.edits) else null,
            autoDeny = a?.autoDeny ?: false,
            alwaysRules = a?.alwaysRules ?: emptyList(),
            alwaysScope = a?.alwaysScope,
            why = a?.why,
        )
    }
}
