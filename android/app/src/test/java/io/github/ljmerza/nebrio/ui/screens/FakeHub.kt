package io.github.ljmerza.nebrio.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ljmerza.nebrio.data.Ruling
import io.github.ljmerza.nebrio.data.withIsolatedWorking
import io.github.ljmerza.nebrio.data.Aside
import io.github.ljmerza.nebrio.data.Enclosure
import io.github.ljmerza.nebrio.data.ChatTimes
import io.github.ljmerza.nebrio.data.Folders
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.StationException
import io.github.ljmerza.nebrio.data.Post
import io.github.ljmerza.nebrio.data.Reach
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.data.Computer
import io.github.ljmerza.nebrio.data.LlmList
import io.github.ljmerza.nebrio.data.ChatOrder
import io.github.ljmerza.nebrio.data.PermissionRules
import io.github.ljmerza.nebrio.data.Workspace
import io.github.ljmerza.nebrio.data.BackendInfo
import io.github.ljmerza.nebrio.data.BackendForm
import io.github.ljmerza.nebrio.data.BackendStored
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.Shortcut
import io.github.ljmerza.nebrio.data.Transfer
import io.github.ljmerza.nebrio.data.Allowance
import io.github.ljmerza.nebrio.data.PermitRecord

/**
 * A [Station] for screen tests: fixed sample data ([Samples]), no network. Every call a screen makes
 * that matters lands in [calls] as one line ("answerApproval(ap-build, Grant)"), so a test can
 * say "this click asked the hub for that". State is snapshot state: a test that changes it sees
 * the screen follow, as with the live hub.
 */
