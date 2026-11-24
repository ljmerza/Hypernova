package com.prudnikweb.hypernova.data


object ChatRowsFixtures {
    const val SESSION = "sess-7f3"
    const val CWD = "/srv/garden"

    fun user(id: String, ts: Long = 1_000, text: String = "water the ferns", command: CommandRun? = null) =
        WEvent.User(id, ts, text, command = command)

    fun assistant(id: String, text: String, streaming: Boolean = false, ts: Long = 2_000) =
        WEvent.Assistant(id, ts, text, streaming)

    fun thinking(id: String, ts: Long, chars: Int = 42) = WEvent.Thinking(id, ts, chars)

    fun notice(id: String, text: String, tone: String = "plain", command: String? = null, ts: Long = 3_000, blocker: String? = null) =
        WEvent.Notice(id, ts, text, tone, command = command, blocker = blocker)

    fun tool(
        id: String,
        name: String,
        status: String = "finished",
        summary: String? = null,
        input: Map<String, String> = emptyMap(),
        output: String? = null,
        exitCode: Int? = null,
        durationMs: Long? = null,
        diff: WDiff? = null,
        path: String? = null,
        toolUseId: String? = null,
        ts: Long = 5_000,
    ) = WEvent.Tool(id, ts, toolUseId, name, summary, input, status, output, exitCode, durationMs, diff, path)

    fun approvalEvent(id: String, approvalId: String, summary: String? = null, resolution: String? = null, ts: Long = 6_000) =
        WEvent.Approval(id, ts, approvalId, summary, resolution)

    fun waiting(
        id: String,
        toolName: String = "Bash",
        summary: String = "Bash: make seeds",
        input: Map<String, String> = mapOf("command" to "make seeds"),
        kind: String = "call",
        session: String = SESSION,
        agentId: String? = null,
        agentLabel: String? = null,
        reason: String? = null,
        canAlways: Boolean = false,
        edits: List<Pair<String, String>> = emptyList(),
    ) = WApproval(
        id = id, sessionId = session, createdAt = 100, expiresAt = null, kind = kind, toolName = toolName,
        summary = summary, input = input, reason = reason, canAlways = canAlways, questions = emptyList(), plan = null,
        agentId = agentId, agentLabel = agentLabel, edits = edits,
    )

    fun agent(
        id: String,
        toolUseId: String?,
        startedAt: Long = 1_000,
        status: String = "in_flight",
        parent: String? = null,
        workflow: String? = null,
    ) = WAgent(
        id, SESSION, toolUseId, parent, workflow, null, "label-$id", "general", null, false, status, null,
        startedAt, null, startedAt, null, null, null,
    )

    fun workflow(id: String, toolUseId: String?, startedAt: Long = 1_000, status: String = "in_flight") =
        WWorkflow(id, SESSION, toolUseId, "flow-$id", null, status, emptyList(), 0, 0, 0, startedAt, null, null, null)

    fun rows(
        events: List<WEvent>,
        approvals: Map<String, WApproval> = emptyMap(),
        resolved: Map<String, Resolved> = emptyMap(),
        answered: Map<String, Resolution> = emptyMap(),
        now: Long = 100_000,
        settled: Boolean = false,
        cache: Items.Cache? = null,
        active: Boolean = true,
        board: AgentBoard = AgentBoard.Empty,
        orphans: Boolean = true,
        cwd: String? = CWD,
    ) = Items.build(
        events = events, approvals = approvals, resolved = resolved, answered = answered, sessionId = SESSION,
        cwd = cwd, now = now, settled = settled, cache = cache, active = active, board = board, orphans = orphans,
    )

    fun keys(rows: List<Item>) = rows.map { it.key }

    /** Turns "a b c" into "a\nb\nc"; "" stays empty. */
    fun text(spaced: String) = if (spaced.isEmpty()) "" else spaced.split(' ').joinToString("\n")

    fun diff(spec: String): List<DiffLine> = spec.split(',').map { DiffLine(it[0], it.substring(1)) }
}
