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

    private fun JSONObject.applies(): String? = opt("applies") as? String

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

    /** A 404 from a server without the route: any 404 whose code isn't `no_session`. */
    private fun olderRoute(c: ApiException) = c.status == 404 && c.code != "no_session"

    /** The setting rule (agents' settings and extensions). */
    private fun settingFailure(e: Throwable): Throwable {
        val c = Net.classify(e)
        if (c.status == 404 && (c.code == null || c.code == "not_found")) return AgentSettingsTooOld(words(Str.as_edit_too_old))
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

    private fun sessionPath(sid: String, tail: String = "") = "/v1/sessions/$sid$tail"

    /** A deferred list: a JSON array, or an object whose `items` is one. */
    private fun deferredList(bytes: ByteArray): String {
        val text = String(bytes, Charsets.UTF_8).trim()
        val array = try {
            if (text.startsWith("[")) JSONArray(text) else JSONObject(text).opt("items") as? JSONArray
        } catch (e: org.json.JSONException) {
            null
        } ?: missing()
        return array.toString()
    }

    /** The model a model change leaves: the answer's when it is text, else [asked]; the stored session follows. */
    private fun modelNow(sid: String, answer: JSONObject, asked: String?): String? {
        state.sessionFrom(answer)
        val now = answer.textOrNull("model") ?: asked
        if (now != null && state.wire(sid)?.model != now) state.patch(sid) { it.copy(model = now) }
        return now
    }

    // ═══ Sessions ═════════════════════════════════════════════════════════════════════════════════

    suspend fun upload(file: Upload): Result<Attachment> = act(Str.err_upload) {
        val answer = api.upload("/v1/attachments?name=${Api.q(file.name)}", file)
        Wire.attachment(answer.need("attachment")) ?: missing()
    }

    fun interrupt(sessionId: String) {
        scope.launch {
            try {
                api.post(sessionPath(sessionId, "/interrupt"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(failures.failure(e, Str.err_interrupt).message.orEmpty())
            }
        }
    }

    suspend fun resume(sessionId: String): Result<String> = act(Str.err_continue) {
        val applied = state.sessionFrom(api.post(sessionPath(sessionId, "/continue")))
        if (state.wire(sessionId)?.stoppedForAway == true) state.patch(sessionId) { it.copy(stoppedForAway = false) }
        applied?.id ?: sessionId
    }

    /** Resume with nothing sent (Change 3): the server starts the ended session again; the answer's session is the truth. */
    suspend fun reopen(sessionId: String): Result<String> = act(Str.err_reopen) {
        state.sessionFrom(api.postSlow(sessionPath(sessionId, "/resume"), JSONObject()))?.id ?: sessionId
    }

    suspend fun askAside(sessionId: String, question: String): Result<Aside> {
        val r = act(Str.aside_err_ask) { AsideWire.of(api.post(sessionPath(sessionId, "/btw"), JSONObject().put("question", question.trim()))) }
        return r.fold({ it?.let { a -> Result.success(a) } ?: Result.failure(HubException(words(Str.aside_err_ask))) }, { Result.failure(it) })
    }

    suspend fun aside(sessionId: String): Result<Aside?> = act(Str.aside_err_read) {
        AsideWire.of(api.get(sessionPath(sessionId, "/btw")))
    }

    suspend fun permissionRules(sessionId: String): Result<PermissionRules> = act(Str.rules_err) {
        PermissionRulesWire.of(api.get(sessionPath(sessionId, "/permissions")))
    }

    suspend fun setMode(sessionId: String, mode: String): Result<Boolean> = act(Str.err_generic) {
        val answer = api.post(sessionPath(sessionId, "/mode"), JSONObject().put("permissionMode", mode))
        state.sessionFrom(answer)
        answer.applies() == "next_turn"
    }

    suspend fun setEffort(sessionId: String, effort: String, confirmSwitch: Boolean = false): Result<Boolean> =
        act(Str.err_effort, { SwitchAsked.of(it) }) {
            val answer = api.post(sessionPath(sessionId, "/effort"), JSONObject().put("effort", effort).putOn("confirmSwitch", confirmSwitch))
            state.sessionFrom(answer)
            answer.applies() == "next_turn"
        }

    suspend fun setModel(sessionId: String, model: String?, confirmPaid: Boolean = false, confirmSwitch: Boolean = false): Result<ModelSwitch> {
        val failed: Throwable
        try {
            val answer = api.post(
                sessionPath(sessionId, "/model"),
                body("model" to model).putOn("confirmPaid", confirmPaid).putOn("confirmSwitch", confirmSwitch),
            )
            val now = modelNow(sessionId, answer, model)
            val applies = answer.applies()
            return Result.success(ModelSwitch(now, nextTurn = applies == "next_turn" || applies == "on_resume"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failed = e
        }
        val c = Net.classify(failed)
        return when {
            c.status == 409 && c.code == "confirm_paid" ->
                Result.failure(PaidModel(c.serverMessage?.takeIf { it.isNotBlank() } ?: words(Str.model_paid_q)))
            c.status == 409 && c.code == "confirm_switch" -> Result.failure(SwitchAsked.of(c) ?: failures.failure(failed, Str.err_model))
            c.status == 404 && c.code == "not_found" && state.wire(sessionId)?.term != null ->
                send(sessionId, "/model ${model ?: "default"}").map { ModelSwitch(model, nextTurn = false) }
            else -> Result.failure(failures.failure(failed, Str.err_model))
        }
    }

    suspend fun answerMenu(sessionId: String, menuId: String, choice: Int?, alt: Boolean = false): Result<Unit> {
        menuAnswered(sessionId)
        return act(Str.err_generic) {
            val b = JSONObject().put("menuId", menuId)
            if (choice == null) b.put("cancel", true) else b.put("choice", choice).put("alt", alt)
            api.post(sessionPath(sessionId, "/menu"), b)
            Unit
        }
    }

    suspend fun answerMenuFrom(sessionId: String, menuId: String, choice: Int, shownAt: Long?): NotifySent {
        menuAnswered(sessionId)
        return try {
            api.post(
                sessionPath(sessionId, "/menu"),
                JSONObject().put("menuId", menuId).put("choice", choice).put("alt", false).putSet("shownAt", shownAt),
            )
            NotifySent.Ok
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val c = Net.classify(e)
            if (c.status == 409 && c.code == "menu_gone") {
                NotifySent.Moved
            } else {
                failures.failure(e, Str.err_generic)
                NotifySent.Failed
            }
        }
    }

    suspend fun menuStep(sessionId: String, menuId: String, move: Int? = null, step: Int? = null): Result<Unit> = act(Str.err_generic) {
        val b = JSONObject().put("menuId", menuId)
        if (step != null) b.put("step", step) else b.put("move", if ((move ?: 1) < 0) -1 else 1)
        api.post(sessionPath(sessionId, "/menu"), b)
        Unit
    }

    suspend fun renameSession(sessionId: String, name: String): Result<Unit> = act(Str.err_rename) {
        state.sessionFrom(api.post(sessionPath(sessionId, "/rename"), JSONObject().put("name", name.trim())))
        Unit
    }

    suspend fun stopSession(sessionId: String): Result<Unit> = act(Str.err_stop_session) {
        state.sessionFrom(api.post(sessionPath(sessionId, "/stop")))
        Unit
    }

    suspend fun respawnSession(sessionId: String): Result<Unit> = act(Str.err_restart_session) {
        state.sessionFrom(api.post(sessionPath(sessionId, "/respawn")))
        Unit
    }

    suspend fun restartSession(sessionId: String): Result<Unit> =
        act(Str.err_restart_session, { if (olderRoute(it)) HubException(words(Str.err_restart_older)) else null }) {
            state.sessionFrom(api.postSlow(sessionPath(sessionId, "/restart"), JSONObject()))
            Unit
        }

    suspend fun respawnOutdated(sessionIds: List<String>): Result<List<JobRestart>> = act(Str.err_restart_jobs) {
        OutdatedJobs.results(api.postSlow("/v1/jobs/respawn", JSONObject().put("ids", JSONArray(sessionIds))))
    }

    suspend fun deleteSession(sessionId: String): Result<Unit> =
        act(Str.err_delete_session, { if (it.code == "not_agents") HubException(words(Str.err_delete_older)) else null }) {
            if (state.sessionFrom(api.delete(sessionPath(sessionId))) == null) state.forget(sessionId)
            Unit
        }

    suspend fun start(req: NewSessionRequest): Result<String> = act(Str.err_start) {
        val b = JSONObject().put("prompt", req.prompt.trim()).put("permissionMode", req.permissionMode)
        val newProject = req.newProject
        if (newProject != null) b.put("newProject", JSONObject().put("name", newProject.trim()).put("git", true))
        else b.putSet("projectPath", req.projectPath)
        if (req.agent == AgentKind.CODEX) {
            b.put("agent", AgentKind.CODEX).putSet("effort", req.effort)
        } else {
            b.putSet("providerId", req.providerId).putSet("effort", req.effort)
        }
        b.putSet("model", req.model)
        if (req.files.isNotEmpty()) b.put("attachments", JSONArray(req.files.map { it.path }))
        (state.sessionFrom(api.post("/v1/sessions", b)) ?: missing()).id
    }

    suspend fun terminal(sessionId: String): Result<TermTicket> = act(Str.err_terminal) {
        val answer = api.post(sessionPath(sessionId, "/terminal"))
        TermTicket.of(answer.needText("url"), api.route())
    }

    suspend fun openOnMac(sessionId: String): Result<Pair<String, Boolean>> = act(Str.err_open_on_mac) {
        val answer = api.post(sessionPath(sessionId, "/open"))
        (answer.textOrNull("app") ?: "Terminal") to answer.bool("already")
    }

    suspend fun switchProvider(sessionId: String, providerId: String): Result<String> = act(Str.err_switch_provider) {
        state.sessionFrom(api.post(sessionPath(sessionId, "/provider"), JSONObject().put("providerId", providerId)))?.id ?: sessionId
    }

    suspend fun autoContinue(sessionId: String, on: Boolean): Result<Unit> = act(Str.resume_failed) {
        state.sessionFrom(api.post(sessionPath(sessionId, "/auto-continue"), JSONObject().put("on", on)))
        Unit
    }

    suspend fun continueAfterLimit(sessionId: String): Result<String> = act(Str.err_continue) {
        state.sessionFrom(api.post(sessionPath(sessionId, "/continue"), JSONObject().put("reason", "limit")))?.id ?: sessionId
    }

    suspend fun blocked(sessionId: String): Result<List<BlockedCall>> = act(Str.blocked_err_load) {
        BlockedWire.list(api.get(sessionPath(sessionId, "/blocked")))
    }

    suspend fun retryBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = act(Str.blocked_err_retry) {
        val answer = api.post(sessionPath(sessionId, "/blocked/$id/retry"))
        state.sessionFrom(answer)
        BlockedWire.list(answer)
    }

    suspend fun dismissBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = act(Str.blocked_err_dismiss) {
        BlockedWire.list(api.delete(sessionPath(sessionId, "/blocked/$id")))
    }

    suspend fun sessionMcp(id: String): Result<SessionMcpReply> =
        act(Str.sm_err, { if (olderRoute(it)) SessionMcpTooOld(words(Str.sm_too_old)) else null }) {
            SessionMcpReply.wire(api.get(sessionPath(id, "/mcp")))
        }

    // ═══ Approvals ════════════════════════════════════════════════════════════════════════════════

    private fun approvalBody(answer: Answer): Pair<JSONObject, Resolution> = when (answer) {
        Answer.Allow -> JSONObject().put("decision", "allow") to Resolution.Allowed
        Answer.Always -> JSONObject().put("decision", "always") to Resolution.AllowedAlways
        is Answer.AlwaysAs -> JSONObject().put("decision", "always").put("scope", answer.scope.wire).put("rules", JSONArray(answer.rules)) to Resolution.AllowedAlways
        Answer.Session -> JSONObject().put("decision", "session") to Resolution.AllowedSession
        Answer.Deny -> JSONObject().put("decision", "deny") to Resolution.Denied
        Answer.ApprovePlan -> JSONObject().put("decision", "allow") to Resolution.PlanApproved
        Answer.KeepPlanning -> JSONObject().put("decision", "deny").put("message", words(Str.plan_keep_message)) to Resolution.KeptPlanning
        is Answer.Answers -> JSONObject().put("decision", "allow").put("answers", JSONObject().also { o -> answer.answers.forEach { (q, l) -> o.put(q, l) } }) to Resolution.Answered
    }

    fun answerSent(id: String, answer: Answer): Deferred<NotifySent> {
        val (b, shown) = approvalBody(answer)
        state.markAnswered(listOf(id), shown)
        return scope.async {
            try {
                api.post("/v1/approvals/$id", b)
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
            val answer = api.post(sessionPath(sessionId, "/allow"), JSONObject().put("ids", JSONArray(ids)))
            state.dropApprovals(ids)
            Result.success((answer.opt("allowed") as? JSONArray)?.length() ?: ids.size)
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
        val answer = api.post("/v1/mac/files", JSONObject().put("browseOutsideProjects", on))
        state.browseChanged(answer.obj("files")?.bool("browseOutsideProjects") ?: on)
    }

    suspend fun setAutoUpdate(on: Boolean): Result<Unit> = act(Str.err_auto_update) {
        val answer = api.post("/v1/mac/update", JSONObject().put("autoUpdate", on))
        state.updateChanged(ServerUpdate.parse(answer.obj("update")) ?: state.serverUpdate?.copy(auto = on))
    }

    suspend fun setServerDebug(on: Boolean): Result<Unit> = act(Str.err_server_debug) {
        val answer = api.post("/v1/mac/debug", JSONObject().put("on", on))
        state.debugChanged(ServerDebug.parse(answer.obj("debug")) ?: state.serverDebug?.copy(on = on))
    }

    private suspend fun claudeSetting(key: String, on: Boolean): Result<ClaudeState?> = act(Str.ag_claude_agents_err) {
        val c = ClaudeState.parse(api.post("/v1/claude", JSONObject().put(key, on)).obj("claude"))
        if (c != null) state.claudeChanged(c)
        c
    }

    suspend fun setClaudeAgents(on: Boolean): Result<ClaudeState?> = claudeSetting("agents", on)

    suspend fun setLoginContinue(on: Boolean): Result<ClaudeState?> = claudeSetting("loginContinue", on)

    suspend fun setCodexEnabled(on: Boolean): Result<CodexState?> = act(if (on) Str.cx_err_turn_on else Str.cx_err_turn_off) {
        val c = CodexWire.state(api.post("/v1/codex", JSONObject().put("enabled", on)).obj("codex"))
        state.codexChanged(c)
        c
    }

    suspend fun setCodexModel(sessionId: String, model: String?, effort: String?): Result<ModelSwitch> = act(Str.err_model) {
        val answer = api.post(sessionPath(sessionId, "/model"), body("model" to model).putSet("effort", effort))
        ModelSwitch(modelNow(sessionId, answer, model), nextTurn = answer.applies() == "next_turn")
    }

    suspend fun switchPreview(sessionId: String, to: String, context: String): Result<SwitchPreview> = act(Str.cx_err_preview) {
        CodexWire.preview(api.post(sessionPath(sessionId, "/switch/preview"), JSONObject().put("to", to).put("context", context)))
    }

    suspend fun switchAgent(sessionId: String, to: String, text: String, model: String?, effort: String?, mode: String?): Result<String> =
        guard(Str.cx_err_switch, { e ->
            val c = Net.classify(e)
            val f = failures.failure(e, Str.cx_err_switch)
            val code = c.code
            if (c.problem == Problem.Server && code != null) {
                SwitchRefused(f.message.orEmpty(), code, c.error?.textOrNull("to"), c.error?.int("maxBytes"))
            } else f
        }) {
            val b = JSONObject().put("to", to).put("text", text).putSet("model", model).putSet("effort", effort).putSet("permissionMode", mode)
            (state.sessionFrom(api.post(sessionPath(sessionId, "/switch"), b)) ?: missing()).id
        }

    suspend fun checkAccount(): Result<Unit> = act(Str.err_check_account) {
        state.accountFrom(api.post("/v1/account/check"))
    }

    suspend fun signIn(onMac: Boolean, console: Boolean = false, again: Boolean = false): Result<Unit> {
        val failed: Throwable
        try {
            val b = JSONObject()
                .put("where", if (onMac) "mac" else "phone")
                .put("method", if (console) "console" else "subscription")
                .putOn("again", again)
            state.accountFrom(api.post("/v1/account/login", b))
            return Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failed = e
        }
        val c = Net.classify(failed)
        if (c.problem == Problem.Server && c.code == "not_needed") {
            checkAccount()
            return Result.success(Unit)
        }
        return Result.failure(failures.failure(failed, Str.err_sign_in))
    }

    suspend fun sendSignInCode(code: String): Result<Unit> = act(Str.err_sign_in_code) {
        api.post("/v1/account/login/code", JSONObject().put("code", code.trim()))
        Unit
    }

    suspend fun cancelSignIn(): Result<Unit> = act(Str.err_generic) {
        api.delete("/v1/account/login")
        state.loginCancelled()
    }

    suspend fun agentSettings(): Result<AgentSettingsReply> =
        act(Str.as_err, { if (is404(it)) AgentSettingsTooOld(words(Str.as_too_old)) else null }) {
            AgentSettingsReply.wire(api.get("/v1/agents/settings"))
        }

    suspend fun changeAgentSetting(agent: String, key: String, value: Any, expected: String?): Result<SettingChange> = guard(Str.as_edit_err, ::settingFailure) {
        val b = JSONObject().put("agent", agent).put("key", key).put("value", jsonOf(value)).put("expected", expected ?: jsonNull)
        SettingChange.wire(api.put("/v1/agents/settings", b))
    }

    suspend fun undoAgentSetting(agent: String, expected: String): Result<Unit> = guard(Str.as_edit_err, ::settingFailure) {
        api.post("/v1/agents/settings/undo", JSONObject().put("agent", agent).put("expected", expected))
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
        api.delete("/v1/devices/me")
        Unit
    }

    // ═══ Providers and models ═════════════════════════════════════════════════════════════════════

    private fun providerOf(answer: JSONObject): Provider {
        val o = answer.need("provider")
        return try { Wire.provider(o) } catch (e: org.json.JSONException) { missing() }
    }

    suspend fun checkProvider(id: String): Result<Provider> = act(Str.err_generic) {
        providerOf(api.post("/v1/providers/$id/check")).also { state.providerChanged(it) }
    }

    suspend fun saveProvider(id: String?, input: ProviderInput): Result<ProviderSaved> = guard(Str.err_provider_save, { providerFailure(it, Str.err_provider_save) }) {
        val answer = if (id == null) api.post("/v1/providers", input.toJson()) else api.put("/v1/providers/$id", input.toJson())
        val p = providerOf(answer)
        state.providerChanged(p)
        ProviderSaved(p, ProviderWire.check(answer.obj("check")), answer.bool("keyDropped"))
    }

    suspend fun checkNewProvider(kind: String, baseUrl: String?, apiKey: String?, id: String?): Result<ProviderCheck> =
        guard(Str.err_provider_check, { providerFailure(it, Str.err_provider_check) }) {
            val b = JSONObject().put("kind", kind)
                .putSet("baseUrl", baseUrl?.trim()?.takeIf { it.isNotEmpty() })
                .putSet("apiKey", apiKey?.trim()?.takeIf { it.isNotEmpty() })
                .putSet("id", id)
            ProviderWire.check(api.post("/v1/providers/check", b).obj("check")) ?: missing()
        }

    suspend fun deleteProvider(id: String): Result<Unit> = act(Str.err_provider_delete) {
        api.delete("/v1/providers/$id")
        state.providerRemoved(id)
    }

    suspend fun models(fresh: Boolean = false): Result<List<ModelList>> {
        val kept = modelsKept
        if (!fresh && kept != null && kept.epoch == state.modelsEpoch) {
            val ttl = if (kept.value.any { it.error != null }) MINUTE else 10 * MINUTE
            if (clock() - kept.at < ttl) return Result.success(kept.value)
        }
        val r = try {
            Result.success(ModelCatalog.wire(api.get("/v1/models")))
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
        return act(Str.cx_err_models) { CodexWire.models(api.get("/v1/codex/models")) }
            .onSuccess { codexModelsKept = Kept(it, clock(), state.codexEpoch) }
    }

    suspend fun commands(cwd: String?): Result<List<SlashCommand>> {
        val key = cwd ?: ""
        val kept = commandsKept[key]
        if (kept != null && clock() - kept.at < 5 * MINUTE) return Result.success(kept.value)
        val path = if (cwd != null) "/v1/commands?project=${Api.q(cwd)}" else "/v1/commands"
        return act(Str.err_commands) { Wire.commands(api.get(path)) }
            .onSuccess { commandsKept[key] = Kept(it, clock(), 0) }
    }

    // ═══ Files, statistics, send later ════════════════════════════════════════════════════════════

    suspend fun files(path: String): Result<FolderPage> = guard(Str.err_files, { failures.fileFailure(it, Str.err_files) }) {
        parseFolderPage(api.get("/v1/files?path=${Api.q(path)}"), path)
    }

    suspend fun folders(path: String?, hidden: Boolean = false): Result<Folders> = guard(Str.err_files, { failures.fileFailure(it, Str.err_files) }) {
        val parts = listOfNotNull(path?.let { "path=${Api.q(it)}" }, if (hidden) "hidden=1" else null)
        FolderPick.wire(api.get("/v1/folders" + if (parts.isEmpty()) "" else parts.joinToString("&", prefix = "?")))
    }

    suspend fun file(path: String): Result<OpenedFile> = guard(Str.err_file, { failures.fileFailure(it, Str.err_file) }) {
        api.bytes("/v1/file?path=${Api.q(path)}", max = 32L * 1024 * 1024)
    }

    suspend fun download(
        source: String,
        target: java.io.File,
        resume: ResumePoint?,
        onStart: (etag: String?) -> Unit,
        onProgress: (done: Long, total: Long) -> Unit,
    ): Result<FetchResult> = guard(Str.err_download, { failures.fileFailure(it, Str.err_download) }) {
        val from = if (source.startsWith("http")) source else "/v1/file?path=${Api.q(source)}&download=1"
        api.download(from, target, resume, onStart, onProgress)
    }

    suspend fun preview(path: String? = null, port: Int? = null): Result<String> = act(Str.err_preview) {
        page(api.post("/v1/preview", JSONObject().putSet("path", path).putSet("port", port)).needText("url"))
    }

    suspend fun sendClientLog(file: Upload): Result<ClientLogSaved> =
        act(Str.debuglog_send_failed, { if (is404(it)) ClientLogTooOld() else null }) {
            val saved = ClientLogSaved.wire(api.upload("/v1/client-logs", file).need("log")) ?: missing()
            DebugLog.i("log") { "logs sent, ${DebugLog.size(file.length)}" }
            saved
        }

    suspend fun searchHistory(query: String): Result<TextHits?> {
        return try {
            Result.success(HistorySearch.wire(api.get("/v1/history/search?q=${Api.q(query.trim())}")))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (is404(Net.classify(e))) Result.success(null) else Result.failure(e)
        }
    }

    suspend fun activityReport(period: Period): Fetched = try {
        Fetched.Report(String(api.bytes("/v2/activity?period=${period.name.lowercase()}").bytes, Charsets.UTF_8))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        if (is404(Net.classify(e))) Fetched.TooOld else Fetched.Failed(failures.failure(e, Str.err_generic).message.orEmpty())
    }

    suspend fun createProject(name: String): Result<String> = act(Str.err_generic) {
        api.post("/v1/projects", JSONObject().put("name", name).put("git", true)).need("project").needText("path")
    }

    suspend fun loadDeferred(sessionId: String): Result<Unit> = guard(Str.err_generic, { deferredFailure(it, tooOld = true) }) {
        state.deferredChanged(sessionId, deferredList(api.bytes("/v2/deferred?session=${Api.q(sessionId)}").bytes))
    }

    suspend fun loadScheduled(): Result<Unit> = guard(Str.err_generic, { deferredFailure(it, tooOld = true) }) {
        state.scheduledChanged(deferredList(api.bytes("/v2/deferred").bytes))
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
                .put("newSession", body("folder" to folder, "agent" to agent, "permissionMode" to permissionMode, "title" to null))
                .put("text", text)
                .put("when", at)
            if (attachments.isNotEmpty()) b.put("attachments", JSONArray(attachments))
            b.putOn("confirmRun", confirmRun)
            api.post("/v2/deferred", b)
            Unit
        }
    }

    suspend fun addDeferred(sessionId: String, text: String, whenJson: String, attachments: List<String> = emptyList()): Result<Unit> {
        val at = whenOf(whenJson) ?: return Result.failure(HubException(words(Str.err_generic)))
        return guard(Str.err_generic, { deferredFailure(it, tooOld = true) }) {
            val b = JSONObject().put("sessionId", sessionId).put("text", text).put("when", at)
            if (attachments.isNotEmpty()) b.put("attachments", JSONArray(attachments))
            api.post("/v2/deferred", b)
            Unit
        }
    }

    suspend fun editDeferred(id: String, text: String? = null, whenJson: String? = null, attachments: List<String>? = null): Result<Unit> {
        val at = whenJson?.let { whenOf(it) ?: return Result.failure(HubException(words(Str.err_generic))) }
        return guard(Str.err_generic, { deferredFailure(it, tooOld = false) }) {
            val b = JSONObject().putSet("text", text).putSet("when", at).putSet("attachments", attachments?.let { JSONArray(it) })
            api.put("/v2/deferred/${Api.q(id)}", b)
            Unit
        }
    }

    suspend fun cancelDeferred(id: String): Result<Unit> = guard(Str.err_generic, { deferredFailure(it, tooOld = false) }) {
        api.delete("/v2/deferred/${Api.q(id)}")
        Unit
    }

    suspend fun retryDeferred(id: String): Result<Unit> = guard(Str.err_generic, { deferredFailure(it, tooOld = false) }) {
        api.post("/v2/deferred/${Api.q(id)}/retry")
        Unit
    }

    suspend fun sendDeferredNow(id: String): Result<Unit> = guard(Str.err_generic, { deferredFailure(it, tooOld = false) }) {
        api.post("/v2/deferred/${Api.q(id)}/send-now")
        Unit
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
