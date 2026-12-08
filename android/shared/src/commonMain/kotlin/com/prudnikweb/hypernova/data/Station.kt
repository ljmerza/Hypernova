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

class DeferredTooOld(message: String) : StationException(message)

enum class ReachState { Opening, Open, Reopening, Cut, Unenrolled }

@Immutable
data class Reach(
    val condition: ReachState,
    val issue: Issue? = null,
    val nextTryTime: Long? = null,
    val tryingAgain: Boolean = false,
    val attempts: LaneReport? = null,
    val fellBackTo: LaneKind? = null,
    val offer: AppOffer? = null,
)

sealed interface Ruling {
    data object Grant : Ruling
    data object Remember : Ruling
    data class AlwaysAs(val scope: AlwaysScope, val rules: List<String>) : Ruling
    data object ForChat : Ruling
    data object Refuse : Ruling
    data class Replies(val picks: Map<String, String>) : Ruling
    data object GoAhead : Ruling
    data object KeepDrafting : Ruling
}

data class ChatOrder(
    val workspacePath: String?,
    val createWorkspace: String?,
    val firstWords: String,
    val backendRef: String?,
    val llm: String?,
    val askMode: String,
    val documents: List<Enclosure> = emptyList(),
    val engine: String = EngineKind.CLAUDE,
    val depth: String? = null,
    /** The folder the server is to trust before it starts the session (the person's Yes to Claude Code's trust question); null otherwise. */
    val trustWorkspace: String? = null,
    /** The session is to run isolated, with this network and these extra folders, the person having confirmed it; null for any other session. */
    val isolated: IsolatedAsk? = null,
)

interface Station {
    val computer: Computer
    val reach: Reach
    val allowance: Allowance
    val chats: List<Chat>
    val workspaces: List<Workspace>
    val workspacesRoot: String?
    val backends: List<BackendInfo>

