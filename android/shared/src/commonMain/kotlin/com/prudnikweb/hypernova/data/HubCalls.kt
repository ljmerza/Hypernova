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
    private val api: Caller,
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

    private var modelsKept: Kept<List<LlmList>>? = null
    private var codexModelsKept: Kept<List<CodexLlm>>? = null
    private val commandsKept = HashMap<String, Kept<List<Shortcut>>>()

    private fun words(key: Str): String = state.words.getString(key)

    /** A required part missing from an answer. */
    private class Missing : Exception("a required part of the answer is missing")

    /** A required part missing from an answer: the server answered, without a message. */
    private fun missing(): Nothing = throw Missing()

    /** The failure for a missing part: the fallback's words, as for a server answer without a message. */
    private fun missingFailure(e: Missing, fallback: Str): StationException =
        failures.failure(CallerException(Issue.HostFault, 200, cause = e), fallback)

    private fun JSONObject.need(key: String): JSONObject = child(key) ?: missing()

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
    private suspend inline fun <T> act(fallback: Str, crossinline special: (CallerException) -> Throwable? = { null }, block: () -> T): Result<T> =
        guard(fallback, { e -> special(Http.problemOf(e)) ?: failures.failure(e, fallback) }, block)

    private fun is404(c: CallerException) = c.httpCode == 404

    /** A 404 from a server without the route: any 404 whose code isn't `chat_missing`. */
    private fun olderRoute(c: CallerException) = c.httpCode == 404 && c.causeWord != "chat_missing"

    /** The setting rule (agents' settings and extensions). */
    private fun settingFailure(e: Throwable): Throwable {
        val c = Http.problemOf(e)
        if (c.httpCode == 404 && (c.causeWord == null || c.causeWord == "nothing_there")) return AgentSettingsTooOld(words(Str.as_edit_too_old))
        if (c.issue != Issue.HostFault) return failures.failure(e, Str.as_edit_err)
        return AgentSettingRefused(c.causeWord, c.sentence?.takeIf { it.isNotBlank() } ?: words(Str.as_edit_err))
    }

    /** The provider rule. */
    private fun providerFailure(e: Throwable, fallback: Str): Throwable {
        DebugLog.w("error", e) { "a provider request didn't go through" }
        val c = Http.problemOf(e)
        if (c.issue != Issue.HostFault) return failures.failure(e, fallback)
        return BackendRejected(c.causeWord, c.sentence?.takeIf { it.isNotBlank() } ?: words(fallback))
    }

    /** Send later: a classified 404 is a server without the routes when [tooOld] applies. */
    private fun deferredFailure(e: Throwable, tooOld: Boolean): Throwable {
        if (tooOld && is404(Http.problemOf(e))) return DeferredTooOld(state.words.getString(Str.deferred_too_old, computerName()))
        return failures.failure(e, Str.fault_general)
    }

    /** A page the server hands out, opened on the route in use now. */
    private fun page(url: String): String = LaneRules.moveTo(url, api.address(""))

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
        if (now != null && state.wire(sid)?.llm != now) state.patch(sid) { it.copy(llm = now) }
        return now
    }

    // ═══ Sessions ═════════════════════════════════════════════════════════════════════════════════

    suspend fun upload(file: Transfer): Result<Enclosure> = act(Str.fault_transfer) {
        val answer = api.transfer("/api/uploads?handle=${Caller.escape(file.name)}", file)
        Decode.enclosure(answer.need("upload")) ?: missing()
    }

    fun interrupt(sessionId: String) {
        scope.launch {
            try {
                api.send(sessionPath(sessionId, "/halt"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(failures.failure(e, Str.fault_cut).message.orEmpty())
            }
        }
    }

    suspend fun resume(sessionId: String): Result<String> = act(Str.fault_proceed) {
        val applied = state.sessionFrom(api.send(sessionPath(sessionId, "/proceed")))
        if (state.wire(sessionId)?.pausedAway == true) state.patch(sessionId) { it.copy(pausedAway = false) }
        applied?.ref ?: sessionId
    }

    /** Resume with nothing sent (Change 3): the server starts the ended session again; the answer's session is the truth. */
    suspend fun reopen(sessionId: String): Result<String> = act(Str.err_reopen) {
        state.sessionFrom(api.postSlow(sessionPath(sessionId, "/pick-up"), JSONObject()))?.ref ?: sessionId
    }

    suspend fun askAside(sessionId: String, question: String): Result<Aside> {
        val r = act(Str.aside_err_ask) { AsideWire.of(api.send(sessionPath(sessionId, "/aside"), JSONObject().put("inquiry", question.trim()))) }
        return r.fold({ it?.let { a -> Result.success(a) } ?: Result.failure(StationException(words(Str.aside_err_ask))) }, { Result.failure(it) })
    }

    suspend fun aside(sessionId: String): Result<Aside?> = act(Str.aside_err_read) {
        AsideWire.of(api.get(sessionPath(sessionId, "/aside")))
    }

    suspend fun permissionRules(sessionId: String): Result<PermissionRules> = act(Str.rules_err) {
        PermissionRulesWire.of(api.get(sessionPath(sessionId, "/rules-in-force")))
    }

    suspend fun setMode(sessionId: String, mode: String): Result<Boolean> = act(Str.fault_general) {
        val answer = api.send(sessionPath(sessionId, "/ask-mode"), JSONObject().put("askMode", mode))
        state.sessionFrom(answer)
        answer.applies() == NEXT_TURN
    }

    suspend fun setEffort(sessionId: String, effort: String, confirmSwitch: Boolean = false): Result<Boolean> =
        act(Str.err_effort, { SwitchAsked.of(it) }) {
            val answer = api.send(sessionPath(sessionId, "/depth"), JSONObject().put("depth", effort).putOn("okToSwitch", confirmSwitch))
            state.sessionFrom(answer)
            answer.applies() == NEXT_TURN
        }

    suspend fun setModel(sessionId: String, model: String?, confirmPaid: Boolean = false, confirmSwitch: Boolean = false): Result<LlmChange> {
        val failed: Throwable
        try {
            val answer = api.send(
                sessionPath(sessionId, "/llm"),
                body("llm" to model).putOn("okToPay", confirmPaid).putOn("okToSwitch", confirmSwitch),
            )
            val now = modelNow(sessionId, answer, model)
            val applies = answer.applies()
            return Result.success(LlmChange(now, fromNextRound = applies == NEXT_TURN || applies == ON_RESUME))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failed = e
        }
        val c = Http.problemOf(failed)
        return when {
            c.httpCode == 409 && c.causeWord == "paid_needs_ok" ->
                Result.failure(PaidLlm(c.sentence?.takeIf { it.isNotBlank() } ?: words(Str.llm_billed_q)))
            c.httpCode == 409 && c.causeWord == "confirm_switch" -> Result.failure(SwitchAsked.of(c) ?: failures.failure(failed, Str.fault_llm))
            c.httpCode == 404 && c.causeWord == "nothing_there" && state.wire(sessionId)?.tty != null ->
                send(sessionId, "/model ${model ?: "default"}").map { LlmChange(model, fromNextRound = false) }
            else -> Result.failure(failures.failure(failed, Str.fault_llm))
        }
    }

    suspend fun answerMenu(sessionId: String, menuId: String, choice: Int?, alt: Boolean = false): Result<Unit> {
        menuAnswered(sessionId)
        return act(Str.fault_general) {
            val b = JSONObject().put("dialogRef", menuId)
            if (choice == null) b.put("backOut", true) else b.put("selection", choice).put("alternate", alt)
            api.send(sessionPath(sessionId, "/dialog"), b)
            Unit
        }
    }

    suspend fun answerMenuFrom(sessionId: String, menuId: String, choice: Int, shownAt: Long?): NotifySent {
        menuAnswered(sessionId)
        return try {
            api.send(
                sessionPath(sessionId, "/dialog"),
                JSONObject().put("dialogRef", menuId).put("selection", choice).put("alternate", false).putSet("appearTime", shownAt),
            )
            NotifySent.Ok
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val c = Http.problemOf(e)
            if (c.httpCode == 409 && c.causeWord == "dialog_closed") {
                NotifySent.Moved
            } else {
                failures.failure(e, Str.fault_general)
                NotifySent.Failed
            }
        }
    }

    suspend fun menuStep(sessionId: String, menuId: String, move: Int? = null, step: Int? = null): Result<Unit> = act(Str.fault_general) {
        val b = JSONObject().put("dialogRef", menuId)
        if (step != null) b.put("page", step) else b.put("shift", if ((move ?: 1) < 0) -1 else 1)
        api.send(sessionPath(sessionId, "/dialog"), b)
        Unit
    }

    suspend fun renameSession(sessionId: String, name: String): Result<Unit> = act(Str.err_rename) {
        state.sessionFrom(api.send(sessionPath(sessionId, "/retitle"), JSONObject().put("handle", name.trim())))
        Unit
    }

    suspend fun stopSession(sessionId: String): Result<Unit> = act(Str.err_stop_session) {
        state.sessionFrom(api.send(sessionPath(sessionId, "/end")))
        Unit
    }

    suspend fun respawnSession(sessionId: String): Result<Unit> = act(Str.err_restart_session) {
        state.sessionFrom(api.send(sessionPath(sessionId, "/relaunch")))
        Unit
    }

    suspend fun restartSession(sessionId: String): Result<Unit> =
        act(Str.err_restart_session, { if (olderRoute(it)) StationException(words(Str.err_restart_older)) else null }) {
            state.sessionFrom(api.postSlow(sessionPath(sessionId, "/reboot"), JSONObject()))
            Unit
        }

    suspend fun respawnOutdated(sessionIds: List<String>): Result<List<JobRestart>> = act(Str.err_restart_jobs) {
        OutdatedJobs.results(api.postSlow("/api/background-jobs/relaunch", JSONObject().put("refs", JSONArray(sessionIds))))
    }

    suspend fun deleteSession(sessionId: String): Result<Unit> =
        act(Str.err_delete_session, { if (it.causeWord == "not_job_mode") StationException(words(Str.err_delete_older)) else null }) {
            if (state.sessionFrom(api.erase(sessionPath(sessionId))) == null) state.forget(sessionId)
            Unit
        }

    /** A refusal that reads as Claude Code's trust question fails with that question (Change 11). */
    suspend fun start(req: ChatOrder): Result<String> = act(Str.fault_begin, { FolderTrustAsked.of(it) }) {
        val b = JSONObject().put("prompt", req.firstWords.trim()).put("askMode", req.askMode)
        val newProject = req.createWorkspace
        if (newProject != null) b.put("createWorkspace", JSONObject().put("handle", newProject.trim()).put("isRepo", true))
        else b.putSet("workspacePath", req.workspacePath)
        if (req.engine == EngineKind.CODEX) {
            b.put("engine", EngineKind.CODEX).putSet("depth", req.depth)
        } else {
            b.putSet("backendRef", req.backendRef).putSet("depth", req.depth)
        }
        b.putSet("llm", req.llm)
        if (req.documents.isNotEmpty()) b.put("uploads", JSONArray(req.documents.map { it.location }))
        val trust = req.trustWorkspace
        if (trust != null) b.put("trustWorkspace", trust).put("confirmRun", true)
        req.isolated?.putInto(b) // Change 12: once, after everything else
        (state.sessionFrom(api.send("/api/chats", b)) ?: missing()).ref
    }

    suspend fun terminal(sessionId: String): Result<TtyPass> = act(Str.fault_tty) {
        val answer = api.send(sessionPath(sessionId, "/tty"))
        TtyPass.forLane(answer.needText("link"), api.lane())
    }

    suspend fun openOnMac(sessionId: String): Result<Pair<String, Boolean>> = act(Str.fault_view_on_computer) {
        val answer = api.send(sessionPath(sessionId, "/show-window"))
        (answer.textOrNull("program") ?: "Terminal") to answer.flag("beforehand")
    }

    suspend fun switchProvider(sessionId: String, providerId: String): Result<String> = act(Str.fault_move_backend) {
        state.sessionFrom(api.send(sessionPath(sessionId, "/backend"), JSONObject().put("backendRef", providerId)))?.ref ?: sessionId
    }

    suspend fun autoContinue(sessionId: String, on: Boolean): Result<Unit> = act(Str.pickup_broke) {
        state.sessionFrom(api.send(sessionPath(sessionId, "/carry-on"), JSONObject().put("engaged", on)))
        Unit
    }

    suspend fun continueAfterLimit(sessionId: String): Result<String> = act(Str.fault_proceed) {
        state.sessionFrom(api.send(sessionPath(sessionId, "/proceed"), JSONObject().put("cause", "cap_hit")))?.ref ?: sessionId
    }

    suspend fun blocked(sessionId: String): Result<List<BlockedCall>> = act(Str.blocked_err_load) {
        BlockedWire.list(api.get(sessionPath(sessionId, "/stopped-calls")))
    }

    suspend fun retryBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = act(Str.blocked_err_retry) {
        val answer = api.send(sessionPath(sessionId, "/stopped-calls/$id/again"))
        state.sessionFrom(answer)
        BlockedWire.list(answer)
    }

    suspend fun dismissBlocked(sessionId: String, id: String): Result<List<BlockedCall>> = act(Str.blocked_err_dismiss) {
        BlockedWire.list(api.erase(sessionPath(sessionId, "/stopped-calls/$id")))
    }

    suspend fun sessionMcp(id: String): Result<SessionMcpReply> =
        act(Str.sm_err, { if (olderRoute(it)) SessionMcpTooOld(words(Str.sm_too_old)) else null }) {
            SessionMcpReply.wire(api.get(sessionPath(id, "/tool-servers")))
        }

    // ═══ Approvals ════════════════════════════════════════════════════════════════════════════════

    /** An answer to a permit (wire type `ApprovalAnswer`): its `verdict`. */
    private fun verdict(word: String): JSONObject = JSONObject().put("verdict", word)

    private fun approvalBody(answer: Ruling): Pair<JSONObject, Settlement> = when (answer) {
        Ruling.Grant -> verdict(ALLOW) to Settlement.Granted
        Ruling.Remember -> verdict(ALWAYS) to Settlement.Remembered
        is Ruling.AlwaysAs -> verdict(ALWAYS).put("reach", answer.scope.wire).put("policies", JSONArray(answer.rules)) to Settlement.Remembered
        Ruling.ForChat -> verdict(SESSION) to Settlement.GrantedForChat
        Ruling.Refuse -> verdict(DENY) to Settlement.Refused
        Ruling.GoAhead -> verdict(ALLOW) to Settlement.WentAhead
        Ruling.KeepDrafting -> verdict(DENY).put("sentence", words(Str.plan_retain_message)) to Settlement.KeptDrafting
        is Ruling.Replies -> verdict(ALLOW).put("responses", JSONObject().also { o -> answer.picks.forEach { (q, l) -> o.put(q, l) } }) to Settlement.Replied
    }

    fun answerSent(id: String, answer: Ruling): Deferred<NotifySent> {
        val (b, shown) = approvalBody(answer)
        state.markAnswered(listOf(id), shown)
        return scope.async {
            try {
                api.send("/api/permits/$id", b)
                state.dropApprovals(listOf(id))
                NotifySent.Ok
            } catch (e: CancellationException) {
                state.unmarkAnswered(listOf(id))
                throw e
            } catch (e: Throwable) {
                if (Http.problemOf(e).httpCode == 409) {
                    state.answeredElsewhere(id)
                    toast(words(Str.fault_already_replied))
                    NotifySent.Moved
                } else {
                    state.unmarkAnswered(listOf(id))
                    toast(failures.failure(e, Str.fault_verdict).message.orEmpty())
                    NotifySent.Failed
                }
            }
        }
    }

    fun answerAsync(id: String, answer: Ruling): Deferred<Boolean> {
        val sent = answerSent(id, answer)
        return scope.async { sent.await() != NotifySent.Failed }
    }

    suspend fun answerApproval(id: String, answer: Ruling): Boolean = answerAsync(id, answer).await()

    fun answer(sessionId: String, item: Post.Permit, answer: Ruling) {
        val id = item.permitId ?: return
        answerAsync(id, answer)
    }

    suspend fun allowSeveral(sessionId: String, ids: List<String>): Result<Int> {
        state.markAnswered(ids, Settlement.Granted)
        return try {
            val answer = api.send(sessionPath(sessionId, "/grant-all"), JSONObject().put("refs", JSONArray(ids)))
            state.dropApprovals(ids)
            Result.success((answer.opt("granted") as? JSONArray)?.length() ?: ids.size)
        } catch (e: CancellationException) {
            state.unmarkAnswered(ids)
            throw e
        } catch (e: Throwable) {
            state.unmarkAnswered(ids)
            Result.failure(failures.failure(e, Str.fault_verdict))
        }
    }

    // ═══ The computer and its agents ══════════════════════════════════════════════════════════════

    suspend fun setBrowseOutsideProjects(on: Boolean): Result<Unit> = act(Str.fault_explore_setting) {
        val answer = api.send("/api/computer/browsing", JSONObject().put("openBeyondWorkspaces", on))
        state.browseChanged(answer.child("browsing")?.flag("openBeyondWorkspaces") ?: on)
    }

    suspend fun setAutoUpdate(on: Boolean): Result<Unit> = act(Str.err_auto_update) {
        val answer = api.send("/api/computer/upgrade", JSONObject().put("selfUpgrade", on))
        state.updateChanged(ServerUpdate.parse(answer.child("upgrade")) ?: state.serverUpdate?.copy(auto = on))
    }

    suspend fun setServerDebug(on: Boolean): Result<Unit> = act(Str.err_server_debug) {
        val answer = api.send("/api/computer/tracing", JSONObject().put("engaged", on))
        state.debugChanged(ServerDebug.parse(answer.child("tracing")) ?: state.serverDebug?.copy(on = on))
    }

    private suspend fun claudeSetting(key: String, on: Boolean): Result<ClaudeFacts?> = act(Str.ag_claude_agents_err) {
        val c = ClaudeFacts.read(api.send("/api/claude-engine", JSONObject().put(key, on)).child("claude"))
        if (c != null) state.claudeChanged(c)
        c
    }

    suspend fun setClaudeAgents(on: Boolean): Result<ClaudeFacts?> = claudeSetting("asJobs", on)

    suspend fun setLoginContinue(on: Boolean): Result<ClaudeFacts?> = claudeSetting("loginContinue", on)

    suspend fun setCodexEnabled(on: Boolean): Result<CodexFacts?> = act(if (on) Str.engine_fault_enable else Str.engine_fault_disable) {
        val c = CodexDecode.facts(api.send("/api/codex-engine", JSONObject().put("isOn", on)).child("codex"))
        state.codexChanged(c)
        c
    }

    suspend fun setCodexModel(sessionId: String, model: String?, effort: String?): Result<LlmChange> = act(Str.fault_llm) {
        val answer = api.send(sessionPath(sessionId, "/llm"), body("llm" to model).putSet("depth", effort))
        LlmChange(modelNow(sessionId, answer, model), fromNextRound = answer.applies() == NEXT_TURN)
    }

    suspend fun switchPreview(sessionId: String, to: String, context: String): Result<MoveDryRun> = act(Str.engine_fault_peek) {
        CodexDecode.dryRun(api.send(sessionPath(sessionId, "/move-engine/dry-run"), JSONObject().put("toward", to).put("carryOver", carryOverWord(context))))
    }

    suspend fun switchAgent(sessionId: String, to: String, text: String, model: String?, effort: String?, mode: String?): Result<String> =
        guard(Str.engine_fault_move, { e ->
            val c = Http.problemOf(e)
            val f = failures.failure(e, Str.engine_fault_move)
            val code = c.causeWord
            if (c.issue == Issue.HostFault && code != null) {
                MoveRefused(f.message.orEmpty(), code, c.trouble?.textOrNull("nowIn"), c.trouble?.wholeNumber("byteCap"))
            } else f
        }) {
            val b = JSONObject().put("toward", to).put("content", text).putSet("llm", model).putSet("depth", effort).putSet("askMode", mode)
            (state.sessionFrom(api.send(sessionPath(sessionId, "/move-engine"), b)) ?: missing()).ref
        }

    suspend fun checkAccount(): Result<Unit> = act(Str.fault_verify_identity) {
        state.accountFrom(api.send("/api/identity/verify"))
    }

    suspend fun signIn(onMac: Boolean, console: Boolean = false, again: Boolean = false): Result<Unit> {
        val failed: Throwable
        try {
            val b = JSONObject()
                .put("place", if (onMac) "computer" else "handset")
                .put("signinWay", if (console) "console" else "plan_signin")
                .putOn("anew", again)
            state.accountFrom(api.send("/api/identity/signin", b))
            return Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failed = e
        }
        val c = Http.problemOf(failed)
        if (c.issue == Issue.HostFault && c.causeWord == "needless") {
            checkAccount()
            return Result.success(Unit)
        }
        return Result.failure(failures.failure(failed, Str.fault_log_in))
    }

    suspend fun sendSignInCode(code: String): Result<Unit> = act(Str.fault_log_in_passcode) {
        api.send("/api/identity/signin/passcode", JSONObject().put("passcode", code.trim()))
        Unit
    }

    suspend fun cancelSignIn(): Result<Unit> = act(Str.fault_general) {
        api.erase("/api/identity/signin")
        state.loginCancelled()
    }

    suspend fun agentSettings(): Result<AgentSettingsReply> =
        act(Str.as_err, { if (is404(it)) AgentSettingsTooOld(words(Str.as_too_old)) else null }) {
            AgentSettingsReply.wire(api.get("/api/engines/preferences"))
        }

    suspend fun changeAgentSetting(agent: String, key: String, value: Any, expected: String?): Result<SettingChange> = guard(Str.as_edit_err, ::settingFailure) {
        val b = JSONObject().put("engine", agent).put("field", key).put("setTo", jsonOf(value)).put("expected", expected ?: jsonNull)
        SettingChange.wire(api.replace("/api/engines/preferences", b))
    }

    suspend fun undoAgentSetting(agent: String, expected: String): Result<Unit> = guard(Str.as_edit_err, ::settingFailure) {
        api.send("/api/engines/preferences/revert", JSONObject().put("engine", agent).put("expected", expected))
        Unit
    }

    suspend fun agentExt(method: String, path: String, body: JSONObject? = null, slow: Boolean = false): Result<JSONObject> = guard(Str.as_edit_err, ::settingFailure) {
        when {
            method.equals("GET", ignoreCase = true) -> api.getSlow(path)
            method.equals("PUT", ignoreCase = true) -> api.replace(path, body ?: JSONObject())
            slow -> api.postSlow(path, body ?: JSONObject())
            else -> api.send(path, body ?: JSONObject())
        }
    }

    suspend fun checklist(): Result<String> = act(Str.fault_qa) {
        page(api.get("/v1/qa").needText("url"))
    }

    suspend fun forget(): Result<Unit> = guard(Str.fault_general, { Http.problemOf(it) }) {
        api.erase("/api/phones/self")
        Unit
    }

    // ═══ Providers and models ═════════════════════════════════════════════════════════════════════

    private fun providerOf(answer: JSONObject): BackendInfo {
        val o = answer.need("backend")
        return try { Decode.backend(o) } catch (e: org.json.JSONException) { missing() }
    }

    suspend fun checkProvider(id: String): Result<BackendInfo> = act(Str.fault_general) {
        providerOf(api.send("/api/backends/$id/try")).also { state.providerChanged(it) }
    }

    suspend fun saveProvider(id: String?, input: BackendForm): Result<BackendStored> = guard(Str.fault_backend_store, { providerFailure(it, Str.fault_backend_store) }) {
        val answer = if (id == null) api.send("/api/backends", input.asJson()) else api.replace("/api/backends/$id", input.asJson())
        val p = providerOf(answer)
        state.providerChanged(p)
        BackendStored(p, BackendDecode.trial(answer.child("trial")), answer.flag("keyLost"))
    }

    suspend fun checkNewProvider(kind: String, baseUrl: String?, apiKey: String?, id: String?): Result<BackendTrial> =
        guard(Str.fault_backend_verify, { providerFailure(it, Str.fault_backend_verify) }) {
            val b = JSONObject().put("category", kind)
                .putSet("endpoint", baseUrl?.trim()?.takeIf { it.isNotEmpty() })
                .putSet("secretKey", apiKey?.trim()?.takeIf { it.isNotEmpty() })
                .putSet("ref", id)
            BackendDecode.trial(api.send("/api/backends/try", b).child("trial")) ?: missing()
        }

    suspend fun deleteProvider(id: String): Result<Unit> = act(Str.fault_backend_erase) {
        api.erase("/api/backends/$id")
        state.providerRemoved(id)
    }

    suspend fun models(fresh: Boolean = false): Result<List<LlmList>> {
        val kept = modelsKept
        if (!fresh && kept != null && kept.epoch == state.modelsEpoch) {
            val ttl = if (kept.value.any { it.trouble != null }) MINUTE else 10 * MINUTE
            if (clock() - kept.at < ttl) return Result.success(kept.value)
        }
        val r = try {
            Result.success(LlmCatalog.decode(api.get("/api/llms")))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // An older server without the route: the sheet offers what it knows; nothing is kept.
            if (is404(Http.problemOf(e))) return Result.success(emptyList())
            Result.failure(failures.failure(e, Str.fault_llms))
        }
        r.onSuccess { modelsKept = Kept(it, clock(), state.modelsEpoch) }
        return r
    }

    suspend fun codexModels(fresh: Boolean = false): Result<List<CodexLlm>> {
        val kept = codexModelsKept
        if (!fresh && kept != null && kept.epoch == state.codexEpoch && clock() - kept.at < 10 * MINUTE) return Result.success(kept.value)
        return act(Str.engine_fault_llms) { CodexDecode.llms(api.get("/api/codex-engine/llms")) }
            .onSuccess { codexModelsKept = Kept(it, clock(), state.codexEpoch) }
    }

    suspend fun commands(cwd: String?): Result<List<Shortcut>> {
        val key = cwd ?: ""
        val kept = commandsKept[key]
        if (kept != null && clock() - kept.at < 5 * MINUTE) return Result.success(kept.value)
        val path = if (cwd != null) "/api/shortcuts?workspace=${Caller.escape(cwd)}" else "/api/shortcuts"
        return act(Str.fault_shortcuts) { Decode.shortcuts(api.get(path)) }
            .onSuccess { commandsKept[key] = Kept(it, clock(), 0) }
    }

    // ═══ Files, statistics, send later ════════════════════════════════════════════════════════════

    suspend fun files(path: String): Result<FolderPage> = guard(Str.fault_documents, { failures.fileFailure(it, Str.fault_documents) }) {
        parseFolderPage(api.get("/api/listing?location=${Caller.escape(path)}"), path)
    }

    suspend fun folders(path: String?, hidden: Boolean = false): Result<Folders> = guard(Str.fault_documents, { failures.fileFailure(it, Str.fault_documents) }) {
        val parts = listOfNotNull(path?.let { "location=${Caller.escape(it)}" }, if (hidden) "dotfiles=1" else null)
        FolderPick.wire(api.get("/api/directories" + if (parts.isEmpty()) "" else parts.joinToString("&", prefix = "?")))
    }

    suspend fun file(path: String): Result<OpenedFile> = guard(Str.fault_document, { failures.fileFailure(it, Str.fault_document) }) {
        api.openFile("/api/document?location=${Caller.escape(path)}", max = 32L * 1024 * 1024)
    }

    suspend fun download(
        source: String,
        target: java.io.File,
        resume: ResumePoint?,
        onStart: (etag: String?) -> Unit,
        onProgress: (done: Long, total: Long) -> Unit,
    ): Result<FetchResult> = guard(Str.fault_fetch, { failures.fileFailure(it, Str.fault_fetch) }) {
        val from = if (source.startsWith("http")) source else "/api/document?location=${Caller.escape(source)}&asFile=1"
        api.fetch(from, target, resume, onStart, onProgress)
    }

    suspend fun preview(path: String? = null, port: Int? = null): Result<String> = act(Str.fault_peek) {
        page(api.send("/api/share-link", JSONObject().putSet("location", path).putSet("listenOn", port)).needText("link"))
    }

    suspend fun sendClientLog(file: Transfer): Result<ClientLogSaved> =
        act(Str.debuglog_send_failed, { if (is404(it)) ClientLogTooOld() else null }) {
            val saved = ClientLogSaved.wire(api.transfer("/api/phone-logs", file).need("journal")) ?: missing()
            DebugLog.i("log") { "logs sent, ${DebugLog.size(file.byteCount)}" }
            saved
        }

    suspend fun searchHistory(query: String): Result<TextHits?> {
        return try {
            Result.success(PastSearch.wire(api.get("/api/past/find?find=${Caller.escape(query.trim())}")))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (is404(Http.problemOf(e))) Result.success(null) else Result.failure(e)
        }
    }

    suspend fun activityReport(period: Period): Fetched = try {
        Fetched.Report(String(api.openFile("/api/stats?span=${ReportParser.wireName(period)}").bytes, Charsets.UTF_8))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        if (is404(Http.problemOf(e))) Fetched.TooOld else Fetched.Failed(failures.failure(e, Str.fault_general).message.orEmpty())
    }

    suspend fun createProject(name: String): Result<String> = act(Str.fault_general) {
        api.send("/api/workspaces", JSONObject().put("handle", name).put("isRepo", true)).need("workspace").needText("location")
    }

    /**
     * The answer is applied only when no live send-later list was heard while asking ([HubState.laterHeard] unchanged):
     * otherwise the live list is newer and already applied, so the answer is dropped and the call still succeeds.
     */
    suspend fun loadDeferred(sessionId: String): Result<Unit> = guard(Str.fault_general, { deferredFailure(it, tooOld = true) }) {
        val heard = state.laterHeard
        val list = deferredList(api.openFile("/api/later?chat=${Caller.escape(sessionId)}").bytes)
        if (state.laterHeard == heard) state.deferredChanged(sessionId, list)
    }

    /** As [loadDeferred], for the whole list. */
    suspend fun loadScheduled(): Result<Unit> = guard(Str.fault_general, { deferredFailure(it, tooOld = true) }) {
        val heard = state.laterHeard
        val list = deferredList(api.openFile("/api/later").bytes)
        if (state.laterHeard == heard) state.scheduledChanged(list)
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
        val at = whenOf(whenJson) ?: return Result.failure(StationException(words(Str.fault_general)))
        return guard(Str.fault_general, { deferredFailure(it, tooOld = true) }) {
            val b = JSONObject()
                .put("startChat", body("directory" to folder, "engine" to agent, "askMode" to permissionMode, "heading" to null))
                .put("content", text)
                .put("schedule", at)
            if (attachments.isNotEmpty()) b.put("uploads", JSONArray(attachments))
            b.putOn("confirmRun", confirmRun)
            api.send("/api/later", b)
            Unit
        }
    }

    suspend fun addDeferred(sessionId: String, text: String, whenJson: String, attachments: List<String> = emptyList()): Result<Unit> {
        val at = whenOf(whenJson) ?: return Result.failure(StationException(words(Str.fault_general)))
        return guard(Str.fault_general, { deferredFailure(it, tooOld = true) }) {
            val b = JSONObject().put("chatRef", sessionId).put("content", text).put("schedule", at)
            if (attachments.isNotEmpty()) b.put("uploads", JSONArray(attachments))
            api.send("/api/later", b)
            Unit
        }
    }

    suspend fun editDeferred(id: String, text: String? = null, whenJson: String? = null, attachments: List<String>? = null): Result<Unit> {
        val at = whenJson?.let { whenOf(it) ?: return Result.failure(StationException(words(Str.fault_general))) }
        return guard(Str.fault_general, { deferredFailure(it, tooOld = false) }) {
            val b = JSONObject().putSet("content", text).putSet("schedule", at).putSet("uploads", attachments?.let { JSONArray(it) })
            api.replace("/api/later/${Caller.escape(id)}", b)
            Unit
        }
    }

    suspend fun cancelDeferred(id: String): Result<Unit> = guard(Str.fault_general, { deferredFailure(it, tooOld = false) }) {
        api.erase("/api/later/${Caller.escape(id)}")
        Unit
    }

    suspend fun retryDeferred(id: String): Result<Unit> = guard(Str.fault_general, { deferredFailure(it, tooOld = false) }) {
        api.send("/api/later/${Caller.escape(id)}/again")
        Unit
    }

    suspend fun sendDeferredNow(id: String): Result<Unit> = guard(Str.fault_general, { deferredFailure(it, tooOld = false) }) {
        api.send("/api/later/${Caller.escape(id)}/deliver-now")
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
