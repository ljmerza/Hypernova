package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.prudnikweb.hypernova.data.AgentBoard
import com.prudnikweb.hypernova.data.CodexModel
import com.prudnikweb.hypernova.data.CodexState
import com.prudnikweb.hypernova.data.files.FetchResult
import com.prudnikweb.hypernova.data.files.FolderPage
import com.prudnikweb.hypernova.data.files.OpenedFile
import com.prudnikweb.hypernova.data.files.ResumePoint
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.ModelSwitch
import com.prudnikweb.hypernova.data.SwitchPreview
import com.prudnikweb.hypernova.data.WEvent
import com.prudnikweb.hypernova.data.Wire
import com.prudnikweb.hypernova.data.activity.Fetched
import com.prudnikweb.hypernova.data.activity.Period
import com.prudnikweb.hypernova.data.mapObjects
import org.json.JSONObject
import java.io.File

/**
 * [base] for everything, with Codex, agents and files of a test's own: what each screen of those
 * asks for is scripted here and recorded in [calls] ("switchPreview(s-build, codex, recent)").
 */
class FeatureHub(val base: FakeHub = FakeHub()) : Hub by base {
    val calls = mutableListOf<String>()
    private fun record(name: String, vararg args: Any?) {
        calls += "$name(${args.joinToString(", ")})"
    }

    // ─── Codex ───
    var codexState by mutableStateOf<CodexState?>(CodexState(available = true, enabled = true, connected = true, version = "0.163.0"))
    override val codex: CodexState? get() = codexState
    var codexModelList = listOf(
        CodexModel("gpt-test", "GPT-Test", "The default", listOf("low", "high"), "low", true),
        CodexModel("gpt-other", "GPT-Other", null, listOf("medium"), "medium", false),
    )
    override suspend fun codexModels(fresh: Boolean): Result<List<CodexModel>> = Result.success(codexModelList)
    /** What a preview answers, by how much it carries. */
    var previews: (String) -> Result<SwitchPreview> = { c -> Result.success(SwitchPreview(if (c == "none") "" else "User: fix the parser\nClaude: Trimmed its input.", if (c == "none") 0 else 2, 47, 96 * 1024)) }
    override suspend fun switchPreview(sessionId: String, to: String, context: String): Result<SwitchPreview> {
        record("switchPreview", sessionId, to, context)
        return previews(context)
    }
    var switchAnswer: Result<String> = Result.success("s-new")
    override suspend fun switchAgent(sessionId: String, to: String, text: String, model: String?, effort: String?, mode: String?): Result<String> {
        record("switchAgent", sessionId, to, text.length, model, effort, mode)
        return switchAnswer
    }
    override suspend fun setCodexModel(sessionId: String, model: String?, effort: String?): Result<ModelSwitch> {
        record("setCodexModel", sessionId, model, effort)
        return Result.success(ModelSwitch(model, nextTurn = false))
    }
    override fun interrupt(sessionId: String) {
        record("interrupt", sessionId)
        base.interrupt(sessionId)
    }

    // ─── Statistics and send later ───
    var activity: (Period) -> Fetched = { Fetched.TooOld }
    override suspend fun activityReport(period: Period): Fetched {
        record("activityReport", period)
        return activity(period)
    }
    var deferredList by mutableStateOf("[]")
    var deferredAnswer: Result<Unit> = Result.success(Unit)
    override fun deferredJson(sessionId: String) = deferredList
    override suspend fun loadDeferred(sessionId: String) = Result.success(Unit)
    var scheduledList by mutableStateOf("[]")
    override fun scheduledJson() = scheduledList
    override suspend fun loadScheduled(): Result<Unit> {
        record("loadScheduled")
        return Result.success(Unit)
    }
    override suspend fun createProject(name: String): Result<String> {
        record("createProject", name)
        return Result.success("/created/$name")
    }
    override suspend fun addDeferredNewSession(folder: String, agent: String, permissionMode: String?, text: String, whenJson: String, attachments: List<String>, confirmRun: Boolean): Result<Unit> {
        record("addDeferredNewSession", folder, agent, permissionMode, text, whenJson, attachments, confirmRun)
        return deferredAnswer
    }
    override suspend fun addDeferred(sessionId: String, text: String, whenJson: String, attachments: List<String>): Result<Unit> {
        if (attachments.isEmpty()) record("addDeferred", sessionId, text, whenJson) else record("addDeferred", sessionId, text, whenJson, attachments)
        return deferredAnswer
    }
    override suspend fun editDeferred(id: String, text: String?, whenJson: String?, attachments: List<String>?): Result<Unit> {
        if (attachments == null) record("editDeferred", id, text, whenJson) else record("editDeferred", id, text, whenJson, attachments)
        return deferredAnswer
    }
    override suspend fun cancelDeferred(id: String): Result<Unit> {
        record("cancelDeferred", id)
        return deferredAnswer
    }
    override suspend fun retryDeferred(id: String): Result<Unit> {
        record("retryDeferred", id)
        return deferredAnswer
    }
    override suspend fun sendDeferredNow(id: String): Result<Unit> {
        record("sendDeferredNow", id)
        return deferredAnswer
    }

    // ─── Agents ───
    var board by mutableStateOf(AgentBoard.Empty)
    override fun agents(sessionId: String): AgentBoard = board
    /** Each call to [agentEvents] takes the next answer; the last one repeats. */
    val agentAnswers = ArrayDeque<Result<List<WEvent>>>()
    override suspend fun agentEvents(sessionId: String, agentId: String): Result<List<WEvent>> {
        record("agentEvents", sessionId, agentId)
        return if (agentAnswers.size > 1) agentAnswers.removeFirst() else agentAnswers.firstOrNull() ?: Result.success(emptyList())
    }

    // ─── Files ───
    var listings: (String) -> Result<FolderPage> = { Result.success(FolderPage(it, emptyList(), false, 0)) }
    override suspend fun files(path: String): Result<FolderPage> {
        record("files", path)
        return listings(path)
    }
    var fileAnswer: (String) -> Result<OpenedFile> = { Result.success(OpenedFile("one\ntwo\n".toByteArray(), "text/plain", false)) }
    override suspend fun file(path: String): Result<OpenedFile> {
        record("file", path)
        return fileAnswer(path)
    }
    var downloadBytes: ByteArray = ByteArray(0)
    override suspend fun download(source: String, target: File, resume: ResumePoint?, onStart: (String?) -> Unit, onProgress: (Long, Long) -> Unit): Result<FetchResult> {
        record("download", source)
        target.parentFile?.mkdirs()
        target.writeBytes(downloadBytes)
        onStart("\"v1\"")
        onProgress(downloadBytes.size.toLong(), downloadBytes.size.toLong())
        return Result.success(FetchResult(downloadBytes.size.toLong(), "\"v1\""))
    }
}

/** The contract fixtures (protocol/fixtures/), as the screens' data. */
object ScreenFixtures {
    private val dir: File by lazy { File(ScreenFixtures::class.java.classLoader!!.getResource("fixtures")!!.toURI()) }
    fun json(name: String): JSONObject = JSONObject(File(dir, "$name.json").readText())
    fun events(name: String): List<WEvent> = json(name).optJSONArray("events").mapObjects(Wire::event)
}
