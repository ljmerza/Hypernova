package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.files.FetchResult
import com.prudnikweb.hypernova.data.activity.Fetched
import com.prudnikweb.hypernova.data.files.FolderPage
import com.prudnikweb.hypernova.data.files.OpenedFile
import com.prudnikweb.hypernova.data.activity.Period
import com.prudnikweb.hypernova.data.activity.ReportParser
import com.prudnikweb.hypernova.data.files.ResumePoint
import com.prudnikweb.hypernova.data.files.parseFolderPage
import org.json.JSONArray
import org.json.JSONObject

/**
 * The hub's actions: every request the screens make of the server other than sending prompts, what each
 * changes in [state], and how its failure reads (see SPEC.md). Called on the main thread; background work
 * runs on [scope]. Every member returning a [Result] catches every failure into it except a coroutine's
 * cancellation, which is rethrown.
 */
class HubCalls(
    private val platform: Platform,
    private val scope: CoroutineScope,
    private val api: Api,
    private val state: HubState,
    private val failures: HubFailures,
    private val toast: (String) -> Unit,
    private val computerName: () -> String,
    private val menuAnswered: (String) -> Unit,
    private val send: suspend (sessionId: String, text: String) -> Result<String>,
) {
    // ═══ Internals ════════════════════════════════════════════════════════════════════════════════

    /** The wall clock the three caches are timed by (tests may replace it). */
    internal var clock: () -> Long = System::currentTimeMillis

    /** A cached value with when it came and the epoch it came in. */
    private class Kept<T>(val value: T, val at: Long, val epoch: Int)

    private var modelsKept: Kept<List<ModelList>>? = null
    private var codexModelsKept: Kept<List<CodexModel>>? = null
    private val commandsKept = HashMap<String, Kept<List<SlashCommand>>>()

    private fun words(key: Str): String = state.words.getString(key)

    /** A required part missing from an answer. */
    private class Missing : Exception("a required part of the answer is missing")

    /** A required part missing from an answer: the server answered, without a message. */
    private fun missing(): Nothing = throw Missing()

    /** The failure for a missing part: the fallback's words, as for a server answer without a message. */
    private fun missingFailure(e: Missing, fallback: Str): HubException =
        failures.failure(ApiException(Problem.Server, 200, cause = e), fallback)

    private fun JSONObject.need(key: String): JSONObject = obj(key) ?: missing()

    private fun JSONObject.needText(key: String): String = (opt(key) as? String)?.takeIf { it.isNotBlank() } ?: missing()

    private fun JSONObject.textOrNull(key: String): String? = (opt(key) as? String)?.takeIf { it.isNotBlank() }

    private fun JSONObject.putSet(key: String, value: Any?): JSONObject = if (value != null) put(key, value) else this

    private fun JSONObject.putOn(key: String, on: Boolean): JSONObject = if (on) put(key, true) else this

    private fun JSONObject.applies(): String? = opt("takesEffect") as? String

    private fun body(vararg pairs: Pair<String, Any?>): JSONObject =
        JSONObject().also { o -> pairs.forEach { (k, v) -> o.put(k, v ?: jsonNull) } }

    /**
     * JSON's null, read from a parsed `[null]` with `get`: only the members both `org.json`s share
     * (Android's older copy among them), not the `NULL` constant.
     */
    private val jsonNull: Any = JSONArray("[null]").get(0)

    /** A Kotlin value as JSON: maps, collections and arrays become objects and arrays, all the way down. */
    private fun jsonOf(value: Any?): Any = when {
        isJsonNull(value) -> jsonNull
        else -> jsonOfSome(value!!)
    }

    /**
     * Kotlin's null and JSON's null (`JSONObject.NULL`, the screens' "clear this setting"; it says it
     * equals null in every `org.json`, Android's too), never the text "null".
     */
    @Suppress("SENSELESS_COMPARISON")
    private fun isJsonNull(value: Any?): Boolean = value == null || value === jsonNull || value.equals(null)

    private fun jsonOfSome(value: Any): Any = when (value) {
        is JSONObject, is JSONArray, is String, is Boolean, is Number -> value
        is Char -> value.toString()
        is Enum<*> -> value.name
        is Map<*, *> -> JSONObject().also { o -> value.forEach { (k, v) -> o.put(k.toString(), jsonOf(v)) } }
        is Iterable<*> -> JSONArray().also { a -> value.forEach { a.put(jsonOf(it)) } }
        is Array<*> -> jsonOf(value.asList())
        is IntArray -> jsonOf(value.asList())
        is LongArray -> jsonOf(value.asList())
        is DoubleArray -> jsonOf(value.asList())
        is BooleanArray -> jsonOf(value.asList())
        else -> value.toString()
    }

    /**
     * Runs [block]; a missing required part fails with [fallback]'s words; any other failure but cancellation
     * becomes [onFail]'s throwable. Cancellation is rethrown.
     */
    private suspend inline fun <T> guard(fallback: Str, onFail: (Throwable) -> Throwable, block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Missing) {
            Result.failure(missingFailure(e, fallback))
        } catch (e: Throwable) {
            Result.failure(onFail(e))
        }

    /** The usual rule: [special] (given the classified failure) first, else `failures.failure(e, fallback)`. */
    private suspend inline fun <T> act(fallback: Str, crossinline special: (ApiException) -> Throwable? = { null }, block: () -> T): Result<T> =
        guard(fallback, { e -> special(Net.classify(e)) ?: failures.failure(e, fallback) }, block)

    private fun is404(c: ApiException) = c.status == 404

    /** A 404 from a server without the route: any 404 whose code isn't `chat_missing`. */
    private fun olderRoute(c: ApiException) = c.status == 404 && c.code != "chat_missing"

    /** The setting rule (agents' settings and extensions). */
    private fun settingFailure(e: Throwable): Throwable {
        val c = Net.classify(e)
        if (c.status == 404 && (c.code == null || c.code == "nothing_there")) return AgentSettingsTooOld(words(Str.as_edit_too_old))
        if (c.problem != Problem.Server) return failures.failure(e, Str.as_edit_err)
        return AgentSettingRefused(c.code, c.serverMessage?.takeIf { it.isNotBlank() } ?: words(Str.as_edit_err))
    }

    /** The provider rule. */
    private fun providerFailure(e: Throwable, fallback: Str): Throwable {
        DebugLog.w("error", e) { "a provider request didn't go through" }
        val c = Net.classify(e)
        if (c.problem != Problem.Server) return failures.failure(e, fallback)
        return ProviderRefused(c.code, c.serverMessage?.takeIf { it.isNotBlank() } ?: words(fallback))
    }

    /** Send later: a classified 404 is a server without the routes when [tooOld] applies. */
    private fun deferredFailure(e: Throwable, tooOld: Boolean): Throwable {
        if (tooOld && is404(Net.classify(e))) return DeferredTooOld(state.words.getString(Str.deferred_too_old, computerName()))
        return failures.failure(e, Str.err_generic)
    }

    /** A page the server hands out, opened on the route in use now. */
    private fun page(url: String): String = RoutePolicy.rebase(url, api.url(""))

    private fun sessionPath(sid: String, tail: String = "") = "/api/chats/$sid$tail"

    /** A deferred list: a JSON array, or an object whose `scheduled` is one. */
    private fun deferredList(bytes: ByteArray): String {
        val text = String(bytes, Charsets.UTF_8).trim()
        val array = try {
            if (text.startsWith("[")) JSONArray(text) else JSONObject(text).opt("scheduled") as? JSONArray
        } catch (e: org.json.JSONException) {
            null
        } ?: missing()
        return array.toString()
    }

    /** The model a model change leaves: the answer's when it is text, else [asked]; the stored session follows. */
    private fun modelNow(sid: String, answer: JSONObject, asked: String?): String? {
        state.sessionFrom(answer)
        val now = answer.textOrNull("llm") ?: asked
        if (now != null && state.wire(sid)?.model != now) state.patch(sid) { it.copy(model = now) }
        return now
    }

    // ═══ Sessions ═════════════════════════════════════════════════════════════════════════════════

    suspend fun upload(file: Upload): Result<Attachment> = act(Str.err_upload) {
        val answer = api.upload("/api/uploads?handle=${Api.q(file.name)}", file)
        Wire.attachment(answer.need("upload")) ?: missing()
    }

    fun interrupt(sessionId: String) {
        scope.launch {
            try {
                api.post(sessionPath(sessionId, "/halt"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(failures.failure(e, Str.err_interrupt).message.orEmpty())
            }
        }
    }

    suspend fun resume(sessionId: String): Result<String> = act(Str.err_continue) {
        val applied = state.sessionFrom(api.post(sessionPath(sessionId, "/proceed")))
        if (state.wire(sessionId)?.stoppedForAway == true) state.patch(sessionId) { it.copy(stoppedForAway = false) }
        applied?.id ?: sessionId
    }

    /** Resume with nothing sent (Change 3): the server starts the ended session again; the answer's session is the truth. */
    suspend fun reopen(sessionId: String): Result<String> = act(Str.err_reopen) {
        state.sessionFrom(api.postSlow(sessionPath(sessionId, "/pick-up"), JSONObject()))?.id ?: sessionId
    }

    suspend fun askAside(sessionId: String, question: String): Result<Aside> {
        val r = act(Str.aside_err_ask) { AsideWire.of(api.post(sessionPath(sessionId, "/aside"), JSONObject().put("inquiry", question.trim()))) }
        return r.fold({ it?.let { a -> Result.success(a) } ?: Result.failure(HubException(words(Str.aside_err_ask))) }, { Result.failure(it) })
    }

    suspend fun aside(sessionId: String): Result<Aside?> = act(Str.aside_err_read) {
        AsideWire.of(api.get(sessionPath(sessionId, "/aside")))
    }

    suspend fun permissionRules(sessionId: String): Result<PermissionRules> = act(Str.rules_err) {
        PermissionRulesWire.of(api.get(sessionPath(sessionId, "/rules-in-force")))
    }

    suspend fun setMode(sessionId: String, mode: String): Result<Boolean> = act(Str.err_generic) {
        val answer = api.post(sessionPath(sessionId, "/ask-mode"), JSONObject().put("askMode", mode))
        state.sessionFrom(answer)
        answer.applies() == NEXT_TURN
    }

    suspend fun setEffort(sessionId: String, effort: String, confirmSwitch: Boolean = false): Result<Boolean> =
        act(Str.err_effort, { SwitchAsked.of(it) }) {
            val answer = api.post(sessionPath(sessionId, "/depth"), JSONObject().put("depth", effort).putOn("okToSwitch", confirmSwitch))
            state.sessionFrom(answer)
            answer.applies() == NEXT_TURN
        }

    suspend fun setModel(sessionId: String, model: String?, confirmPaid: Boolean = false, confirmSwitch: Boolean = false): Result<ModelSwitch> {
        val failed: Throwable
        try {
            val answer = api.post(
                sessionPath(sessionId, "/llm"),
                body("llm" to model).putOn("okToPay", confirmPaid).putOn("okToSwitch", confirmSwitch),
            )
            val now = modelNow(sessionId, answer, model)
            val applies = answer.applies()
            return Result.success(ModelSwitch(now, nextTurn = applies == NEXT_TURN || applies == ON_RESUME))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failed = e
        }
        val c = Net.classify(failed)
        return when {
            c.status == 409 && c.code == "paid_needs_ok" ->
                Result.failure(PaidModel(c.serverMessage?.takeIf { it.isNotBlank() } ?: words(Str.model_paid_q)))
            c.status == 409 && c.code == "confirm_switch" -> Result.failure(SwitchAsked.of(c) ?: failures.failure(failed, Str.err_model))
            c.status == 404 && c.code == "nothing_there" && state.wire(sessionId)?.term != null ->
                send(sessionId, "/model ${model ?: "default"}").map { ModelSwitch(model, nextTurn = false) }
            else -> Result.failure(failures.failure(failed, Str.err_model))
        }
    }

    suspend fun answerMenu(sessionId: String, menuId: String, choice: Int?, alt: Boolean = false): Result<Unit> {
        menuAnswered(sessionId)
        return act(Str.err_generic) {
            val b = JSONObject().put("dialogRef", menuId)
            if (choice == null) b.put("backOut", true) else b.put("selection", choice).put("alternate", alt)
            api.post(sessionPath(sessionId, "/dialog"), b)
            Unit
        }
    }

    suspend fun answerMenuFrom(sessionId: String, menuId: String, choice: Int, shownAt: Long?): NotifySent {
        menuAnswered(sessionId)
        return try {
            api.post(
                sessionPath(sessionId, "/dialog"),
                JSONObject().put("dialogRef", menuId).put("selection", choice).put("alternate", false).putSet("appearTime", shownAt),
            )
            NotifySent.Ok
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val c = Net.classify(e)
            if (c.status == 409 && c.code == "dialog_closed") {
                NotifySent.Moved
            } else {
                failures.failure(e, Str.err_generic)
                NotifySent.Failed
            }
        }
    }

    suspend fun menuStep(sessionId: String, menuId: String, move: Int? = null, step: Int? = null): Result<Unit> = act(Str.err_generic) {
        val b = JSONObject().put("dialogRef", menuId)
        if (step != null) b.put("page", step) else b.put("shift", if ((move ?: 1) < 0) -1 else 1)
        api.post(sessionPath(sessionId, "/dialog"), b)
        Unit
    }

    suspend fun renameSession(sessionId: String, name: String): Result<Unit> = act(Str.err_rename) {
        state.sessionFrom(api.post(sessionPath(sessionId, "/retitle"), JSONObject().put("handle", name.trim())))
        Unit
    }

    suspend fun stopSession(sessionId: String): Result<Unit> = act(Str.err_stop_session) {
        state.sessionFrom(api.post(sessionPath(sessionId, "/end")))
        Unit
    }

    suspend fun respawnSession(sessionId: String): Result<Unit> = act(Str.err_restart_session) {
        state.sessionFrom(api.post(sessionPath(sessionId, "/relaunch")))
        Unit
    }

    suspend fun restartSession(sessionId: String): Result<Unit> =
        act(Str.err_restart_session, { if (olderRoute(it)) HubException(words(Str.err_restart_older)) else null }) {
            state.sessionFrom(api.postSlow(sessionPath(sessionId, "/reboot"), JSONObject()))
            Unit
        }

    suspend fun respawnOutdated(sessionIds: List<String>): Result<List<JobRestart>> = act(Str.err_restart_jobs) {
        OutdatedJobs.results(api.postSlow("/api/background-jobs/relaunch", JSONObject().put("refs", JSONArray(sessionIds))))
    }

    suspend fun deleteSession(sessionId: String): Result<Unit> =
        act(Str.err_delete_session, { if (it.code == "not_job_mode") HubException(words(Str.err_delete_older)) else null }) {
            if (state.sessionFrom(api.delete(sessionPath(sessionId))) == null) state.forget(sessionId)
            Unit
        }

    suspend fun start(req: NewSessionRequest): Result<String> = act(Str.err_start) {
        val b = JSONObject().put("prompt", req.prompt.trim()).put("askMode", req.permissionMode)
        val newProject = req.newProject
        if (newProject != null) b.put("createWorkspace", JSONObject().put("handle", newProject.trim()).put("isRepo", true))
        else b.putSet("workspacePath", req.projectPath)
        if (req.agent == AgentKind.CODEX) {
            b.put("engine", AgentKind.CODEX).putSet("depth", req.effort)
        } else {
            b.putSet("backendRef", req.providerId).putSet("depth", req.effort)
        }
        b.putSet("llm", req.model)
        if (req.files.isNotEmpty()) b.put("uploads", JSONArray(req.files.map { it.path }))
        (state.sessionFrom(api.post("/api/chats", b)) ?: missing()).id
    }

    suspend fun terminal(sessionId: String): Result<TermTicket> = act(Str.err_terminal) {
        val answer = api.post(sessionPath(sessionId, "/tty"))
        TermTicket.of(answer.needText("link"), api.route())
    }

    suspend fun openOnMac(sessionId: String): Result<Pair<String, Boolean>> = act(Str.err_open_on_mac) {
        val answer = api.post(sessionPath(sessionId, "/show-window"))
        (answer.textOrNull("program") ?: "Terminal") to answer.bool("beforehand")
    }

    suspend fun switchProvider(sessionId: String, providerId: String): Result<String> = act(Str.err_switch_provider) {
        state.sessionFrom(api.post(sessionPath(sessionId, "/backend"), JSONObject().put("backendRef", providerId)))?.id ?: sessionId
    }

    suspend fun autoContinue(sessionId: String, on: Boolean): Result<Unit> = act(Str.resume_failed) {
        state.sessionFrom(api.post(sessionPath(sessionId, "/carry-on"), JSONObject().put("engaged", on)))
        Unit
    }

    suspend fun continueAfterLimit(sessionId: String): Result<String> = act(Str.err_continue) {
        state.sessionFrom(api.post(sessionPath(sessionId, "/proceed"), JSONObject().put("cause", "cap_hit")))?.id ?: sessionId
    }

    suspend fun blocked(sessionId: String): Result<List<BlockedCall>> = act(Str.blocked_err_load) {
        BlockedWire.list(api.get(sessionPath(sessionId, "/stopped-calls")))
    }

    suspend fun retryBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = act(Str.blocked_err_retry) {
        val answer = api.post(sessionPath(sessionId, "/stopped-calls/$id/again"))
        state.sessionFrom(answer)
        BlockedWire.list(answer)
    }

    suspend fun dismissBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = act(Str.blocked_err_dismiss) {
        BlockedWire.list(api.delete(sessionPath(sessionId, "/stopped-calls/$id")))
    }

    suspend fun sessionMcp(id: String): Result<SessionMcpReply> =
        act(Str.sm_err, { if (olderRoute(it)) SessionMcpTooOld(words(Str.sm_too_old)) else null }) {
            SessionMcpReply.wire(api.get(sessionPath(id, "/tool-servers")))
        }

    // ═══ Approvals ════════════════════════════════════════════════════════════════════════════════

    /** An answer to a permit (wire type `ApprovalAnswer`): its `verdict`. */
    private fun verdict(word: String): JSONObject = JSONObject().put("verdict", word)

    private fun approvalBody(answer: Answer): Pair<JSONObject, Resolution> = when (answer) {
        Answer.Allow -> verdict(ALLOW) to Resolution.Allowed
        Answer.Always -> verdict(ALWAYS) to Resolution.AllowedAlways
        is Answer.AlwaysAs -> verdict(ALWAYS).put("reach", answer.scope.wire).put("policies", JSONArray(answer.rules)) to Resolution.AllowedAlways
        Answer.Session -> verdict(SESSION) to Resolution.AllowedSession
        Answer.Deny -> verdict(DENY) to Resolution.Denied
        Answer.ApprovePlan -> verdict(ALLOW) to Resolution.PlanApproved
        Answer.KeepPlanning -> verdict(DENY).put("sentence", words(Str.plan_keep_message)) to Resolution.KeptPlanning
        is Answer.Answers -> verdict(ALLOW).put("responses", JSONObject().also { o -> answer.answers.forEach { (q, l) -> o.put(q, l) } }) to Resolution.Answered
    }

    fun answerSent(id: String, answer: Answer): Deferred<NotifySent> {
        val (b, shown) = approvalBody(answer)
        state.markAnswered(listOf(id), shown)
        return scope.async {
            try {
                api.post("/api/permits/$id", b)
                state.dropApprovals(listOf(id))
                NotifySent.Ok
            } catch (e: CancellationException) {
                state.unmarkAnswered(listOf(id))
                throw e
            } catch (e: Throwable) {
                if (Net.classify(e).status == 409) {
                    state.answeredElsewhere(id)
                    toast(words(Str.err_already_answered))
                    NotifySent.Moved
                } else {
                    state.unmarkAnswered(listOf(id))
                    toast(failures.failure(e, Str.err_answer).message.orEmpty())
                    NotifySent.Failed
                }
            }
        }
    }

    fun answerAsync(id: String, answer: Answer): Deferred<Boolean> {
        val sent = answerSent(id, answer)
        return scope.async { sent.await() != NotifySent.Failed }
    }

    suspend fun answerApproval(id: String, answer: Answer): Boolean = answerAsync(id, answer).await()

    fun answer(sessionId: String, item: Item.Approval, answer: Answer) {
        val id = item.approvalId ?: return
        answerAsync(id, answer)
    }

    suspend fun allowSeveral(sessionId: String, ids: List<String>): Result<Int> {
        state.markAnswered(ids, Resolution.Allowed)
        return try {
            val answer = api.post(sessionPath(sessionId, "/grant-all"), JSONObject().put("refs", JSONArray(ids)))
            state.dropApprovals(ids)
            Result.success((answer.opt("granted") as? JSONArray)?.length() ?: ids.size)
        } catch (e: CancellationException) {
            state.unmarkAnswered(ids)
            throw e
        } catch (e: Throwable) {
            state.unmarkAnswered(ids)
            Result.failure(failures.failure(e, Str.err_answer))
        }
    }

    // ═══ The computer and its agents ══════════════════════════════════════════════════════════════

    suspend fun setBrowseOutsideProjects(on: Boolean): Result<Unit> = act(Str.err_browse_setting) {
        val answer = api.post("/api/computer/browsing", JSONObject().put("openBeyondWorkspaces", on))
        state.browseChanged(answer.obj("browsing")?.bool("openBeyondWorkspaces") ?: on)
    }

    suspend fun setAutoUpdate(on: Boolean): Result<Unit> = act(Str.err_auto_update) {
        val answer = api.post("/api/computer/upgrade", JSONObject().put("selfUpgrade", on))
        state.updateChanged(ServerUpdate.parse(answer.obj("upgrade")) ?: state.serverUpdate?.copy(auto = on))
    }

    suspend fun setServerDebug(on: Boolean): Result<Unit> = act(Str.err_server_debug) {
        val answer = api.post("/api/computer/tracing", JSONObject().put("engaged", on))
        state.debugChanged(ServerDebug.parse(answer.obj("tracing")) ?: state.serverDebug?.copy(on = on))
    }

    private suspend fun claudeSetting(key: String, on: Boolean): Result<ClaudeState?> = act(Str.ag_claude_agents_err) {
        val c = ClaudeState.parse(api.post("/api/claude-engine", JSONObject().put(key, on)).obj("claude"))
        if (c != null) state.claudeChanged(c)
        c
    }

    suspend fun setClaudeAgents(on: Boolean): Result<ClaudeState?> = claudeSetting("asJobs", on)

    suspend fun setLoginContinue(on: Boolean): Result<ClaudeState?> = claudeSetting("loginContinue", on)

    suspend fun setCodexEnabled(on: Boolean): Result<CodexState?> = act(if (on) Str.cx_err_turn_on else Str.cx_err_turn_off) {
        val c = CodexWire.state(api.post("/api/codex-engine", JSONObject().put("isOn", on)).obj("codex"))
        state.codexChanged(c)
        c
    }

    suspend fun setCodexModel(sessionId: String, model: String?, effort: String?): Result<ModelSwitch> = act(Str.err_model) {
        val answer = api.post(sessionPath(sessionId, "/llm"), body("llm" to model).putSet("depth", effort))
        ModelSwitch(modelNow(sessionId, answer, model), nextTurn = answer.applies() == NEXT_TURN)
    }

    suspend fun switchPreview(sessionId: String, to: String, context: String): Result<SwitchPreview> = act(Str.cx_err_preview) {
        CodexWire.preview(api.post(sessionPath(sessionId, "/move-engine/dry-run"), JSONObject().put("toward", to).put("carryOver", carryOverWord(context))))
    }

    suspend fun switchAgent(sessionId: String, to: String, text: String, model: String?, effort: String?, mode: String?): Result<String> =
        guard(Str.cx_err_switch, { e ->
            val c = Net.classify(e)
            val f = failures.failure(e, Str.cx_err_switch)
            val code = c.code
            if (c.problem == Problem.Server && code != null) {
                SwitchRefused(f.message.orEmpty(), code, c.error?.textOrNull("nowIn"), c.error?.int("byteCap"))
            } else f
        }) {
            val b = JSONObject().put("toward", to).put("content", text).putSet("llm", model).putSet("depth", effort).putSet("askMode", mode)
            (state.sessionFrom(api.post(sessionPath(sessionId, "/move-engine"), b)) ?: missing()).id
        }

    suspend fun checkAccount(): Result<Unit> = act(Str.err_check_account) {
        state.accountFrom(api.post("/api/identity/verify"))
    }

    suspend fun signIn(onMac: Boolean, console: Boolean = false, again: Boolean = false): Result<Unit> {
        val failed: Throwable
        try {
            val b = JSONObject()
                .put("place", if (onMac) "computer" else "handset")
                .put("signinWay", if (console) "console" else "plan_signin")
                .putOn("anew", again)
            state.accountFrom(api.post("/api/identity/signin", b))
            return Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failed = e
        }
        val c = Net.classify(failed)
        if (c.problem == Problem.Server && c.code == "needless") {
            checkAccount()
            return Result.success(Unit)
        }
        return Result.failure(failures.failure(failed, Str.err_sign_in))
    }

    suspend fun sendSignInCode(code: String): Result<Unit> = act(Str.err_sign_in_code) {
        api.post("/api/identity/signin/passcode", JSONObject().put("passcode", code.trim()))
        Unit
    }

    suspend fun cancelSignIn(): Result<Unit> = act(Str.err_generic) {
        api.delete("/api/identity/signin")
        state.loginCancelled()
    }

    suspend fun agentSettings(): Result<AgentSettingsReply> =
        act(Str.as_err, { if (is404(it)) AgentSettingsTooOld(words(Str.as_too_old)) else null }) {
            AgentSettingsReply.wire(api.get("/api/engines/preferences"))
        }

    suspend fun changeAgentSetting(agent: String, key: String, value: Any, expected: String?): Result<SettingChange> = guard(Str.as_edit_err, ::settingFailure) {
        val b = JSONObject().put("engine", agent).put("field", key).put("setTo", jsonOf(value)).put("expected", expected ?: jsonNull)
        SettingChange.wire(api.put("/api/engines/preferences", b))
    }

    suspend fun undoAgentSetting(agent: String, expected: String): Result<Unit> = guard(Str.as_edit_err, ::settingFailure) {
        api.post("/api/engines/preferences/revert", JSONObject().put("engine", agent).put("expected", expected))
        Unit
    }

    suspend fun agentExt(method: String, path: String, body: JSONObject? = null, slow: Boolean = false): Result<JSONObject> = guard(Str.as_edit_err, ::settingFailure) {
        when {
            method.equals("GET", ignoreCase = true) -> api.getSlow(path)
            method.equals("PUT", ignoreCase = true) -> api.put(path, body ?: JSONObject())
            slow -> api.postSlow(path, body ?: JSONObject())
            else -> api.post(path, body ?: JSONObject())
        }
    }

    suspend fun checklist(): Result<String> = act(Str.err_checklist) {
        page(api.get("/v1/qa").needText("url"))
    }

    suspend fun forget(): Result<Unit> = guard(Str.err_generic, { Net.classify(it) }) {
        api.delete("/api/phones/self")
        Unit
    }

    // ═══ Providers and models ═════════════════════════════════════════════════════════════════════

    private fun providerOf(answer: JSONObject): Provider {
        val o = answer.need("backend")
        return try { Wire.provider(o) } catch (e: org.json.JSONException) { missing() }
    }

    suspend fun checkProvider(id: String): Result<Provider> = act(Str.err_generic) {
        providerOf(api.post("/api/backends/$id/try")).also { state.providerChanged(it) }
    }

    suspend fun saveProvider(id: String?, input: ProviderInput): Result<ProviderSaved> = guard(Str.err_provider_save, { providerFailure(it, Str.err_provider_save) }) {
        val answer = if (id == null) api.post("/api/backends", input.toJson()) else api.put("/api/backends/$id", input.toJson())
        val p = providerOf(answer)
        state.providerChanged(p)
        ProviderSaved(p, ProviderWire.check(answer.obj("trial")), answer.bool("keyLost"))
    }

    suspend fun checkNewProvider(kind: String, baseUrl: String?, apiKey: String?, id: String?): Result<ProviderCheck> =
        guard(Str.err_provider_check, { providerFailure(it, Str.err_provider_check) }) {
            val b = JSONObject().put("category", kind)
                .putSet("endpoint", baseUrl?.trim()?.takeIf { it.isNotEmpty() })
                .putSet("secretKey", apiKey?.trim()?.takeIf { it.isNotEmpty() })
                .putSet("ref", id)
            ProviderWire.check(api.post("/api/backends/try", b).obj("trial")) ?: missing()
        }

    suspend fun deleteProvider(id: String): Result<Unit> = act(Str.err_provider_delete) {
        api.delete("/api/backends/$id")
        state.providerRemoved(id)
    }

    suspend fun models(fresh: Boolean = false): Result<List<ModelList>> {
        val kept = modelsKept
        if (!fresh && kept != null && kept.epoch == state.modelsEpoch) {
            val ttl = if (kept.value.any { it.error != null }) MINUTE else 10 * MINUTE
            if (clock() - kept.at < ttl) return Result.success(kept.value)
        }
        val r = try {
            Result.success(ModelCatalog.wire(api.get("/api/llms")))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // An older server without the route: the sheet offers what it knows; nothing is kept.
            if (is404(Net.classify(e))) return Result.success(emptyList())
            Result.failure(failures.failure(e, Str.err_models))
        }
        r.onSuccess { modelsKept = Kept(it, clock(), state.modelsEpoch) }
        return r
    }

    suspend fun codexModels(fresh: Boolean = false): Result<List<CodexModel>> {
        val kept = codexModelsKept
        if (!fresh && kept != null && kept.epoch == state.codexEpoch && clock() - kept.at < 10 * MINUTE) return Result.success(kept.value)
        return act(Str.cx_err_models) { CodexWire.models(api.get("/api/codex-engine/llms")) }
            .onSuccess { codexModelsKept = Kept(it, clock(), state.codexEpoch) }
    }

    suspend fun commands(cwd: String?): Result<List<SlashCommand>> {
        val key = cwd ?: ""
        val kept = commandsKept[key]
        if (kept != null && clock() - kept.at < 5 * MINUTE) return Result.success(kept.value)
        val path = if (cwd != null) "/api/shortcuts?workspace=${Api.q(cwd)}" else "/api/shortcuts"
        return act(Str.err_commands) { Wire.commands(api.get(path)) }
            .onSuccess { commandsKept[key] = Kept(it, clock(), 0) }
    }

    // ═══ Files, statistics, send later ════════════════════════════════════════════════════════════

    suspend fun files(path: String): Result<FolderPage> = guard(Str.err_files, { failures.fileFailure(it, Str.err_files) }) {
        parseFolderPage(api.get("/api/listing?location=${Api.q(path)}"), path)
    }

    suspend fun folders(path: String?, hidden: Boolean = false): Result<Folders> = guard(Str.err_files, { failures.fileFailure(it, Str.err_files) }) {
        val parts = listOfNotNull(path?.let { "location=${Api.q(it)}" }, if (hidden) "dotfiles=1" else null)
        FolderPick.wire(api.get("/api/directories" + if (parts.isEmpty()) "" else parts.joinToString("&", prefix = "?")))
    }

    suspend fun file(path: String): Result<OpenedFile> = guard(Str.err_file, { failures.fileFailure(it, Str.err_file) }) {
        api.bytes("/api/document?location=${Api.q(path)}", max = 32L * 1024 * 1024)
    }

    suspend fun download(
        source: String,
        target: java.io.File,
        resume: ResumePoint?,
        onStart: (etag: String?) -> Unit,
        onProgress: (done: Long, total: Long) -> Unit,
    ): Result<FetchResult> = guard(Str.err_download, { failures.fileFailure(it, Str.err_download) }) {
        val from = if (source.startsWith("http")) source else "/api/document?location=${Api.q(source)}&asFile=1"
        api.download(from, target, resume, onStart, onProgress)
    }

    suspend fun preview(path: String? = null, port: Int? = null): Result<String> = act(Str.err_preview) {
        page(api.post("/api/share-link", JSONObject().putSet("location", path).putSet("listenOn", port)).needText("link"))
    }

    suspend fun sendClientLog(file: Upload): Result<ClientLogSaved> =
        act(Str.debuglog_send_failed, { if (is404(it)) ClientLogTooOld() else null }) {
            val saved = ClientLogSaved.wire(api.upload("/api/phone-logs", file).need("journal")) ?: missing()
            DebugLog.i("log") { "logs sent, ${DebugLog.size(file.length)}" }
            saved
        }

    suspend fun searchHistory(query: String): Result<TextHits?> {
        return try {
            Result.success(HistorySearch.wire(api.get("/api/past/find?find=${Api.q(query.trim())}")))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (is404(Net.classify(e))) Result.success(null) else Result.failure(e)
        }
    }

    suspend fun activityReport(period: Period): Fetched = try {
        Fetched.Report(String(api.bytes("/api/stats?span=${ReportParser.wireName(period)}").bytes, Charsets.UTF_8))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        if (is404(Net.classify(e))) Fetched.TooOld else Fetched.Failed(failures.failure(e, Str.err_generic).message.orEmpty())
    }

    suspend fun createProject(name: String): Result<String> = act(Str.err_generic) {
        api.post("/api/workspaces", JSONObject().put("handle", name).put("isRepo", true)).need("workspace").needText("location")
    }

    suspend fun loadDeferred(sessionId: String): Result<Unit> = guard(Str.err_generic, { deferredFailure(it, tooOld = true) }) {
        state.deferredChanged(sessionId, deferredList(api.bytes("/api/later?chat=${Api.q(sessionId)}").bytes))
    }

    suspend fun loadScheduled(): Result<Unit> = guard(Str.err_generic, { deferredFailure(it, tooOld = true) }) {
        state.scheduledChanged(deferredList(api.bytes("/api/later").bytes))
    }

    /** [whenJson] as an object; a malformed one is this device's mistake, said in the generic words. */
    private fun whenOf(whenJson: String): JSONObject? = try { JSONObject(whenJson) } catch (e: org.json.JSONException) { null }

    suspend fun addDeferredNewSession(
        folder: String,
        agent: String,
        permissionMode: String?,
        text: String,
        whenJson: String,
        attachments: List<String> = emptyList(),
        confirmRun: Boolean = false,
    ): Result<Unit> {
        val at = whenOf(whenJson) ?: return Result.failure(HubException(words(Str.err_generic)))
        return guard(Str.err_generic, { deferredFailure(it, tooOld = true) }) {
            val b = JSONObject()
                .put("startChat", body("directory" to folder, "engine" to agent, "askMode" to permissionMode, "heading" to null))
                .put("content", text)
                .put("schedule", at)
            if (attachments.isNotEmpty()) b.put("uploads", JSONArray(attachments))
            b.putOn("confirmRun", confirmRun)
            api.post("/api/later", b)
            Unit
        }
    }

    suspend fun addDeferred(sessionId: String, text: String, whenJson: String, attachments: List<String> = emptyList()): Result<Unit> {
        val at = whenOf(whenJson) ?: return Result.failure(HubException(words(Str.err_generic)))
        return guard(Str.err_generic, { deferredFailure(it, tooOld = true) }) {
            val b = JSONObject().put("chatRef", sessionId).put("content", text).put("schedule", at)
            if (attachments.isNotEmpty()) b.put("uploads", JSONArray(attachments))
            api.post("/api/later", b)
            Unit
        }
    }

    suspend fun editDeferred(id: String, text: String? = null, whenJson: String? = null, attachments: List<String>? = null): Result<Unit> {
        val at = whenJson?.let { whenOf(it) ?: return Result.failure(HubException(words(Str.err_generic))) }
        return guard(Str.err_generic, { deferredFailure(it, tooOld = false) }) {
            val b = JSONObject().putSet("content", text).putSet("schedule", at).putSet("uploads", attachments?.let { JSONArray(it) })
            api.put("/api/later/${Api.q(id)}", b)
            Unit
        }
    }

    suspend fun cancelDeferred(id: String): Result<Unit> = guard(Str.err_generic, { deferredFailure(it, tooOld = false) }) {
        api.delete("/api/later/${Api.q(id)}")
        Unit
    }

    suspend fun retryDeferred(id: String): Result<Unit> = guard(Str.err_generic, { deferredFailure(it, tooOld = false) }) {
        api.post("/api/later/${Api.q(id)}/again")
        Unit
    }

    suspend fun sendDeferredNow(id: String): Result<Unit> = guard(Str.err_generic, { deferredFailure(it, tooOld = false) }) {
        api.post("/api/later/${Api.q(id)}/deliver-now")
        Unit
    }

    private companion object {
        const val MINUTE = 60_000L

        // Server words (protocol 2) compared or sent in more than one place.
        /** `takesEffect`: the change starts with the next turn. */
        const val NEXT_TURN = "following_round"
        /** `takesEffect`: the change starts when the session is resumed (no row in the mapping: kept). */
        const val ON_RESUME = "on_resume"
        /** `ApprovalAnswer.verdict` words. */
        const val ALLOW = "grant"
        const val ALWAYS = "remember"
        const val SESSION = "chat"
        const val DENY = "refuse"

        /** The preview body's `carryOver`: an old word (`recent`, `all`, `none`) goes out as its new one; anything else as is. */
        private val CARRY_OVER = mapOf("recent" to "latest", "all" to "whole", "none" to "nothing")
        fun carryOverWord(choice: String): String = CARRY_OVER[choice] ?: choice
    }
}
