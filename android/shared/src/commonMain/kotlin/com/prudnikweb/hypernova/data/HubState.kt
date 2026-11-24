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
    fun approval(a: WApproval, s: Session?)
    fun approvalGone(id: String)
    fun notice(n: Notice)
    fun sessionReplaced(old: String)
    fun accountFine()
    fun serverUpdateFine()
    fun published()
    fun sessionUpdated(old: WSession, new: WSession)
}

/**
 * One paired server's state as last heard: the snapshot, then each live message, then the answers of
 * requests; and what follows from it for the screens (observable state) and for the owner (banners and
 * notifications). Every member is called on the main thread; timers run on [scope].
 */
class HubState(
    private val platform: Platform,
    private val scope: CoroutineScope,
    private val pairing: Pairing,
    private val serverId: String,
    private val offline: OfflineQueue,
    private val clock: () -> Long,
    private val isVisible: () -> Boolean,
    private val isActive: () -> Boolean,
    private val events: StateEvents,
) {
    // ── Observable state ────────────────────────────────────────────────────────────────────────

    /** The latest snapshot's computer (with any later `app` applied); null before the first snapshot. */
    private var facts by mutableStateOf<MacInfo?>(null)
    private var battery by mutableStateOf<MacBattery?>(null)
    private var browse by mutableStateOf<Boolean?>(null)
    private var update by mutableStateOf<ServerUpdate?>(null)
    private var debug by mutableStateOf<ServerDebug?>(null)
    private var projectsRootState by mutableStateOf<String?>(null)

    /** The stored sessions by id. */
    private var stored by mutableStateOf<Map<String, WSession>>(emptyMap())
    private var list by mutableStateOf<List<Session>>(emptyList())
    private var approvalsState by mutableStateOf<Map<String, WApproval>>(emptyMap())
    private var resolvedState by mutableStateOf<Map<String, Resolved>>(emptyMap())
    private var answeredState by mutableStateOf<Map<String, Resolution>>(emptyMap())
    private var settledState by mutableStateOf(false)
    private var projectsState by mutableStateOf<List<Project>>(emptyList())
    private var providersState by mutableStateOf<List<Provider>>(emptyList())
    private var usageState by mutableStateOf(clock().let { now -> Usage(0f, 0f, now + FIVE_HOURS, now + SEVEN_DAYS, known = false) })
    private var accountState by mutableStateOf(Account.Ok)
    private var codexState by mutableStateOf<CodexState?>(null)
    private var claudeState by mutableStateOf<ClaudeState?>(null)
    private var settingsVersion by mutableIntStateOf(0)
    private var modelsEpochState by mutableIntStateOf(0)
    private var codexEpochState by mutableIntStateOf(0)
    private var deferred by mutableStateOf<Map<String, String>>(emptyMap())
    private var scheduled by mutableStateOf("[]")
    private var replacements by mutableStateOf<Map<String, String>>(emptyMap())

    // ── Plain bookkeeping (not drawn) ───────────────────────────────────────────────────────────

    /** The server's latest usage. */
    private var wusage: WUsage? = null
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

    private val noticeFlow = MutableSharedFlow<Notice>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val serverNotes: ServerNotes by lazy { ServerNotes(platform.notes(serverId), isVisible) { noticeFlow.tryEmit(it) } }

    // ── What the screens and the hub's other parts read ─────────────────────────────────────────

    /** The app's words for this server (read afresh: it follows the snapshot's platform). */
    val words: Strings
        get() = ComputerWords.wordedFor(platform.strings, facts?.platform ?: if (isActive()) ComputerWords.platform else Mac.DARWIN)

    fun mac(online: Boolean, via: String, url: String?): Mac {
        val f = facts
        return Mac(
            name = macName(),
            online = online,
            via = via,
            url = url,
            daemonVersion = f?.daemonVersion,
            claudeVersion = f?.claudeVersion,
            battery = battery,
            platform = f?.platform ?: Mac.DARWIN,
            browseOutsideProjects = browse,
            update = update,
            debug = debug,
            unavailable = f?.unavailable ?: emptyMap(),
        )
    }

    val appUpdate: AppUpdate?
        get() {
            val f = facts ?: return null
            val code = f.appVersionCode ?: return null
            if (code <= platform.appInfo.versionCode) return null
            return AppUpdate(f.appVersionName ?: "", code, pairing.baseUrl.trimEnd('/') + "/download/android", server = serverId)
        }

    val sessions: List<Session> get() = list
    fun session(id: String): Session? = list.firstOrNull { it.id == id }
    fun wire(id: String): WSession? = stored[id]
    val approvals: Map<String, WApproval> get() = approvalsState
    val resolved: Map<String, Resolved> get() = resolvedState
    val answered: Map<String, Resolution> get() = answeredState
    val settled: Boolean get() = settledState
    val pendingApprovals: Collection<WApproval> get() = approvalsState.values

    /** The approval a stored session waits on; null for a session not stored or with none. */
    fun approval(sessionId: String): WApproval? = stored[sessionId]?.let(::askOf)

    /** That session's pending approvals not answered here, oldest first. */
    fun waitingAsks(sessionId: String): List<WApproval> {
        val answered = answeredState
        return approvalsState.values.filter { it.sessionId == sessionId && it.id !in answered }.sortedBy { it.createdAt }
    }

    val projects: List<Project> get() = projectsState
    val projectsRoot: String? get() = projectsRootState
    val providers: List<Provider> get() = providersState
    val usage: Usage get() = usageState
    val account: Account get() = accountState
    val codex: CodexState? get() = codexState
    val claude: ClaudeState? get() = claudeState
    val browseOutsideProjects: Boolean? get() = browse
    val serverUpdate: ServerUpdate? get() = update
    val serverDebug: ServerDebug? get() = debug
    val agentSettingsVersion: Int get() = settingsVersion
    val modelsEpoch: Int get() = modelsEpochState
    val codexEpoch: Int get() = codexEpochState
    val notices: SharedFlow<Notice> = noticeFlow.asSharedFlow()

    fun replacedBy(id: String): String? = replacements[id]

    /** True exactly once per session id, for a session that is new. */
    fun consumeReveal(s: Session): Boolean = s.isNew && revealed.add(s.id)

    fun deferredJson(sessionId: String): String = deferred[sessionId] ?: "[]"
    fun scheduledJson(): String = scheduled

    // ── A snapshot ──────────────────────────────────────────────────────────────────────────────

    fun snapshot(s: Snapshot) {
        val mac = s.mac
        ServerUpdate.versionChange(facts?.daemonVersion, mac.daemonVersion)?.let {
            ConnLog.add(ConnKind.Mac, ConnResult.Info, text = it)
        }

        // The computer.
        facts = mac
        projectsRootState = mac.projectsRoot
        if (isActive()) ComputerWords.set(platform.storage, mac.platform)
        batteryHeard(mac.battery)
        browse = mac.browseOutsideProjects
        updateChanged(mac.update)
        debug = mac.debug

        // The sessions, exactly the snapshot's.
        stored = s.sessions.associateBy { it.id }
        s.replaced.forEach { (old, to) -> replace(old, to) }

        // The approvals, exactly the snapshot's.
        val before = approvalsState
        val now = s.approvals.associateBy { it.id }
        if (now != before) approvalsState = now
        val gone = before.values.filter { it.id !in now }
        gone.forEach { events.approvalGone(it.id) }

        settledState = true
        setProjects(s.projects)
        setProviders(s.providers)
        wusage = s.usage
        if (firstIds == null) firstIds = s.sessions.map { it.id }.toHashSet()

        claudeState = s.claude
        codexChanged(s.codex)
        applyAccount(s.account ?: Account.Ok, live = false, inSnapshot = true)

        // Then, once.
        rebuild()
        workOutUsage()
        s.approvals.forEach { announce(it, fresh = false) }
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
                    ?: stored[died.sessionId]?.title?.takeIf { it.isNotBlank() }
                    ?: words.getString(Str.untitled_session)
                val n = died.notice(name, words.getString(Str.notice_job_died))
                if (said.add(n.id)) say(n)
            }
            is HubMessage.ApprovalAsked -> {
                val a = m.approval
                approvalsState = approvalsState + (a.id to a)
                rebuild()
                announce(a, fresh = true)
            }
            is HubMessage.ApprovalResolved -> {
                if (m.id in approvalsState) approvalsState = approvalsState - m.id
                val r = Resolved(m.decision, m.by)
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
                facts = Wire.withApp(it, m.app)
                offerAppUpdate()
            }
            is HubMessage.DeferredChanged -> deferredHeard(m.items)
            is HubMessage.NoteArrived -> serverNotes.arrived(m.note)
            is HubMessage.EventArrived, is HubMessage.EventWithdrawn, is HubMessage.AgentChanged,
            is HubMessage.WorkflowChanged, is HubMessage.ShellChanged, is HubMessage.LanChanged -> Unit
        }
    }

    private fun sessionChanged(w: WSession) {
        val old = stored[w.id]
        stored = stored + (w.id to w)
        rebuild()
        if (old != null) {
            movedOn(old, w)
            events.sessionUpdated(old, w)
        }
    }

    private fun providersChanged(next: List<Provider>) {
        val before = providersState
        val sorted = sortProviders(next)
        if (sorted.map { it.id to it.models } != before.map { it.id to it.models }) modelsEpochState++
        if (sorted != before) providersState = sorted
        rebuild()
        val now = clock()
        for (p in sorted) {
            val paused = stored.values.count { it.providerId == p.id && it.blocked != null }
            ProviderWords.notice(platform.strings, platform.storage, before.firstOrNull { it.id == p.id }, p, paused, now)?.let(::say)
        }
    }

    private fun deferredHeard(items: JSONArray) {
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

    fun sessionFrom(answer: JSONObject): WSession? {
        val o = answer.obj("chat") ?: return null
        val w = try { Wire.session(o) } catch (e: Exception) { return null }
        val old = stored[w.id]
        stored = stored + (w.id to w)
        rebuild()
        if (old != null) events.sessionUpdated(old, w)
        return w
    }

    fun patch(id: String, change: (WSession) -> WSession) {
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

    fun markAnswered(ids: Collection<String>, how: Resolution) {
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
        if (id !in resolvedState) resolvedState = resolvedState + (id to Resolved("elsewhere", null))
        rebuild()
    }

    fun accountFrom(answer: JSONObject) {
        val o = answer.obj("identity") ?: return
        val a = try { Wire.account(o) } catch (e: Exception) { return }
        applyAccount(a, live = true)
    }

    fun loginCancelled() {
        val a = accountState
        if (a.login != null) applyAccount(a.copy(login = null), live = true)
    }

    fun browseChanged(on: Boolean) { browse = on }
    fun debugChanged(d: ServerDebug?) { debug = d }
    fun claudeChanged(c: ClaudeState) { claudeState = c }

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

    fun codexChanged(c: CodexState?) {
        val old = codexState
        if ((old?.enabled == true) != (c?.enabled == true) || (old?.available == true) != (c?.available == true)) codexEpochState++
        codexState = c
    }

    fun providerChanged(p: Provider) {
        providersState = sortProviders(providersState.filter { it.id != p.id } + p)
        rebuild()
    }

    fun providerRemoved(id: String) {
        if (providersState.none { it.id == id }) return
        providersState = providersState.filter { it.id != id }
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

    /** Rebuilds [sessions] from the stored sessions (keeping the same list when nothing changed), then `published()`. */
    private fun rebuild() {
        val now = clock()
        val next = stored.values.sortedByDescending { it.lastActivityAt }.map { build(it, now) }
        if (next != list) list = next
        events.published()
    }

    /** The approval [w] waits on: the first pending of its own ids, else any pending one of its session. */
    private fun askOf(w: WSession): WApproval? {
        val pending = approvalsState
        for (id in w.pendingApprovalIds) pending[id]?.let { return it }
        return pending.values.firstOrNull { it.sessionId == w.id }
    }

    private fun providerOf(w: WSession): Provider? = w.providerId?.let { id -> providersState.firstOrNull { it.id == id } }

    private fun build(w: WSession, now: Long): Session {
        val words = words
        val ask = askOf(w)
        val phase = when (w.state) {
            "launching" -> Phase.Starting
            "busy" -> Phase.Working
            "your_turn" -> Phase.NeedsYou
            "resting" -> Phase.Idle
            "broke" -> Phase.Error
            "over" -> Phase.Ended
            else -> Phase.Unknown
        }
        val state = when {
            ask != null || phase == Phase.NeedsYou -> SessionState.NeedsYou
            phase == Phase.Working || phase == Phase.Starting -> SessionState.Working
            else -> SessionState.Idle
        }
        fun or(text: String?, fallback: Str): String = text?.takeIf { it.isNotBlank() } ?: words.getString(fallback)
        val line = when {
            ask != null -> or(ask.summary, Str.activity_needs_you)
            phase == Phase.NeedsYou && w.menu == null && !w.questionText.isNullOrBlank() -> w.questionText!!
            phase == Phase.NeedsYou -> or(w.activity, Str.activity_needs_you)
            w.stoppedForAway -> words.getString(Str.activity_paused_away)
            phase == Phase.Starting -> or(w.activity, Str.activity_starting)
            phase == Phase.Working -> or(w.activity, Str.activity_working)
            phase == Phase.Error -> or(w.lastText, Str.activity_error)
            phase == Phase.Ended -> or(w.lastText, Str.activity_ended)
            phase == Phase.Idle && w.monitorsRunning > 0 && w.agentsRunning == 0 ->
                words.getQuantityString(Plural.status_waiting_monitors, w.monitorsRunning, w.monitorsRunning)
            else -> or(w.lastText, Str.activity_waiting)
        }
        val provider = providerOf(w)
        val blocked = w.blocked
        val activity = if (blocked != null && state == SessionState.Idle && phase != Phase.Ended && holds(blocked, now)) {
            AccountWords.activity(platform.strings, blocked, accountState, provider?.name, now, p = provider)
        } else {
            readableLine(line) ?: ""
        }
        val named = w.model?.takeIf { it.isNotBlank() }
            ?: provider?.takeIf { it.kind != "anthropic" }?.models?.default?.takeIf { it.isNotBlank() }
        val first = firstIds
        return Session(
            hex = w.id.filter { it.isLetterOrDigit() }.take(2).lowercase().ifEmpty { "··" },
            id = w.id,
            name = w.title.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: words.getString(Str.untitled_session),
            project = w.projectName,
            state = state,
            model = named ?: words.getString(Str.model_default),
            mode = w.permissionMode,
            activity = activity,
            updatedAt = w.lastActivityAt,
            isNew = first != null && w.id !in first && w.id !in knownSince,
            phase = phase,
            cwd = w.cwd,
            origin = w.origin,
            stoppedForAway = w.stoppedForAway,
            queued = w.queued,
            providerId = w.providerId,
            contextPct = w.contextPct?.toFloat(),
            costUsd = w.costUsd,
            term = w.term,
            menu = w.menu,
            loginScreen = w.loginScreen,
            createdAt = w.createdAt,
            agentsRunning = w.agentsRunning,
            shellsRunning = w.shellsRunning,
            monitorsRunning = w.monitorsRunning,
            blocked = blocked,
            bypassAvailable = w.bypassAvailable,
            endedBy = w.endedBy,
            browsable = w.browsable,
            outsideProjects = w.outsideProjects,
            agent = w.agent,
            switchedFrom = w.switchedFrom,
            switchedTo = w.switchedTo,
            agentJob = w.agentJob,
            agentRunning = w.agentRunning,
            removeLeavesOpen = w.removeLeavesOpen,
            agentOutdated = w.agentOutdated,
            died = w.died,
            question = w.question,
            questionText = if (ask == null && w.menu == null) w.questionText else null,
            blockedCalls = w.blockedCalls,
            effort = w.effort,
            modelDefault = named == null,
            turnStartedAt = w.turnStartedAt ?: 0L,
            todo = w.todo,
            turn = w.turn,
            verb = w.verb,
        )
    }

    /** A block holds unless it is a limit or model block whose reset has passed (and no resume armed or ready). */
    private fun holds(b: Blocked, now: Long): Boolean {
        if (b.kind != Blocked.LIMIT && b.kind != Blocked.MODEL) return true
        val at = b.resetsAt ?: return true
        if (b.resume?.armed == true || b.resume?.ready == true) return true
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
        ReadState.moved(platform.storage, serverId, old, to, stored[to]?.lastActivityAt ?: 0L)
    }

    private fun setProjects(next: List<Project>) {
        val sorted = next.sortedWith(compareBy(nullsLast(reverseOrder())) { it.lastActivityAt })
        if (sorted != projectsState) projectsState = sorted
    }

    private fun setProviders(next: List<Provider>) {
        val sorted = sortProviders(next)
        if (sorted != providersState) providersState = sorted
    }

    private fun sortProviders(next: List<Provider>): List<Provider> =
        next.sortedWith(compareBy<Provider> { !it.builtIn }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    // ── The account ─────────────────────────────────────────────────────────────────────────────

    private fun applyAccount(a: Account, live: Boolean, inSnapshot: Boolean = false) {
        val before = accountState
        val first = !accountHeard
        accountHeard = true
        if (!a.needsYou && (before.needsYou || first)) events.accountFine()
        if (a == before) return
        accountState = a
        if (!inSnapshot) {
            if (stored.values.any { it.blocked != null }) rebuild()
            workOutUsage()
        }
        if (a.episode == before.episode) return
        if (!AgentLead.claudeAvailable(claudeState)) return
        val n = AccountWords.notice(platform.strings, a, macName(), clock(), both = AgentLead.both(claudeState, codexState)) ?: return
        if (!accountNoticed(platform.storage, a.episode)) return
        if (isVisible()) {
            if (live) noticeFlow.tryEmit(n)
        } else if (n.kind == Notice.Kind.Account) {
            events.notice(n)
        }
    }

    // ── The usage meters ────────────────────────────────────────────────────────────────────────

    private fun workOutUsage() {
        val now = clock()
        var acct = accountState
        val limit = acct.limit
        if (acct.state == Account.LIMITED && limit?.resetsAt != null && limit.resetsAt <= now) {
            acct = Account(plan = acct.plan, checkedAt = acct.checkedAt, loginExpiresAt = acct.loginExpiresAt)
            accountState = acct
            if (stored.values.any { it.blocked != null }) rebuild()
        }
        val w = wusage
        val official = w?.takeIf { it.source == "from_anthropic" }
        val fh = official?.fiveHour
        val sd = official?.sevenDay
        fun passed(win: Window) = win.resetsAt in 1..now
        val resting = acct.resting(now)?.takeIf { !it.usingCredits && it.resetsAt != null }
        val hit5 = resting?.takeIf { it.window == "short_window" }
        val hit7 = resting?.takeIf { it.window == "weekly_window" }
        fun meter(hit: Account.Limit?, win: Window?): Float = when {
            hit != null -> 1f
            win == null || passed(win) -> 0f
            else -> (win.pct / 100).toFloat().coerceIn(0f, 1f)
        }
        fun resetAt(hit: Account.Limit?, win: Window?, otherwise: Long): Long =
            hit?.resetsAt ?: win?.takeIf { !passed(it) && it.resetsAt > 0 }?.resetsAt ?: otherwise
        val fiveHour = meter(hit5, fh)
        val sevenDay = meter(hit7, sd)
        val reported = UsageWindow.fiveHourReported(w?.fiveHour, w?.sevenDay, hit5 != null)
        val prev = usageState
        val limitedAt = if (fiveHour >= 0.999f && reported) {
            prev.limitedAt ?: (if (hit5 != null) acct.since else null) ?: w?.observedAt ?: now
        } else null
        val weekLimitedAt = if (sevenDay >= 0.999f) {
            prev.weekLimitedAt ?: (if (hit7 != null) acct.since else null) ?: w?.observedAt ?: now
        } else null
        val known = if (reported) (fh != null && !passed(fh)) || hit5 != null else (sd != null && !passed(sd)) || hit7 != null
        val models = ModelWeeks.of(w?.models ?: emptyList(), acct, now)
        var u = Usage(
            fiveHour = fiveHour,
            sevenDay = sevenDay,
            fiveHourResetAt = resetAt(hit5, fh, now + FIVE_HOURS),
            sevenDayResetAt = resetAt(hit7, sd, now + SEVEN_DAYS),
            limitedAt = limitedAt,
            weekLimitedAt = weekLimitedAt,
            known = known,
            stale = w?.source == "outdated",
            models = models,
            rate = official?.rate,
            weekReported = UsageWindow.weekReported(sd, now, hit7 != null),
        )
        if (!reported) u = UsageWindow.weekAsDisk(u)
        if (u != usageState) usageState = u

        // The timer: the next moment anything resets.
        val next = listOfNotNull(fh?.resetsAt, sd?.resetsAt, acct.limit?.resetsAt, *models.map { it.resetsAt }.toTypedArray())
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
    private fun say(n: Notice) {
        if (isVisible()) noticeFlow.tryEmit(n) else events.notice(n)
    }

    private fun macName(): String = facts?.name ?: pairing.macName

    /** A shown name for session [id], else [title]. */
    private fun nameOf(id: String, title: String): String = session(id)?.name ?: title

    private fun announce(a: WApproval, fresh: Boolean) {
        if (a.id in seen) return
        if (a.agentId == null) {
            notify(a)
            return
        }
        if (a.id in asks) return
        val wait = if (fresh) AGENT_WAIT else {
            val now = clock()
            AGENT_WAIT - (now - minOf(a.createdAt, now))
        }
        if (wait <= 0) {
            notify(a)
            return
        }
        if (closed) return
        asks[a.id] = scope.launch {
            delay(wait)
            asks.remove(a.id)
            val now = approvalsState[a.id] ?: return@launch
            if (a.id in answeredState || a.id in resolvedState) return@launch
            notify(now)
        }
    }

    private fun notify(a: WApproval) {
        if (!seen.add(a.id)) return
        if (isVisible()) {
            val kind = when (a.kind) {
                "inquiry" -> Notice.Kind.Question
                "proposal" -> Notice.Kind.Plan
                else -> Notice.Kind.Approval
            }
            val title = session(a.sessionId)?.name ?: a.summary
            val text = a.agentLabel?.let { words.getString(Str.notice_agent_asks, it, a.summary) } ?: a.summary
            noticeFlow.tryEmit(Notice("a:${a.id}", kind, a.sessionId, title, text))
        } else {
            events.approval(a, session(a.sessionId))
        }
    }

    /** "A session moved on": a socket's session whose state differs from the stored one's. */
    private fun movedOn(old: WSession, new: WSession) {
        if (old.state == new.state) return
        val id = new.id
        moves.remove(id)?.cancel()
        when {
            new.state == "resting" && old.state == "busy" -> later(id) {
                val cur = stored[id] ?: return@later
                if (cur.state != "resting" || cur.agentsRunning > 0 || cur.monitorsRunning > 0 || cur.blocked != null) return@later
                val text = cur.lastText?.let(::readableLine) ?: words.getString(Str.notice_finished)
                val n = Notice("Finished:$id:${cur.lastActivityAt}", Notice.Kind.Finished, id, nameOf(id, cur.title), text)
                if (said.add(n.id)) say(n)
            }
            new.state == "your_turn" -> later(id) {
                val cur = stored[id] ?: return@later
                if (cur.state != "your_turn" || askOf(cur) != null) return@later
                sayWaiting(cur)
            }
            new.state == "broke" -> if (new.blocked == null) {
                val text = new.lastText?.takeIf { it.isNotBlank() } ?: words.getString(Str.activity_error)
                say(Notice("error:$id:${new.lastActivityAt}", Notice.Kind.Error, id, nameOf(id, new.title), text))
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

    /** The `Waiting` notice for [w], once per id. */
    private fun sayWaiting(w: WSession) {
        val text = w.question?.takeIf { it.isNotBlank() } ?: w.menu?.title?.takeIf { it.isNotBlank() } ?: words.getString(Str.notice_waiting)
        val menu = if (w.term != null && w.agent != AgentKind.CODEX) w.menu else null
        val n = Notice("Waiting:${w.id}:${w.lastActivityAt}", Notice.Kind.Waiting, w.id, nameOf(w.id, w.title), text, menu)
        if (said.add(n.id)) say(n)
    }

    /** After a snapshot: a session whose ask the snapshot dropped, now `your_turn` with none pending, is said waiting. */
    private fun askedAgain(gone: List<WApproval>) {
        for (sid in gone.map { it.sessionId }.distinct()) {
            val w = stored[sid] ?: continue
            if (w.state == "your_turn" && askOf(w) == null) sayWaiting(w)
        }
    }

    private fun batteryHeard(b: MacBattery?) {
        battery = b
        if (b == null) return
        val prefs = platform.storage.prefs("hypernova")
        val key = Servers.scoped("macBatteryWarned", serverId)
        val warned = prefs.getBoolean(key, false)
        if (!b.draining || b.percent > 25) {
            if (warned) prefs.edit().remove(key).apply()
        } else if (b.percent <= 20 && !warned) {
            prefs.edit().putBoolean(key, true).apply()
            say(Notice("battery", Notice.Kind.Power, null, macName(), words.getString(Str.notice_mac_battery, b.percent)))
        }
    }

    private fun offerAppUpdate() {
        val u = appUpdate ?: return
        if (isVisible()) return
        if (!NotificationPrefsStore.get(platform.storage).allows(Notice.Kind.Update)) return
        if (!updateNoticed(platform.storage, u.versionCode)) return
        events.notice(updateNotice(platform.strings, u))
    }

    private companion object {
        const val FIVE_HOURS = 5L * 60 * 60 * 1000
        const val SEVEN_DAYS = 7L * 24 * 60 * 60 * 1000
        const val STEP = 10_000L
        const val AGENT_WAIT = 10_000L
        const val MOVE_WAIT = 1_500L
    }
}
