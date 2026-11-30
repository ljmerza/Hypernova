package com.prudnikweb.hypernova.data

/** Builders shared by the build tests. */
object ItemsFixtures {
    const val SESSION = "s1"
    const val NOW = 1_000_000L

    fun user(id: String, ts: Long = 0, text: String = "hi") = PostRecord.Mine(id, ts, text)
    fun assistant(id: String, text: String = "ok", streaming: Boolean = false, ts: Long = 0) = PostRecord.Reply(id, ts, text, streaming)
    fun thinking(id: String, ts: Long = 0, chars: Int = 10) = PostRecord.Musing(id, ts, chars)
    fun notice(id: String, text: String = "note", tone: String = "plain", command: String? = null, blocker: String? = null) =
        PostRecord.Alert(id, 0, text, tone, slashCall = command, holdup = blocker)

    fun tool(
        id: String,
        name: String = "Read",
        summary: String? = null,
        input: Map<String, String> = emptyMap(),
        status: String = "finished",
        output: String? = null,
        exitCode: Int? = null,
        durationMs: Long? = null,
        diff: PatchRecord? = null,
        path: String? = null,
        toolUseId: String? = null,
        ts: Long = 0,
    ) = PostRecord.Call(id, ts, toolUseId, name, summary, input, status, output, exitCode, durationMs, diff, path)

    fun approvalEvent(id: String, approvalId: String, summary: String? = "Bash: ls", resolution: String? = null, ts: Long = NOW) =
        PostRecord.Permit(id, ts, approvalId, summary, resolution)

    fun approval(
        id: String,
        sessionId: String = SESSION,
        kind: String = "call",
        toolName: String = "Bash",
        summary: String = "Bash: ls",
        input: Map<String, String> = mapOf("command" to "ls"),
        agentId: String? = null,
        agentLabel: String? = null,
        edits: List<Pair<String, String>> = emptyList(),
        reason: String? = null,
    ) = PermitRecord(
        ref = id, chatRef = sessionId, madeTime = 0, lapseTime = null, category = kind, function = toolName,
        gist = summary, toolArgs = input, cause = reason, canRemember = true, inquiries = emptyList(), proposal = null,
        workerRef = agentId, workerCaption = agentLabel, changePairs = edits,
    )

    fun agent(
        id: String,
        toolUseId: String? = null,
        parent: String? = null,
        workflowId: String? = null,
        status: String = "in_flight",
        startedAt: Long = 0,
    ) = WorkerRecord(
        id, SESSION, toolUseId, parent, workflowId, null, "label-$id", "general", null, false, status, null,
        startedAt, null, startedAt, null, null, null,
    )

    fun workflow(id: String, toolUseId: String? = null, status: String = "in_flight", startedAt: Long = 0) =
        PipelineRecord(id, SESSION, toolUseId, "wf-$id", null, status, emptyList(), 0, 0, 0, startedAt, null, null, null)

    fun board(agents: List<WorkerRecord> = emptyList(), workflows: List<PipelineRecord> = emptyList()) =
        WorkerBoard(agents.associateBy { it.ref }, workflows.associateBy { it.ref })

    fun build(
        events: List<PostRecord>,
        approvals: Map<String, PermitRecord> = emptyMap(),
        resolved: Map<String, Decided> = emptyMap(),
        answered: Map<String, Settlement> = emptyMap(),
        cwd: String? = null,
        now: Long = NOW,
        settled: Boolean = false,
        cache: Posts.Memo? = null,
        active: Boolean = true,
        board: WorkerBoard = WorkerBoard.Nothing,
        orphans: Boolean = true,
    ): List<Post> = Posts.assemble(
        events = events, approvals = approvals, resolved = resolved, answered = answered, sessionId = SESSION,
        cwd = cwd, now = now, settled = settled, cache = cache, active = active, board = board, orphans = orphans,
    )

    fun one(event: PostRecord, cwd: String? = null, active: Boolean = true, now: Long = NOW): Post =
        build(listOf(event), cwd = cwd, active = active, now = now).single()

    fun keys(rows: List<Post>) = rows.map { it.rowId }
}
