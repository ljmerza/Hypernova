// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

data class Resolved(val decision: String, val by: String?)

object Items {

    // ---------------------------------------------------------------- small functions

    private val localAddresses = listOf("localhost", "127.0.0.1", "0.0.0.0", "[::1]")
    private val ownPorts = setOf(47321, 47322, 47323)

    fun ports(text: String?): List<Int> {
        if (text.isNullOrEmpty()) return emptyList()
        val found = ArrayList<Int>(3)
        var i = 0
        val n = text.length
        while (i < n && found.size < 3) {
            var after = -1
            for (address in localAddresses) {
                if (text.startsWith(address, i)) { after = i + address.length; break }
            }
            if (after < 0) { i++; continue }
            if (after < n && text[after] == ':') {
                var end = after + 1
                while (end < n && text[end] in '0'..'9') end++
                val digits = end - after - 1
                if (digits >= 2) {
                    val port = text.substring(after + 1, after + 1 + minOf(digits, 5)).toInt()
                    if (port in 1..65535 && port !in ownPorts && port !in found) found.add(port)
                }
            }
            i++
        }
        return found
    }

    fun shortPath(path: String, cwd: String?): String {
        if (cwd != null && cwd.length > 1) {
            val base = cwd.trimEnd('/')
            if (base.isNotEmpty() && path.length > base.length && path.startsWith(base) && path[base.length] == '/') {
                return path.substring(base.length + 1)
            }
        }
        if (path.startsWith("/Users/")) {
            val slash = path.indexOf('/', 7)
            if (slash > 7) return "~/" + path.substring(slash + 1)
        }
        return path
    }

    fun mcpServer(name: String): String? {
        if (!name.startsWith("mcp__")) return null
        val rest = name.substring(5)
        val cut = rest.indexOf("__")
        if (cut < 0) return null
        val server = rest.substring(0, cut)
        return server.ifBlank { null }
    }

    private fun verb(name: String): String = name.substringAfterLast("__")

    fun change(tool: String, input: Map<String, String>, edits: List<Pair<String, String>>): List<DiffLine>? {
        val lines: List<DiffLine> = when (tool) {
            "Edit" -> {
                val new = input["new_string"] ?: return null
                replaced(input["old_string"] ?: "", new)
            }
            "MultiEdit" -> {
                if (edits.isEmpty()) return null
                val out = ArrayList<DiffLine>()
                edits.forEachIndexed { index, (old, new) ->
                    if (index > 0) out.add(DiffLine('~', ""))
                    out.addAll(replaced(old, new))
                }
                out
            }
            "Write" -> added(input["content"] ?: return null)
            "NotebookEdit" -> added(input["new_source"] ?: return null)
            else -> return null
        }
        return lines.ifEmpty { null }
    }

    private fun added(text: String): List<DiffLine> = text.trimEnd('\n').lines().map { DiffLine('+', it) }

    fun replaced(old: String, new: String): List<DiffLine> {
        val a = if (old.isEmpty()) emptyList() else old.lines()
        val b = if (new.isEmpty()) emptyList() else new.lines()
        val shorter = minOf(a.size, b.size)
        var start = 0
        while (start < shorter && a[start] == b[start]) start++
        var end = 0
        while (end < shorter - start && a[a.size - 1 - end] == b[b.size - 1 - end]) end++
        val out = ArrayList<DiffLine>()
        for (k in maxOf(0, start - 2) until start) out.add(DiffLine(' ', a[k]))
        for (k in start until a.size - end) out.add(DiffLine('-', a[k]))
        for (k in start until b.size - end) out.add(DiffLine('+', b[k]))
        for (k in a.size - end until minOf(a.size, a.size - end + 2)) out.add(DiffLine(' ', a[k]))
        return out
    }

    // ---------------------------------------------------------------- cache

    class Cache() {
        internal class Entry(val event: WEvent, var row: Item?, var seen: Long)

        internal val entries = HashMap<String, Entry>()
        internal var cwd: String? = null
        internal var active: Boolean = true
        internal var generation = 0L
    }

