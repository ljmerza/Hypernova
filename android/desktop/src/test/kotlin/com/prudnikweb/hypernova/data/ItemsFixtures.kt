package com.prudnikweb.hypernova.data

/** Builders shared by the build tests. */
object ItemsFixtures {
    const val SESSION = "s1"
    const val NOW = 1_000_000L

    fun user(id: String, ts: Long = 0, text: String = "hi") = WEvent.User(id, ts, text)
    fun assistant(id: String, text: String = "ok", streaming: Boolean = false, ts: Long = 0) = WEvent.Assistant(id, ts, text, streaming)
    fun thinking(id: String, ts: Long = 0, chars: Int = 10) = WEvent.Thinking(id, ts, chars)
    fun notice(id: String, text: String = "note", tone: String = "plain", command: String? = null, blocker: String? = null) =
        WEvent.Notice(id, 0, text, tone, command = command, blocker = blocker)

    fun tool(
        id: String,
        name: String = "Read",
        summary: String? = null,
        input: Map<String, String> = emptyMap(),
        status: String = "finished",
        output: String? = null,
        exitCode: Int? = null,
        durationMs: Long? = null,
        diff: WDiff? = null,
        path: String? = null,
        toolUseId: String? = null,
        ts: Long = 0,
    ) = WEvent.Tool(id, ts, toolUseId, name, summary, input, status, output, exitCode, durationMs, diff, path)

    fun approvalEvent(id: String, approvalId: String, summary: String? = "Bash: ls", resolution: String? = null, ts: Long = NOW) =
        WEvent.Approval(id, ts, approvalId, summary, resolution)

    fun approval(
        id: String,
        sessionId: String = SESSION,
        kind: String = "tool",
        toolName: String = "Bash",
        summary: String = "Bash: ls",
        input: Map<String, String> = mapOf("command" to "ls"),
        agentId: String? = null,
        agentLabel: String? = null,
        edits: List<Pair<String, String>> = emptyList(),
        reason: String? = null,
    ) = WApproval(
        id = id, sessionId = sessionId, createdAt = 0, expiresAt = null, kind = kind, toolName = toolName,
        summary = summary, input = input, reason = reason, canAlways = true, questions = emptyList(), plan = null,
        agentId = agentId, agentLabel = agentLabel, edits = edits,
    )

    fun agent(
        id: String,
        toolUseId: String? = null,
        parent: String? = null,
        workflowId: String? = null,
        status: String = "in_flight",
        startedAt: Long = 0,
    ) = WAgent(
        id, SESSION, toolUseId, parent, workflowId, null, "label-$id", "general", null, false, status, null,
        startedAt, null, startedAt, null, null, null,
    )

    fun workflow(id: String, toolUseId: String? = null, status: String = "in_flight", startedAt: Long = 0) =
        WWorkflow(id, SESSION, toolUseId, "wf-$id", null, status, emptyList(), 0, 0, 0, startedAt, null, null, null)

    fun board(agents: List<WAgent> = emptyList(), workflows: List<WWorkflow> = emptyList()) =
        AgentBoard(agents.associateBy { it.id }, workflows.associateBy { it.id })

    fun build(
        events: List<WEvent>,
        approvals: Map<String, WApproval> = emptyMap(),
        resolved: Map<String, Resolved> = emptyMap(),
        answered: Map<String, Resolution> = emptyMap(),
        cwd: String? = null,
        now: Long = NOW,
        settled: Boolean = false,
        cache: Items.Cache? = null,
        active: Boolean = true,
        board: AgentBoard = AgentBoard.Empty,
        orphans: Boolean = true,
    ): List<Item> = Items.build(
        events = events, approvals = approvals, resolved = resolved, answered = answered, sessionId = SESSION,
        cwd = cwd, now = now, settled = settled, cache = cache, active = active, board = board, orphans = orphans,
    )

    fun one(event: WEvent, cwd: String? = null, active: Boolean = true, now: Long = NOW): Item =
        build(listOf(event), cwd = cwd, active = active, now = now).single()

    fun keys(rows: List<Item>) = rows.map { it.key }
}
