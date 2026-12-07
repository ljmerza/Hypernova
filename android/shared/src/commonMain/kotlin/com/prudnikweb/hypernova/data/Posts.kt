package com.prudnikweb.hypernova.data

data class Decided(val verdict: String, val actor: String?)

object Posts {

    // ---------------------------------------------------------------- small functions

    private val localAddresses = listOf("localhost", "127.0.0.1", "0.0.0.0", "[::1]")
    private val ownPorts = setOf(47321, 47322, 47323)

    fun servesOn(text: String?): List<Int> {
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

    fun trimmedPath(path: String, cwd: String?): String {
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

    fun editLines(tool: String, input: Map<String, String>, edits: List<Pair<String, String>>): List<PatchLine>? {
        val lines: List<PatchLine>? = when (tool) {
            "Edit" -> input["new_string"]?.let { swapLines(input["old_string"].orEmpty(), it) }
            "MultiEdit" -> buildList {
                for ((at, pair) in edits.withIndex()) {
                    if (at != 0) add(PatchLine('~', ""))
                    addAll(swapLines(pair.first, pair.second))
                }
            }
            "Write" -> input["content"]?.let(::wholeFile)
            "NotebookEdit" -> input["new_source"]?.let(::wholeFile)
            else -> null
        }
        return lines?.takeIf { it.isNotEmpty() }
    }

    // A whole new file: every line comes in; line feeds at the very end don't make empty lines.
    private fun wholeFile(text: String): List<PatchLine> =
        text.dropLastWhile { it == '\n' }.lines().map { PatchLine('+', it) }

    fun swapLines(old: String, new: String): List<PatchLine> {
        fun linesOf(text: String) = if (text.isEmpty()) emptyList() else text.lines()
        val was = linesOf(old)
        val now = linesOf(new)
        val limit = minOf(was.size, now.size)
        var head = 0
        while (head < limit && was[head] == now[head]) head++
        // The shared tail may only use lines the shared head left over on both sides.
        var tail = 0
        while (head + tail < limit && was[was.lastIndex - tail] == now[now.lastIndex - tail]) tail++
        val wasCut = was.size - tail
        val nowCut = now.size - tail
        return buildList {
            was.subList((head - 2).coerceAtLeast(0), head).forEach { add(PatchLine(' ', it)) }
            was.subList(head, wasCut).forEach { add(PatchLine('-', it)) }
            now.subList(head, nowCut).forEach { add(PatchLine('+', it)) }
            was.subList(wasCut, minOf(was.size, wasCut + 2)).forEach { add(PatchLine(' ', it)) }
        }
    }

    // ---------------------------------------------------------------- cache

    class Memo() {
        internal class Entry(val event: PostRecord, var row: Post?, var seen: Long)

        internal val entries = HashMap<String, Entry>()
        internal var workFolder: String? = null
        internal var ongoing: Boolean = true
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

    private fun tone(word: String): Mood = when (word) {
        "alert" -> Mood.Alert
        "broke" -> Mood.Broke // Change 6: `Event.tone` error -> broke
        else -> Mood.Plain
    }

    /** Whether a row built from this event may be kept for a later call. */
    private fun reusable(e: PostRecord, active: Boolean): Boolean =
        !(e is PostRecord.Call && e.name == "Bash" && e.progress == RUNNING && active && e.tookMs == null)

    /** The row an event gives by itself, before anything that depends on its neighbours. */
    private fun ownRow(e: PostRecord, cwd: String?, now: Long, active: Boolean): Post? = when (e) {
        is PostRecord.Mine -> Post.Mine(rowId = e.ref, content = e.content, documents = e.documents, invocation = e.slashCall)
        is PostRecord.Reply ->
            if (e.content.isBlank() && !e.stillComing) null
            else Post.Reply(e.ref, e.content, e.stillComing, servesOn(e.content))
        is PostRecord.Musing -> Post.Musing(e.ref, e.letterCount)
        is PostRecord.RoundEnd -> Post.RoundEnd(e.ref, e.success, e.tookMs, e.dollars, e.rounds, e.trouble)
        is PostRecord.Alert -> Post.Alert(e.ref, e.content, tone(e.mood), e.slashCall, e.holdup, e.haltedBy)
        is PostRecord.Unrecognised -> if (e.content.isNullOrBlank()) null else Post.Alert(e.ref, e.content, Mood.Plain)
        is PostRecord.Call -> when {
            e.name == "Bash" -> terminalRow(e, now, active)
            e.patch != null && e.progress != FAILED -> diffRow(e, e.patch, cwd)
            else -> toolRow(e, cwd, active)
        }
        is PostRecord.Permit -> null
    }

    private fun toolRow(e: PostRecord.Call, cwd: String?, active: Boolean): Post.Call {
        val verb = verb(e.name)
        val server = mcpServer(e.name)
        val failed = e.progress == FAILED
        return Post.Call(
            rowId = e.ref,
            action = verb,
            aim = target(e, verb, server, cwd),
            location = e.location,
            inFlight = e.progress == RUNNING && active,
            broke = failed,
            trouble = if (failed) errorLines(e.printout) else null,
            servesOn = servesOn(e.printout),
            server = server,
            chart = e.chart,
        )
    }

    private fun target(e: PostRecord.Call, verb: String, server: String?, cwd: String?): String {
        if (e.location != null) return trimmedPath(e.location, cwd)
        if (server != null) {
            val s = e.gist?.trim() ?: ""
            val spelled = e.name.removePrefix("mcp__").replace("__", " · ")
            return if (s == server || s == spelled) "" else s
        }
        val summary = e.gist
        if (summary != null && summary.isNotBlank()) {
            return summary.removePrefix("${e.name}: ").removePrefix("$verb: ")
        }
        for (key in listOf("file_path", "pattern", "url", "query", "description")) {
            e.toolArgs[key]?.let { return it }
        }
        return ""
    }

    private fun errorLines(output: String?): String? {
        if (output == null) return null
        val lines = output.removePrefix("…\n").trim().lines().filter { it.isNotBlank() }.take(3)
        return lines.joinToString("\n")
    }

    private fun terminalRow(e: PostRecord.Call, now: Long, active: Boolean): Post.Shell {
        val running = e.progress == RUNNING && active
        val stopped = e.progress == RUNNING && !active
        val output = e.printout?.trimEnd()
        return Post.Shell(
            rowId = e.ref,
            invocation = e.toolArgs["command"] ?: e.gist?.removePrefix("Bash: ") ?: "",
            textRows = if (output == null) emptyList() else output.lines().takeLast(MAX_TERMINAL_LINES),
            inFlight = running,
            exitStatus = when {
                running || stopped -> null
                e.exitStatus != null -> e.exitStatus
                e.progress == FAILED -> 1
                else -> 0
            },
            tookMs = e.tookMs ?: if (running) maxOf(0L, now - e.stamp) else 0L,
            launchTime = if (running) e.stamp else null,
            servesOn = servesOn(e.printout),
            halted = stopped,
        )
    }

    private fun diffRow(e: PostRecord.Call, diff: PatchRecord, cwd: String?): Post.Patch {
        val lines = ArrayList<PatchLine>()
        diff.chunks.forEachIndexed { index, hunk ->
            if (index > 0) lines.add(PatchLine('~', ""))
            for (line in hunk.textRows) {
                lines.add(
                    when {
                        line.isEmpty() -> PatchLine(' ', "")
                        line[0] == '+' || line[0] == '-' || line[0] == ' ' -> PatchLine(line[0], line.substring(1))
                        else -> PatchLine(' ', line)
                    }
                )
            }
        }
        val shown: List<PatchLine> = if (lines.size > MAX_DIFF_LINES) {
            lines.subList(0, MAX_DIFF_LINES).toMutableList().also {
                it.add(PatchLine('…', (lines.size - MAX_DIFF_LINES).toString()))
            }
        } else lines
        val path = diff.location.ifBlank { e.location?.takeIf { it.isNotBlank() } ?: "" }
        return Post.Patch(
            rowId = e.ref,
            document = trimmedPath(path, cwd),
            linesIn = diff.linesIn,
            linesOut = diff.linesOut,
            textRows = shown,
            location = path.ifBlank { null },
            action = verb(e.name),
        )
    }

    // ---------------------------------------------------------------- approvals

    private fun kindOf(waiting: PermitRecord?): PermitKind = when (waiting?.category) {
        "inquiry" -> PermitKind.Inquiry
        "proposal" -> PermitKind.Proposal
        else -> PermitKind.Call
    }

    // Words that mean "answered on the computer", by where the decision came from (Changes 4 to 6).
    private val settledOnComputer = setOf("terminal", "unclear")
    private val eventOnComputer = setOf("tty", "unknown")

    private fun resolution(
        kind: PermitKind,
        word: Decided?,
        answer: Settlement?,
        eventDecision: String?,
    ): Settlement? {
        // What this device answered itself beats anything heard since.
        if (answer != null) return answer
        val decision: String
        val onComputerWords: Set<String>
        if (word != null) {
            decision = word.verdict
            onComputerWords = settledOnComputer
        } else {
            decision = eventDecision ?: return null
            onComputerWords = eventOnComputer
        }
        val by = word?.actor
        if (decision == "closed") return Settlement.Shut
        if (decision == "elsewhere") return Settlement.RepliedElsewhere
        if (decision in onComputerWords || by == "tty") return Settlement.RepliedOnComputer
        if (decision == "timed_out" || by == "timed_out") return Settlement.Lapsed
        val yes = decision == "grant" || decision == "remember"
        return when (kind) {
            PermitKind.Inquiry -> if (yes) Settlement.Replied else Settlement.Refused
            PermitKind.Proposal -> if (yes) Settlement.WentAhead else Settlement.KeptDrafting
            PermitKind.Call -> when (decision) {
                "remember" -> Settlement.Remembered
                "grant" -> Settlement.Granted
                else -> Settlement.Refused
            }
        }
    }

    private fun approvalRow(
        key: String,
        id: String,
        waiting: PermitRecord?,
        word: Decided?,
        answer: Settlement?,
        eventDecision: String?,
        eventSummary: String?,
    ): Post.Permit {
        val kind = kindOf(waiting)
        val summary = waiting?.gist?.takeIf { it.isNotBlank() } ?: eventSummary ?: ""
        val tool = waiting?.function
            ?: (if (summary.contains(':')) summary.substringBefore(':') else "").ifBlank { "Tool" }
        val detail = waiting?.toolArgs?.get("command")
            ?: if (summary.startsWith("$tool: ")) summary.substring(tool.length + 2) else summary
        val agent = when {
            waiting == null -> null
            !waiting.workerCaption.isNullOrEmpty() -> waiting.workerCaption
            waiting.workerRef != null -> ""
            else -> null
        }
        return Post.Permit(
            rowId = key,
            function = tool,
            subline = detail,
            cause = waiting?.cause ?: "",
            settled = resolution(kind, word, answer, eventDecision),
            permitId = id,
            category = kind,
            canRemember = waiting?.canRemember ?: false,
            canForChat = waiting?.canForChat ?: false,
            inquiries = waiting?.inquiries ?: emptyList(),
            proposal = waiting?.proposal,
            lapseTime = waiting?.lapseTime,
            actor = word?.actor,
            incomplete = waiting == null,
            worker = agent,
            editLines = waiting?.let { editLines(it.function, it.toolArgs, it.changePairs) },
            autoDeny = waiting?.autoDeny ?: false,
            alwaysRules = waiting?.alwaysRules ?: emptyList(),
            alwaysScope = waiting?.alwaysScope,
            why = waiting?.why,
        )
    }

    // ---------------------------------------------------------------- hiding

    /** Indices of running tool events that a waiting main-agent approval stands in for. */
    private fun hiddenTools(events: List<PostRecord>, waiting: List<PermitRecord>): Set<Int> {
        val mainAgent = waiting.filter { it.workerRef == null }
        if (mainAgent.isEmpty()) return emptySet()
        val names = mainAgent.mapTo(HashSet()) { it.function }

        class Last { var any = -1; var bare = -1; val byCommand = HashMap<String, Int>() }
        val last = HashMap<String, Last>()
        events.forEachIndexed { index, e ->
            if (e is PostRecord.Call && e.progress == RUNNING && e.name in names) {
                val l = last.getOrPut(e.name) { Last() }
                l.any = index
                val command = e.toolArgs["command"]
                if (command == null) l.bare = index else l.byCommand[command] = index
            }
        }
        val hidden = HashSet<Int>()
        for (a in mainAgent) {
            val l = last[a.function] ?: continue
            val command = a.toolArgs["command"]
            val index = if (command == null) l.any else maxOf(l.bare, l.byCommand[command] ?: -1)
            if (index >= 0) hidden.add(index)
        }
        return hidden
    }

    // ---------------------------------------------------------------- assemble

    fun assemble(
        events: List<PostRecord>,
        approvals: Map<String, PermitRecord>,
        resolved: Map<String, Decided>,
        answered: Map<String, Settlement>,
        sessionId: String,
        cwd: String?,
        now: Long,
        settled: Boolean = false,
        cache: Memo? = null,
        active: Boolean = true,
        board: WorkerBoard = WorkerBoard.Nothing,
        orphans: Boolean = true,
    ): List<Post> {
        if (cache != null) {
            if (cache.workFolder != cwd || cache.ongoing != active) {
                cache.entries.clear()
                cache.workFolder = cwd
                cache.ongoing = active
            }
            cache.generation++
        }

        val waiting = ArrayList<PermitRecord>()
        for ((id, a) in approvals) {
            if (a.chatRef == sessionId && id !in resolved && id !in answered) waiting.add(a)
        }
        val hidden = hiddenTools(events, waiting)
        val asking: Set<String> = waiting.mapNotNullTo(HashSet()) { it.workerRef }

        // Command output belongs to the user row it names.
        val userIds = HashSet<String>()
        for (e in events) if (e is PostRecord.Mine) userIds.add(e.ref)
        val outputs = HashMap<String, MutableList<ShortcutPrintout>>()
        for (e in events) {
            if (e is PostRecord.Alert && e.slashCall != null && e.slashCall in userIds) {
                outputs.getOrPut(e.slashCall) { ArrayList() }.add(ShortcutPrintout(e.ref, e.content, tone(e.mood)))
            }
        }

        val useBoard = !board.bare()
        val placedAgents = HashSet<String>()
        val placedWorkflows = HashSet<String>()
        val approvalEvents = HashSet<String>()

        val rows = ArrayList<Post>(events.size + 8)
        val waitingRows = ArrayList<Post>()

        events.forEachIndexed { index, e ->
            when {
                e is PostRecord.Permit -> {
                    approvalEvents.add(e.permitRef)
                    val id = e.permitRef
                    val waitingOne = approvals[id]
                    val word = resolved[id]
                    val answer = answered[id]
                    var decision = e.settledAs
                    if (decision == null && waitingOne == null && word == null && answer == null &&
                        settled && now - e.stamp > UNSEEN_CLOSE_MS
                    ) decision = "closed"
                    val row = approvalRow(e.ref, id, waitingOne, word, answer, decision, e.gist)
                    if (row.settled == null) waitingRows.add(row) else rows.add(row)
                }
                e is PostRecord.Alert && e.slashCall != null && e.slashCall in userIds -> Unit
                e is PostRecord.Call && index in hidden -> Unit
                else -> {
                    val card = if (useBoard && e is PostRecord.Call) helperCard(e, board, asking, placedAgents, placedWorkflows) else null
                    val row = card ?: withNeighbours(cachedRow(e, cache, cwd, now, active), events, index, outputs, active, cache)
                    if (row != null) rows.add(row)
                }
            }
        }

        if (useBoard && orphans) {
            board.workers.values
                .filter {
                    it.progress == RUNNING && it.ref !in placedAgents && it.parentWorkerRef == null && it.pipelineRef == null &&
                        !(it.callRef == null && now - it.launchTime < NEW_AGENT_MS)
                }
                .sortedBy { it.launchTime }
                .forEach { rows.add(Post.WorkerCard("agent:${it.ref}", it.shown(it.ref in asking), board.under(it.ref, asking))) }
            board.pipelines.values
                .filter { it.progress == RUNNING && it.ref !in placedWorkflows }
                .sortedBy { it.launchTime }
                .forEach { rows.add(Post.PipelineCard("workflow:${it.ref}", board.pipelineView(it, asking))) }
        }

        rows.addAll(waitingRows)

        for ((id, a) in approvals) {
            if (a.chatRef != sessionId || id in approvalEvents) continue
            rows.add(approvalRow("approval-$id", id, a, resolved[id], answered[id], null, null))
        }

        if (cache != null) trim(cache, events.size)
        return rows
    }

    private fun helperCard(
        e: PostRecord.Call,
        board: WorkerBoard,
        asking: Set<String>,
        placedAgents: MutableSet<String>,
        placedWorkflows: MutableSet<String>,
    ): Post? {
        val call = e.callRef ?: e.ref
        if (e.name == "Agent" || e.name == "Task") {
            val agent = board.perCall[call] ?: return null
            placedAgents.add(agent.ref)
            return Post.WorkerCard(e.ref, agent.shown(agent.ref in asking), board.under(agent.ref, asking))
        }
        if (e.name == "Workflow") {
            val workflow = board.pipelinePerCall[call] ?: return null
            placedWorkflows.add(workflow.ref)
            return Post.PipelineCard(e.ref, board.pipelineView(workflow, asking))
        }
        return null
    }

    private fun cachedRow(e: PostRecord, cache: Memo?, cwd: String?, now: Long, active: Boolean): Post? {
        if (cache == null) return ownRow(e, cwd, now, active)
        val entry = cache.entries[e.ref]
        if (entry != null && entry.event === e) {
            entry.seen = cache.generation
            return entry.row
        }
        val row = ownRow(e, cwd, now, active)
        if (reusable(e, active)) cache.entries[e.ref] = Memo.Entry(e, row, cache.generation)
        else if (entry != null) cache.entries.remove(e.ref)
        return row
    }

    /** Applies what a row takes from the events around it, copying only when that changes something. */
    private fun withNeighbours(
        row: Post?,
        events: List<PostRecord>,
        index: Int,
        outputs: Map<String, List<ShortcutPrintout>>,
        active: Boolean,
        cache: Memo?,
    ): Post? {
        val updated = when (row) {
            is Post.Musing -> {
                val e = events[index]
                val ongoing = active && index == events.lastIndex
                val before = if (index > 0) events[index - 1] else null
                val took = if (before is PostRecord.Mine) (e.stamp - before.stamp).takeIf { it in THINK_MIN_MS..THINK_MAX_MS } else null
                if (row.stillGoing == ongoing && row.spentMs == took) row else row.copy(stillGoing = ongoing, spentMs = took)
            }
            is Post.Mine -> {
                val output = outputs[row.rowId] ?: emptyList()
                if (row.printout == output) row else row.copy(printout = output)
            }
            else -> return row
        }
        if (updated !== row && cache != null) {
            val entry = cache.entries[events[index].ref]
            if (entry != null && entry.event === events[index]) entry.row = updated
        }
        return updated
    }

    private fun trim(cache: Memo, eventCount: Int) {
        if (cache.entries.size <= 2 * eventCount + 64) return
        val now = cache.generation
        cache.entries.values.removeAll { it.seen != now }
    }
}