    fun chat(id: String): Chat?
    fun replacedBy(id: String): String? = null
    fun posts(id: String): List<Post>
    fun chatTimes(id: String): ChatTimes = ChatTimes.Empty
    fun fetchingPosts(id: String): Boolean = false
    fun postsTrouble(id: String): String? = null
    fun refetchPosts(id: String) {}
    fun hasOlder(id: String): Boolean = false
    fun fetchingOlder(id: String): Boolean = false
    fun fetchOlder(id: String) {}
    fun delivering(id: String): Boolean = false
    fun takeReveal(s: Chat): Boolean
    fun viewed(id: String) {}
    fun workers(sessionId: String): WorkerBoard = WorkerBoard.Nothing
    suspend fun workerPosts(sessionId: String, agentId: String): Result<List<PostRecord>> = unsupported()
    fun workerTranscript(sessionId: String, agentId: String, events: List<PostRecord>): List<Post> {
        val board = workers(sessionId)
        return Posts.assemble(
            events = events,
            approvals = emptyMap(),
            resolved = emptyMap(),
            answered = emptyMap(),
            sessionId = sessionId,
            cwd = chat(sessionId)?.workFolder,
            now = System.currentTimeMillis(),
            active = board.workers[agentId]?.inFlight == true,
            board = board,
            orphans = false,
        )
    }
    suspend fun deliver(sessionId: String, text: String, files: List<Enclosure> = emptyList(), replace: Boolean = false): Result<String>
    fun pending(sessionId: String): List<Post.Mine> = emptyList()
    fun pendingCount(sessionId: String): Int = 0
    fun strayPrompts(): List<Post.Mine> = emptyList()
    fun editPending(waitingId: String, text: String): Boolean = false
    fun removePending(waitingId: String) {}
    suspend fun startFromPending(waitingId: String): Result<String> = unsupported()
    suspend fun editHeld(sessionId: String, heldId: String, text: String): Result<Unit> = unsupported()
    fun heldCount(sessionId: String): Int = 0
    suspend fun removeHeld(sessionId: String, heldId: String): Result<Unit> = unsupported()
    suspend fun openWaitingEdit(sessionId: String, item: Post.Mine): Result<WaitingEdit> =
        Result.success(
            WaitingEdit(
                sessionId,
                item.content,
                waitingId = item.pendingId,
                heldId = item.heldId,
                emptyOk = item.pending && item.documents.isNotEmpty(),
            ),
        )
    suspend fun saveWaitingEdit(edit: WaitingEdit, text: String): Result<Unit> {
        val waitingId = edit.waitingId
        val heldId = edit.heldId
        return when {
            waitingId != null ->
                if (editPending(waitingId, text)) Result.success(Unit) else Result.failure(StationException(""))
            heldId != null -> editHeld(edit.sessionId, heldId, text.trim())
            else -> unsupported()
        }
    }
    fun cancelWaitingEdit(edit: WaitingEdit) {}
    suspend fun removeWaitingMessage(sessionId: String, item: Post.Mine): Result<Unit> {
        val waitingId = item.pendingId
        val heldId = item.heldId
        return when {
            waitingId != null -> {
                removePending(waitingId)
                Result.success(Unit)
            }
            heldId != null -> removeHeld(sessionId, heldId)
            else -> unsupported()
        }
    }
    suspend fun transfer(file: Transfer): Result<Enclosure>
    suspend fun sendClientLog(file: Transfer): Result<ClientLogSaved> = Result.failure(ClientLogTooOld())
    suspend fun shortcuts(cwd: String?): Result<List<Shortcut>> = Result.success(emptyList())
    suspend fun askAside(sessionId: String, question: String): Result<Aside> = unsupported()
    suspend fun aside(sessionId: String): Result<Aside?> = Result.success(null)
    suspend fun permissionRules(sessionId: String): Result<PermissionRules> = unsupported()
    suspend fun pickInDialog(sessionId: String, menuId: String, choice: Int?, alt: Boolean = false): Result<Unit> = unsupported()
    suspend fun menuStep(sessionId: String, menuId: String, move: Int? = null, step: Int? = null): Result<Unit> = unsupported()
    suspend fun changeMode(sessionId: String, mode: String): Result<Boolean>
    suspend fun changeLlm(sessionId: String, model: String?, confirmPaid: Boolean = false, confirmSwitch: Boolean = false): Result<LlmChange> = unsupported()
    suspend fun setEffort(sessionId: String, effort: String, confirmSwitch: Boolean = false): Result<Boolean> = unsupported()
    val alerts: Flow<Alert> get() = emptyFlow()
    val appUpgrade: AppOffer? get() = null
    fun halt(sessionId: String)
    suspend fun carryOn(sessionId: String): Result<String>
    suspend fun reopen(sessionId: String): Result<String> = unsupported()
    fun settle(sessionId: String, item: Post.Permit, answer: Ruling)
    fun approval(sessionId: String): PermitRecord? = null
    suspend fun answerApproval(id: String, answer: Ruling): Boolean = false
    fun waitingAsks(sessionId: String): List<PermitRecord> = emptyList()
    suspend fun allowSeveral(sessionId: String, ids: List<String>): Result<Int> = unsupported()
    suspend fun renameSession(sessionId: String, name: String): Result<Unit> = unsupported()
    suspend fun stopSession(sessionId: String): Result<Unit> = unsupported()
    suspend fun deleteSession(sessionId: String): Result<Unit> = unsupported()
    suspend fun respawnSession(sessionId: String): Result<Unit> = unsupported()
    suspend fun restartSession(sessionId: String): Result<Unit> = unsupported()
    suspend fun respawnOutdated(sessionIds: List<String>): Result<List<JobRestart>> = unsupported()
    suspend fun begin(req: ChatOrder): Result<String>
    suspend fun llms(fresh: Boolean = false): Result<List<LlmList>> = Result.success(emptyList())
    suspend fun documents(path: String): Result<FolderPage>
    suspend fun folders(path: String?, hidden: Boolean = false): Result<Folders> = unsupported()
    suspend fun document(path: String): Result<OpenedFile>
    suspend fun fetch(source: String, target: java.io.File, resume: ResumePoint?, onStart: (etag: String?) -> Unit, onProgress: (done: Long, total: Long) -> Unit): Result<FetchResult> = unsupported()
    suspend fun openPage(path: String? = null, port: Int? = null): Result<String>
    suspend fun saveBackend(id: String?, input: BackendForm): Result<BackendStored>
    suspend fun deleteBackend(id: String): Result<Unit>
    suspend fun qaList(): Result<String>
    suspend fun tty(sessionId: String): Result<TtyPass> = unsupported()
    suspend fun openOnComputer(sessionId: String): Result<Pair<String, Boolean>> = unsupported()
    val identity: Identity get() = Identity.Fine
    suspend fun checkIdentity(): Result<Unit> = Result.success(Unit)
    suspend fun logIn(onMac: Boolean, console: Boolean = false, again: Boolean = false): Result<Unit> = unsupported()
    suspend fun sendLogInCode(code: String): Result<Unit> = unsupported()
    suspend fun abandonLogIn(): Result<Unit> = Result.success(Unit)
    suspend fun moveBackend(sessionId: String, providerId: String): Result<String> = unsupported()
    suspend fun keepGoing(sessionId: String, on: Boolean): Result<Unit> = unsupported()
    suspend fun goOnAfterCap(sessionId: String): Result<String> = unsupported()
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
    suspend fun checkBackend(id: String): Result<BackendInfo> = unsupported()
    suspend fun checkNewBackend(kind: String, baseUrl: String?, apiKey: String?, id: String?): Result<BackendTrial> = unsupported()
    suspend fun allowBeyondWorkspaces(on: Boolean): Result<Unit> = unsupported()
    suspend fun setAutoUpdate(on: Boolean): Result<Unit> = unsupported()
    suspend fun setServerDebug(on: Boolean): Result<Unit> = unsupported()
    val codex: CodexFacts? get() = null
    val claude: ClaudeFacts? get() = null
    suspend fun setClaudeAgents(on: Boolean): Result<ClaudeFacts?> = unsupported()
    suspend fun setLoginContinue(on: Boolean): Result<ClaudeFacts?> = unsupported()
    suspend fun switchCodex(on: Boolean): Result<CodexFacts?> = unsupported()
    suspend fun codexLlms(fresh: Boolean = false): Result<List<CodexLlm>> = Result.success(emptyList())
    suspend fun changeCodexLlm(sessionId: String, model: String?, effort: String?): Result<LlmChange> = unsupported()
    suspend fun moveDryRun(sessionId: String, to: String, context: String): Result<MoveDryRun> = unsupported()
    suspend fun moveEngine(sessionId: String, to: String, text: String, model: String?, effort: String?, mode: String?): Result<String> = unsupported()
    suspend fun blocked(sessionId: String): Result<List<BlockedCall>> = Result.success(emptyList())
    suspend fun retryBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = unsupported()
    suspend fun dismissBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = unsupported()
    suspend fun searchHistory(query: String): Result<TextHits?> = Result.success(null)
    fun tryAgain() {}
    fun inView(visible: Boolean) {}
    fun shut() {}

