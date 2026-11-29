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
 * [HubChat], [HubCalls]), connects them, routes the server's messages to them, and gives the screens [Station].
 * Every behaviour is a part's; this class only passes calls on.
 */
class NetStation(
    platform: Platform,
    scope: CoroutineScope,
    val enrolment: Enrolment,
    toast: (String) -> Unit,
    onApproval: (PermitRecord, Chat?) -> Unit,
    onApprovalGone: (String) -> Unit = {},
    isVisible: () -> Boolean = { true },
    onNotice: (Alert) -> Unit = {},
    onSessionReplaced: (String) -> Unit = {},
    onAccountFine: () -> Unit = {},
    onServerUpdateFine: () -> Unit = {},
    heldOpen: () -> Boolean = { true },
    val serverId: String = Servers.LEGACY_ID,
    onScreen: () -> Boolean = isVisible,
    isActive: () -> Boolean = { true },
    clock: () -> Long = System::currentTimeMillis,
) : Station {

    // ═══ The parts, made once each, in the order they need each other ═════════════════════════════

    /** The device, kept for [appUpgrade]'s own version code (read each time). */
    private val device: Platform = platform

    private val api = Caller(enrolment.address, enrolment.secret)

    private val certs = PhoneCredentialStore(platform.storage, platform.deviceKeys, serverId)

    private val offline = Outbox(PrefsOutboxStore(platform.storage.prefs(PREFS), Servers.scoped(QUEUE_KEY, serverId)))

    private val state: HubState = HubState(
        platform, scope, enrolment, serverId, offline, clock, isVisible, isActive,
        object : StateEvents {
            override fun approval(a: PermitRecord, s: Chat?) = onApproval(a, s)
            override fun approvalGone(id: String) = onApprovalGone(id)
            override fun notice(n: Alert) = onNotice(n)
            override fun sessionReplaced(old: String) = onSessionReplaced(old)
            override fun accountFine() = onAccountFine()
            override fun serverUpdateFine() = onServerUpdateFine()
            override fun published() = chat.published()
            override fun sessionUpdated(old: ChatRecord, new: ChatRecord) = chat.sessionUpdated(old, new)
        },
    )

    private val hubLink: HubLink<HubMessage> = HubLink(
        platform, scope, enrolment, api, certs, clock, heldOpen, onScreen,
        object : LinkEvents<HubMessage> {
            override fun snapshot(s: Overview) = applySnapshot(s, live = false)
            override fun read(message: JSONObject): HubMessage? = HubMessage.read(message)
            override fun message(m: HubMessage) = route(m)
            override fun connected() = chat.connected()
        },
    )

    private val failures = HubFailures(platform, { state.words }, { hubLink.unpair() })

    private val chat: HubChat = HubChat(
        platform, scope, api, state, failures, offline, clock, toast,
        { hubLink.link.condition },
        { req -> calls.start(req) },
    )

    private val calls: HubCalls = HubCalls(
        platform, scope, api, state, failures, toast,
        { computer.name },
        { sessionId -> chat.menuAnswered(sessionId) },
        { sessionId, text -> chat.send(sessionId, text, emptyList(), false) },
    )

    // ═══ The server's messages ════════════════════════════════════════════════════════════════════

    /** A snapshot: the state, then the chat, then (from the socket) the open session's history, then the listener. */
    private fun applySnapshot(s: Overview, live: Boolean) {
        state.snapshot(s)
        chat.snapshotApplied()
        if (live) chat.resynced()
        hubLink.listener(s.localNet)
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

    // ═══ NetStation's own members ══════════════════════════════════════════════════════════════════

    fun start() = hubLink.start()

    fun pause() = hubLink.pause()

    val pendingApprovals: Collection<PermitRecord> get() = state.pendingApprovals

    val synced: Boolean get() = state.settled

    val lastHeardAt: Long get() = hubLink.lastHeardAt

    suspend fun answerMenuFrom(sessionId: String, menuId: String, choice: Int, shownAt: Long?): NotifySent =
        calls.answerMenuFrom(sessionId, menuId, choice, shownAt)

    fun answerAsync(id: String, answer: Ruling): Deferred<Boolean> = calls.answerAsync(id, answer)

    fun answerSent(id: String, answer: Ruling): Deferred<NotifySent> = calls.answerSent(id, answer)

    suspend fun forget(): Result<Unit> = calls.forget()

    // ═══ Station: the server's state ══════════════════════════════════════════════════════════════════

    override val computer: Computer
        get() = state.mac(
            online = hubLink.connected,
            via = if (hubLink.routeKind == LaneKind.Near) Computer.OVER_LOCAL else Computer.OVER_REMOTE,
            url = hubLink.routeBase,
        )
    override val reach: Reach get() = hubLink.link
    override val allowance: Allowance get() = state.usage
    override val chats: List<Chat> get() = state.sessions
    override val workspaces: List<Workspace> get() = state.projects
    override val workspacesRoot: String? get() = state.projectsRoot
    override val backends: List<BackendInfo> get() = state.providers
    override val identity: Identity get() = state.account
    override val codex: CodexFacts? get() = state.codex
    override val claude: ClaudeFacts? get() = state.claude
    /**
     * The state's, except while the link is down because the server speaks a newer protocol and its version
     * check offered an app newer than this one: then that offer (the overview can't be read to give one).
     */
    override val appUpgrade: AppOffer?
        get() {
            val l = hubLink.link
            val offer = l.offer
            if (l.issue == Issue.AppOutdated && offer != null && offer.build > device.appInfo.versionCode) return offer
            return state.appUpdate
        }
    override val alerts: Flow<Alert> get() = state.notices
    override val agentSettingsVersion: Int get() = state.agentSettingsVersion

    override fun chat(id: String): Chat? = state.session(id)
    override fun replacedBy(id: String): String? = state.replacedBy(id)
    override fun takeReveal(s: Chat): Boolean = state.consumeReveal(s)
    override fun approval(sessionId: String): PermitRecord? = state.approval(sessionId)
    override fun waitingAsks(sessionId: String): List<PermitRecord> = state.waitingAsks(sessionId)
    override fun deferredJson(sessionId: String): String = state.deferredJson(sessionId)
    override fun scheduledJson(): String = state.scheduledJson()

    // ═══ Station: the chats ═══════════════════════════════════════════════════════════════════════════

    override fun posts(id: String): List<Post> = chat.transcript(id)
    override fun chatTimes(id: String): ChatTimes = chat.chatTimes(id)
    override fun fetchingPosts(id: String): Boolean = chat.loadingTranscript(id)
    override fun postsTrouble(id: String): String? = chat.transcriptError(id)
    override fun refetchPosts(id: String) = chat.reloadTranscript(id)
    override fun hasOlder(id: String): Boolean = chat.hasEarlier(id)
    override fun fetchingOlder(id: String): Boolean = chat.loadingEarlier(id)
    override fun fetchOlder(id: String) = chat.loadEarlier(id)
    override fun delivering(id: String): Boolean = chat.sending(id)
    override fun viewed(id: String) = chat.opened(id)
    override fun workers(sessionId: String): WorkerBoard = chat.agents(sessionId)
    override suspend fun workerPosts(sessionId: String, agentId: String): Result<List<PostRecord>> = chat.agentEvents(sessionId, agentId)
    override fun workerTranscript(sessionId: String, agentId: String, events: List<PostRecord>): List<Post> =
        chat.agentTranscript(sessionId, agentId, events)
    override suspend fun deliver(sessionId: String, text: String, files: List<Enclosure>, replace: Boolean): Result<String> =
        chat.send(sessionId, text, files, replace)
    override fun pending(sessionId: String): List<Post.Mine> = chat.waiting(sessionId)
    override fun pendingCount(sessionId: String): Int = chat.waitingCount(sessionId)
    override fun strayPrompts(): List<Post.Mine> = chat.orphanedPrompts()
    override fun editPending(waitingId: String, text: String): Boolean = chat.editWaiting(waitingId, text)
    override fun removePending(waitingId: String) = chat.removeWaiting(waitingId)
    override suspend fun startFromPending(waitingId: String): Result<String> = chat.startFromWaiting(waitingId)
    override suspend fun editHeld(sessionId: String, heldId: String, text: String): Result<Unit> = chat.editHeld(sessionId, heldId, text)
    override fun heldCount(sessionId: String): Int = chat.heldCount(sessionId)
    override suspend fun removeHeld(sessionId: String, heldId: String): Result<Unit> = chat.removeHeld(sessionId, heldId)
    override suspend fun openWaitingEdit(sessionId: String, item: Post.Mine): Result<WaitingEdit> = chat.openWaitingEdit(sessionId, item)
    override suspend fun saveWaitingEdit(edit: WaitingEdit, text: String): Result<Unit> = chat.saveWaitingEdit(edit, text)
    override fun cancelWaitingEdit(edit: WaitingEdit) = chat.cancelWaitingEdit(edit)
    override suspend fun removeWaitingMessage(sessionId: String, item: Post.Mine): Result<Unit> = chat.removeWaitingMessage(sessionId, item)

    // ═══ Station: the actions ═════════════════════════════════════════════════════════════════════════

    override suspend fun transfer(file: Transfer): Result<Enclosure> = calls.upload(file)
    override suspend fun sendClientLog(file: Transfer): Result<ClientLogSaved> = calls.sendClientLog(file)
    override suspend fun shortcuts(cwd: String?): Result<List<Shortcut>> = calls.commands(cwd)
    override suspend fun askAside(sessionId: String, question: String): Result<Aside> = calls.askAside(sessionId, question)
    override suspend fun aside(sessionId: String): Result<Aside?> = calls.aside(sessionId)
    override suspend fun permissionRules(sessionId: String): Result<PermissionRules> = calls.permissionRules(sessionId)
    override suspend fun pickInDialog(sessionId: String, menuId: String, choice: Int?, alt: Boolean): Result<Unit> =
        calls.answerMenu(sessionId, menuId, choice, alt)
    override suspend fun menuStep(sessionId: String, menuId: String, move: Int?, step: Int?): Result<Unit> =
        calls.menuStep(sessionId, menuId, move, step)
    override suspend fun changeMode(sessionId: String, mode: String): Result<Boolean> = calls.setMode(sessionId, mode)
    override suspend fun changeLlm(sessionId: String, model: String?, confirmPaid: Boolean, confirmSwitch: Boolean): Result<LlmChange> =
        calls.setModel(sessionId, model, confirmPaid, confirmSwitch)
    override suspend fun setEffort(sessionId: String, effort: String, confirmSwitch: Boolean): Result<Boolean> =
        calls.setEffort(sessionId, effort, confirmSwitch)
    override fun halt(sessionId: String) = calls.interrupt(sessionId)
    override suspend fun carryOn(sessionId: String): Result<String> = calls.resume(sessionId)
    override suspend fun reopen(sessionId: String): Result<String> = calls.reopen(sessionId)
    override fun settle(sessionId: String, item: Post.Permit, answer: Ruling) = calls.answer(sessionId, item, answer)
    override suspend fun answerApproval(id: String, answer: Ruling): Boolean = calls.answerApproval(id, answer)
    override suspend fun allowSeveral(sessionId: String, ids: List<String>): Result<Int> = calls.allowSeveral(sessionId, ids)
    override suspend fun renameSession(sessionId: String, name: String): Result<Unit> = calls.renameSession(sessionId, name)
    override suspend fun stopSession(sessionId: String): Result<Unit> = calls.stopSession(sessionId)
    override suspend fun deleteSession(sessionId: String): Result<Unit> = calls.deleteSession(sessionId)
    override suspend fun respawnSession(sessionId: String): Result<Unit> = calls.respawnSession(sessionId)
    override suspend fun restartSession(sessionId: String): Result<Unit> = calls.restartSession(sessionId)
    override suspend fun respawnOutdated(sessionIds: List<String>): Result<List<JobRestart>> = calls.respawnOutdated(sessionIds)
    override suspend fun begin(req: ChatOrder): Result<String> = calls.start(req)
    override suspend fun llms(fresh: Boolean): Result<List<LlmList>> = calls.models(fresh)
    override suspend fun documents(path: String): Result<FolderPage> = calls.files(path)
    override suspend fun folders(path: String?, hidden: Boolean): Result<Folders> = calls.folders(path, hidden)
    override suspend fun document(path: String): Result<OpenedFile> = calls.file(path)
    override suspend fun fetch(
        source: String,
        target: java.io.File,
        resume: ResumePoint?,
        onStart: (etag: String?) -> Unit,
        onProgress: (done: Long, total: Long) -> Unit,
    ): Result<FetchResult> = calls.download(source, target, resume, onStart, onProgress)
    override suspend fun openPage(path: String?, port: Int?): Result<String> = calls.preview(path, port)
    override suspend fun saveBackend(id: String?, input: BackendForm): Result<BackendStored> = calls.saveProvider(id, input)
    override suspend fun deleteBackend(id: String): Result<Unit> = calls.deleteProvider(id)
    override suspend fun qaList(): Result<String> = calls.checklist()
    override suspend fun tty(sessionId: String): Result<TtyPass> = calls.terminal(sessionId)
    override suspend fun openOnComputer(sessionId: String): Result<Pair<String, Boolean>> = calls.openOnMac(sessionId)
    override suspend fun checkIdentity(): Result<Unit> = calls.checkAccount()
    override suspend fun logIn(onMac: Boolean, console: Boolean, again: Boolean): Result<Unit> = calls.signIn(onMac, console, again)
    override suspend fun sendLogInCode(code: String): Result<Unit> = calls.sendSignInCode(code)
    override suspend fun abandonLogIn(): Result<Unit> = calls.cancelSignIn()
    override suspend fun moveBackend(sessionId: String, providerId: String): Result<String> = calls.switchProvider(sessionId, providerId)
    override suspend fun keepGoing(sessionId: String, on: Boolean): Result<Unit> = calls.autoContinue(sessionId, on)
    override suspend fun goOnAfterCap(sessionId: String): Result<String> = calls.continueAfterLimit(sessionId)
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
    override suspend fun checkBackend(id: String): Result<BackendInfo> = calls.checkProvider(id)
    override suspend fun checkNewBackend(kind: String, baseUrl: String?, apiKey: String?, id: String?): Result<BackendTrial> =
        calls.checkNewProvider(kind, baseUrl, apiKey, id)
    override suspend fun allowBeyondWorkspaces(on: Boolean): Result<Unit> = calls.setBrowseOutsideProjects(on)
    override suspend fun setAutoUpdate(on: Boolean): Result<Unit> = calls.setAutoUpdate(on)
    override suspend fun setServerDebug(on: Boolean): Result<Unit> = calls.setServerDebug(on)
    override suspend fun setClaudeAgents(on: Boolean): Result<ClaudeFacts?> = calls.setClaudeAgents(on)
    override suspend fun setLoginContinue(on: Boolean): Result<ClaudeFacts?> = calls.setLoginContinue(on)
    override suspend fun switchCodex(on: Boolean): Result<CodexFacts?> = calls.setCodexEnabled(on)
    override suspend fun codexLlms(fresh: Boolean): Result<List<CodexLlm>> = calls.codexModels(fresh)
    override suspend fun changeCodexLlm(sessionId: String, model: String?, effort: String?): Result<LlmChange> =
        calls.setCodexModel(sessionId, model, effort)
    override suspend fun moveDryRun(sessionId: String, to: String, context: String): Result<MoveDryRun> =
        calls.switchPreview(sessionId, to, context)
    override suspend fun moveEngine(sessionId: String, to: String, text: String, model: String?, effort: String?, mode: String?): Result<String> =
        calls.switchAgent(sessionId, to, text, model, effort, mode)
    override suspend fun blocked(sessionId: String): Result<List<BlockedCall>> = calls.blocked(sessionId)
    override suspend fun retryBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = calls.retryBlocked(sessionId, id)
    override suspend fun dismissBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = calls.dismissBlocked(sessionId, id)
    override suspend fun searchHistory(query: String): Result<TextHits?> = calls.searchHistory(query)

    // ═══ Station: the link ════════════════════════════════════════════════════════════════════════════

    override fun tryAgain() = hubLink.retry()

    override fun inView(visible: Boolean) {
        if (!visible) return
        state.foreground()
        hubLink.foreground()
    }

    override fun shut() {
        hubLink.close()
        state.close()
    }

    private companion object {
        const val PREFS = "hypernova"
        const val QUEUE_KEY = "offlineQueue"
    }
}
