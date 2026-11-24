// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import com.prudnikweb.hypernova.data.files.FetchResult
import com.prudnikweb.hypernova.data.activity.Fetched
import com.prudnikweb.hypernova.data.files.FolderPage
import com.prudnikweb.hypernova.data.files.OpenedFile
import com.prudnikweb.hypernova.data.activity.Period
import com.prudnikweb.hypernova.data.files.ResumePoint
import org.json.JSONArray
import org.json.JSONObject

class DeferredTooOld(message: String) : HubException(message)

enum class LinkState { Connecting, Connected, Reconnecting, Offline, Unpaired }

@Immutable
data class Link(
    val state: LinkState,
    val problem: Problem? = null,
    val retryAt: Long? = null,
    val retrying: Boolean = false,
    val tried: RouteReport? = null,
    val failedOver: RouteKind? = null,
    val offer: AppUpdate? = null,
)

sealed interface Answer {
    data object Allow : Answer
    data object Always : Answer
    data class AlwaysAs(val scope: AlwaysScope, val rules: List<String>) : Answer
    data object Session : Answer
    data object Deny : Answer
    data class Answers(val answers: Map<String, String>) : Answer
    data object ApprovePlan : Answer
    data object KeepPlanning : Answer
}

data class NewSessionRequest(
    val projectPath: String?,
    val newProject: String?,
    val prompt: String,
    val providerId: String?,
    val model: String?,
    val permissionMode: String,
    val files: List<Attachment> = emptyList(),
    val agent: String = AgentKind.CLAUDE,
    val effort: String? = null,
)

interface Hub {
    val mac: Mac
    val link: Link
    val usage: Usage
    val sessions: List<Session>
    val projects: List<Project>
    val projectsRoot: String?
    val providers: List<Provider>