    /** The interface's own answer for a call this hub doesn't offer: a failure with a new [UnsupportedOperationException]. */
    private fun <T> unsupported(): Result<T> = Result.failure(UnsupportedOperationException())
}

open class StationException(message: String) : Exception(message)

data class WaitingEdit(val sessionId: String, val text: String, val waitingId: String? = null, val heldId: String? = null, val emptyOk: Boolean = false)

class WaitingTooLate(message: String) : StationException(message)

class TtyBusy(message: String, val unsentText: String) : StationException(message)

class AgentStarting : StationException("starting")

data class LlmChange(val llm: String?, val fromNextRound: Boolean)

class PaidLlm(message: String) : StationException(message)

class SwitchAsked(message: String, val title: String?, val warning: List<String>) : StationException(message) {
    companion object {
        /** A 409 `confirm_switch` as the question it asks; null for any other refusal. */
        fun of(e: CallerException): SwitchAsked? {
            if (e.httpCode != 409 || e.causeWord != CONFIRM_SWITCH) return null
            val err = e.trouble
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
            return SwitchAsked(e.sentence.orEmpty(), title, warning)
        }

        /** The refusal's cause, and its fields (wire context `Error`, protocol 2). */
        private const val CONFIRM_SWITCH = "confirm_switch"
        private const val KEY_TITLE = "heading"
        private const val KEY_WARNING = "caution"
    }
}

/**
 * The server's refusal of a start in a folder Claude Code hasn't trusted, as the question the app asks: [folder] is the
 * folder as the server named it, [words] are Claude Code's own words for what trusting means, and the message is the
 * server's sentence.
 */
class FolderTrustAsked(message: String, val folder: String, val words: List<String>) : StationException(message) {
    /** The same start again as the person's Yes: in [folder], made already (so not made twice), trusting it first. */
    fun yes(req: ChatOrder): ChatOrder = req.copy(workspacePath = folder, createWorkspace = null, trustWorkspace = folder)

    companion object {
        /** A 409 `folder_untrusted` naming its folder, as the question it asks; null for any other refusal. */
        fun of(e: CallerException): FolderTrustAsked? {
            if (e.httpCode != 409 || e.causeWord != FOLDER_UNTRUSTED) return null
            val err = e.trouble ?: return null
            val folder = (err.opt(KEY_DIRECTORY) as? String)?.takeIf { it.isNotBlank() } ?: return null
            val list = err.opt(KEY_CAUTION) as? JSONArray
            val words = ArrayList<String>()
            if (list != null) {
                for (i in 0 until list.length()) {
                    val s = (list.opt(i) as? String)?.trim() ?: continue
                    if (s.isNotEmpty()) words.add(s)
                }
            }
            return FolderTrustAsked(e.sentence.orEmpty(), folder, words)
        }

        /** The refusal's cause, and its fields (wire context `Error`, protocol 2). */
        private const val FOLDER_UNTRUSTED = "folder_untrusted"
        private const val KEY_DIRECTORY = "directory"
        private const val KEY_CAUTION = "caution"
    }
}