    // ---------------------------------------------------------------- rows of single events

    private const val MAX_TERMINAL_LINES = 400
    private const val MAX_DIFF_LINES = 120
    private const val UNSEEN_CLOSE_MS = 4_000L
    private const val NEW_AGENT_MS = 10_000L
    private const val THINK_MIN_MS = 1_000L
    private const val THINK_MAX_MS = 30 * 60 * 1_000L

    // Server words (protocol 2) this file compares. `error` has no renaming row for `Event.status` (Change 4).
    private const val RUNNING = "in_flight"
    private const val FAILED = "broke"

    private fun tone(word: String): Tone = when (word) {
        "alert" -> Tone.Warn
        "broke" -> Tone.Error // Change 6: `Event.tone` error -> broke
        else -> Tone.Info
    }

    /** Whether a row built from this event may be kept for a later call. */
    private fun reusable(e: WEvent, active: Boolean): Boolean =
        !(e is WEvent.Tool && e.name == "Bash" && e.status == RUNNING && active && e.durationMs == null)

    /** The row an event gives by itself, before anything that depends on its neighbours. */
    private fun ownRow(e: WEvent, cwd: String?, now: Long, active: Boolean): Item? = when (e) {
        is WEvent.User -> Item.User(key = e.id, text = e.text, files = e.files, command = e.command)
        is WEvent.Assistant ->
            if (e.text.isBlank() && !e.streaming) null
            else Item.Assistant(e.id, e.text, e.streaming, ports(e.text))
        is WEvent.Thinking -> Item.Thinking(e.id, e.chars)
        is WEvent.Result -> Item.Result(e.id, e.ok, e.durationMs, e.costUsd, e.turns, e.error)
        is WEvent.Notice -> Item.Notice(e.id, e.text, tone(e.tone), e.command, e.blocker)
        is WEvent.Unknown -> if (e.text.isNullOrBlank()) null else Item.Notice(e.id, e.text, Tone.Info)
        is WEvent.Tool -> when {
            e.name == "Bash" -> terminalRow(e, now, active)
            e.diff != null && e.status != FAILED -> diffRow(e, e.diff, cwd)
            else -> toolRow(e, cwd, active)
        }
        is WEvent.Approval -> null
    }

    private fun toolRow(e: WEvent.Tool, cwd: String?, active: Boolean): Item.Tool {
        val verb = verb(e.name)
        val server = mcpServer(e.name)
        val failed = e.status == FAILED
        return Item.Tool(
            key = e.id,
            verb = verb,
            target = target(e, verb, server, cwd),
            path = e.path,
            running = e.status == RUNNING && active,
            failed = failed,
            error = if (failed) errorLines(e.output) else null,
            ports = ports(e.output),
            server = server,
            chart = e.chart,
        )
    }

    private fun target(e: WEvent.Tool, verb: String, server: String?, cwd: String?): String {
        if (e.path != null) return shortPath(e.path, cwd)
        if (server != null) {
            val s = e.summary?.trim() ?: ""
            val spelled = e.name.removePrefix("mcp__").replace("__", " · ")
            return if (s == server || s == spelled) "" else s
        }
        val summary = e.summary
        if (summary != null && summary.isNotBlank()) {
            return summary.removePrefix("${e.name}: ").removePrefix("$verb: ")
        }
        for (key in listOf("file_path", "pattern", "url", "query", "description")) {
            e.input[key]?.let { return it }
        }
        return ""
    }

    private fun errorLines(output: String?): String? {
        if (output == null) return null
        val lines = output.removePrefix("…\n").trim().lines().filter { it.isNotBlank() }.take(3)
        return lines.joinToString("\n")
    }

    private fun terminalRow(e: WEvent.Tool, now: Long, active: Boolean): Item.Terminal {
        val running = e.status == RUNNING && active
        val stopped = e.status == RUNNING && !active
        val output = e.output?.trimEnd()
        return Item.Terminal(
            key = e.id,
            command = e.input["command"] ?: e.summary?.removePrefix("Bash: ") ?: "",
            lines = if (output == null) emptyList() else output.lines().takeLast(MAX_TERMINAL_LINES),
            running = running,
            exitCode = when {
                running || stopped -> null
                e.exitCode != null -> e.exitCode
                e.status == FAILED -> 1
                else -> 0
            },
            elapsedMs = e.durationMs ?: if (running) maxOf(0L, now - e.ts) else 0L,
            startedAt = if (running) e.ts else null,
            ports = ports(e.output),
            stopped = stopped,
        )
    }

