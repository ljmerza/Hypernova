package com.prudnikweb.hypernova.data


object ChatRowsFixtures {
    const val SESSION = "sess-7f3"
    const val CWD = "/srv/garden"

    fun user(id: String, ts: Long = 1_000, text: String = "water the ferns", command: ShortcutCall? = null) =
        PostRecord.Mine(id, ts, text, slashCall = command)

    fun assistant(id: String, text: String, streaming: Boolean = false, ts: Long = 2_000) =
        PostRecord.Reply(id, ts, text, streaming)

    fun thinking(id: String, ts: Long, chars: Int = 42) = PostRecord.Musing(id, ts, chars)

    fun notice(id: String, text: String, tone: String = "plain", command: String? = null, ts: Long = 3_000, blocker: String? = null) =
        PostRecord.Alert(id, ts, text, tone, slashCall = command, holdup = blocker)

    fun tool(
        id: String,
        name: String,
        status: String = "finished",
        summary: String? = null,
        input: Map<String, String> = emptyMap(),
        output: String? = null,
        exitCode: Int? = null,
        durationMs: Long? = null,
        diff: PatchRecord? = null,
        path: String? = null,
        toolUseId: String? = null,
        ts: Long = 5_000,
    ) = PostRecord.Call(id, ts, toolUseId, name, summary, input, status, output, exitCode, durationMs, diff, path)

    fun approvalEvent(id: String, approvalId: String, summary: String? = null, resolution: String? = null, ts: Long = 6_000) =
        PostRecord.Permit(id, ts, approvalId, summary, resolution)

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
    ) = PermitRecord(
        ref = id, chatRef = session, madeTime = 100, lapseTime = null, category = kind, function = toolName,
        gist = summary, toolArgs = input, cause = reason, canRemember = canAlways, inquiries = emptyList(), proposal = null,
        workerRef = agentId, workerCaption = agentLabel, changePairs = edits,
    )

    fun agent(
        id: String,
        toolUseId: String?,
        startedAt: Long = 1_000,
        status: String = "in_flight",
        parent: String? = null,
        workflow: String? = null,
    ) = WorkerRecord(
        id, SESSION, toolUseId, parent, workflow, null, "label-$id", "general", null, false, status, null,
        startedAt, null, startedAt, null, null, null,
    )

    fun workflow(id: String, toolUseId: String?, startedAt: Long = 1_000, status: String = "in_flight") =
        PipelineRecord(id, SESSION, toolUseId, "flow-$id", null, status, emptyList(), 0, 0, 0, startedAt, null, null, null)

    fun rows(
        events: List<PostRecord>,
        approvals: Map<String, PermitRecord> = emptyMap(),
        resolved: Map<String, Decided> = emptyMap(),
        answered: Map<String, Settlement> = emptyMap(),
        now: Long = 100_000,
        settled: Boolean = false,
        cache: Posts.Memo? = null,
        active: Boolean = true,
        board: WorkerBoard = WorkerBoard.Nothing,
        orphans: Boolean = true,
        cwd: String? = CWD,
    ) = Posts.assemble(
        events = events, approvals = approvals, resolved = resolved, answered = answered, sessionId = SESSION,
        cwd = cwd, now = now, settled = settled, cache = cache, active = active, board = board, orphans = orphans,
    )

    fun keys(rows: List<Post>) = rows.map { it.rowId }

    /** Turns "a b c" into "a\nb\nc"; "" stays empty. */
    fun text(spaced: String) = if (spaced.isEmpty()) "" else spaced.split(' ').joinToString("\n")

    fun diff(spec: String): List<PatchLine> = spec.split(',').map { PatchLine(it[0], it.substring(1)) }
}
