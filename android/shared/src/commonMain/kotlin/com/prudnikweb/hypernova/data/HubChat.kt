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
    private val api: Api,
    private val state: HubState,
    private val failures: HubFailures,
    private val offline: OfflineQueue,
    private val clock: () -> Long,
    private val toast: (String) -> Unit,
    private val link: () -> LinkState,
    private val start: suspend (NewSessionRequest) -> Result<String>,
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
        val row: Item.User,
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
        val text: String get() = row.text
        val files: List<Attachment> get() = row.files
        val command: CommandRun? get() = row.command
    }

    /** What happened to a session's list while its history was loading. */
    private sealed interface Op {
        class Arrived(val e: WEvent) : Op
        class Withdrawn(val id: String) : Op
    }

    /** A send refused or not reached, with what the offline queue needs to know. */
    internal class SendFailed(message: String, val status: Int, val code: String?, val unreached: Boolean) : HubException(message)

    /** What [transcript] was last built from; identity where the spec says identity, else value. */
    private class Built(
        val events: List<WEvent>, val copies: List<Copy>, val approvals: Any, val resolved: Any, val answered: Any,
        val settled: Boolean, val active: Boolean, val hasTerm: Boolean, val queue: List<WQueued>, val held: List<WQueued>,
        val step: Boolean, val board: AgentBoard, val version: Int, val asides: Any, val queueEdit: Boolean, val cwd: String?,
    ) {
        fun same(o: Built): Boolean =
            events === o.events && copies === o.copies && approvals === o.approvals && resolved === o.resolved &&
                answered === o.answered && settled == o.settled && active == o.active && hasTerm == o.hasTerm &&
                queue == o.queue && held == o.held && step == o.step && board === o.board && version == o.version &&
                asides === o.asides && queueEdit == o.queueEdit && cwd == o.cwd
    }

    /** What an agent's rows were last built from. */
    private class AgentBuilt(
        val events: List<WEvent>, val running: Boolean, val workflows: Any, val children: Map<String, List<WAgent>>,
        val approvals: Any, val resolved: Any, val answered: Any, val settled: Boolean, val rows: List<Item>,
    )

    /** An agent's transcript as last fetched. */
    private class Kept(val events: List<WEvent>, val cursor: String?)

    /** One session's chat. Observable where the screens read it. */
    private inner class Chat(val id: String) {
        var events by mutableStateOf<List<WEvent>>(emptyList(), referentialEqualityPolicy())
        var copies by mutableStateOf<List<Copy>>(emptyList(), referentialEqualityPolicy())
        var board by mutableStateOf(AgentBoard.Empty, referentialEqualityPolicy())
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
        val cache = Items.Cache()
        var built: Built? = null
        var rows: List<Item> = emptyList()
        var timesEvents: List<WEvent>? = null
        var timesAsides: Any? = null
        var times: ChatTimes = ChatTimes.Empty
    }

    // ═══ State ═══════════════════════════════════════════════════════════════════════════════════════

    private val chats = HashMap<String, Chat>()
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

    private fun chat(id: String): Chat = chats.getOrPut(id) { Chat(id) }
    private fun words(key: Str): String = state.words.getString(key)
    private fun away(): Boolean = when (link()) {
        LinkState.Connecting, LinkState.Reconnecting, LinkState.Offline -> true
        else -> false
    }
    private fun isConnected(): Boolean = link() == LinkState.Connected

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

    private fun cap(c: Chat): Int = maxOf(LIVE_CAP, c.limit + STEP)

    private fun load(c: Chat) {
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
                val history = withContext(Dispatchers.Default) { answer.optJSONArray("posts").mapObjects { Wire.event(it) } }
                var list: List<WEvent> = history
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
                val a = Net.classify(e)
                if (a.problem == Problem.Unauthorized) {
                    failures.failure(e, Str.err_history)
                } else {
                    val said = failures.said(a, Str.err_history)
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
    private fun afterHistory(c: Chat) {
        for (e in c.events.toList()) if (e is WEvent.User) serverCopy(c, e)
        for (e in c.events.toList()) if (e is WEvent.Notice && e.unsent != null) unsent(c, e)
        for (e in c.events.toList()) if (e is WEvent.Notice && isWarning(e)) warning(c, e)
    }

    fun loadEarlier(id: String) {
        val c = chat(id)
        if (c.loadingEarlier || c.loadJob?.isActive == true) return
        c.loadingEarlier = true
        val n = c.limit + STEP
        scope.launch {
            try {
                val answer = api.get("/api/chats/$id/posts?most=$n&tail=8192", HISTORY_MAX)
                val got = withContext(Dispatchers.Default) { answer.optJSONArray("posts").mapObjects { Wire.event(it) } }
                c.events = merged(c.events, got)
                c.limit = n
                c.earlier = got.size >= n
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(failures.failure(e, Str.err_history).message.orEmpty())
            } finally {
                c.loadingEarlier = false
            }
        }
    }

    /** "Show earlier"'s answer merged with what's shown (SPEC 1). */
    private fun merged(shown: List<WEvent>, got: List<WEvent>): List<WEvent> {
        if (shown.isEmpty()) return got
        val first = shown.first().id
        val at = got.indexOfFirst { it.id == first }
        if (at >= 0) return got.subList(0, at) + shown
        val ids = got.mapTo(HashSet()) { it.id }
        val since = got.lastOrNull()?.ts ?: 0L
        return got + shown.filter { it.id !in ids && it.ts >= since }
    }

    fun event(sessionId: String, e: WEvent) {
        val c = chat(sessionId)
        c.ops?.add(Op.Arrived(e))
        c.events = applied(c.events, e, cap(c))
        when {
            e is WEvent.User -> serverCopy(c, e)
            e is WEvent.Notice && e.unsent != null -> unsent(c, e)
            e is WEvent.Notice && isWarning(e) -> warning(c, e)
        }
    }

    fun eventWithdrawn(sessionId: String, id: String) {
        val c = chat(sessionId)
        c.ops?.add(Op.Withdrawn(id))
        c.events = withoutEvents(c.events, listOf(id))
    }

    /** [list] with [e] in it: replacing the same id (looked for from the end), else at the end; the newest [cap] kept. */
    private fun applied(list: List<WEvent>, e: WEvent, cap: Int): List<WEvent> {
        val i = list.indexOfLast { it.id == e.id }
        val next = if (i >= 0) list.toMutableList().also { it[i] = e } else list + e
        return if (next.size > cap) ArrayList(next.subList(next.size - cap, next.size)) else next
    }

    // ═══ 2. What the screens draw ═══════════════════════════════════════════════════════════════════

    fun transcript(id: String): List<Item> {
        val c = chat(id)
        val events = c.events
        val copies = c.copies
        val asides = Asides.of(id)
        val w = state.wire(id)
        val s = state.session(id)
        val active = s == null || s.phase == Phase.Working || s.phase == Phase.Starting || s.phase == Phase.NeedsYou
        val hasTerm = w?.term != null
        val approvals = state.approvals
        val resolved = state.resolved
        val answered = state.answered
        val key = Built(
            events, copies, approvals, resolved, answered, state.settled, active, hasTerm,
            w?.queue.orEmpty(), w?.held.orEmpty(), hasTerm || (s?.origin ?: w?.origin) == "tty", c.board,
            offline.version, asides, w?.queueEdit == true, w?.cwd ?: s?.cwd,
        )
        val last = c.built
        if (last != null && last.same(key)) return c.rows
        val withAsides = if (asides.isEmpty()) events else Asides.into(events, asides)
        val rows = Items.build(
            withAsides, approvals, resolved, answered, id, key.cwd, clock(),
            settled = key.settled, cache = c.cache, active = active, board = key.board,
        )
        val out = ArrayList<Item>(rows.size + copies.size + 8)
        placed(c, rows, withAsides, key, out)
        out.addAll(Held.items(key.held, events, key.queue))
        offline.of(id).forEach { out.add(it.item()) }
        c.built = key
        c.rows = out
        return out
    }

    /** The rows with this device's copies placed among them, then the queue tail (SPEC 4, "Where they're drawn"). */
    private fun placed(c: Chat, rows: List<Item>, events: List<WEvent>, key: Built, out: MutableList<Item>) {
        val copies = key.copies
        val queue = key.queue
        val tail = ArrayList<Item>()
        val queuedCopies = copies.filter { it.stage == Stage.Queued }
        if (queue.isNotEmpty() || queuedCopies.isNotEmpty()) {
            val matched = matchQueue(queue, copies)
            val matchedKeys = matched.filterNotNull().mapTo(HashSet()) { it.key }
            queuedCopies.filter { it.seen && it.key !in matchedKeys }.forEach { tail.add(rowOf(it, null)) }
            for ((i, q) in queue.withIndex()) {
                val m = matched[i]
                if (m != null) {
                    if (m.stage == Stage.Queued) tail.add(rowOf(m, if (key.queueEdit) q.id else null))
                } else if ((q.clientId == null || q.clientId !in mine) && !delivered(q, key.events)) {
                    tail.add(
                        Item.User(
                            "queued:${q.id}", q.text, if (key.step) SendStatus.QueuedStep else SendStatus.QueuedReply, q.files,
                            if (q.files.isEmpty()) CommandRun.typed(q.text) else null,
                            queueId = if (key.queueEdit) q.id else null,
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
            events.forEachIndexed { i, e -> index[e.id] = i }
            val anchored = inPlace.map { it to anchorIn(events, index, it) }.sortedWith(compareBy({ it.second }, { it.first.n }))
            var next = 0
            for (r in rows) {
                val pos = index[r.key] ?: Int.MAX_VALUE
                while (next < anchored.size && anchored[next].second < pos) out.add(rowOf(anchored[next++].first, null))
                out.add(r)
            }
            while (next < anchored.size) out.add(rowOf(anchored[next++].first, null))
        }
        atEnd.sortedBy { it.n }.forEach { out.add(rowOf(it, null)) }
        out.addAll(tail)
    }

    /** Where an in-place copy goes: after the event it follows, else the last stamped at or before its server time, else -1. */
    private fun anchorIn(events: List<WEvent>, index: Map<String, Int>, c: Copy): Int {
        c.after?.let { index[it] }?.let { return it }
        return events.indexOfLast { it.ts <= c.serverAt }
    }

    private fun anchorIndex(events: List<WEvent>, c: Copy): Int {
        val a = c.after?.let { id -> events.indexOfLast { it.id == id } } ?: -1
        return if (a >= 0) a else events.indexOfLast { it.ts <= c.serverAt }
    }

    private fun rowOf(c: Copy, queueId: String?): Item.User {
        val status = when (c.stage) {
            Stage.OnWay, Stage.Posted -> SendStatus.Sending
            Stage.Queued -> if (c.typed == false) SendStatus.QueuedReply else SendStatus.QueuedStep
            Stage.Settled -> null
        }
        return if (c.row.status == status && c.row.queueId == queueId) c.row else c.row.copy(status = status, queueId = queueId)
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

    fun agents(sessionId: String): AgentBoard = chat(sessionId).board

    fun agentChanged(a: WAgent, superseded: Boolean) {
        val c = chat(a.sessionId)
        c.board = if (superseded) c.board.without(a.id) else c.board.with(a)
    }

    fun workflowChanged(w: WWorkflow) {
        val c = chat(w.sessionId)
        c.board = c.board.with(w)
    }

    fun shellChanged(s: WShell) {
        val c = chat(s.sessionId)
        c.board = c.board.with(s)
    }

    private fun loadBoard(c: Chat) {
        scope.launch {
            try {
                val answer = api.get("/api/chats/${c.id}/workers", BOARD_MAX)
                val loaded = withContext(Dispatchers.Default) {
                    AgentBoard(
                        answer.optJSONArray("workers").mapObjects { Wire.agent(it) }.associateBy { it.id },
                        answer.optJSONArray("pipelines").mapObjects { Wire.workflow(it) }.associateBy { it.id },
                        answer.optJSONArray("processes").mapObjects { Wire.shell(it) }.associateBy { it.id },
                    )
                }
                val now = c.board
                val agents = LinkedHashMap(loaded.agents)
                for ((id, a) in now.agents) {
                    val l = loaded.agents[id]
                    if (l == null || a.lastActivityAt > l.lastActivityAt || (!a.running && l.running)) agents[id] = a
                }
                val workflows = LinkedHashMap(loaded.workflows)
                for ((id, w) in now.workflows) {
                    val l = loaded.workflows[id]
                    if (l == null || (!w.running && l.running)) workflows[id] = w
                }
                val shells = LinkedHashMap(loaded.shells)
                for ((id, s) in now.shells) {
                    val l = loaded.shells[id]
                    if (l == null || (!s.running && l.running)) shells[id] = s
                }
                c.board = AgentBoard(agents, workflows, shells)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (Net.classify(e).problem == Problem.Unauthorized) failures.failure(e, Str.err_agent)
            }
        }
    }

    suspend fun agentEvents(sessionId: String, agentId: String): Result<List<WEvent>> {
        val k = sessionId + "\u0000" + agentId
        val have = kept[k]
        val running = chat(sessionId).board.agents[agentId]?.running == true
        val cursor = have?.cursor?.takeIf { it.isNotBlank() }
        var path = "/api/chats/$sessionId/workers/${Api.q(agentId)}/posts?most=$AGENT_LIMIT"
        val after = running && cursor != null
        if (after) path += "&fromMark=${Api.q(cursor)}"
        return try {
            val answer = api.get(path, HISTORY_MAX)
            if (answer.optBoolean("launching")) {
                kept.remove(k)
                return Result.failure(AgentStarting())
            }
            val got = withContext(Dispatchers.Default) { answer.optJSONArray("posts").mapObjects { Wire.event(it) } }
            // Asked without a cursor, the answer is the whole transcript whatever it says.
            val whole = have == null || !after || !answer.has("whole") || answer.optBoolean("whole")
            val list = when {
                whole -> got
                got.isEmpty() -> have!!.events
                else -> {
                    val next = have!!.events.toMutableList()
                    for (e in got) {
                        val i = next.indexOfLast { it.id == e.id }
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
            Result.failure(failures.failure(e, Str.err_agent))
        }
    }

    fun agentTranscript(sessionId: String, agentId: String, events: List<WEvent>): List<Item> {
        val board = chat(sessionId).board
        val running = board.agents[agentId]?.running == true
        val approvals = state.approvals
        val resolved = state.resolved
        val answered = state.answered
        val settled = state.settled
        val k = sessionId + "\u0000" + agentId
        val last = agentRows[k]
        val children = board.children
        if (last != null && last.events === events && last.running == running && last.workflows === board.workflows &&
            last.children == children && last.approvals === approvals && last.resolved === resolved &&
            last.answered === answered && last.settled == settled
        ) return last.rows
        val w = state.wire(sessionId)
        val rows = Items.build(
            events, approvals.filterValues { it.agentId == agentId }, resolved, answered, sessionId, w?.cwd ?: state.session(sessionId)?.cwd,
            clock(), settled = settled, active = running, board = board, orphans = false,
        )
        if (agentRows.size >= AGENT_ROWS && k !in agentRows) agentRows.clear()
        agentRows[k] = AgentBuilt(events, running, board.workflows, children, approvals, resolved, answered, settled, rows)
        return rows
    }

    // ═══ 4. This device's prompts ═══════════════════════════════════════════════════════════════════

    suspend fun send(sessionId: String, text: String, files: List<Attachment> = emptyList(), replace: Boolean = false): Result<String> {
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

    private fun wait(sessionId: String, text: String, files: List<Attachment>, id: String) {
        val w = state.wire(sessionId)
        val s = state.session(sessionId)
        offline.add(sessionId, text, files, cwd = w?.cwd ?: s?.cwd, mode = w?.permissionMode ?: s?.mode, id = id)
    }

    /** Sends a prompt now under [clientId], drawing its copy meanwhile (SPEC 4, "Sending now"). */
    private suspend fun sendNow(sessionId: String, text: String, files: List<Attachment>, replace: Boolean, clientId: String): Result<String> {
        val c = chat(sessionId)
        val now = clock()
        val n = ++counter
        val copy = Copy(
            key = "local-$n", n = n,
            row = Item.User("local-$n", text, SendStatus.Sending, files, if (files.isEmpty()) CommandRun.typed(text) else null, sentAt = now),
            sentAt = now, after = c.events.lastOrNull()?.id, serverAt = serverNow(c), typed = null, clientId = clientId,
            seen = false, stage = Stage.OnWay,
        )
        mine += clientId
        c.copies = c.copies + copy
        val hadTerm = state.wire(sessionId)?.term != null
        val body = JSONObject().put("content", text).put("sendRef", clientId)
        if (files.isNotEmpty()) body.put("uploads", JSONArray(files.map { it.path }))
        if (replace) body.put("overwrite", true) else body.put("park", true)
        val answer = try {
            api.post("/api/chats/$sessionId/say", body)
        } catch (e: CancellationException) {
            drop(c, copy.key)
            throw e
        } catch (e: Throwable) {
            drop(c, copy.key)
            return Result.failure(sendFailure(e))
        }
        val s = state.sessionFrom(answer)
        val resultId = s?.id ?: sessionId
        when {
            answer.optBoolean("wasParked") -> drop(c, copy.key)
            s != null && s.id != sessionId -> drop(c, copy.key)
            else -> landed(c, copy.key, hadTerm, s, answer)
        }
        return Result.success(resultId)
    }

    private fun sendFailure(e: Throwable): HubException {
        val a = Net.classify(e)
        val err = a.error
        val pending = err?.opt("unsentText") as? String
        if (a.code == "unsent_text" && pending != null) return TerminalBusy(e.message.orEmpty(), pending)
        val to = (err?.opt("nowIn") as? String)?.takeIf { it.isNotBlank() }
        if (a.code == "moved_on" && to != null) {
            return SessionSwitched(a.serverMessage?.takeIf { it.isNotBlank() } ?: words(Str.cx_went_on), to)
        }
        val f = failures.failure(e, Str.err_send)
        return SendFailed(f.message.orEmpty(), a.status, a.code, a.problem == Problem.Unreachable || a.problem == Problem.NoNetwork)
    }

    /** The request came back for a copy that wasn't held or forked (SPEC 4, "When the request comes back"). */
    private fun landed(c: Chat, key: String, hadTerm: Boolean, answered: WSession?, answer: JSONObject) {
        val cur = c.copies.firstOrNull { it.key == key } ?: return
        val w = answered ?: state.wire(c.id)
        val typed = hadTerm || w?.term != null
        val queued = if (answer.has("addedToUpcoming")) answer.optBoolean("addedToUpcoming") else !typed && (w?.queued ?: 0) > 0
        if (queued) {
            change(c, key) { it.copy(typed = typed, stage = Stage.Queued) }
            watchQueue(c)
            return
        }
        val menuNow = w?.menu != null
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

    private fun warnedAfter(c: Chat, cp: Copy): Boolean {
        val events = c.events
        for (i in events.indices) {
            val e = events[i]
            if (e is WEvent.Notice && isWarning(e) && loggedAfter(events, i, cp)) return true
        }
        return false
    }

    /** The server's time now as near as the device can tell. */
    private fun serverNow(c: Chat): Long =
        maxOf(c.events.maxOfOrNull { it.ts } ?: 0L, state.wire(c.id)?.lastActivityAt ?: 0L)

    private fun change(c: Chat, key: String, f: (Copy) -> Copy?) {
        val list = c.copies
        val i = list.indexOfFirst { it.key == key }
        if (i < 0) return
        val next = f(list[i])
        if (next === list[i]) return
        c.copies = if (next == null) list.filterIndexed { j, _ -> j != i } else list.toMutableList().also { it[i] = next }
        if (next == null || next.stage == Stage.Settled) cancelTimers(key)
    }

    private fun drop(c: Chat, key: String) = change(c, key) { null }

    private fun cancelTimers(key: String) {
        postedTimers.remove(key)?.cancel()
        leavingTimers.remove(key)?.cancel()
    }

    /** [cp] settled where the chat is now: it follows the last event, at the server's time now. */
    private fun settleHere(c: Chat, key: String) =
        change(c, key) { it.copy(stage = Stage.Settled, after = c.events.lastOrNull()?.id, serverAt = serverNow(c)) }

    /** Whether the event at [idx] was logged after [cp] went. */
    private fun loggedAfter(events: List<WEvent>, idx: Int, cp: Copy): Boolean {
        val a = cp.after?.let { id -> events.indexOfLast { it.id == id } } ?: -1
        return if (a >= 0) idx > a else events[idx].ts > cp.serverAt
    }

    // ── The server's copy ──

    private fun serverCopy(c: Chat, e: WEvent.User) {
        if (e.id in c.consumed) return
        val copies = c.copies
        if (copies.isEmpty()) return
        val events = c.events
        val idx = events.indexOfLast { it.id == e.id }
        if (idx < 0) return
        val found = if (e.clientId != null) {
            copies.firstOrNull { it.clientId == e.clientId }
        } else {
            val known = knownCommands(state.wire(c.id)?.cwd ?: state.session(c.id)?.cwd)
            val all = copies.filter { matches(it, e, events, idx, known) }
            all.firstOrNull { it.stage != Stage.Settled } ?: all.firstOrNull()
        } ?: return
        c.consumed += e.id
        c.copies = copies.mapNotNull { o ->
            when {
                o.key == found.key -> null
                o.n > found.n && anchorIndex(events, o) < idx -> o.copy(after = e.id, serverAt = maxOf(o.serverAt, e.ts))
                else -> o
            }
        }
        cancelTimers(found.key)
    }

    private fun matches(cp: Copy, e: WEvent.User, events: List<WEvent>, idx: Int, known: List<SlashCommand>?): Boolean {
        if (cp.files.map { it.path } != e.files.map { it.path }) return false
        if (!sameSentText(cp.text, e.text) && !sameCommandText(cp, e, known)) return false
        if (!loggedAfter(events, idx, cp)) return false
        if (cp.stage == Stage.Settled && e.ts - cp.serverAt > LATE_MS) {
            for (j in 0 until idx) if (events[j] is WEvent.User && loggedAfter(events, j, cp)) return false
        }
        return true
    }

    private fun sameCommandText(cp: Copy, e: WEvent.User, known: List<SlashCommand>?): Boolean {
        val a = cp.command ?: return false
        val b = e.command ?: (if (e.files.isEmpty()) CommandRun.typed(e.text) else null) ?: return false
        if (a.bash || b.bash) return false
        if (spaced(a.args) != spaced(b.args)) return false
        return sameCommand(a.name.removePrefix("/"), b.name.removePrefix("/"), known)
    }

    // ── Watching the queue ──

    fun published() {
        for (c in chats.values.toList()) {
            if (c.copies.isEmpty()) continue
            watchQueue(c)
            if (state.wire(c.id)?.menu != null && c.copies.any(::landing)) land(c)
        }
    }

    private fun landing(cp: Copy): Boolean =
        cp.typed == true && (cp.stage == Stage.Posted || (cp.stage == Stage.Queued && !cp.seen && cp.command != null))

    /** Every landing copy settles: queued ones where they are now, posted ones as they are. */
    private fun land(c: Chat, only: (Copy) -> Boolean = { true }) {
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

    private fun busy(w: WSession?): Boolean = w != null && (w.state == "busy" || w.state == "launching" || w.state == "your_turn")

    private fun watchQueue(c: Chat) {
        if (c.copies.none { it.stage == Stage.Posted || it.stage == Stage.Queued }) return
        val w = state.wire(c.id)
        val matched = matchQueue(w?.queue.orEmpty(), c.copies).filterNotNull().mapTo(HashSet()) { it.key }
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
                val stillOut = w2 == null || matchQueue(w2.queue, c.copies).none { it?.key == key }
                if (w2 == null || (stillOut && (now.seen || !busy(w2)))) settleHere(c, key)
            }
        }
    }

    /** Each queue entry's copy, or null (SPEC 4, "Matching queue entries to copies"). */
    private fun matchQueue(queue: List<WQueued>, copies: List<Copy>): Array<Copy?> {
        val out = arrayOfNulls<Copy>(queue.size)
        if (queue.isEmpty() || copies.isEmpty()) return out
        val used = HashSet<String>()
        for ((i, q) in queue.withIndex()) {
            val id = q.clientId ?: continue
            val cp = copies.firstOrNull { it.clientId == id } ?: continue
            out[i] = cp
            used += cp.key
        }
        for ((i, q) in queue.withIndex()) {
            if (q.clientId != null) continue
            val qn = normal(q.text)
            val paths = q.files.map { it.path }
            val cut = q.text.endsWith("…") && q.text.length >= QUEUE_CUT
            val head = if (cut) normal(q.text.removeSuffix("…")).trimEnd() else null
            val cp = copies.firstOrNull {
                it.key !in used && it.stage != Stage.Settled && it.files.map { f -> f.path } == paths &&
                    (normal(it.text) == qn || (head != null && normal(it.text).startsWith(head)))
            } ?: continue
            out[i] = cp
            used += cp.key
        }
        return out
    }

    private fun delivered(q: WQueued, events: List<WEvent>): Boolean {
        val qn = normal(q.text)
        for (e in events.takeLast(DELIVERED_WINDOW)) {
            if (e !is WEvent.User) continue
            if (q.clientId != null) {
                if (e.clientId == q.clientId) return true
            } else if (e.ts >= q.at - DELIVERED_SLACK_MS && normal(e.text) == qn) {
                return true
            }
        }
        return false
    }

    // ── Warnings and unsent notices ──

    private fun isWarning(e: WEvent.Notice): Boolean = (e.tone == "alert" || e.tone == "broke") && e.command == null && e.unsent == null

    private fun warning(c: Chat, e: WEvent.Notice) {
        val events = c.events
        val idx = events.indexOfLast { it.id == e.id }
        if (idx < 0) return
        land(c) { loggedAfter(events, idx, it) }
    }

    private fun unsent(c: Chat, e: WEvent.Notice) {
        val u = e.unsent ?: return
        val events = c.events
        val idx = events.indexOfLast { it.id == e.id }
        val gone = ArrayList<Copy>()
        for (p in u.prompts) {
            val list = c.copies
            val cp = if (p.clientId != null) {
                list.firstOrNull { it.clientId == p.clientId }
            } else {
                val pn = normal(p.text)
                list.firstOrNull { it.stage == Stage.Queued && normal(it.text) == pn && (idx < 0 || loggedAfter(events, idx, it)) }
            } ?: continue
            drop(c, cp.key)
            gone += cp
        }
        if (gone.isEmpty()) return
        for (cp in gone) {
            if (cp.text.isNotBlank()) AttachDrafts.giveBack(c.id, cp.text)
            if (cp.files.isNotEmpty()) {
                AttachDrafts.restore(c.id, cp.files.map { f ->
                    DraftFile(AttachDrafts.nextId(), f.name, f.isImage).also {
                        it.attachment = f
                        it.thumb = platform.thumbOf(f.path)
                    }
                })
            }
        }
        toast(words(if (u.returned) Str.queued_returned else Str.queued_dropped))
    }

    // ── Held prompts leaving ──

    fun sessionUpdated(old: WSession, new: WSession) {
        val left = Held.left(old.held, new.held, takenBack)
        if (left.isEmpty()) return
        val c = chat(new.id)
        for (h in left) {
            val cid = h.clientId
            if (cid != null && c.events.takeLast(DELIVERED_WINDOW).any { it is WEvent.User && it.clientId == cid }) continue
            if (cid != null) mine += cid
            val n = ++counter
            val key = "local-$n"
            val now = clock()
            val cp = Copy(
                key = key, n = n,
                row = Held.item(h).copy(key = key, status = SendStatus.Sending, heldId = null, sentAt = now),
                sentAt = now, after = c.events.lastOrNull()?.id,
                serverAt = maxOf(c.events.maxOfOrNull { it.ts } ?: 0L, new.lastActivityAt),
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

    fun waiting(sessionId: String): List<Item.User> = offline.of(sessionId).map { it.item() }
    fun waitingCount(sessionId: String): Int = offline.count(sessionId)
    fun orphanedPrompts(): List<Item.User> = offline.orphans().map { it.item() }
    fun editWaiting(waitingId: String, text: String): Boolean = offline.edit(waitingId, text)
    fun removeWaiting(waitingId: String) {
        offline.remove(waitingId)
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
                val w = offline.due().firstOrNull { it.sessionId !in passed } ?: break
                if (!offline.sending(w.id)) {
                    passed += w.sessionId
                    continue
                }
                val r = try {
                    sendNow(w.sessionId, w.text, w.files, false, w.id)
                } catch (e: CancellationException) {
                    offline.failed(w.id)
                    throw e
                }
                val e = r.exceptionOrNull()
                when {
                    e == null -> offline.sent(w.id)
                    e is SessionSwitched -> {
                        offline.failed(w.id)
                        passed += w.sessionId
                    }
                    e !is SendFailed -> {
                        offline.failed(w.id)
                        passed += w.sessionId
                        again = true
                    }
                    e.status == 404 && e.code == "chat_missing" -> {
                        offline.failed(w.id)
                        offline.markEnded(w.id)
                    }
                    e.code == "upload_missing" -> {
                        offline.failed(w.id)
                        // Already without files: the server is refusing something else; don't loop on it.
                        if (w.files.isEmpty()) passed += w.sessionId
                        offline.dropFiles(w.id)
                        toast(words(Str.waiting_files_gone))
                    }
                    e.unreached -> {
                        offline.failed(w.id)
                        return
                    }
                    else -> {
                        offline.failed(w.id)
                        passed += w.sessionId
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
        val w = offline.get(waitingId) ?: return Result.failure(HubException(words(Str.err_start)))
        val cwd = w.cwd?.takeIf { it.isNotBlank() } ?: return Result.failure(HubException(words(Str.waiting_no_folder)))
        if (!offline.sending(waitingId)) return Result.failure(HubException(words(Str.err_start)))
        val r = try {
            start(
                NewSessionRequest(
                    projectPath = cwd, newProject = null, prompt = w.text, providerId = null, model = null,
                    permissionMode = w.mode ?: "default", files = w.files,
                ),
            )
        } catch (e: CancellationException) {
            offline.failed(waitingId)
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
        if (r.isSuccess) offline.sent(waitingId) else offline.failed(waitingId)
        return r
    }

    // ═══ 6. Changing or taking back a waiting message ═══════════════════════════════════════════════

    fun heldCount(sessionId: String): Int = state.wire(sessionId)?.held?.size ?: 0

    suspend fun editHeld(sessionId: String, heldId: String, text: String): Result<Unit> = try {
        state.sessionFrom(api.put("/api/chats/$sessionId/parked/$heldId", JSONObject().put("content", text)))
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
            state.sessionFrom(api.delete("/api/chats/$sessionId/parked/$heldId"))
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
        val a = e as? ApiException ?: Net.classify(e)
        if (a.code == "parked_missing" || a.code == "no_queued" || a.code == "sending") {
            return WaitingTooLate(a.serverMessage ?: a.message.orEmpty())
        }
        return failures.failure(e, fallback)
    }

    /** Too late on the device's own queue: this device says so in the chat. */
    private fun tooLate(sessionId: String): Result<Nothing> {
        val c = chat(sessionId)
        val said = words(Str.waiting_too_late)
        val n = ++counter
        c.events = applied(c.events, WEvent.Notice("local-n-$n", serverNow(c), said, "plain"), cap(c))
        return Result.failure(WaitingTooLate(said))
    }

    suspend fun openWaitingEdit(sessionId: String, item: Item.User): Result<WaitingEdit> {
        val waitingId = item.waitingId
        val heldId = item.heldId
        val queueId = item.queueId
        return when {
            waitingId != null ->
                if (offline.startEditing(waitingId)) {
                    Result.success(WaitingEdit(sessionId, offline.get(waitingId)?.text ?: item.text, waitingId, emptyOk = item.files.isNotEmpty()))
                } else tooLate(sessionId)
            heldId != null -> try {
                try {
                    state.sessionFrom(api.put("/api/chats/$sessionId/parked/$heldId", JSONObject().put("openForChange", true)))
                } catch (e: ApiException) {
                    if (e.code != "nothing_given") throw e
                }
                Result.success(WaitingEdit(sessionId, item.text, heldId = heldId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(tooLateOrNot(e, Str.held_err_edit))
            }
            queueId != null -> try {
                val c = chat(sessionId)
                val copyKey = queuedCopyOf(c, queueId)
                val answer = api.post("/api/chats/$sessionId/upcoming/$queueId/reopen", JSONObject())
                state.sessionFrom(answer)
                copyKey?.let { drop(c, it) }
                Result.success(
                    WaitingEdit(
                        sessionId, (answer.opt("content") as? String) ?: item.text,
                        heldId = (answer.opt("parkedRef") as? String)?.takeIf { it.isNotBlank() },
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(tooLateOrNot(e, Str.held_err_edit))
            }
            else -> Result.failure(HubException(words(Str.held_err_edit)))
        }
    }

    /** The key of this device's copy matched to queue entry [queueId] now, if any. */
    private fun queuedCopyOf(c: Chat, queueId: String): String? {
        val queue = state.wire(c.id)?.queue.orEmpty()
        val i = queue.indexOfFirst { it.id == queueId }
        if (i < 0) return null
        return matchQueue(queue, c.copies)[i]?.key
    }

    suspend fun saveWaitingEdit(edit: WaitingEdit, text: String): Result<Unit> {
        val waitingId = edit.waitingId
        val heldId = edit.heldId
        return when {
            waitingId != null ->
                if (offline.edit(waitingId, text)) {
                    if (isConnected()) startSending()
                    Result.success(Unit)
                } else tooLate(edit.sessionId)
            heldId != null -> try {
                state.sessionFrom(api.put("/api/chats/${edit.sessionId}/parked/$heldId", JSONObject().put("content", text.trim())))
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AttachDrafts.giveBack(edit.sessionId, text.trim())
                Result.failure(tooLateOrNot(e, Str.held_err_edit))
            }
            else -> Result.failure(HubException(words(Str.held_err_edit)))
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
                    state.sessionFrom(api.put("/api/chats/${edit.sessionId}/parked/$heldId", JSONObject().put("openForChange", false)))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // Ignored: the server stops the editing by itself.
                }
            }
        }
    }

    suspend fun removeWaitingMessage(sessionId: String, item: Item.User): Result<Unit> {
        val waitingId = item.waitingId
        val heldId = item.heldId
        val queueId = item.queueId
        return when {
            waitingId != null -> if (offline.remove(waitingId)) Result.success(Unit) else tooLate(sessionId)
            heldId != null -> takeBackHeld(sessionId, heldId) { tooLateOrNot(it, Str.held_err_remove) }
            queueId != null -> try {
                val c = chat(sessionId)
                val copyKey = queuedCopyOf(c, queueId)
                state.sessionFrom(api.delete("/api/chats/$sessionId/upcoming/$queueId"))
                copyKey?.let { drop(c, it) }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(tooLateOrNot(e, Str.held_err_remove))
            }
            else -> Result.failure(HubException(words(Str.held_err_remove)))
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
fun withoutEvents(list: List<WEvent>, gone: Collection<String>): List<WEvent> {
    if (gone.isEmpty()) return list
    val set = gone as? Set<String> ?: gone.toHashSet()
    if (list.none { it.id in set }) return list
    return list.filter { it.id !in set }
}
