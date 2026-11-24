// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import com.prudnikweb.hypernova.data.files.FetchResult
import com.prudnikweb.hypernova.data.activity.Fetched
import com.prudnikweb.hypernova.data.files.FolderPage
import com.prudnikweb.hypernova.data.files.OpenedFile
import com.prudnikweb.hypernova.data.activity.Period
import com.prudnikweb.hypernova.data.files.ResumePoint
import org.json.JSONObject

/**
 * The hub for one paired server, put together: it makes the parts ([HubState], [HubLink], [HubFailures],
 * [HubChat], [HubCalls]), connects them, routes the server's messages to them, and gives the screens [Hub].
 * Every behaviour is a part's; this class only passes calls on.
 */
class LiveHub(
    platform: Platform,
    scope: CoroutineScope,
    val pairing: Pairing,
    toast: (String) -> Unit,
    onApproval: (WApproval, Session?) -> Unit,
    onApprovalGone: (String) -> Unit = {},
    isVisible: () -> Boolean = { true },
    onNotice: (Notice) -> Unit = {},
    onSessionReplaced: (String) -> Unit = {},
    onAccountFine: () -> Unit = {},
    onServerUpdateFine: () -> Unit = {},
    heldOpen: () -> Boolean = { true },
    val serverId: String = Servers.LEGACY_ID,
    onScreen: () -> Boolean = isVisible,
    isActive: () -> Boolean = { true },
    clock: () -> Long = System::currentTimeMillis,
) : Hub {

    // ═══ The parts, made once each, in the order they need each other ═════════════════════════════

    /** The device, kept for [appUpdate]'s own version code (read each time). */
    private val device: Platform = platform

    private val api = Api(pairing.baseUrl, pairing.token)

    private val certs = DeviceCertStore(platform.storage, platform.deviceKeys, serverId)

    private val offline = OfflineQueue(PrefsQueueStore(platform.storage.prefs(PREFS), Servers.scoped(QUEUE_KEY, serverId)))

    private val state: HubState = HubState(
        platform, scope, pairing, serverId, offline, clock, isVisible, isActive,
        object : StateEvents {
            override fun approval(a: WApproval, s: Session?) = onApproval(a, s)
            override fun approvalGone(id: String) = onApprovalGone(id)
            override fun notice(n: Notice) = onNotice(n)
            override fun sessionReplaced(old: String) = onSessionReplaced(old)
            override fun accountFine() = onAccountFine()
            override fun serverUpdateFine() = onServerUpdateFine()
            override fun published() = chat.published()
            override fun sessionUpdated(old: WSession, new: WSession) = chat.sessionUpdated(old, new)
        },
    )

    private val hubLink: HubLink<HubMessage> = HubLink(
        platform, scope, pairing, api, certs, clock, heldOpen, onScreen,
        object : LinkEvents<HubMessage> {
            override fun snapshot(s: Snapshot) = applySnapshot(s, live = false)
            override fun read(message: JSONObject): HubMessage? = HubMessage.read(message)
            override fun message(m: HubMessage) = route(m)
            override fun connected() = chat.connected()
        },
    )

    private val failures = HubFailures(platform, { state.words }, { hubLink.unpair() })

    private val chat: HubChat = HubChat(
        platform, scope, api, state, failures, offline, clock, toast,
        { hubLink.link.state },
        { req -> calls.start(req) },
    )

    private val calls: HubCalls = HubCalls(
        platform, scope, api, state, failures, toast,
        { mac.name },
        { sessionId -> chat.menuAnswered(sessionId) },
        { sessionId, text -> chat.send(sessionId, text, emptyList(), false) },
    )

    // ═══ The server's messages ════════════════════════════════════════════════════════════════════

    /** A snapshot: the state, then the chat, then (from the socket) the open session's history, then the listener. */
    private fun applySnapshot(s: Snapshot, live: Boolean) {
        state.snapshot(s)
        chat.snapshotApplied()
        if (live) chat.resynced()
        hubLink.listener(s.lan)
    }

    private fun route(m: HubMessage) {
        when (m) {
            is HubMessage.Resync -> applySnapshot(m.snapshot, live = true)
            is HubMessage.EventArrived -> chat.event(m.sessionId, m.event)
            is HubMessage.EventWithdrawn -> chat.eventWithdrawn(m.sessionId, m.id)
            is HubMessage.AgentChanged -> chat.agentChanged(m.agent, m.superseded)
            is HubMessage.WorkflowChanged -> chat.workflowChanged(m.workflow)
            is HubMessage.ShellChanged -> chat.shellChanged(m.shell)
            is HubMessage.LanChanged -> hubLink.addresses(m.lan)
            else -> state.message(m)
        }
    }

    // ═══ LiveHub's own members ════════════════════════════════════════════════════════════════════

    fun start() = hubLink.start()

    fun pause() = hubLink.pause()

    val pendingApprovals: Collection<WApproval> get() = state.pendingApprovals

    val synced: Boolean get() = state.settled

    val lastHeardAt: Long get() = hubLink.lastHeardAt

    suspend fun answerMenuFrom(sessionId: String, menuId: String, choice: Int, shownAt: Long?): NotifySent =
        calls.answerMenuFrom(sessionId, menuId, choice, shownAt)

    fun answerAsync(id: String, answer: Answer): Deferred<Boolean> = calls.answerAsync(id, answer)

    fun answerSent(id: String, answer: Answer): Deferred<NotifySent> = calls.answerSent(id, answer)

    suspend fun forget(): Result<Unit> = calls.forget()

    // ═══ Hub: the server's state ══════════════════════════════════════════════════════════════════

    override val mac: Mac
        get() = state.mac(
            online = hubLink.connected,
            via = if (hubLink.routeKind == RouteKind.Local) Mac.VIA_LOCAL else Mac.VIA_REMOTE,
            url = hubLink.routeBase,
        )
    override val link: Link get() = hubLink.link
    override val usage: Usage get() = state.usage
    override val sessions: List<Session> get() = state.sessions
    override val projects: List<Project> get() = state.projects
    override val projectsRoot: String? get() = state.projectsRoot
    override val providers: List<Provider> get() = state.providers
    override val account: Account get() = state.account
    override val codex: CodexState? get() = state.codex
    override val claude: ClaudeState? get() = state.claude
    /**
     * The state's, except while the link is down because the server speaks a newer protocol and its version
     * check offered an app newer than this one: then that offer (the overview can't be read to give one).
     */
    override val appUpdate: AppUpdate?
        get() {
            val l = hubLink.link
            val offer = l.offer
            if (l.problem == Problem.AppOutdated && offer != null && offer.versionCode > device.appInfo.versionCode) return offer
            return state.appUpdate
        }
    override val notices: Flow<Notice> get() = state.notices
    override val agentSettingsVersion: Int get() = state.agentSettingsVersion

    override fun session(id: String): Session? = state.session(id)
    override fun replacedBy(id: String): String? = state.replacedBy(id)
    override fun consumeReveal(s: Session): Boolean = state.consumeReveal(s)
    override fun approval(sessionId: String): WApproval? = state.approval(sessionId)
    override fun waitingAsks(sessionId: String): List<WApproval> = state.waitingAsks(sessionId)
    override fun deferredJson(sessionId: String): String = state.deferredJson(sessionId)
    override fun scheduledJson(): String = state.scheduledJson()

    // ═══ Hub: the chats ═══════════════════════════════════════════════════════════════════════════

    override fun transcript(id: String): List<Item> = chat.transcript(id)
    override fun chatTimes(id: String): ChatTimes = chat.chatTimes(id)
    override fun loadingTranscript(id: String): Boolean = chat.loadingTranscript(id)
    override fun transcriptError(id: String): String? = chat.transcriptError(id)
    override fun reloadTranscript(id: String) = chat.reloadTranscript(id)
    override fun hasEarlier(id: String): Boolean = chat.hasEarlier(id)
    override fun loadingEarlier(id: String): Boolean = chat.loadingEarlier(id)
    override fun loadEarlier(id: String) = chat.loadEarlier(id)
    override fun sending(id: String): Boolean = chat.sending(id)
    override fun opened(id: String) = chat.opened(id)
    override fun agents(sessionId: String): AgentBoard = chat.agents(sessionId)
    override suspend fun agentEvents(sessionId: String, agentId: String): Result<List<WEvent>> = chat.agentEvents(sessionId, agentId)
    override fun agentTranscript(sessionId: String, agentId: String, events: List<WEvent>): List<Item> =
        chat.agentTranscript(sessionId, agentId, events)
    override suspend fun send(sessionId: String, text: String, files: List<Attachment>, replace: Boolean): Result<String> =
        chat.send(sessionId, text, files, replace)
    override fun waiting(sessionId: String): List<Item.User> = chat.waiting(sessionId)
    override fun waitingCount(sessionId: String): Int = chat.waitingCount(sessionId)
    override fun orphanedPrompts(): List<Item.User> = chat.orphanedPrompts()
    override fun editWaiting(waitingId: String, text: String): Boolean = chat.editWaiting(waitingId, text)
    override fun removeWaiting(waitingId: String) = chat.removeWaiting(waitingId)
    override suspend fun startFromWaiting(waitingId: String): Result<String> = chat.startFromWaiting(waitingId)
    override suspend fun editHeld(sessionId: String, heldId: String, text: String): Result<Unit> = chat.editHeld(sessionId, heldId, text)
    override fun heldCount(sessionId: String): Int = chat.heldCount(sessionId)
    override suspend fun removeHeld(sessionId: String, heldId: String): Result<Unit> = chat.removeHeld(sessionId, heldId)
    override suspend fun openWaitingEdit(sessionId: String, item: Item.User): Result<WaitingEdit> = chat.openWaitingEdit(sessionId, item)
    override suspend fun saveWaitingEdit(edit: WaitingEdit, text: String): Result<Unit> = chat.saveWaitingEdit(edit, text)
    override fun cancelWaitingEdit(edit: WaitingEdit) = chat.cancelWaitingEdit(edit)
    override suspend fun removeWaitingMessage(sessionId: String, item: Item.User): Result<Unit> = chat.removeWaitingMessage(sessionId, item)

    // ═══ Hub: the actions ═════════════════════════════════════════════════════════════════════════

    override suspend fun upload(file: Upload): Result<Attachment> = calls.upload(file)
    override suspend fun sendClientLog(file: Upload): Result<ClientLogSaved> = calls.sendClientLog(file)
    override suspend fun commands(cwd: String?): Result<List<SlashCommand>> = calls.commands(cwd)
    override suspend fun askAside(sessionId: String, question: String): Result<Aside> = calls.askAside(sessionId, question)
    override suspend fun aside(sessionId: String): Result<Aside?> = calls.aside(sessionId)
    override suspend fun permissionRules(sessionId: String): Result<PermissionRules> = calls.permissionRules(sessionId)
    override suspend fun answerMenu(sessionId: String, menuId: String, choice: Int?, alt: Boolean): Result<Unit> =
        calls.answerMenu(sessionId, menuId, choice, alt)
    override suspend fun menuStep(sessionId: String, menuId: String, move: Int?, step: Int?): Result<Unit> =
        calls.menuStep(sessionId, menuId, move, step)
    override suspend fun setMode(sessionId: String, mode: String): Result<Boolean> = calls.setMode(sessionId, mode)
    override suspend fun setModel(sessionId: String, model: String?, confirmPaid: Boolean, confirmSwitch: Boolean): Result<ModelSwitch> =
        calls.setModel(sessionId, model, confirmPaid, confirmSwitch)
    override suspend fun setEffort(sessionId: String, effort: String, confirmSwitch: Boolean): Result<Boolean> =
        calls.setEffort(sessionId, effort, confirmSwitch)
    override fun interrupt(sessionId: String) = calls.interrupt(sessionId)
    override suspend fun resume(sessionId: String): Result<String> = calls.resume(sessionId)
    override suspend fun reopen(sessionId: String): Result<String> = calls.reopen(sessionId)
    override fun answer(sessionId: String, item: Item.Approval, answer: Answer) = calls.answer(sessionId, item, answer)
    override suspend fun answerApproval(id: String, answer: Answer): Boolean = calls.answerApproval(id, answer)
    override suspend fun allowSeveral(sessionId: String, ids: List<String>): Result<Int> = calls.allowSeveral(sessionId, ids)
    override suspend fun renameSession(sessionId: String, name: String): Result<Unit> = calls.renameSession(sessionId, name)
    override suspend fun stopSession(sessionId: String): Result<Unit> = calls.stopSession(sessionId)
    override suspend fun deleteSession(sessionId: String): Result<Unit> = calls.deleteSession(sessionId)
    override suspend fun respawnSession(sessionId: String): Result<Unit> = calls.respawnSession(sessionId)
    override suspend fun restartSession(sessionId: String): Result<Unit> = calls.restartSession(sessionId)
    override suspend fun respawnOutdated(sessionIds: List<String>): Result<List<JobRestart>> = calls.respawnOutdated(sessionIds)
    override suspend fun start(req: NewSessionRequest): Result<String> = calls.start(req)
    override suspend fun models(fresh: Boolean): Result<List<ModelList>> = calls.models(fresh)
    override suspend fun files(path: String): Result<FolderPage> = calls.files(path)
    override suspend fun folders(path: String?, hidden: Boolean): Result<Folders> = calls.folders(path, hidden)
    override suspend fun file(path: String): Result<OpenedFile> = calls.file(path)
    override suspend fun download(
        source: String,
        target: java.io.File,
        resume: ResumePoint?,
        onStart: (etag: String?) -> Unit,
        onProgress: (done: Long, total: Long) -> Unit,
    ): Result<FetchResult> = calls.download(source, target, resume, onStart, onProgress)
    override suspend fun preview(path: String?, port: Int?): Result<String> = calls.preview(path, port)
    override suspend fun saveProvider(id: String?, input: ProviderInput): Result<ProviderSaved> = calls.saveProvider(id, input)
    override suspend fun deleteProvider(id: String): Result<Unit> = calls.deleteProvider(id)
    override suspend fun checklist(): Result<String> = calls.checklist()
    override suspend fun terminal(sessionId: String): Result<TermTicket> = calls.terminal(sessionId)
    override suspend fun openOnMac(sessionId: String): Result<Pair<String, Boolean>> = calls.openOnMac(sessionId)
    override suspend fun checkAccount(): Result<Unit> = calls.checkAccount()
    override suspend fun signIn(onMac: Boolean, console: Boolean, again: Boolean): Result<Unit> = calls.signIn(onMac, console, again)
    override suspend fun sendSignInCode(code: String): Result<Unit> = calls.sendSignInCode(code)
    override suspend fun cancelSignIn(): Result<Unit> = calls.cancelSignIn()
    override suspend fun switchProvider(sessionId: String, providerId: String): Result<String> = calls.switchProvider(sessionId, providerId)
    override suspend fun autoContinue(sessionId: String, on: Boolean): Result<Unit> = calls.autoContinue(sessionId, on)
    override suspend fun continueAfterLimit(sessionId: String): Result<String> = calls.continueAfterLimit(sessionId)
    override suspend fun activityReport(period: Period): Fetched = calls.activityReport(period)
    override suspend fun loadDeferred(sessionId: String): Result<Unit> = calls.loadDeferred(sessionId)
    override suspend fun loadScheduled(): Result<Unit> = calls.loadScheduled()
    override suspend fun createProject(name: String): Result<String> = calls.createProject(name)
    override suspend fun addDeferredNewSession(
        folder: String,
        agent: String,
        permissionMode: String?,
        text: String,
        whenJson: String,
        attachments: List<String>,
        confirmRun: Boolean,
    ): Result<Unit> = calls.addDeferredNewSession(folder, agent, permissionMode, text, whenJson, attachments, confirmRun)
    override suspend fun addDeferred(sessionId: String, text: String, whenJson: String, attachments: List<String>): Result<Unit> =
        calls.addDeferred(sessionId, text, whenJson, attachments)
    override suspend fun editDeferred(id: String, text: String?, whenJson: String?, attachments: List<String>?): Result<Unit> =
        calls.editDeferred(id, text, whenJson, attachments)
    override suspend fun cancelDeferred(id: String): Result<Unit> = calls.cancelDeferred(id)
    override suspend fun retryDeferred(id: String): Result<Unit> = calls.retryDeferred(id)
    override suspend fun sendDeferredNow(id: String): Result<Unit> = calls.sendDeferredNow(id)
    override suspend fun agentSettings(): Result<AgentSettingsReply> = calls.agentSettings()
    override suspend fun changeAgentSetting(agent: String, key: String, value: Any, expected: String?): Result<SettingChange> =
        calls.changeAgentSetting(agent, key, value, expected)
    override suspend fun undoAgentSetting(agent: String, expected: String): Result<Unit> = calls.undoAgentSetting(agent, expected)
    override suspend fun agentExt(method: String, path: String, body: JSONObject?, slow: Boolean): Result<JSONObject> =
        calls.agentExt(method, path, body, slow)
    override suspend fun sessionMcp(id: String): Result<SessionMcpReply> = calls.sessionMcp(id)
    override suspend fun checkProvider(id: String): Result<Provider> = calls.checkProvider(id)
    override suspend fun checkNewProvider(kind: String, baseUrl: String?, apiKey: String?, id: String?): Result<ProviderCheck> =
        calls.checkNewProvider(kind, baseUrl, apiKey, id)
    override suspend fun setBrowseOutsideProjects(on: Boolean): Result<Unit> = calls.setBrowseOutsideProjects(on)
    override suspend fun setAutoUpdate(on: Boolean): Result<Unit> = calls.setAutoUpdate(on)
    override suspend fun setServerDebug(on: Boolean): Result<Unit> = calls.setServerDebug(on)
    override suspend fun setClaudeAgents(on: Boolean): Result<ClaudeState?> = calls.setClaudeAgents(on)
    override suspend fun setLoginContinue(on: Boolean): Result<ClaudeState?> = calls.setLoginContinue(on)
    override suspend fun setCodexEnabled(on: Boolean): Result<CodexState?> = calls.setCodexEnabled(on)
    override suspend fun codexModels(fresh: Boolean): Result<List<CodexModel>> = calls.codexModels(fresh)
    override suspend fun setCodexModel(sessionId: String, model: String?, effort: String?): Result<ModelSwitch> =
        calls.setCodexModel(sessionId, model, effort)
    override suspend fun switchPreview(sessionId: String, to: String, context: String): Result<SwitchPreview> =
        calls.switchPreview(sessionId, to, context)
    override suspend fun switchAgent(sessionId: String, to: String, text: String, model: String?, effort: String?, mode: String?): Result<String> =
        calls.switchAgent(sessionId, to, text, model, effort, mode)
    override suspend fun blocked(sessionId: String): Result<List<BlockedCall>> = calls.blocked(sessionId)
    override suspend fun retryBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = calls.retryBlocked(sessionId, id)
    override suspend fun dismissBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = calls.dismissBlocked(sessionId, id)
    override suspend fun searchHistory(query: String): Result<TextHits?> = calls.searchHistory(query)

    // ═══ Hub: the link ════════════════════════════════════════════════════════════════════════════

    override fun retry() = hubLink.retry()

    override fun foreground(visible: Boolean) {
        if (!visible) return
        state.foreground()
        hubLink.foreground()
    }

    override fun close() {
        hubLink.close()
        state.close()
    }

    private companion object {
        const val PREFS = "hypernova"
        const val QUEUE_KEY = "offlineQueue"
    }
}