    fun session(id: String): Session?
    fun replacedBy(id: String): String? = null
    fun transcript(id: String): List<Item>
    fun chatTimes(id: String): ChatTimes = ChatTimes.Empty
    fun loadingTranscript(id: String): Boolean = false
    fun transcriptError(id: String): String? = null
    fun reloadTranscript(id: String) {}
    fun hasEarlier(id: String): Boolean = false
    fun loadingEarlier(id: String): Boolean = false
    fun loadEarlier(id: String) {}
    fun sending(id: String): Boolean = false
    fun consumeReveal(s: Session): Boolean
    fun opened(id: String) {}
    fun agents(sessionId: String): AgentBoard = AgentBoard.Empty
    suspend fun agentEvents(sessionId: String, agentId: String): Result<List<WEvent>> = unsupported()
    fun agentTranscript(sessionId: String, agentId: String, events: List<WEvent>): List<Item> {
        val board = agents(sessionId)
        return Items.build(
            events = events,
            approvals = emptyMap(),
            resolved = emptyMap(),
            answered = emptyMap(),
            sessionId = sessionId,
            cwd = session(sessionId)?.cwd,
            now = System.currentTimeMillis(),
            active = board.agents[agentId]?.running == true,
            board = board,
            orphans = false,
        )
    }
    suspend fun send(sessionId: String, text: String, files: List<Attachment> = emptyList(), replace: Boolean = false): Result<String>
    fun waiting(sessionId: String): List<Item.User> = emptyList()
    fun waitingCount(sessionId: String): Int = 0
    fun orphanedPrompts(): List<Item.User> = emptyList()
    fun editWaiting(waitingId: String, text: String): Boolean = false
    fun removeWaiting(waitingId: String) {}
    suspend fun startFromWaiting(waitingId: String): Result<String> = unsupported()
    suspend fun editHeld(sessionId: String, heldId: String, text: String): Result<Unit> = unsupported()
    fun heldCount(sessionId: String): Int = 0
    suspend fun removeHeld(sessionId: String, heldId: String): Result<Unit> = unsupported()
    suspend fun openWaitingEdit(sessionId: String, item: Item.User): Result<WaitingEdit> =
        Result.success(
            WaitingEdit(
                sessionId,
                item.text,
                waitingId = item.waitingId,
                heldId = item.heldId,
                emptyOk = item.waiting && item.files.isNotEmpty(),
            ),
        )
    suspend fun saveWaitingEdit(edit: WaitingEdit, text: String): Result<Unit> {
        val waitingId = edit.waitingId
        val heldId = edit.heldId
        return when {
            waitingId != null ->
                if (editWaiting(waitingId, text)) Result.success(Unit) else Result.failure(HubException(""))
            heldId != null -> editHeld(edit.sessionId, heldId, text.trim())
            else -> unsupported()
        }
    }
    fun cancelWaitingEdit(edit: WaitingEdit) {}
    suspend fun removeWaitingMessage(sessionId: String, item: Item.User): Result<Unit> {
        val waitingId = item.waitingId
        val heldId = item.heldId
        return when {
            waitingId != null -> {
                removeWaiting(waitingId)
                Result.success(Unit)
            }
            heldId != null -> removeHeld(sessionId, heldId)
            else -> unsupported()
        }
    }
    suspend fun upload(file: Upload): Result<Attachment>
    suspend fun sendClientLog(file: Upload): Result<ClientLogSaved> = Result.failure(ClientLogTooOld())
    suspend fun commands(cwd: String?): Result<List<SlashCommand>> = Result.success(emptyList())
    suspend fun askAside(sessionId: String, question: String): Result<Aside> = unsupported()
    suspend fun aside(sessionId: String): Result<Aside?> = Result.success(null)
    suspend fun permissionRules(sessionId: String): Result<PermissionRules> = unsupported()
    suspend fun answerMenu(sessionId: String, menuId: String, choice: Int?, alt: Boolean = false): Result<Unit> = unsupported()
    suspend fun menuStep(sessionId: String, menuId: String, move: Int? = null, step: Int? = null): Result<Unit> = unsupported()
    suspend fun setMode(sessionId: String, mode: String): Result<Boolean>
    suspend fun setModel(sessionId: String, model: String?, confirmPaid: Boolean = false, confirmSwitch: Boolean = false): Result<ModelSwitch> = unsupported()
    suspend fun setEffort(sessionId: String, effort: String, confirmSwitch: Boolean = false): Result<Boolean> = unsupported()
    val notices: Flow<Notice> get() = emptyFlow()
    val appUpdate: AppUpdate? get() = null
    fun interrupt(sessionId: String)
    suspend fun resume(sessionId: String): Result<String>
    suspend fun reopen(sessionId: String): Result<String> = unsupported()
    fun answer(sessionId: String, item: Item.Approval, answer: Answer)
    fun approval(sessionId: String): WApproval? = null
    suspend fun answerApproval(id: String, answer: Answer): Boolean = false
    fun waitingAsks(sessionId: String): List<WApproval> = emptyList()
    suspend fun allowSeveral(sessionId: String, ids: List<String>): Result<Int> = unsupported()
    suspend fun renameSession(sessionId: String, name: String): Result<Unit> = unsupported()
    suspend fun stopSession(sessionId: String): Result<Unit> = unsupported()
    suspend fun deleteSession(sessionId: String): Result<Unit> = unsupported()
    suspend fun respawnSession(sessionId: String): Result<Unit> = unsupported()
    suspend fun restartSession(sessionId: String): Result<Unit> = unsupported()
    suspend fun respawnOutdated(sessionIds: List<String>): Result<List<JobRestart>> = unsupported()
    suspend fun start(req: NewSessionRequest): Result<String>
    suspend fun models(fresh: Boolean = false): Result<List<ModelList>> = Result.success(emptyList())
    suspend fun files(path: String): Result<FolderPage>
    suspend fun folders(path: String?, hidden: Boolean = false): Result<Folders> = unsupported()
    suspend fun file(path: String): Result<OpenedFile>
    suspend fun download(source: String, target: java.io.File, resume: ResumePoint?, onStart: (etag: String?) -> Unit, onProgress: (done: Long, total: Long) -> Unit): Result<FetchResult> = unsupported()
    suspend fun preview(path: String? = null, port: Int? = null): Result<String>
    suspend fun saveProvider(id: String?, input: ProviderInput): Result<ProviderSaved>
    suspend fun deleteProvider(id: String): Result<Unit>
    suspend fun checklist(): Result<String>
    suspend fun terminal(sessionId: String): Result<TermTicket> = unsupported()
    suspend fun openOnMac(sessionId: String): Result<Pair<String, Boolean>> = unsupported()
    val account: Account get() = Account.Ok
    suspend fun checkAccount(): Result<Unit> = Result.success(Unit)
    suspend fun signIn(onMac: Boolean, console: Boolean = false, again: Boolean = false): Result<Unit> = unsupported()
    suspend fun sendSignInCode(code: String): Result<Unit> = unsupported()
    suspend fun cancelSignIn(): Result<Unit> = Result.success(Unit)
    suspend fun switchProvider(sessionId: String, providerId: String): Result<String> = unsupported()
    suspend fun autoContinue(sessionId: String, on: Boolean): Result<Unit> = unsupported()
    suspend fun continueAfterLimit(sessionId: String): Result<String> = unsupported()
    suspend fun activityReport(period: Period): Fetched = Fetched.TooOld
    fun deferredJson(sessionId: String): String = "[]"
    suspend fun loadDeferred(sessionId: String): Result<Unit> = unsupported()
    fun scheduledJson(): String = "[]"
    suspend fun loadScheduled(): Result<Unit> = unsupported()
    suspend fun createProject(name: String): Result<String> = unsupported()
    suspend fun addDeferredNewSession(folder: String, agent: String, permissionMode: String?, text: String, whenJson: String, attachments: List<String> = emptyList(), confirmRun: Boolean = false): Result<Unit> = unsupported()
    suspend fun addDeferred(sessionId: String, text: String, whenJson: String, attachments: List<String> = emptyList()): Result<Unit> = unsupported()
    suspend fun editDeferred(id: String, text: String? = null, whenJson: String? = null, attachments: List<String>? = null): Result<Unit> = unsupported()
    suspend fun cancelDeferred(id: String): Result<Unit> = unsupported()
    suspend fun retryDeferred(id: String): Result<Unit> = unsupported()
    suspend fun sendDeferredNow(id: String): Result<Unit> = unsupported()
    suspend fun agentSettings(): Result<AgentSettingsReply> = unsupported()
    val agentSettingsVersion: Int get() = 0
    suspend fun changeAgentSetting(agent: String, key: String, value: Any, expected: String?): Result<SettingChange> = unsupported()
    suspend fun undoAgentSetting(agent: String, expected: String): Result<Unit> = unsupported()
    suspend fun agentExt(method: String, path: String, body: JSONObject? = null, slow: Boolean = false): Result<JSONObject> = unsupported()
    suspend fun sessionMcp(id: String): Result<SessionMcpReply> = unsupported()
    suspend fun checkProvider(id: String): Result<Provider> = unsupported()
    suspend fun checkNewProvider(kind: String, baseUrl: String?, apiKey: String?, id: String?): Result<ProviderCheck> = unsupported()
    suspend fun setBrowseOutsideProjects(on: Boolean): Result<Unit> = unsupported()
    suspend fun setAutoUpdate(on: Boolean): Result<Unit> = unsupported()
    suspend fun setServerDebug(on: Boolean): Result<Unit> = unsupported()
    val codex: CodexState? get() = null
    val claude: ClaudeState? get() = null
    suspend fun setClaudeAgents(on: Boolean): Result<ClaudeState?> = unsupported()
    suspend fun setLoginContinue(on: Boolean): Result<ClaudeState?> = unsupported()
    suspend fun setCodexEnabled(on: Boolean): Result<CodexState?> = unsupported()
    suspend fun codexModels(fresh: Boolean = false): Result<List<CodexModel>> = Result.success(emptyList())
    suspend fun setCodexModel(sessionId: String, model: String?, effort: String?): Result<ModelSwitch> = unsupported()
    suspend fun switchPreview(sessionId: String, to: String, context: String): Result<SwitchPreview> = unsupported()
    suspend fun switchAgent(sessionId: String, to: String, text: String, model: String?, effort: String?, mode: String?): Result<String> = unsupported()
    suspend fun blocked(sessionId: String): Result<List<BlockedCall>> = Result.success(emptyList())
    suspend fun retryBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = unsupported()
    suspend fun dismissBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = unsupported()
    suspend fun searchHistory(query: String): Result<TextHits?> = Result.success(null)
    fun retry() {}
    fun foreground(visible: Boolean) {}
    fun close() {}