    private fun diffRow(e: WEvent.Tool, diff: WDiff, cwd: String?): Item.Diff {
        val lines = ArrayList<DiffLine>()
        diff.hunks.forEachIndexed { index, hunk ->
            if (index > 0) lines.add(DiffLine('~', ""))
            for (line in hunk.lines) {
                lines.add(
                    when {
                        line.isEmpty() -> DiffLine(' ', "")
                        line[0] == '+' || line[0] == '-' || line[0] == ' ' -> DiffLine(line[0], line.substring(1))
                        else -> DiffLine(' ', line)
                    }
                )
            }
        }
        val shown: List<DiffLine> = if (lines.size > MAX_DIFF_LINES) {
            lines.subList(0, MAX_DIFF_LINES).toMutableList().also {
                it.add(DiffLine('…', (lines.size - MAX_DIFF_LINES).toString()))
            }
        } else lines
        val path = diff.path.ifBlank { e.path?.takeIf { it.isNotBlank() } ?: "" }
        return Item.Diff(
            key = e.id,
            file = shortPath(path, cwd),
            added = diff.added,
            removed = diff.removed,
            lines = shown,
            path = path.ifBlank { null },
            verb = verb(e.name),
        )
    }

    // ---------------------------------------------------------------- approvals

    private fun kindOf(waiting: WApproval?): ApprovalKind = when (waiting?.kind) {
        "inquiry" -> ApprovalKind.Question
        "proposal" -> ApprovalKind.Plan
        else -> ApprovalKind.Tool
    }

    private fun resolution(
        kind: ApprovalKind,
        word: Resolved?,
        answer: Resolution?,
        eventDecision: String?,
    ): Resolution? {
        if (answer != null) return answer
        val decision = word?.decision ?: eventDecision ?: return null
        val by = word?.by
        // Answered on the computer: the settled permit says `terminal` or `unclear` (Change 5); the event's own
        // resolution says `tty` (Change 6) or `unknown`.
        val onComputer = if (word != null) decision == "terminal" || decision == "unclear" else decision == "tty" || decision == "unknown"
        return when {
            decision == "closed" -> Resolution.Closed
            decision == "elsewhere" -> Resolution.AnsweredElsewhere
            onComputer || by == "tty" -> Resolution.AnsweredOnMac
            decision == "timed_out" || by == "timed_out" -> Resolution.TimedOut
            decision == "grant" || decision == "remember" -> when (kind) {
                ApprovalKind.Question -> Resolution.Answered
                ApprovalKind.Plan -> Resolution.PlanApproved
                ApprovalKind.Tool -> if (decision == "remember") Resolution.AllowedAlways else Resolution.Allowed
            }
            else -> if (kind == ApprovalKind.Plan) Resolution.KeptPlanning else Resolution.Denied
        }
    }

    private fun approvalRow(
        key: String,
        id: String,
        waiting: WApproval?,
        word: Resolved?,
        answer: Resolution?,
        eventDecision: String?,
        eventSummary: String?,
    ): Item.Approval {
        val kind = kindOf(waiting)
        val summary = waiting?.summary?.takeIf { it.isNotBlank() } ?: eventSummary ?: ""
        val tool = waiting?.toolName
            ?: (if (summary.contains(':')) summary.substringBefore(':') else "").ifBlank { "Tool" }
        val detail = waiting?.input?.get("command")
            ?: if (summary.startsWith("$tool: ")) summary.substring(tool.length + 2) else summary
        val agent = when {
            waiting == null -> null
            !waiting.agentLabel.isNullOrEmpty() -> waiting.agentLabel
            waiting.agentId != null -> ""
            else -> null
        }
        return Item.Approval(
            key = key,
            tool = tool,
            detail = detail,
            reason = waiting?.reason ?: "",
            resolved = resolution(kind, word, answer, eventDecision),
            approvalId = id,
            kind = kind,
            canAlways = waiting?.canAlways ?: false,
            canSession = waiting?.canSession ?: false,
            questions = waiting?.questions ?: emptyList(),
            plan = waiting?.plan,
            expiresAt = waiting?.expiresAt,
            by = word?.by,
            partial = waiting == null,
            agent = agent,
            change = waiting?.let { change(it.toolName, it.input, it.edits) },
            autoDeny = waiting?.autoDeny ?: false,
            alwaysRules = waiting?.alwaysRules ?: emptyList(),
            alwaysScope = waiting?.alwaysScope,
            why = waiting?.why,
        )
    }

