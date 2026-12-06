// The hub's chats: each session's transcript (loaded, paged, kept live), its agents, and this device's own
// prompts in it (sent, drawn as copies until the server's own copy arrives, kept on the device while the
// server is away, changed or taken back while they wait). See SPEC.md; NOTES.md explains the layout.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class HubChat(
    private val platform: Platform,
    private val scope: CoroutineScope,
    private val api: Caller,
    private val state: HubState,
    private val failures: HubFailures,
    private val offline: Outbox,
    private val clock: () -> Long,
    private val toast: (String) -> Unit,
    private val link: () -> ReachState,
    private val start: suspend (ChatOrder) -> Result<String>,
) {
    // ═══ Types ═══════════════════════════════════════════════════════════════════════════════════════

    /** A copy's stage (SPEC 4, "The copies"). */
    internal enum class Stage { OnWay, Posted, Queued, Settled }

    /**
     * A copy of a prompt this device sent, drawn until the server's own copy arrives. Immutable: a session's
     * copies are one observable list, replaced on every change. [row] is the base row (its status is set when drawn).
     */
    internal data class Copy(
        val key: String,
        val n: Int,
        val row: Post.Mine,
        val sentAt: Long,
        /** The id of the event it follows; null when the list was empty. */
        val after: String?,
        /** The server's time when it went, as near as the device can tell. */
        val serverAt: Long,
        /** Typed into a terminal (true), run by the server (false), not decided yet (null). */
        val typed: Boolean?,
        val clientId: String?,
        val seen: Boolean,
        val stage: Stage,
    ) {
        val text: String get() = row.content
        val files: List<Enclosure> get() = row.documents
        val command: ShortcutCall? get() = row.invocation
    }

    /** What happened to a session's list while its history was loading. */
    private sealed interface Op {
        class Arrived(val e: PostRecord) : Op
        class Withdrawn(val id: String) : Op
    }

    /** A send refused or not reached, with what the offline queue needs to know. */
    internal class SendFailed(message: String, val status: Int, val code: String?, val unreached: Boolean) : StationException(message)

    /** What [transcript] was last built from; identity where the spec says identity, else value. */
    private class Built(
        val events: List<PostRecord>, val copies: List<Copy>, val approvals: Any, val resolved: Any, val answered: Any,
        val settled: Boolean, val active: Boolean, val hasTerm: Boolean, val queue: List<UpcomingRecord>, val held: List<UpcomingRecord>,
        val step: Boolean, val board: WorkerBoard, val version: Int, val asides: Any, val queueEdit: Boolean, val cwd: String?,
    ) {
        fun same(o: Built): Boolean =
            events === o.events && copies === o.copies && approvals === o.approvals && resolved === o.resolved &&
                answered === o.answered && settled == o.settled && active == o.active && hasTerm == o.hasTerm &&
                queue == o.queue && held == o.held && step == o.step && board === o.board && version == o.version &&
                asides === o.asides && queueEdit == o.queueEdit && cwd == o.cwd
    }

    /** What an agent's rows were last built from. */
    private class AgentBuilt(
        val events: List<PostRecord>, val running: Boolean, val workflows: Any, val children: Map<String, List<WorkerRecord>>,
        val approvals: Any, val resolved: Any, val answered: Any, val settled: Boolean, val rows: List<Post>,
    )

    /** An agent's transcript as last fetched. */
    private class Kept(val events: List<PostRecord>, val cursor: String?)

    /** One session's chat. Observable where the screens read it. */
    private inner class ChatSlot(val id: String) {
        var events by mutableStateOf<List<PostRecord>>(emptyList(), referentialEqualityPolicy())
        var copies by mutableStateOf<List<Copy>>(emptyList(), referentialEqualityPolicy())
        var board by mutableStateOf(WorkerBoard.Nothing, referentialEqualityPolicy())
        var loading by mutableStateOf(false)
        var error by mutableStateOf<String?>(null)
        var earlier by mutableStateOf(false)
        var loadingEarlier by mutableStateOf(false)

        /** How many events a history load asks for. */
        var limit = FIRST_LIMIT
        var loaded = false
        /** A reload asked for while one ran (after a resync). */
        var again = false
        var ops: MutableList<Op>? = null
        var loadJob: Job? = null
        /** Server user events that already stood in for a copy (once ever). */
        val consumed = HashSet<String>()
        /** When a menu in this session was last answered from this device. */
        var menuAnsweredAt: Long? = null
        val cache = Posts.Memo()
        var built: Built? = null
        var rows: List<Post> = emptyList()
        var timesEvents: List<PostRecord>? = null
        var timesAsides: Any? = null
        var times: ChatTimes = ChatTimes.Empty
    }

    // ═══ State ═══════════════════════════════════════════════════════════════════════════════════════

    private val chats = HashMap<String, ChatSlot>()
    private var open: String? = null
    /** Counts copies and "too late" notices. */
    private var counter = 0
    /** The clientIds of this device's sends. */
    private val mine = HashSet<String>()
    /** Held prompts taken back on this device. */
    private val takenBack = HashSet<String>()
    private val postedTimers = HashMap<String, Job>()
    private val leavingTimers = HashMap<String, Job>()
    private val kept = object : LinkedHashMap<String, Kept>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Kept>?): Boolean = size > KEPT_AGENTS
    }
    private val agentRows = HashMap<String, AgentBuilt>()
    private var sendingJob: Job? = null
    private var retryJob: Job? = null

    private fun chat(id: String): ChatSlot = chats.getOrPut(id) { ChatSlot(id) }
    private fun words(key: Str): String = state.words.getString(key)
    private fun away(): Boolean = when (link()) {
        ReachState.Opening, ReachState.Reopening, ReachState.Cut -> true
        else -> false
    }
    private fun isConnected(): Boolean = link() == ReachState.Open

    // ═══ 1. A session's events ══════════════════════════════════════════════════════════════════════

    fun opened(id: String) {
        open = id
        val c = chat(id)
        if (!c.loaded && c.loadJob?.isActive != true) load(c)
    }

    fun snapshotApplied() {
        for (c in chats.values) if (c.id != open) c.loaded = false
    }

    fun resynced() {
        val id = open ?: return
        val c = chat(id)
        if (c.loadJob?.isActive == true) c.again = true else load(c)
    }

    fun reloadTranscript(id: String) {
        val c = chat(id)
        c.error = null
        if (c.loadJob?.isActive != true) load(c)
    }

    fun loadingTranscript(id: String): Boolean = chat(id).loading
    fun transcriptError(id: String): String? = chat(id).error
    fun hasEarlier(id: String): Boolean = chat(id).earlier
    fun loadingEarlier(id: String): Boolean = chat(id).loadingEarlier

    private fun cap(c: ChatSlot): Int = maxOf(LIVE_CAP, c.limit + STEP)

    private fun load(c: ChatSlot) {
        c.error = null
        c.loading = true
        c.loaded = true
        c.again = false
        c.ops = ArrayList()
        loadBoard(c)
        val n = c.limit
        c.loadJob = scope.launch {
            try {
                val answer = api.get("/api/chats/${c.id}/posts?most=$n&tail=8192", HISTORY_MAX)
                val history = withContext(Dispatchers.Default) { answer.optJSONArray("posts").eachChild { Decode.post(it) } }
                var list: List<PostRecord> = history
                for (op in c.ops.orEmpty()) list = when (op) {
                    is Op.Arrived -> applied(list, op.e, cap(c))
                    is Op.Withdrawn -> withoutEvents(list, listOf(op.id))
                }
                c.ops = null
                c.earlier = history.size >= n
                c.events = list
                c.error = null
                c.loading = false
                afterHistory(c)
            } catch (e: CancellationException) {
                c.ops = null
                c.loading = false
                throw e
            } catch (e: Throwable) {
                c.ops = null
                c.loading = false
                c.loaded = false
                val a = Http.problemOf(e)
                if (a.issue == Issue.Unenrolled) {
                    failures.failure(e, Str.fault_past)
                } else {
                    val said = failures.said(a, Str.fault_past)
                    c.error = said
                    if (c.events.isNotEmpty()) toast(said)
                }
            }
            if (c.again) {
                c.again = false
                load(c)
            }
        }
    }

    /** After a history load: the server's copies, the unsent notices, the warnings, in that order. */
    private fun afterHistory(c: ChatSlot) {
        for (e in c.events.toList()) if (e is PostRecord.Mine) serverCopy(c, e)
        for (e in c.events.toList()) if (e is PostRecord.Alert && e.notDelivered != null) unsent(c, e)
        for (e in c.events.toList()) if (e is PostRecord.Alert && isWarning(e)) warning(c, e)
    }

    fun loadEarlier(id: String) {
        val c = chat(id)
        if (c.loadingEarlier || c.loadJob?.isActive == true) return
        c.loadingEarlier = true
        val n = c.limit + STEP
        scope.launch {
            try {
                val answer = api.get("/api/chats/$id/posts?most=$n&tail=8192", HISTORY_MAX)
                val got = withContext(Dispatchers.Default) { answer.optJSONArray("posts").eachChild { Decode.post(it) } }
                c.events = merged(c.events, got)
                c.limit = n
                c.earlier = got.size >= n
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(failures.failure(e, Str.fault_past).message.orEmpty())
            } finally {
                c.loadingEarlier = false
            }
        }
    }

    /** "Show earlier"'s answer merged with what's shown (SPEC 1). */
    private fun merged(shown: List<PostRecord>, got: List<PostRecord>): List<PostRecord> {
        if (shown.isEmpty()) return got
        val first = shown.first().ref
        val at = got.indexOfFirst { it.ref == first }
        if (at >= 0) return got.subList(0, at) + shown
        val ids = got.mapTo(HashSet()) { it.ref }
        val since = got.lastOrNull()?.stamp ?: 0L
        return got + shown.filter { it.ref !in ids && it.stamp >= since }
    }

    fun event(sessionId: String, e: PostRecord) {
        val c = chat(sessionId)
        c.ops?.add(Op.Arrived(e))
        c.events = applied(c.events, e, cap(c))
        when {
            e is PostRecord.Mine -> serverCopy(c, e)
            e is PostRecord.Alert && e.notDelivered != null -> unsent(c, e)
            e is PostRecord.Alert && isWarning(e) -> warning(c, e)
        }
    }

    fun eventWithdrawn(sessionId: String, id: String) {
        val c = chat(sessionId)
        c.ops?.add(Op.Withdrawn(id))
        c.events = withoutEvents(c.events, listOf(id))
    }

    /** [list] with [e] in it: replacing the same id (looked for from the end), else at the end; the newest [cap] kept. */
    private fun applied(list: List<PostRecord>, e: PostRecord, cap: Int): List<PostRecord> {
        val i = list.indexOfLast { it.ref == e.ref }
        val next = if (i >= 0) list.toMutableList().also { it[i] = e } else list + e
        return if (next.size > cap) ArrayList(next.subList(next.size - cap, next.size)) else next
    }

    // ═══ 2. What the screens draw ═══════════════════════════════════════════════════════════════════

    fun transcript(id: String): List<Post> {
        val c = chat(id)
        val events = c.events
        val copies = c.copies
        val asides = Asides.of(id)
        val w = state.wire(id)
        val s = state.session(id)
        val active = s == null || s.stage == ChatStage.Busy || s.stage == ChatStage.Launching || s.stage == ChatStage.YourTurn
        val hasTerm = w?.tty != null
        val approvals = state.approvals
        val resolved = state.resolved
        val answered = state.answered
        val key = Built(
            events, copies, approvals, resolved, answered, state.settled, active, hasTerm,
            w?.upcoming.orEmpty(), w?.held.orEmpty(), hasTerm || (s?.startedIn ?: w?.startedIn) == "tty", c.board,
            offline.layoutNo, asides, w?.queueEdit == true, w?.workFolder ?: s?.workFolder,
        )
        val last = c.built
        if (last != null && last.same(key)) return c.rows
        val withAsides = if (asides.isEmpty()) events else Asides.into(events, asides)
        val rows = Posts.assemble(
            withAsides, approvals, resolved, answered, id, key.cwd, clock(),
            settled = key.settled, cache = c.cache, active = active, board = key.board,
        )
        val out = ArrayList<Post>(rows.size + copies.size + 8)
        placed(c, rows, withAsides, key, out)
        out.addAll(Held.items(key.held, events, key.queue))
        offline.forChat(id).forEach { out.add(it.post()) }
        c.built = key
        c.rows = out
        return out
    }

    /** The rows with this device's copies placed among them, then the queue tail (SPEC 4, "Where they're drawn"). */
    private fun placed(c: ChatSlot, rows: List<Post>, events: List<PostRecord>, key: Built, out: MutableList<Post>) {
        val copies = key.copies
        val queue = key.queue
        val tail = ArrayList<Post>()
        val queuedCopies = copies.filter { it.stage == Stage.Queued }
        if (queue.isNotEmpty() || queuedCopies.isNotEmpty()) {
            val matched = matchQueue(queue, copies)
            val matchedKeys = matched.filterNotNull().mapTo(HashSet()) { it.key }
            queuedCopies.filter { it.seen && it.key !in matchedKeys }.forEach { tail.add(rowOf(it, null)) }
            for ((i, q) in queue.withIndex()) {
                val m = matched[i]
                if (m != null) {
                    if (m.stage == Stage.Queued) tail.add(rowOf(m, if (key.queueEdit) q.ref else null))
                } else if ((q.sendRef == null || q.sendRef !in mine) && !delivered(q, key.events)) {
                    tail.add(
                        Post.Mine(
                            "queued:${q.ref}", q.content, if (key.step) Delivery.UpcomingStep else Delivery.UpcomingReply, q.documents,
                            if (q.documents.isEmpty()) ShortcutCall.fromText(q.content) else null,
                            queueId = if (key.queueEdit) q.ref else null,
                        ),
                    )
                }
            }
            queuedCopies.filter { !it.seen && it.key !in matchedKeys }.forEach { tail.add(rowOf(it, null)) }
        }
        val rest = if (tail.isEmpty()) copies else copies.filter { it.stage != Stage.Queued }
        val inPlace = rest.filter { it.typed == true || (it.typed == null && key.hasTerm) }
        val atEnd = rest.filter { it !in inPlace }
        if (inPlace.isEmpty()) {
            out.addAll(rows)
        } else {
            val index = HashMap<String, Int>(events.size * 2)
            events.forEachIndexed { i, e -> index[e.ref] = i }
            val anchored = inPlace.map { it to anchorIn(events, index, it) }.sortedWith(compareBy({ it.second }, { it.first.n }))
            var next = 0
            for (r in rows) {
                val pos = index[r.rowId] ?: Int.MAX_VALUE
                while (next < anchored.size && anchored[next].second < pos) out.add(rowOf(anchored[next++].first, null))
                out.add(r)
            }
            while (next < anchored.size) out.add(rowOf(anchored[next++].first, null))
        }
        atEnd.sortedBy { it.n }.forEach { out.add(rowOf(it, null)) }
        out.addAll(tail)
    }

    /** Where an in-place copy goes: after the event it follows, else the last stamped at or before its server time, else -1. */
    private fun anchorIn(events: List<PostRecord>, index: Map<String, Int>, c: Copy): Int {
        c.after?.let { index[it] }?.let { return it }
        return events.indexOfLast { it.stamp <= c.serverAt }
    }

    private fun anchorIndex(events: List<PostRecord>, c: Copy): Int {
        val a = c.after?.let { id -> events.indexOfLast { it.ref == id } } ?: -1
        return if (a >= 0) a else events.indexOfLast { it.stamp <= c.serverAt }
    }

    private fun rowOf(c: Copy, queueId: String?): Post.Mine {
        val status = when (c.stage) {
            Stage.OnWay, Stage.Posted -> Delivery.Delivering
            Stage.Queued -> if (c.typed == false) Delivery.UpcomingReply else Delivery.UpcomingStep
            Stage.Settled -> null
        }
        return if (c.row.delivery == status && c.row.queueId == queueId) c.row else c.row.copy(delivery = status, queueId = queueId)
    }

    fun chatTimes(id: String): ChatTimes {
        val c = chat(id)
        val events = c.events
        val asides = Asides.of(id)
        if (c.timesEvents === events && c.timesAsides === asides) return c.times
        c.times = ChatTimes.of(if (asides.isEmpty()) events else Asides.into(events, asides))
        c.timesEvents = events
        c.timesAsides = asides
        return c.times
    }

    fun sending(id: String): Boolean = chat(id).copies.any { it.stage == Stage.OnWay || it.stage == Stage.Posted }

    // ═══ 3. Agents ══════════════════════════════════════════════════════════════════════════════════

    fun agents(sessionId: String): WorkerBoard = chat(sessionId).board

    fun agentChanged(a: WorkerRecord, superseded: Boolean) {
        val c = chat(a.chatRef)
        c.board = if (superseded) c.board.minus(a.ref) else c.board.plus(a)
    }

    fun workflowChanged(w: PipelineRecord) {
        val c = chat(w.chatRef)
        c.board = c.board.plus(w)
    }

    fun shellChanged(s: WShell) {
        val c = chat(s.sessionId)
        c.board = c.board.plus(s)
    }

    private fun loadBoard(c: ChatSlot) {
        scope.launch {
            try {
                val answer = api.get("/api/chats/${c.id}/workers", BOARD_MAX)
                val loaded = withContext(Dispatchers.Default) {
                    WorkerBoard(
                        answer.optJSONArray("workers").eachChild { Decode.worker(it) }.associateBy { it.ref },
                        answer.optJSONArray("pipelines").eachChild { Decode.pipeline(it) }.associateBy { it.ref },
                        answer.optJSONArray("processes").eachChild { Decode.shell(it) }.associateBy { it.id },
                    )
                }
                val now = c.board
                val agents = LinkedHashMap(loaded.workers)
                for ((id, a) in now.workers) {
                    val l = loaded.workers[id]
                    if (l == null || a.recentTime > l.recentTime || (!a.inFlight && l.inFlight)) agents[id] = a
                }
                val workflows = LinkedHashMap(loaded.pipelines)
                for ((id, w) in now.pipelines) {
                    val l = loaded.pipelines[id]
                    if (l == null || (!w.inFlight && l.inFlight)) workflows[id] = w
                }
                val shells = LinkedHashMap(loaded.shells)
                for ((id, s) in now.shells) {
                    val l = loaded.shells[id]
                    if (l == null || (!s.running && l.running)) shells[id] = s
                }
                c.board = WorkerBoard(agents, workflows, shells)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (Http.problemOf(e).issue == Issue.Unenrolled) failures.failure(e, Str.fault_worker)
            }
        }
    }

    suspend fun agentEvents(sessionId: String, agentId: String): Result<List<PostRecord>> {
        val k = sessionId + "\u0000" + agentId
        val have = kept[k]
        val running = chat(sessionId).board.workers[agentId]?.inFlight == true
        val cursor = have?.cursor?.takeIf { it.isNotBlank() }
        var path = "/api/chats/$sessionId/workers/${Caller.escape(agentId)}/posts?most=$AGENT_LIMIT"
        val after = running && cursor != null
        if (after) path += "&fromMark=${Caller.escape(cursor)}"
        return try {
            val answer = api.get(path, HISTORY_MAX)
            if (answer.optBoolean("launching")) {
                kept.remove(k)
                return Result.failure(AgentStarting())
            }
            val got = withContext(Dispatchers.Default) { answer.optJSONArray("posts").eachChild { Decode.post(it) } }
            // Asked without a cursor, the answer is the whole transcript whatever it says.
            val whole = have == null || !after || !answer.has("whole") || answer.optBoolean("whole")
            val list = when {
                whole -> got
                got.isEmpty() -> have!!.events
                else -> {
                    val next = have!!.events.toMutableList()
                    for (e in got) {
                        val i = next.indexOfLast { it.ref == e.ref }
                        if (i >= 0) next[i] = e else next.add(e)
                    }
                    if (next.size > AGENT_CAP) listOf(next.first()) + next.subList(next.size - (AGENT_CAP - 1), next.size) else next
                }
            }
            val nextCursor = (answer.opt("pageMark") as? String) ?: have?.cursor
            kept[k] = Kept(list, nextCursor)
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(failures.failure(e, Str.fault_worker))
        }
    }

    fun agentTranscript(sessionId: String, agentId: String, events: List<PostRecord>): List<Post> {
        val board = chat(sessionId).board
        val running = board.workers[agentId]?.inFlight == true
        val approvals = state.approvals
        val resolved = state.resolved
        val answered = state.answered
        val settled = state.settled
        val k = sessionId + "\u0000" + agentId
        val last = agentRows[k]
        val children = board.underlings
        if (last != null && last.events === events && last.running == running && last.workflows === board.pipelines &&
            last.children == children && last.approvals === approvals && last.resolved === resolved &&
            last.answered === answered && last.settled == settled
        ) return last.rows
        val w = state.wire(sessionId)
        val rows = Posts.assemble(
            events, approvals.filterValues { it.workerRef == agentId }, resolved, answered, sessionId, w?.workFolder ?: state.session(sessionId)?.workFolder,
            clock(), settled = settled, active = running, board = board, orphans = false,
        )
        if (agentRows.size >= AGENT_ROWS && k !in agentRows) agentRows.clear()
        agentRows[k] = AgentBuilt(events, running, board.pipelines, children, approvals, resolved, answered, settled, rows)
        return rows
    }

    // ═══ 4. This device's prompts ═══════════════════════════════════════════════════════════════════

    suspend fun send(sessionId: String, text: String, files: List<Enclosure> = emptyList(), replace: Boolean = false): Result<String> {
        val t = text.trim()
        if (t.isEmpty() && files.isEmpty()) return Result.success(sessionId)
        if (away() && !replace) {
            wait(sessionId, t, files, UUID.randomUUID().toString())
            return Result.success(sessionId)
        }
        val clientId = UUID.randomUUID().toString()
        val r = sendNow(sessionId, t, files, replace, clientId)
        val e = r.exceptionOrNull()
        if (e is SendFailed && e.unreached && !replace) {
            wait(sessionId, t, files, clientId)
            if (isConnected()) {
                retryJob?.cancel()
                retryJob = scope.launch {
                    delay(RETRY_MS)
                    if (isConnected()) startSending()
                }
            }
            return Result.success(sessionId)
        }
        return r
    }

    private fun wait(sessionId: String, text: String, files: List<Enclosure>, id: String) {
        val w = state.wire(sessionId)
        val s = state.session(sessionId)
        offline.put(sessionId, text, files, cwd = w?.workFolder ?: s?.workFolder, mode = w?.askMode ?: s?.permissionLevel, id = id)
    }

    /** Sends a prompt now under [clientId], drawing its copy meanwhile (SPEC 4, "Sending now"). */
    private suspend fun sendNow(sessionId: String, text: String, files: List<Enclosure>, replace: Boolean, clientId: String): Result<String> {
        val c = chat(sessionId)
        val now = clock()
        val n = ++counter
        val copy = Copy(
            key = "local-$n", n = n,
            row = Post.Mine("local-$n", text, Delivery.Delivering, files, if (files.isEmpty()) ShortcutCall.fromText(text) else null, deliveredAt = now),
            sentAt = now, after = c.events.lastOrNull()?.ref, serverAt = serverNow(c), typed = null, clientId = clientId,
            seen = false, stage = Stage.OnWay,
        )
        mine += clientId
        c.copies = c.copies + copy
        val hadTerm = state.wire(sessionId)?.tty != null
        val body = JSONObject().put("content", text).put("sendRef", clientId)
        if (files.isNotEmpty()) body.put("uploads", JSONArray(files.map { it.location }))
        if (replace) body.put("overwrite", true) else body.put("park", true)
        val answer = try {
            api.send("/api/chats/$sessionId/say", body)
        } catch (e: CancellationException) {
            drop(c, copy.key)
            throw e
        } catch (e: Throwable) {
            drop(c, copy.key)
            return Result.failure(sendFailure(e))
        }
        val s = state.sessionFrom(answer)
        val resultId = s?.ref ?: sessionId
        when {
            answer.optBoolean("wasParked") -> drop(c, copy.key)
            s != null && s.ref != sessionId -> drop(c, copy.key)
            else -> landed(c, copy.key, hadTerm, s, answer)
        }
        return Result.success(resultId)
    }

    private fun sendFailure(e: Throwable): StationException {
        val a = Http.problemOf(e)
        val err = a.trouble
        val pending = err?.opt("unsentText") as? String
        if (a.causeWord == "unsent_text" && pending != null) return TtyBusy(e.message.orEmpty(), pending)
        val to = (err?.opt("nowIn") as? String)?.takeIf { it.isNotBlank() }
        if (a.causeWord == "moved_on" && to != null) {
            return ChatMoved(a.sentence?.takeIf { it.isNotBlank() } ?: words(Str.engine_went_on), to)
        }
        val f = failures.failure(e, Str.fault_deliver)
        return SendFailed(f.message.orEmpty(), a.httpCode, a.causeWord, a.issue == Issue.NoRoute || a.issue == Issue.Offline)
    }

    /** The request came back for a copy that wasn't held or forked (SPEC 4, "When the request comes back"). */
    private fun landed(c: ChatSlot, key: String, hadTerm: Boolean, answered: ChatRecord?, answer: JSONObject) {
        val cur = c.copies.firstOrNull { it.key == key } ?: return
        val w = answered ?: state.wire(c.id)
        val typed = hadTerm || w?.tty != null
        val queued = if (answer.has("addedToUpcoming")) answer.optBoolean("addedToUpcoming") else !typed && (w?.waitingCount ?: 0) > 0
        if (queued) {
            change(c, key) { it.copy(typed = typed, stage = Stage.Queued) }
            watchQueue(c)
            return
        }
        val menuNow = w?.dialog != null
        val menuAnswered = c.menuAnsweredAt?.let { it >= cur.sentAt } == true
        val warned = typed && warnedAfter(c, cur)
        if (typed && (menuNow || menuAnswered || warned)) {
            change(c, key) { it.copy(typed = true, stage = Stage.Settled) }
            return
        }
        change(c, key) { it.copy(typed = typed, stage = Stage.Posted) }
        postedTimers.remove(key)?.cancel()
        postedTimers[key] = scope.launch {
            delay(POSTED_MS)
            postedTimers.remove(key)
            change(c, key) { if (it.stage == Stage.Posted) it.copy(stage = Stage.Settled) else it }
        }
    }

    private fun warnedAfter(c: ChatSlot, cp: Copy): Boolean {
        val events = c.events
        for (i in events.indices) {
            val e = events[i]
            if (e is PostRecord.Alert && isWarning(e) && loggedAfter(events, i, cp)) return true
        }
        return false
    }

    /** The server's time now as near as the device can tell. */
    private fun serverNow(c: ChatSlot): Long =
        maxOf(c.events.maxOfOrNull { it.stamp } ?: 0L, state.wire(c.id)?.recentTime ?: 0L)

    private fun change(c: ChatSlot, key: String, f: (Copy) -> Copy?) {
        val list = c.copies
        val i = list.indexOfFirst { it.key == key }
        if (i < 0) return
        val next = f(list[i])
        if (next === list[i]) return
        c.copies = if (next == null) list.filterIndexed { j, _ -> j != i } else list.toMutableList().also { it[i] = next }
        if (next == null || next.stage == Stage.Settled) cancelTimers(key)
    }

    private fun drop(c: ChatSlot, key: String) = change(c, key) { null }

    private fun cancelTimers(key: String) {
        postedTimers.remove(key)?.cancel()
        leavingTimers.remove(key)?.cancel()
    }

    /** [cp] settled where the chat is now: it follows the last event, at the server's time now. */
    private fun settleHere(c: ChatSlot, key: String) =
        change(c, key) { it.copy(stage = Stage.Settled, after = c.events.lastOrNull()?.ref, serverAt = serverNow(c)) }

    /** Whether the event at [idx] was logged after [cp] went. */
    private fun loggedAfter(events: List<PostRecord>, idx: Int, cp: Copy): Boolean {
        val a = cp.after?.let { id -> events.indexOfLast { it.ref == id } } ?: -1
        return if (a >= 0) idx > a else events[idx].stamp > cp.serverAt
    }

    // ── The server's copy ──

    private fun serverCopy(c: ChatSlot, e: PostRecord.Mine) {
        if (e.ref in c.consumed) return
        val copies = c.copies
        if (copies.isEmpty()) return
        val events = c.events
        val idx = events.indexOfLast { it.ref == e.ref }
        if (idx < 0) return
        val found = if (e.sendRef != null) {
            copies.firstOrNull { it.clientId == e.sendRef }
        } else {
            val known = knownShortcuts(state.wire(c.id)?.workFolder ?: state.session(c.id)?.workFolder)
            val all = copies.filter { matches(it, e, events, idx, known) }
            all.firstOrNull { it.stage != Stage.Settled } ?: all.firstOrNull()
        } ?: return
        c.consumed += e.ref
        c.copies = copies.mapNotNull { o ->
            when {
                o.key == found.key -> null
                o.n > found.n && anchorIndex(events, o) < idx -> o.copy(after = e.ref, serverAt = maxOf(o.serverAt, e.stamp))
                else -> o
            }
        }
        cancelTimers(found.key)
    }

    private fun matches(cp: Copy, e: PostRecord.Mine, events: List<PostRecord>, idx: Int, known: List<Shortcut>?): Boolean {
        if (cp.files.map { it.location } != e.documents.map { it.location }) return false
        if (!sameSentText(cp.text, e.content) && !sameCommandText(cp, e, known)) return false
        if (!loggedAfter(events, idx, cp)) return false
        if (cp.stage == Stage.Settled && e.stamp - cp.serverAt > LATE_MS) {
            for (j in 0 until idx) if (events[j] is PostRecord.Mine && loggedAfter(events, j, cp)) return false
        }
        return true
    }

    private fun sameCommandText(cp: Copy, e: PostRecord.Mine, known: List<Shortcut>?): Boolean {
        val a = cp.command ?: return false
        val b = e.slashCall ?: (if (e.documents.isEmpty()) ShortcutCall.fromText(e.content) else null) ?: return false
        if (a.shell || b.shell) return false
        if (spaced(a.arguments) != spaced(b.arguments)) return false
        return sameShortcut(a.name.removePrefix("/"), b.name.removePrefix("/"), known)
    }

    // ── Watching the queue ──

    fun published() {
        for (c in chats.values.toList()) {
            if (c.copies.isEmpty()) continue
            watchQueue(c)
            if (state.wire(c.id)?.dialog != null && c.copies.any(::landing)) land(c)
        }
    }

    private fun landing(cp: Copy): Boolean =
        cp.typed == true && (cp.stage == Stage.Posted || (cp.stage == Stage.Queued && !cp.seen && cp.command != null))

    /** Every landing copy settles: queued ones where they are now, posted ones as they are. */
    private fun land(c: ChatSlot, only: (Copy) -> Boolean = { true }) {
        for (cp in c.copies.toList()) {
            if (!landing(cp) || !only(cp)) continue
            if (cp.stage == Stage.Queued) settleHere(c, cp.key) else change(c, cp.key) { it.copy(stage = Stage.Settled) }
        }
    }

    fun menuAnswered(sessionId: String) {
        val c = chat(sessionId)
        c.menuAnsweredAt = clock()
        land(c)
    }

    private fun busy(w: ChatRecord?): Boolean = w != null && (w.condition == "busy" || w.condition == "launching" || w.condition == "your_turn")

    private fun watchQueue(c: ChatSlot) {
        if (c.copies.none { it.stage == Stage.Posted || it.stage == Stage.Queued }) return
        val w = state.wire(c.id)
        val matched = matchQueue(w?.upcoming.orEmpty(), c.copies).filterNotNull().mapTo(HashSet()) { it.key }
        val list = c.copies
        var changed = false
        val next = list.map { cp ->
            when {
                cp.stage == Stage.Posted && cp.key in matched -> { changed = true; cp.copy(stage = Stage.Queued, seen = true) }
                cp.stage == Stage.Queued && cp.key in matched -> {
                    leavingTimers.remove(cp.key)?.cancel()
                    if (cp.seen) cp else { changed = true; cp.copy(seen = true) }
                }
                else -> cp
            }
        }
        if (changed) c.copies = next
        for (cp in next) {
            if (cp.stage == Stage.Posted && cp.key in matched) postedTimers.remove(cp.key)?.cancel()
            if (cp.stage != Stage.Queued || cp.key in matched || leavingTimers[cp.key]?.isActive == true) continue
            val wait = when {
                cp.seen -> SEEN_LEAVE_MS
                !busy(w) -> UNSEEN_LEAVE_MS
                else -> continue
            }
            val key = cp.key
            leavingTimers[key] = scope.launch {
                delay(wait)
                leavingTimers.remove(key)
                val now = c.copies.firstOrNull { it.key == key } ?: return@launch
                if (now.stage != Stage.Queued) return@launch
                val w2 = state.wire(c.id)
                val stillOut = w2 == null || matchQueue(w2.upcoming, c.copies).none { it?.key == key }
                if (w2 == null || (stillOut && (now.seen || !busy(w2)))) settleHere(c, key)
            }
        }
    }

    /** Each queue entry's copy, or null (SPEC 4, "Matching queue entries to copies"). */
    private fun matchQueue(queue: List<UpcomingRecord>, copies: List<Copy>): Array<Copy?> {
        val out = arrayOfNulls<Copy>(queue.size)
        if (queue.isEmpty() || copies.isEmpty()) return out
        val used = HashSet<String>()
        for ((i, q) in queue.withIndex()) {
            val id = q.sendRef ?: continue
            val cp = copies.firstOrNull { it.clientId == id } ?: continue
            out[i] = cp
            used += cp.key
        }
        for ((i, q) in queue.withIndex()) {
            if (q.sendRef != null) continue
            val qn = normal(q.content)
            val paths = q.documents.map { it.location }
            val cut = q.content.endsWith("…") && q.content.length >= QUEUE_CUT
            val head = if (cut) normal(q.content.removeSuffix("…")).trimEnd() else null
            val cp = copies.firstOrNull {
                it.key !in used && it.stage != Stage.Settled && it.files.map { f -> f.location } == paths &&
                    (normal(it.text) == qn || (head != null && normal(it.text).startsWith(head)))
            } ?: continue
            out[i] = cp
            used += cp.key
        }
        return out
    }

    private fun delivered(q: UpcomingRecord, events: List<PostRecord>): Boolean {
        val qn = normal(q.content)
        for (e in events.takeLast(DELIVERED_WINDOW)) {
            if (e !is PostRecord.Mine) continue
            if (q.sendRef != null) {
                if (e.sendRef == q.sendRef) return true
            } else if (e.stamp >= q.moment - DELIVERED_SLACK_MS && normal(e.content) == qn) {
                return true
            }
        }
        return false
    }

    // ── Warnings and unsent notices ──

    private fun isWarning(e: PostRecord.Alert): Boolean = (e.mood == "alert" || e.mood == "broke") && e.slashCall == null && e.notDelivered == null

    private fun warning(c: ChatSlot, e: PostRecord.Alert) {
        val events = c.events
        val idx = events.indexOfLast { it.ref == e.ref }
        if (idx < 0) return
        land(c) { loggedAfter(events, idx, it) }
    }

    private fun unsent(c: ChatSlot, e: PostRecord.Alert) {
        val u = e.notDelivered ?: return
        val events = c.events
        val idx = events.indexOfLast { it.ref == e.ref }
        val gone = ArrayList<Copy>()
        for (p in u.drafts) {
            val list = c.copies
            val cp = if (p.sendRef != null) {
                list.firstOrNull { it.clientId == p.sendRef }
            } else {
                val pn = normal(p.content)
                list.firstOrNull { it.stage == Stage.Queued && normal(it.text) == pn && (idx < 0 || loggedAfter(events, idx, it)) }
            } ?: continue
            drop(c, cp.key)
            gone += cp
        }
        if (gone.isEmpty()) return
        for (cp in gone) {
            if (cp.text.isNotBlank()) EncloseDrafts.handBack(c.id, cp.text)
            if (cp.files.isNotEmpty()) {
                EncloseDrafts.putBack(c.id, cp.files.map { f ->
                    DraftDocument(EncloseDrafts.freshId(), f.name, f.picture).also {
                        it.upload = f
                        it.preview = platform.thumbOf(f.location)
                    }
                })
            }
        }
        toast(words(if (u.cameBack) Str.upcoming_returned else Str.upcoming_lost))
    }

    // ── Held prompts leaving ──

    fun sessionUpdated(old: ChatRecord, new: ChatRecord) {
        val left = Held.left(old.held, new.held, takenBack)
        if (left.isEmpty()) return
        val c = chat(new.ref)
        for (h in left) {
            val cid = h.sendRef
            if (cid != null && c.events.takeLast(DELIVERED_WINDOW).any { it is PostRecord.Mine && it.sendRef == cid }) continue
            if (cid != null) mine += cid
            val n = ++counter
            val key = "local-$n"
            val now = clock()
            val cp = Copy(
                key = key, n = n,
                row = Held.item(h).copy(rowId = key, delivery = Delivery.Delivering, heldId = null, deliveredAt = now),
                sentAt = now, after = c.events.lastOrNull()?.ref,
                serverAt = maxOf(c.events.maxOfOrNull { it.stamp } ?: 0L, new.recentTime),
                typed = true, clientId = cid, seen = false, stage = Stage.Posted,
            )
            c.copies = c.copies + cp
            postedTimers[key] = scope.launch {
                delay(HELD_LEFT_MS)
                postedTimers.remove(key)
                change(c, key) { if (it.stage == Stage.Posted) null else it }
            }
        }
        // The queue may show them already (published() ran before they were copies).
        watchQueue(c)
    }

    // ═══ 5. Prompts waiting on the device ═══════════════════════════════════════════════════════════

    fun waiting(sessionId: String): List<Post.Mine> = offline.forChat(sessionId).map { it.post() }
    fun waitingCount(sessionId: String): Int = offline.sizeFor(sessionId)
    fun orphanedPrompts(): List<Post.Mine> = offline.strays().map { it.post() }
    fun editWaiting(waitingId: String, text: String): Boolean = offline.reword(waitingId, text)
    fun removeWaiting(waitingId: String) {
        offline.drop(waitingId)
    }

    fun connected() {
        startSending()
    }

    private fun startSending() {
        if (sendingJob?.isActive == true || !isConnected()) return
        sendingJob = scope.launch { sendRounds() }
    }

    private suspend fun sendRounds() {
        for (round in 1..MAX_ROUNDS) {
            if (!isConnected()) return
            val passed = HashSet<String>()
            var again = false
            while (isConnected()) {
                val w = offline.ready().firstOrNull { it.chatId !in passed } ?: break
                if (!offline.delivering(w.ref)) {
                    passed += w.chatId
                    continue
                }
                val r = try {
                    sendNow(w.chatId, w.content, w.documents, false, w.ref)
                } catch (e: CancellationException) {
                    offline.broke(w.ref)
                    throw e
                }
                val e = r.exceptionOrNull()
                when {
                    e == null -> offline.delivered(w.ref)
                    e is ChatMoved -> {
                        offline.broke(w.ref)
                        passed += w.chatId
                    }
                    e !is SendFailed -> {
                        offline.broke(w.ref)
                        passed += w.chatId
                        again = true
                    }
                    e.status == 404 && e.code == "chat_missing" -> {
                        offline.broke(w.ref)
                        offline.markOver(w.ref)
                    }
                    e.code == "upload_missing" -> {
                        offline.broke(w.ref)
                        // Already without files: the server is refusing something else; don't loop on it.
                        if (w.documents.isEmpty()) passed += w.chatId
                        offline.dropDocuments(w.ref)
                        toast(words(Str.pending_documents_vanished))
                    }
                    e.unreached -> {
                        offline.broke(w.ref)
                        return
                    }
                    else -> {
                        offline.broke(w.ref)
                        passed += w.chatId
                        again = true
                        if (round == 1) toast(e.message.orEmpty())
                    }
                }
            }
            if (!again || round == MAX_ROUNDS) return
            delay(RETRY_MS)
        }
    }

    suspend fun startFromWaiting(waitingId: String): Result<String> {
        val w = offline.get(waitingId) ?: return Result.failure(StationException(words(Str.fault_begin)))
        val cwd = w.workFolder?.takeIf { it.isNotBlank() } ?: return Result.failure(StationException(words(Str.pending_no_folder)))
        if (!offline.delivering(waitingId)) return Result.failure(StationException(words(Str.fault_begin)))
        val r = try {
            start(
                ChatOrder(
                    workspacePath = cwd, createWorkspace = null, firstWords = w.content, backendRef = null, llm = null,
                    askMode = w.permissionLevel ?: "default", documents = w.documents,
                ),
            )
        } catch (e: CancellationException) {
            offline.broke(waitingId)
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
        if (r.isSuccess) offline.delivered(waitingId) else offline.broke(waitingId)
        return r
    }

    // ═══ 6. Changing or taking back a waiting message ═══════════════════════════════════════════════

    fun heldCount(sessionId: String): Int = state.wire(sessionId)?.held?.size ?: 0

    suspend fun editHeld(sessionId: String, heldId: String, text: String): Result<Unit> = try {
        state.sessionFrom(api.replace("/api/chats/$sessionId/parked/$heldId", JSONObject().put("content", text)))
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(failures.failure(e, Str.held_err_edit))
    }

    suspend fun removeHeld(sessionId: String, heldId: String): Result<Unit> = takeBackHeld(sessionId, heldId) { failures.failure(it, Str.held_err_remove) }

    private suspend fun takeBackHeld(sessionId: String, heldId: String, failure: (Throwable) -> Throwable): Result<Unit> {
        takenBack += heldId
        return try {
            state.sessionFrom(api.erase("/api/chats/$sessionId/parked/$heldId"))
            Result.success(Unit)
        } catch (e: CancellationException) {
            takenBack -= heldId
            throw e
        } catch (e: Throwable) {
            takenBack -= heldId
            Result.failure(failure(e))
        }
    }

    /** A server refusal saying it is too late is [WaitingTooLate]; anything else is said with [fallback]. */
    private fun tooLateOrNot(e: Throwable, fallback: Str): Throwable {
        val a = e as? CallerException ?: Http.problemOf(e)
        if (a.causeWord == "parked_missing" || a.causeWord == "no_queued" || a.causeWord == "sending") {
            return WaitingTooLate(a.sentence ?: a.message.orEmpty())
        }
        return failures.failure(e, fallback)
    }

    /** Too late on the device's own queue: this device says so in the chat. */
    private fun tooLate(sessionId: String): Result<Nothing> {
        val c = chat(sessionId)
        val said = words(Str.waiting_too_late)
        val n = ++counter
        c.events = applied(c.events, PostRecord.Alert("local-n-$n", serverNow(c), said, "plain"), cap(c))
        return Result.failure(WaitingTooLate(said))
    }

    suspend fun openWaitingEdit(sessionId: String, item: Post.Mine): Result<WaitingEdit> {
        val waitingId = item.pendingId
        val heldId = item.heldId
        val queueId = item.queueId
        return when {
            waitingId != null ->
                if (offline.startEditing(waitingId)) {
                    Result.success(WaitingEdit(sessionId, offline.get(waitingId)?.content ?: item.content, waitingId, emptyOk = item.documents.isNotEmpty()))
                } else tooLate(sessionId)
            heldId != null -> try {
                try {
                    state.sessionFrom(api.replace("/api/chats/$sessionId/parked/$heldId", JSONObject().put("openForChange", true)))
                } catch (e: CallerException) {
                    if (e.causeWord != "nothing_given") throw e
                }
                Result.success(WaitingEdit(sessionId, item.content, heldId = heldId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(tooLateOrNot(e, Str.held_err_edit))
            }
            queueId != null -> try {
                val c = chat(sessionId)
                val copyKey = queuedCopyOf(c, queueId)
                val answer = api.send("/api/chats/$sessionId/upcoming/$queueId/reopen", JSONObject())
                state.sessionFrom(answer)
                copyKey?.let { drop(c, it) }
                Result.success(
                    WaitingEdit(
                        sessionId, (answer.opt("content") as? String) ?: item.content,
                        heldId = (answer.opt("parkedRef") as? String)?.takeIf { it.isNotBlank() },
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(tooLateOrNot(e, Str.held_err_edit))
            }
            else -> Result.failure(StationException(words(Str.held_err_edit)))
        }
    }

    /** The key of this device's copy matched to queue entry [queueId] now, if any. */
    private fun queuedCopyOf(c: ChatSlot, queueId: String): String? {
        val queue = state.wire(c.id)?.upcoming.orEmpty()
        val i = queue.indexOfFirst { it.ref == queueId }
        if (i < 0) return null
        return matchQueue(queue, c.copies)[i]?.key
    }

    suspend fun saveWaitingEdit(edit: WaitingEdit, text: String): Result<Unit> {
        val waitingId = edit.waitingId
        val heldId = edit.heldId
        return when {
            waitingId != null ->
                if (offline.reword(waitingId, text)) {
                    if (isConnected()) startSending()
                    Result.success(Unit)
                } else tooLate(edit.sessionId)
            heldId != null -> try {
                state.sessionFrom(api.replace("/api/chats/${edit.sessionId}/parked/$heldId", JSONObject().put("content", text.trim())))
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                EncloseDrafts.handBack(edit.sessionId, text.trim())
                Result.failure(tooLateOrNot(e, Str.held_err_edit))
            }
            else -> Result.failure(StationException(words(Str.held_err_edit)))
        }
    }

    fun cancelWaitingEdit(edit: WaitingEdit) {
        val waitingId = edit.waitingId
        val heldId = edit.heldId
        when {
            waitingId != null -> {
                offline.stopEditing(waitingId)
                if (isConnected()) startSending()
            }
            heldId != null -> scope.launch {
                try {
                    state.sessionFrom(api.replace("/api/chats/${edit.sessionId}/parked/$heldId", JSONObject().put("openForChange", false)))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // Ignored: the server stops the editing by itself.
                }
            }
        }
    }

    suspend fun removeWaitingMessage(sessionId: String, item: Post.Mine): Result<Unit> {
        val waitingId = item.pendingId
        val heldId = item.heldId
        val queueId = item.queueId
        return when {
            waitingId != null -> if (offline.drop(waitingId)) Result.success(Unit) else tooLate(sessionId)
            heldId != null -> takeBackHeld(sessionId, heldId) { tooLateOrNot(it, Str.held_err_remove) }
            queueId != null -> try {
                val c = chat(sessionId)
                val copyKey = queuedCopyOf(c, queueId)
                state.sessionFrom(api.erase("/api/chats/$sessionId/upcoming/$queueId"))
                copyKey?.let { drop(c, it) }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(tooLateOrNot(e, Str.held_err_remove))
            }
            else -> Result.failure(StationException(words(Str.held_err_remove)))
        }
    }

    // ═══ Text ════════════════════════════════════════════════════════════════════════════════════════

    private companion object {
        const val FIRST_LIMIT = 200
        const val STEP = 200
        const val LIVE_CAP = 400
        const val HISTORY_MAX = 32L * 1024 * 1024
        const val BOARD_MAX = 8L * 1024 * 1024
        const val AGENT_LIMIT = 300
        const val AGENT_CAP = 600
        const val KEPT_AGENTS = 4
        const val AGENT_ROWS = 8
        const val RETRY_MS = 20_000L
        const val POSTED_MS = 8_000L
        const val HELD_LEFT_MS = 15_000L
        const val SEEN_LEAVE_MS = 15_000L
        const val UNSEEN_LEAVE_MS = 3_000L
        const val LATE_MS = 3L * 60 * 1000
        const val QUEUE_CUT = 300
        const val DELIVERED_WINDOW = 20
        const val DELIVERED_SLACK_MS = 5_000L
        const val MAX_ROUNDS = 4

        private val SPACES = Regex("\\s+")
        private val BANG = Regex("!\\s+")

        /** Trimmed, each run of whitespace one space. */
        fun spaced(s: String): String = s.trim().replace(SPACES, " ")

        /** [spaced], and `!` followed by spaces just `!`. */
        fun normal(s: String): String = spaced(s).replace(BANG, "!")
    }
}

/** The two texts are equal once every whitespace character is removed from both. */
fun sameSentText(mine: String, theirs: String): Boolean =
    mine.filterNot { it.isWhitespace() } == theirs.filterNot { it.isWhitespace() }

/** [list] without the events whose ids are in [gone]; the very same list when none of them is there. */
fun withoutEvents(list: List<PostRecord>, gone: Collection<String>): List<PostRecord> {
    if (gone.isEmpty()) return list
    val set = gone as? Set<String> ?: gone.toHashSet()
    if (list.none { it.ref in set }) return list
    return list.filter { it.ref !in set }
}