    /** The interface's own answer for a call this hub doesn't offer: a failure with a new [UnsupportedOperationException]. */
    private fun <T> unsupported(): Result<T> = Result.failure(UnsupportedOperationException())
}

open class HubException(message: String) : Exception(message)

data class WaitingEdit(val sessionId: String, val text: String, val waitingId: String? = null, val heldId: String? = null, val emptyOk: Boolean = false)

class WaitingTooLate(message: String) : HubException(message)

class TerminalBusy(message: String, val pending: String) : HubException(message)

class AgentStarting : HubException("starting")

data class ModelSwitch(val model: String?, val nextTurn: Boolean)

class PaidModel(message: String) : HubException(message)

class SwitchAsked(message: String, val title: String?, val warning: List<String>) : HubException(message) {
    companion object {
        /** A 409 `confirm_switch` as the question it asks; null for any other refusal. */
        fun of(e: ApiException): SwitchAsked? {
            if (e.status != 409 || e.code != CONFIRM_SWITCH) return null
            val err = e.error
            val title = (err?.opt(KEY_TITLE) as? String)?.takeIf { it.isNotBlank() }
            val list = err?.opt(KEY_WARNING) as? JSONArray
            val warning = ArrayList<String>()
            if (list != null) {
                for (i in 0 until list.length()) {
                    val v = list.opt(i)
                    if (v == null || v == JSONObject.NULL) continue
                    val s = v.toString().trim()
                    if (s.isNotEmpty()) warning.add(s)
                }
            }
            return SwitchAsked(e.serverMessage.orEmpty(), title, warning)
        }

        /** The refusal's cause, and its fields (wire context `Error`, protocol 2). */
        private const val CONFIRM_SWITCH = "confirm_switch"
        private const val KEY_TITLE = "heading"
        private const val KEY_WARNING = "caution"
    }
}