    // ---------------------------------------------------------------- hiding

    /** Indices of running tool events that a waiting main-agent approval stands in for. */
    private fun hiddenTools(events: List<WEvent>, waiting: List<WApproval>): Set<Int> {
        val mainAgent = waiting.filter { it.agentId == null }
        if (mainAgent.isEmpty()) return emptySet()
        val names = mainAgent.mapTo(HashSet()) { it.toolName }

        class Last { var any = -1; var bare = -1; val byCommand = HashMap<String, Int>() }
        val last = HashMap<String, Last>()
        events.forEachIndexed { index, e ->
            if (e is WEvent.Tool && e.status == RUNNING && e.name in names) {
                val l = last.getOrPut(e.name) { Last() }
                l.any = index
                val command = e.input["command"]
                if (command == null) l.bare = index else l.byCommand[command] = index
            }
        }
        val hidden = HashSet<Int>()
        for (a in mainAgent) {
            val l = last[a.toolName] ?: continue
            val command = a.input["command"]
            val index = if (command == null) l.any else maxOf(l.bare, l.byCommand[command] ?: -1)
            if (index >= 0) hidden.add(index)
        }
        return hidden
    }

    // ---------------------------------------------------------------- build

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
        if (cache != null) {
            if (cache.cwd != cwd || cache.active != active) {
                cache.entries.clear()
                cache.cwd = cwd
                cache.active = active
            }
            cache.generation++
        }

        val waiting = ArrayList<WApproval>()
        for ((id, a) in approvals) {
            if (a.sessionId == sessionId && id !in resolved && id !in answered) waiting.add(a)
        }
        val hidden = hiddenTools(events, waiting)
        val asking: Set<String> = waiting.mapNotNullTo(HashSet()) { it.agentId }

        // Command output belongs to the user row it names.
        val userIds = HashSet<String>()
        for (e in events) if (e is WEvent.User) userIds.add(e.id)
        val outputs = HashMap<String, MutableList<CommandOutput>>()
        for (e in events) {
            if (e is WEvent.Notice && e.command != null && e.command in userIds) {
                outputs.getOrPut(e.command) { ArrayList() }.add(CommandOutput(e.id, e.text, tone(e.tone)))
            }
        }

        val useBoard = !board.isEmpty()
        val placedAgents = HashSet<String>()
        val placedWorkflows = HashSet<String>()
        val approvalEvents = HashSet<String>()

        val rows = ArrayList<Item>(events.size + 8)
        val waitingRows = ArrayList<Item>()

        events.forEachIndexed { index, e ->
            when {
                e is WEvent.Approval -> {
                    approvalEvents.add(e.approvalId)
                    val id = e.approvalId
                    val waitingOne = approvals[id]
                    val word = resolved[id]
                    val answer = answered[id]
                    var decision = e.resolution
                    if (decision == null && waitingOne == null && word == null && answer == null &&
                        settled && now - e.ts > UNSEEN_CLOSE_MS
                    ) decision = "closed"
                    val row = approvalRow(e.id, id, waitingOne, word, answer, decision, e.summary)
                    if (row.resolved == null) waitingRows.add(row) else rows.add(row)
                }
                e is WEvent.Notice && e.command != null && e.command in userIds -> Unit
                e is WEvent.Tool && index in hidden -> Unit
                else -> {
                    val card = if (useBoard && e is WEvent.Tool) helperCard(e, board, asking, placedAgents, placedWorkflows) else null
                    val row = card ?: withNeighbours(cachedRow(e, cache, cwd, now, active), events, index, outputs, active, cache)
                    if (row != null) rows.add(row)
                }
            }
        }