class DemoStation(
    sessions: List<Chat> = Samples.sessions(),
    mac: Computer = Samples.mac(),
    usage: Allowance = Samples.usage(),
    link: Reach = Reach(ReachState.Open),
    approvals: Map<String, List<PermitRecord>> = Samples.approvals(),
    transcripts: Map<String, List<Post>> = Samples.transcripts(),
    override val workspaces: List<Workspace> = Samples.projects(),
    override val backends: List<BackendInfo> = Samples.providers(),
    override val workspacesRoot: String? = "/home/owner/projects",
) : Station {
    var macState by mutableStateOf(mac)
    var linkState by mutableStateOf(link)
    var usageState by mutableStateOf(usage)
    var sessionList by mutableStateOf(sessions)
    var approvalMap by mutableStateOf(approvals)
    var transcriptMap by mutableStateOf(transcripts)
    /** What [chatTimes] answers, by session: none by default, as the time over the chat has nothing to say. */
    var timesMap by mutableStateOf(emptyMap<String, ChatTimes>())
    /** What [permissionRules] answers (null: it fails, as an older Mac's). */
    var rules: PermissionRules? = Samples.rules()
    var slashCommands: List<Shortcut> = Samples.commands()
    var offeredLlms: List<LlmList> = emptyList()
    /** The answer a side question ([askAside]) comes back with, already read off the terminal. */
    var asideAnswer = "The answer."
    /** The server's refusal of a side question (its words), when set; and what [aside] answers. */
    var asideRefusal: String? = null
    var asideNow: Aside? = null
    /** What [answerApproval] answers: true, the Mac had it. */
    var answerOk = true

    /** Every call that matters, in order, as "name(arg, arg)". */
    val calls = mutableListOf<String>()
    private fun record(name: String, vararg args: Any?) {
        calls += "$name(${args.joinToString(", ")})"
    }

    override val computer: Computer get() = macState
    override val reach: Reach get() = linkState
    override val allowance: Allowance get() = usageState
    // As the real hub counts them (HubState): each session's isolated sessions that still work.
    override val chats: List<Chat> get() = sessionList.withIsolatedWorking()

    override fun chat(id: String): Chat? = sessionList.firstOrNull { it.ref == id }
    override fun posts(id: String): List<Post> = transcriptMap[id].orEmpty()
    override fun chatTimes(id: String): ChatTimes = timesMap[id] ?: ChatTimes.Empty
    override fun takeReveal(s: Chat): Boolean = false

    override fun approval(sessionId: String): PermitRecord? = approvalMap[sessionId]?.firstOrNull()
    override fun waitingAsks(sessionId: String): List<PermitRecord> = approvalMap[sessionId].orEmpty()

    override suspend fun answerApproval(id: String, answer: Ruling): Boolean {
        record("answerApproval", id, answer)
        return answerOk
    }

    override fun settle(sessionId: String, item: Post.Permit, answer: Ruling) {
        record("answer", sessionId, item.permitId, answer)
    }

    override suspend fun allowSeveral(sessionId: String, ids: List<String>): Result<Int> {
        record("allowSeveral", sessionId, ids)
        return Result.success(ids.size)
    }

    override suspend fun pickInDialog(sessionId: String, menuId: String, choice: Int?, alt: Boolean): Result<Unit> {
        record("answerMenu", sessionId, menuId, choice, alt)
        return Result.success(Unit)
    }

    /** What [send] answers (null: it went). */
    var sendAnswer: Result<String>? = null

    /** The files the last [send] carried as attachments (uploads), its text aside. */
    var sentFiles: List<Enclosure> = emptyList()

    override suspend fun deliver(sessionId: String, text: String, files: List<Enclosure>, replace: Boolean): Result<String> {
        record("send", sessionId, text)
        sentFiles = files
        return sendAnswer ?: Result.success(sessionId)
    }

    override suspend fun askAside(sessionId: String, question: String): Result<Aside> {
        record("askAside", sessionId, question)
        asideRefusal?.let { return Result.failure(StationException(it)) }
        return Result.success(Aside("aside-${calls.size}", question, Aside.ANSWERED, asideAnswer, null, false, Samples.NOW))
    }

    override suspend fun aside(sessionId: String): Result<Aside?> = Result.success(asideNow)

    override suspend fun permissionRules(sessionId: String): Result<PermissionRules> =
        rules?.let { Result.success(it) } ?: Result.failure(StationException("no rules"))

    override suspend fun shortcuts(cwd: String?): Result<List<Shortcut>> = Result.success(slashCommands)
    override suspend fun llms(fresh: Boolean): Result<List<LlmList>> = Result.success(offeredLlms)

    override suspend fun transfer(file: Transfer): Result<Enclosure> = Result.failure(StationException("no uploads in tests"))

    override suspend fun changeMode(sessionId: String, mode: String): Result<Boolean> {
        record("setMode", sessionId, mode)
        return Result.success(false)
    }

    override fun halt(sessionId: String) {
        record("interrupt", sessionId)
    }

    override suspend fun carryOn(sessionId: String): Result<String> {
        record("resume", sessionId)
        return Result.success(sessionId)
    }

    override suspend fun stopSession(sessionId: String): Result<Unit> {
        record("stopSession", sessionId)
        return Result.success(Unit)
    }

    override suspend fun restartSession(sessionId: String): Result<Unit> {
        record("restartSession", sessionId)
        return Result.success(Unit)
    }

    override suspend fun deleteSession(sessionId: String): Result<Unit> {
        record("deleteSession", sessionId)
        return Result.success(Unit)
    }

    override suspend fun renameSession(sessionId: String, name: String): Result<Unit> {
        record("renameSession", sessionId, name)
        return Result.success(Unit)
    }

    override suspend fun begin(req: ChatOrder): Result<String> {
        record("start", req.workspacePath, req.firstWords, req.llm, req.askMode, req.depth)
        return Result.success("new-session")
    }

    override suspend fun documents(path: String): Result<io.github.ljmerza.nebrio.data.files.FolderPage> = Result.success(io.github.ljmerza.nebrio.data.files.FolderPage(path, emptyList(), false, 0))
    override suspend fun folders(path: String?, hidden: Boolean): Result<Folders> =
        Result.success(Folders(path ?: "/home/owner", "/home", "/home/owner", emptyList()))
    override suspend fun document(path: String): Result<io.github.ljmerza.nebrio.data.files.OpenedFile> = Result.failure(StationException("no files in tests"))
    override suspend fun openPage(path: String?, port: Int?): Result<String> = Result.failure(StationException("no previews in tests"))
    override suspend fun saveBackend(id: String?, input: BackendForm): Result<BackendStored> = Result.failure(StationException("read-only"))
    override suspend fun deleteBackend(id: String): Result<Unit> = Result.failure(StationException("read-only"))
    override suspend fun qaList(): Result<String> = Result.failure(StationException("no checklist in tests"))
    override suspend fun searchHistory(query: String) = Result.success(null)
}
