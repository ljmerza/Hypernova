package com.prudnikweb.hypernova.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** How the state tells the rest of the hub and the app (see SPEC.md, "How it runs"). */
interface StateEvents {
    fun approval(a: PermitRecord, s: Chat?)
    fun approvalGone(id: String)
    fun notice(n: Alert)
    fun sessionReplaced(old: String)
    fun accountFine()
    fun serverUpdateFine()
    fun published()
    fun sessionUpdated(old: ChatRecord, new: ChatRecord)
}

/**
 * One paired server's state as last heard: the snapshot, then each live message, then the answers of
 * requests; and what follows from it for the screens (observable state) and for the owner (banners and
 * notifications). Every member is called on the main thread; timers run on [scope].
 */
class HubState(
    private val platform: Platform,
    private val scope: CoroutineScope,
    private val pairing: Enrolment,
    private val serverId: String,
    private val offline: Outbox,
    private val clock: () -> Long,
    private val isVisible: () -> Boolean,
    private val isActive: () -> Boolean,
    private val events: StateEvents,
) {
    // ── Observable state ────────────────────────────────────────────────────────────────────────

    /** The latest snapshot's computer (with any later `app` applied); null before the first snapshot. */
    private var facts by mutableStateOf<ComputerFacts?>(null)
    private var battery by mutableStateOf<Power?>(null)
    private var browse by mutableStateOf<Boolean?>(null)
    private var update by mutableStateOf<ServerUpdate?>(null)
    private var debug by mutableStateOf<ServerDebug?>(null)
    private var projectsRootState by mutableStateOf<String?>(null)

    /** The stored sessions by id. */
    private var stored by mutableStateOf<Map<String, ChatRecord>>(emptyMap())
    private var list by mutableStateOf<List<Chat>>(emptyList())
    private var approvalsState by mutableStateOf<Map<String, PermitRecord>>(emptyMap())
    private var resolvedState by mutableStateOf<Map<String, Decided>>(emptyMap())
    private var answeredState by mutableStateOf<Map<String, Settlement>>(emptyMap())
    private var settledState by mutableStateOf(false)
    private var projectsState by mutableStateOf<List<Workspace>>(emptyList())
    private var providersState by mutableStateOf<List<BackendInfo>>(emptyList())
    private var usageState by mutableStateOf(clock().let { now -> Allowance(0f, 0f, now + FIVE_HOURS, now + SEVEN_DAYS, heard = false) })
    private var accountState by mutableStateOf(Identity.Fine)
    private var codexState by mutableStateOf<CodexFacts?>(null)
    private var claudeState by mutableStateOf<ClaudeFacts?>(null)
    private var settingsVersion by mutableIntStateOf(0)
    private var modelsEpochState by mutableIntStateOf(0)
    private var codexEpochState by mutableIntStateOf(0)
    private var deferred by mutableStateOf<Map<String, String>>(emptyMap())
    private var scheduled by mutableStateOf("[]")
    private var replacements by mutableStateOf<Map<String, String>>(emptyMap())

    // ── Plain bookkeeping (not drawn) ───────────────────────────────────────────────────────────

    /** The server's latest usage. */
    private var wusage: AllowanceRecord? = null
    /** The session ids of the first snapshot; null before it. */
    private var firstIds: Set<String>? = null
    /** Sessions that count as known though the first snapshot didn't have them (a replacement's new id). */
    private val knownSince = HashSet<String>()
    private val revealed = HashSet<String>()
    /** Replacements done this run, as "old\u0000to". */
    private val replacedPairs = HashSet<String>()
    /** Approval ids announced (or seen on screen): never notified again. */
    private val seen = HashSet<String>()
    /** An agent's approval waiting its 10 seconds, by id. */
    private val asks = HashMap<String, Job>()
    /** "A session moved on" waiting its 1.5 seconds, by session id. */
    private val moves = HashMap<String, Job>()
    /** Notice ids said once per run (job deaths, Finished, Waiting). */
    private val said = HashSet<String>()
    private var accountHeard = false
    private var usageTimer: Job? = null
    private var closed = false

    private val noticeFlow = MutableSharedFlow<Alert>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val serverNotes: ServerNotes by lazy { ServerNotes(platform.notes(serverId), isVisible) { noticeFlow.tryEmit(it) } }

    // ── What the screens and the hub's other parts read ─────────────────────────────────────────

    /** The app's words for this server (read afresh: it follows the snapshot's platform). */
    val words: Strings
        get() = HostWords.wordedFor(platform.strings, facts?.os ?: if (isActive()) HostWords.os else Computer.DARWIN)

    fun mac(online: Boolean, via: String, url: String?): Computer {
        val f = facts
        return Computer(
            name = macName(),
            reachable = online,
            over = via,
            link = url,
            release = f?.release,
            claudeRelease = f?.claudeRelease,
            power = battery,
            os = f?.os ?: Computer.DARWIN,
            browseOutsideWorkspaces = browse,
            update = update,
            debug = debug,
            missingFeatures = f?.missingFeatures ?: emptyMap(),
        )
    }

    val appUpdate: AppOffer?
        get() {
            val f = facts ?: return null
            val code = f.appBuild ?: return null
            if (code <= platform.appInfo.versionCode) return null
            return AppOffer(f.appRelease ?: "", code, pairing.address.trimEnd('/') + "/download/android", server = serverId)
        }

    val sessions: List<Chat> get() = list
    fun session(id: String): Chat? = list.firstOrNull { it.ref == id }
    fun wire(id: String): ChatRecord? = stored[id]
    val approvals: Map<String, PermitRecord> get() = approvalsState
    val resolved: Map<String, Decided> get() = resolvedState
    val answered: Map<String, Settlement> get() = answeredState
    val settled: Boolean get() = settledState
    val pendingApprovals: Collection<PermitRecord> get() = approvalsState.values

    /** The approval a stored session waits on; null for a session not stored or with none. */
    fun approval(sessionId: String): PermitRecord? = stored[sessionId]?.let(::askOf)

    /** That session's pending approvals not answered here, oldest first. */
    fun waitingAsks(sessionId: String): List<PermitRecord> {
        val answered = answeredState
        return approvalsState.values.filter { it.chatRef == sessionId && it.ref !in answered }.sortedBy { it.madeTime }
    }

    val projects: List<Workspace> get() = projectsState
    val projectsRoot: String? get() = projectsRootState
    val providers: List<BackendInfo> get() = providersState
    val usage: Allowance get() = usageState
    val account: Identity get() = accountState
    val codex: CodexFacts? get() = codexState
    val claude: ClaudeFacts? get() = claudeState
    val browseOutsideProjects: Boolean? get() = browse
    val serverUpdate: ServerUpdate? get() = update
    val serverDebug: ServerDebug? get() = debug
    val agentSettingsVersion: Int get() = settingsVersion
    val modelsEpoch: Int get() = modelsEpochState
    val codexEpoch: Int get() = codexEpochState
    val notices: SharedFlow<Alert> = noticeFlow.asSharedFlow()

    fun replacedBy(id: String): String? = replacements[id]

    /** True exactly once per session id, for a session that is new. */
    fun consumeReveal(s: Chat): Boolean = s.fresh && revealed.add(s.ref)

    fun deferredJson(sessionId: String): String = deferred[sessionId] ?: "[]"
    fun scheduledJson(): String = scheduled

    /**
     * How many send-later lists (`DeferredChanged`) have been heard live: up by one for each, before it is applied.
     * A request for a list compares it before and after, to drop an answer older than a list heard meanwhile.
     */
    var laterHeard: Int = 0
        private set

    // ── A snapshot ──────────────────────────────────────────────────────────────────────────────

    fun snapshot(s: Overview) {
        val mac = s.computer
        ServerUpdate.versionChange(facts?.release, mac.release)?.let {
            DialLog.put(DialKind.Computer, DialResult.Note, text = it)
        }

        // The computer.
        facts = mac
        projectsRootState = mac.workspacesBase
        if (isActive()) HostWords.set(platform.storage, mac.os)
        batteryHeard(mac.power)
        browse = mac.browseOutsideWorkspaces
        updateChanged(mac.update)
        debug = mac.debug

        // The sessions, exactly the snapshot's.
        stored = s.chats.associateBy { it.ref }
        s.replaced.forEach { (old, to) -> replace(old, to) }

        // The approvals, exactly the snapshot's.
        val before = approvalsState
        val now = s.permits.associateBy { it.ref }
        if (now != before) approvalsState = now
        val gone = before.values.filter { it.ref !in now }
        gone.forEach { events.approvalGone(it.ref) }

        settledState = true
        setProjects(s.workspaces)
        setProviders(s.backends)
        wusage = s.allowance
        if (firstIds == null) firstIds = s.chats.map { it.ref }.toHashSet()

        claudeState = s.claude
        codexChanged(s.codex)
        applyAccount(s.identity ?: Identity.Fine, live = false, inSnapshot = true)

        // Then, once.
        rebuild()
        workOutUsage()
        s.permits.forEach { announce(it, fresh = false) }
        askedAgain(gone)
        offerAppUpdate()
    }

    // ── The messages ────────────────────────────────────────────────────────────────────────────

    fun message(m: HubMessage) {
        when (m) {
            is HubMessage.Resync -> snapshot(m.snapshot)
            is HubMessage.SessionChanged -> sessionChanged(m.session)
            is HubMessage.SessionRemoved -> {
                m.replacedBy?.let { replace(m.id, it) }
                if (m.id in stored) stored = stored - m.id
                rebuild()
            }
            is HubMessage.JobEnded -> {
                val died = m.died
                val name = session(died.sessionId)?.name
                    ?: stored[died.sessionId]?.heading?.takeIf { it.isNotBlank() }
                    ?: words.getString(Str.unnamed_chat)
                val n = died.notice(name, words.getString(Str.notice_job_died))
                if (said.add(n.ref)) say(n)
            }
            is HubMessage.ApprovalAsked -> {
                val a = m.approval
                approvalsState = approvalsState + (a.ref to a)
                rebuild()
                announce(a, fresh = true)
            }
            is HubMessage.ApprovalResolved -> {
                if (m.id in approvalsState) approvalsState = approvalsState - m.id
                val r = Decided(m.decision, m.by)
                if (resolvedState[m.id] != r) resolvedState = resolvedState + (m.id to r)
                rebuild()
                events.approvalGone(m.id)
            }
            is HubMessage.UsageChanged -> {
                wusage = m.usage
                workOutUsage()
            }
            is HubMessage.ProjectsChanged -> setProjects(m.projects)
            is HubMessage.ProvidersChanged -> providersChanged(m.providers)
            is HubMessage.AccountChanged -> applyAccount(m.account, live = true)
            is HubMessage.CodexChanged -> codexChanged(m.codex)
            is HubMessage.ClaudeChanged -> claudeState = m.claude
            is HubMessage.BatteryChanged -> batteryHeard(m.battery)
            is HubMessage.BrowseChanged -> browse = m.on
            is HubMessage.UpdateChanged -> updateChanged(m.update)
            is HubMessage.DebugChanged -> debug = m.debug
            is HubMessage.AgentSettingsChanged -> settingsVersion++
            is HubMessage.AppChanged -> facts?.let {
                facts = Decode.withApp(it, m.app)
                offerAppUpdate()
            }
            is HubMessage.DeferredChanged -> deferredHeard(m.items)
            is HubMessage.NoteArrived -> serverNotes.arrived(m.note)
            is HubMessage.EventArrived, is HubMessage.EventWithdrawn, is HubMessage.AgentChanged,
            is HubMessage.WorkflowChanged, is HubMessage.ShellChanged, is HubMessage.LanChanged -> Unit
        }
    }

    private fun sessionChanged(w: ChatRecord) {
        val old = stored[w.ref]
        stored = stored + (w.ref to w)
        rebuild()
        if (old != null) {
            movedOn(old, w)
            events.sessionUpdated(old, w)
        }
    }

    private fun providersChanged(next: List<BackendInfo>) {
        val before = providersState
        val sorted = sortProviders(next)
        if (sorted.map { it.ref to it.llms } != before.map { it.ref to it.llms }) modelsEpochState++
        if (sorted != before) providersState = sorted
        rebuild()
        val now = clock()
        for (p in sorted) {
            val paused = stored.values.count { it.backendRef == p.ref && it.heldUp != null }
            BackendText.alert(platform.strings, platform.storage, before.firstOrNull { it.ref == p.ref }, p, paused, now)?.let(::say)
        }
    }

    private fun deferredHeard(items: JSONArray) {
        laterHeard++
        scheduledChanged(items.toString())
        val bySession = LinkedHashMap<String, JSONArray>()
        for (i in 0 until items.length()) {
            val item = items.opt(i) as? JSONObject ?: continue
            val sid = (item.opt("chatRef") as? String)?.takeIf { it.isNotBlank() } ?: continue
            bySession.getOrPut(sid) { JSONArray() }.put(item)
        }
        val next = bySession.mapValues { it.value.toString() }
        if (next != deferred) deferred = next
    }

    // ── Requests' answers and local changes ─────────────────────────────────────────────────────

    fun sessionFrom(answer: JSONObject): ChatRecord? {
        val o = answer.child("chat") ?: return null
        val w = try { Decode.chat(o) } catch (e: Exception) { return null }
        val old = stored[w.ref]
        stored = stored + (w.ref to w)
        rebuild()
        if (old != null) events.sessionUpdated(old, w)
        return w
    }

    fun patch(id: String, change: (ChatRecord) -> ChatRecord) {
        val old = stored[id] ?: return
        val new = change(old)
        if (new == old) return
        stored = stored + (id to new)
        rebuild()
    }

    fun forget(id: String) {
        if (id !in stored) return
        stored = stored - id
        rebuild()
    }

    fun markAnswered(ids: Collection<String>, how: Settlement) {
        if (ids.all { answeredState[it] == how }) return
        answeredState = answeredState + ids.associateWith { how }
    }

    fun unmarkAnswered(ids: Collection<String>) {
        if (ids.none { it in answeredState }) return
        answeredState = answeredState - ids.toSet()
    }

    fun dropApprovals(ids: Collection<String>) {
        if (ids.none { it in approvalsState }) return
        approvalsState = approvalsState - ids.toSet()
        rebuild()
    }

    fun answeredElsewhere(id: String) {
        if (id in answeredState) answeredState = answeredState - id
        if (id in approvalsState) approvalsState = approvalsState - id
        if (id !in resolvedState) resolvedState = resolvedState + (id to Decided("elsewhere", null))
        rebuild()
    }

    fun accountFrom(answer: JSONObject) {
        val o = answer.child("identity") ?: return
        val a = try { Decode.identity(o) } catch (e: Exception) { return }
        applyAccount(a, live = true)
    }

    fun loginCancelled() {
        val a = accountState
        if (a.signinFlow != null) applyAccount(a.copy(signinFlow = null), live = true)
    }

    fun browseChanged(on: Boolean) { browse = on }
    fun debugChanged(d: ServerDebug?) { debug = d }
    fun claudeChanged(c: ClaudeFacts) { claudeState = c }

    fun updateChanged(u: ServerUpdate?) {
        update = u
        if (u == null) return
        val f = u.failure
        if (f == null) {
            if (u.state == ServerUpdate.IDLE) events.serverUpdateFine()
        } else if (serverUpdateFailNoticed(platform.storage, serverId, f)) {
            say(serverUpdateFailedNotice(words, macName(), f))
        }
    }

    fun codexChanged(c: CodexFacts?) {
        val old = codexState
        if ((old?.isOn == true) != (c?.isOn == true) || (old?.present == true) != (c?.present == true)) codexEpochState++
        codexState = c
    }

    fun providerChanged(p: BackendInfo) {
        providersState = sortProviders(providersState.filter { it.ref != p.ref } + p)
        rebuild()
    }

    fun providerRemoved(id: String) {
        if (providersState.none { it.ref == id }) return
        providersState = providersState.filter { it.ref != id }
        rebuild()
    }

    fun deferredChanged(sessionId: String, json: String) {
        if (deferred[sessionId] != json) deferred = deferred + (sessionId to json)
    }

    fun scheduledChanged(json: String) { scheduled = json }

    fun foreground() {
        workOutUsage()
        if (isVisible()) seen += approvalsState.keys
    }

    fun close() {
        closed = true
        usageTimer?.cancel()
        usageTimer = null
        asks.values.forEach { it.cancel() }
        asks.clear()
        moves.values.forEach { it.cancel() }
        moves.clear()
    }

    // ── The session list ────────────────────────────────────────────────────────────────────────

    /**
     * Rebuilds [sessions] from the stored sessions (keeping the same list when nothing changed), then `published()`.
     * Each session's [Chat.isolatedWorking] is counted from the new list itself (the host's `withIsolatedWorking()`).
     */
    private fun rebuild() {
        val now = clock()
        val next = stored.values.sortedByDescending { it.recentTime }.map { build(it, now) }.withIsolatedWorking()
        if (next != list) list = next
        events.published()
    }

    /** The approval [w] waits on: the first pending of its own ids, else any pending one of its session. */
    private fun askOf(w: ChatRecord): PermitRecord? {
        val pending = approvalsState
        for (id in w.openPermitRefs) pending[id]?.let { return it }
        return pending.values.firstOrNull { it.chatRef == w.ref }
    }

    private fun providerOf(w: ChatRecord): BackendInfo? = w.backendRef?.let { id -> providersState.firstOrNull { it.ref == id } }

    private fun build(w: ChatRecord, now: Long): Chat {
        val words = words
        val ask = askOf(w)
        val phase = when (w.condition) {
            "launching" -> ChatStage.Launching
            "busy" -> ChatStage.Busy
            "your_turn" -> ChatStage.YourTurn
            "resting" -> ChatStage.Resting
            "broke" -> ChatStage.Broke
            "over" -> ChatStage.Over
            else -> ChatStage.Unclear
        }
        val state = when {
            ask != null || phase == ChatStage.YourTurn -> ChatState.YourTurn
            phase == ChatStage.Busy || phase == ChatStage.Launching -> ChatState.Busy
            else -> ChatState.Resting
        }
        fun or(text: String?, fallback: Str): String = text?.takeIf { it.isNotBlank() } ?: words.getString(fallback)
        val line = when {
            ask != null -> or(ask.gist, Str.doing_wants_you)
            phase == ChatStage.YourTurn && w.dialog == null && !w.questionText.isNullOrBlank() -> w.questionText!!
            phase == ChatStage.YourTurn -> or(w.busyWith, Str.doing_wants_you)
            w.pausedAway -> words.getString(Str.doing_suspended_absent)
            phase == ChatStage.Launching -> or(w.busyWith, Str.doing_booting)
            phase == ChatStage.Busy -> or(w.busyWith, Str.doing_active)
            phase == ChatStage.Broke -> or(w.latestWords, Str.doing_fault)
            phase == ChatStage.Over -> or(w.latestWords, Str.doing_concluded)
            phase == ChatStage.Resting && w.monitorsRunning > 0 && w.busyWorkerCount == 0 ->
                words.getQuantityString(Plural.status_waiting_monitors, w.monitorsRunning, w.monitorsRunning)
            else -> or(w.latestWords, Str.doing_pending)
        }
        val provider = providerOf(w)
        val blocked = w.heldUp
        val activity = if (blocked != null && state == ChatState.Resting && phase != ChatStage.Over && holds(blocked, now)) {
            IdentityText.busyWith(platform.strings, blocked, accountState, provider?.name, now, p = provider)
        } else {
            plainLine(line) ?: ""
        }
        val named = w.llm?.takeIf { it.isNotBlank() }
            ?: provider?.takeIf { it.category != "anthropic" }?.llms?.main?.takeIf { it.isNotBlank() }
        val first = firstIds
        return Chat(
            tag = w.ref.filter { it.isLetterOrDigit() }.take(2).lowercase().ifEmpty { "··" },
            ref = w.ref,
            name = w.heading.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: words.getString(Str.unnamed_chat),
            workspace = w.workspaceName,
            condition = state,
            llm = named ?: words.getString(Str.llm_standard),
            permissionLevel = w.askMode,
            busyWith = activity,
            touchedTime = w.recentTime,
            fresh = first != null && w.ref !in first && w.ref !in knownSince,
            stage = phase,
            workFolder = w.workFolder,
            startedIn = w.startedIn,
            pausedAway = w.pausedAway,
            waitingCount = w.waitingCount,
            backendRef = w.backendRef,
            contextUsedPercent = w.contextUsedPercent?.toFloat(),
            dollars = w.dollars,
            tty = w.tty,
            dialog = w.dialog,
            loginScreen = w.loginScreen,
            madeTime = w.madeTime,
            busyWorkerCount = w.busyWorkerCount,
            shellsRunning = w.shellsRunning,
            monitorsRunning = w.monitorsRunning,
            heldUp = blocked,
            canSkipAsking = w.canSkipAsking,
            closedBy = w.closedBy,
            canOpenFolder = w.canOpenFolder,
            beyondWorkspaces = w.beyondWorkspaces,
            engine = w.engine,
            movedFrom = w.movedFrom,
            movedTo = w.movedTo,
            agentJob = w.agentJob,
            agentRunning = w.agentRunning,
            removeLeavesOpen = w.removeLeavesOpen,
            agentOutdated = w.agentOutdated,
            died = w.died,
            question = w.question,
            questionText = if (ask == null && w.dialog == null) w.questionText else null,
            blockedCalls = w.blockedCalls,
            effort = w.effort,
            modelDefault = named == null,
            turnStartedAt = w.turnStartedAt ?: 0L,
            todo = w.todo,
            turn = w.turn,
            verb = w.verb,
            reviewPrs = w.reviewPrs,
            isolation = w.isolation,
            pendingName = w.pendingHeading,
        )
    }

    /** A block holds unless it is a limit or model block whose reset has passed (and no resume armed or ready). */
    private fun holds(b: HoldUp, now: Long): Boolean {
        if (b.cause != HoldUp.CAP && b.cause != HoldUp.LLM) return true
        val at = b.refillTime ?: return true
        if (b.pickUp?.scheduled == true || b.pickUp?.due == true) return true
        return at > now
    }

    /** A rewind's replacement of [old] by [to]: at most once per pair per run. */
    private fun replace(old: String, to: String) {
        if (!replacedPairs.add(old + "\u0000" + to)) return
        if (replacements[old] != to) replacements = replacements + (old to to)
        knownSince += to
        events.sessionReplaced(old)
        SessionCarry.moved(old, to)
        offline.moved(old, to)
        ReadState.moved(platform.storage, serverId, old, to, stored[to]?.recentTime ?: 0L)
    }

    private fun setProjects(next: List<Workspace>) {
        val sorted = next.sortedWith(compareBy(nullsLast(reverseOrder())) { it.recentTime })
        if (sorted != projectsState) projectsState = sorted
    }

    private fun setProviders(next: List<BackendInfo>) {
        val sorted = sortProviders(next)
        if (sorted != providersState) providersState = sorted
    }

    private fun sortProviders(next: List<BackendInfo>): List<BackendInfo> =
        next.sortedWith(compareBy<BackendInfo> { !it.shipped }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    // ── The account ─────────────────────────────────────────────────────────────────────────────

    private fun applyAccount(a: Identity, live: Boolean, inSnapshot: Boolean = false) {
        val before = accountState
        val first = !accountHeard
        accountHeard = true
        if (!a.yourMove && (before.yourMove || first)) events.accountFine()
        if (a == before) return
        accountState = a
        if (!inSnapshot) {
            if (stored.values.any { it.heldUp != null }) rebuild()
            workOutUsage()
        }
        if (a.spell == before.spell) return
        if (!EngineLead.hasClaude(claudeState)) return
        val n = IdentityText.alert(platform.strings, a, macName(), clock(), both = EngineLead.twoEngines(claudeState, codexState)) ?: return
        if (!identityAlerted(platform.storage, a.spell)) return
        if (isVisible()) {
            if (live) noticeFlow.tryEmit(n)
        } else if (n.category == Alert.Sort.Identity) {
            events.notice(n)
        }
    }

    // ── The usage meters ────────────────────────────────────────────────────────────────────────

    private fun workOutUsage() {
        val now = clock()
        var acct = accountState
        val limit = acct.cap
        if (acct.condition == Identity.CAPPED && limit?.refillTime != null && limit.refillTime <= now) {
            acct = Identity(tier = acct.tier, verifiedTime = acct.verifiedTime, loginExpiresAt = acct.loginExpiresAt)
            accountState = acct
            if (stored.values.any { it.heldUp != null }) rebuild()
        }
        val w = wusage
        val official = w?.takeIf { it.comesFrom == "from_anthropic" }
        val fh = official?.shortWindow
        val sd = official?.weeklyWindow
        fun passed(win: Bucket) = win.refillTime in 1..now
        val resting = acct.capNow(now)?.takeIf { !it.onCredits && it.refillTime != null }
        val hit5 = resting?.takeIf { it.bucket == "short_window" }
        val hit7 = resting?.takeIf { it.bucket == "weekly_window" }
        fun meter(hit: Identity.Cap?, win: Bucket?): Float = when {
            hit != null -> 1f
            win == null || passed(win) -> 0f
            else -> (win.percentUsed / 100).toFloat().coerceIn(0f, 1f)
        }
        fun resetAt(hit: Identity.Cap?, win: Bucket?, otherwise: Long): Long =
            hit?.refillTime ?: win?.takeIf { !passed(it) && it.refillTime > 0 }?.refillTime ?: otherwise
        val fiveHour = meter(hit5, fh)
        val sevenDay = meter(hit7, sd)
        val reported = UsageWindow.fiveHourReported(w?.shortWindow, w?.weeklyWindow, hit5 != null)
        val prev = usageState
        val limitedAt = if (fiveHour >= 0.999f && reported) {
            prev.cappedAt ?: (if (hit5 != null) acct.beganTime else null) ?: w?.seenTime ?: now
        } else null
        val weekLimitedAt = if (sevenDay >= 0.999f) {
            prev.weekCappedAt ?: (if (hit7 != null) acct.beganTime else null) ?: w?.seenTime ?: now
        } else null
        val known = if (reported) (fh != null && !passed(fh)) || hit5 != null else (sd != null && !passed(sd)) || hit7 != null
        val models = LlmWeeks.build(w?.perLlm ?: emptyList(), acct, now)
        var u = Allowance(
            shortWindow = fiveHour,
            weeklyWindow = sevenDay,
            shortRefillTime = resetAt(hit5, fh, now + FIVE_HOURS),
            weeklyRefillTime = resetAt(hit7, sd, now + SEVEN_DAYS),
            cappedAt = limitedAt,
            weekCappedAt = weekLimitedAt,
            heard = known,
            old = w?.comesFrom == "outdated",
            perLlm = models,
            pace = official?.pace,
            weekReported = UsageWindow.weekReported(sd, now, hit7 != null),
        )
        if (!reported) u = UsageWindow.weekAsDisk(u)
        if (u != usageState) usageState = u

        // The timer: the next moment anything resets.
        val next = listOfNotNull(fh?.refillTime, sd?.refillTime, acct.cap?.refillTime, *models.map { it.refillTime }.toTypedArray())
            .filter { it > now }
            .minOrNull()
        usageTimer?.cancel()
        usageTimer = null
        if (next != null && !closed) {
            val target = next + 500
            usageTimer = scope.launch {
                while (true) {
                    val left = target - clock()
                    if (left <= 0) break
                    delay(minOf(left, STEP))
                }
                usageTimer = null
                workOutUsage()
            }
        }
    }

    // ── Telling the owner ───────────────────────────────────────────────────────────────────────

    /** A banner on screen, else a notification. */
    private fun say(n: Alert) {
        if (isVisible()) noticeFlow.tryEmit(n) else events.notice(n)
    }

    private fun macName(): String = facts?.name ?: pairing.computerName

    /** A shown name for session [id], else [title]. */
    private fun nameOf(id: String, title: String): String = session(id)?.name ?: title

    private fun announce(a: PermitRecord, fresh: Boolean) {
        if (a.ref in seen) return
        if (a.workerRef == null) {
            notify(a)
            return
        }
        if (a.ref in asks) return
        val wait = if (fresh) AGENT_WAIT else {
            val now = clock()
            AGENT_WAIT - (now - minOf(a.madeTime, now))
        }
        if (wait <= 0) {
            notify(a)
            return
        }
        if (closed) return
        asks[a.ref] = scope.launch {
            delay(wait)
            asks.remove(a.ref)
            val now = approvalsState[a.ref] ?: return@launch
            if (a.ref in answeredState || a.ref in resolvedState) return@launch
            notify(now)
        }
    }

    private fun notify(a: PermitRecord) {
        if (!seen.add(a.ref)) return
        if (isVisible()) {
            val kind = when (a.category) {
                "inquiry" -> Alert.Sort.Inquiry
                "proposal" -> Alert.Sort.Proposal
                else -> Alert.Sort.Permit
            }
            val title = session(a.chatRef)?.name ?: a.gist
            val text = a.workerCaption?.let { words.getString(Str.alert_worker_queries, it, a.gist) } ?: a.gist
            noticeFlow.tryEmit(Alert("a:${a.ref}", kind, a.chatRef, title, text))
        } else {
            events.approval(a, session(a.chatRef))
        }
    }

    /** "A session moved on": a socket's session whose state differs from the stored one's. */
    private fun movedOn(old: ChatRecord, new: ChatRecord) {
        if (old.condition == new.condition) return
        val id = new.ref
        moves.remove(id)?.cancel()
        when {
            new.condition == "resting" && old.condition == "busy" -> later(id) {
                val cur = stored[id] ?: return@later
                if (cur.condition != "resting" || cur.busyWorkerCount > 0 || cur.monitorsRunning > 0 || cur.heldUp != null) return@later
                val text = cur.latestWords?.let(::plainLine) ?: words.getString(Str.alert_wrapped)
                val n = Alert("Finished:$id:${cur.recentTime}", Alert.Sort.Done, id, nameOf(id, cur.heading), text)
                if (said.add(n.ref)) say(n)
            }
            new.condition == "your_turn" -> later(id) {
                val cur = stored[id] ?: return@later
                if (cur.condition != "your_turn" || askOf(cur) != null) return@later
                sayWaiting(cur)
            }
            new.condition == "broke" -> if (new.heldUp == null) {
                val text = new.latestWords?.takeIf { it.isNotBlank() } ?: words.getString(Str.doing_fault)
                say(Alert("error:$id:${new.recentTime}", Alert.Sort.Broke, id, nameOf(id, new.heading), text))
            }
        }
    }

    private fun later(id: String, block: () -> Unit) {
        if (closed) return
        moves[id] = scope.launch {
            delay(MOVE_WAIT)
            moves.remove(id)
            block()
        }
    }

    /** The `Pending`-kind notice for [w], once per id. */
    private fun sayWaiting(w: ChatRecord) {
        val text = w.question?.takeIf { it.isNotBlank() } ?: w.dialog?.heading?.takeIf { it.isNotBlank() } ?: words.getString(Str.alert_pending)
        val menu = if (w.tty != null && w.engine != EngineKind.CODEX) w.dialog else null
        val n = Alert("Waiting:${w.ref}:${w.recentTime}", Alert.Sort.Pending, w.ref, nameOf(w.ref, w.heading), text, menu)
        if (said.add(n.ref)) say(n)
    }

    /** After a snapshot: a session whose ask the snapshot dropped, now `your_turn` with none pending, is said waiting. */
    private fun askedAgain(gone: List<PermitRecord>) {
        for (sid in gone.map { it.chatRef }.distinct()) {
            val w = stored[sid] ?: continue
            if (w.condition == "your_turn" && askOf(w) == null) sayWaiting(w)
        }
    }

    private fun batteryHeard(b: Power?) {
        battery = b
        if (b == null) return
        val prefs = platform.storage.prefs("hypernova")
        val key = Servers.scoped("macBatteryWarned", serverId)
        val warned = prefs.getBoolean(key, false)
        if (!b.onBattery || b.charge > 25) {
            if (warned) prefs.edit().remove(key).apply()
        } else if (b.charge <= 20 && !warned) {
            prefs.edit().putBoolean(key, true).apply()
            say(Alert("battery", Alert.Sort.Power, null, macName(), words.getString(Str.alert_computer_power, b.charge)))
        }
    }

    private fun offerAppUpdate() {
        val u = appUpdate ?: return
        // Change 12: on screen too (the banner is another part's), and with its own memory, not upgradeAlerted's.
        if (!NotificationPrefsStore.get(platform.storage).allows(Alert.Sort.Upgrade)) return
        val prefs = platform.storage.prefs("hypernova")
        if (u.build <= prefs.getInt("updateNotified", 0)) return
        prefs.edit().putInt("updateNotified", u.build).apply()
        events.notice(upgradeAlert(platform.strings, u))
    }

    private companion object {
        const val FIVE_HOURS = 5L * 60 * 60 * 1000
        const val SEVEN_DAYS = 7L * 24 * 60 * 60 * 1000
        const val STEP = 10_000L
        const val AGENT_WAIT = 10_000L
        const val MOVE_WAIT = 1_500L
    }
}