        if (useBoard && orphans) {
            board.agents.values
                .filter {
                    it.status == RUNNING && it.id !in placedAgents && it.parentAgentId == null && it.workflowId == null &&
                        !(it.toolUseId == null && now - it.startedAt < NEW_AGENT_MS)
                }
                .sortedBy { it.startedAt }
                .forEach { rows.add(Item.AgentCard("agent:${it.id}", it.view(it.id in asking), board.nested(it.id, asking))) }
            board.workflows.values
                .filter { it.status == RUNNING && it.id !in placedWorkflows }
                .sortedBy { it.startedAt }
                .forEach { rows.add(Item.WorkflowCard("workflow:${it.id}", board.workflowView(it, asking))) }
        }

        rows.addAll(waitingRows)

        for ((id, a) in approvals) {
            if (a.sessionId != sessionId || id in approvalEvents) continue
            rows.add(approvalRow("approval-$id", id, a, resolved[id], answered[id], null, null))
        }

        if (cache != null) trim(cache, events.size)
        return rows
    }

    private fun helperCard(
        e: WEvent.Tool,
        board: AgentBoard,
        asking: Set<String>,
        placedAgents: MutableSet<String>,
        placedWorkflows: MutableSet<String>,
    ): Item? {
        val call = e.toolUseId ?: e.id
        if (e.name == "Agent" || e.name == "Task") {
            val agent = board.byCall[call] ?: return null
            placedAgents.add(agent.id)
            return Item.AgentCard(e.id, agent.view(agent.id in asking), board.nested(agent.id, asking))
        }
        if (e.name == "Workflow") {
            val workflow = board.workflowByCall[call] ?: return null
            placedWorkflows.add(workflow.id)
            return Item.WorkflowCard(e.id, board.workflowView(workflow, asking))
        }
        return null
    }

    private fun cachedRow(e: WEvent, cache: Cache?, cwd: String?, now: Long, active: Boolean): Item? {
        if (cache == null) return ownRow(e, cwd, now, active)
        val entry = cache.entries[e.id]
        if (entry != null && entry.event === e) {
            entry.seen = cache.generation
            return entry.row
        }
        val row = ownRow(e, cwd, now, active)
        if (reusable(e, active)) cache.entries[e.id] = Cache.Entry(e, row, cache.generation)
        else if (entry != null) cache.entries.remove(e.id)
        return row
    }

    /** Applies what a row takes from the events around it, copying only when that changes something. */
    private fun withNeighbours(
        row: Item?,
        events: List<WEvent>,
        index: Int,
        outputs: Map<String, List<CommandOutput>>,
        active: Boolean,
        cache: Cache?,
    ): Item? {
        val updated = when (row) {
            is Item.Thinking -> {
                val e = events[index]
                val ongoing = active && index == events.lastIndex
                val before = if (index > 0) events[index - 1] else null
                val took = if (before is WEvent.User) (e.ts - before.ts).takeIf { it in THINK_MIN_MS..THINK_MAX_MS } else null
                if (row.ongoing == ongoing && row.tookMs == took) row else row.copy(ongoing = ongoing, tookMs = took)
            }
            is Item.User -> {
                val output = outputs[row.key] ?: emptyList()
                if (row.output == output) row else row.copy(output = output)
            }
            else -> return row
        }
        if (updated !== row && cache != null) {
            val entry = cache.entries[events[index].id]
            if (entry != null && entry.event === events[index]) entry.row = updated
        }
        return updated
    }

    private fun trim(cache: Cache, eventCount: Int) {
        if (cache.entries.size <= 2 * eventCount + 64) return
        val now = cache.generation
        cache.entries.values.removeAll { it.seen != now }
    }
}
