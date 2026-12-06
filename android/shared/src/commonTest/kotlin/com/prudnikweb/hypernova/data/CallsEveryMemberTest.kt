package com.prudnikweb.hypernova.data

import kotlinx.coroutines.test.runTest
import com.prudnikweb.hypernova.data.activity.Fetched
import com.prudnikweb.hypernova.data.activity.Period
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** One member: what it sends, what a success answer looks like, and how its failures read. */
class CallsCase(
    val name: String,
    val method: String,
    val path: String,
    /** The exact JSON body; null when there is no JSON body (GET, DELETE, an upload). */
    val body: String?,
    /** The words for a refusal without a message; null when that isn't checked here. */
    val blank: String?,
    val ok: String = "{}",
    /** The session the success answer carries, applied to the state. */
    val applied: String? = null,
    val unpairs: Boolean = true,
    val run: suspend (CallsRig) -> Any?,
)

/** Every member, against the same checks: method, path, exact body, success, a refusal's words and a 401's unpairing. */
class CallsEveryMemberTest {

    private fun words(s: Str) = s.name

    private val dir = File("build/calls-tmp").apply { mkdirs() }

    private val cases: List<CallsCase> = listOf(
        CallsCase("upload", "POST", "/api/uploads?handle=a+b.txt", null, words(Str.fault_transfer), ok = """{"upload":{"location":"/up/a b.txt"}}""") {
            it.calls.upload(Transfer("a b.txt", "text/plain", 3) { o -> o.write("abc".toByteArray()) })
        },
        CallsCase("sendClientLog", "POST", "/api/phone-logs", null, words(Str.debuglog_send_failed), ok = """{"journal":{"location":"/logs/x"}}""") {
            it.calls.sendClientLog(Transfer("log.txt", "text/plain", 3) { o -> o.write("abc".toByteArray()) })
        },
        CallsCase("resume", "POST", "/api/chats/s1/proceed", "{}", words(Str.fault_proceed), applied = "s1") { it.calls.resume("s1") },
        CallsCase("reopen", "POST", "/api/chats/s1/pick-up", "{}", words(Str.err_reopen), applied = "s1") { it.calls.reopen("s1") },
        CallsCase("models", "GET", "/api/llms", null, words(Str.fault_llms)) { it.calls.models() },
        CallsCase("searchHistory", "GET", "/api/past/find?find=hello+world", null, null, unpairs = false) { it.calls.searchHistory("  hello world ") },
        CallsCase("commands", "GET", "/api/shortcuts?workspace=%2Fp%2Fapp", null, words(Str.fault_shortcuts)) { it.calls.commands("/p/app") },
        CallsCase("askAside", "POST", "/api/chats/s1/aside", """{"inquiry":"why?"}""", words(Str.aside_err_ask), ok = """{"aside":{"ref":"b1","inquiry":"why?"}}""") {
            it.calls.askAside("s1", "  why? ")
        },
        CallsCase("aside", "GET", "/api/chats/s1/aside", null, words(Str.aside_err_read)) { it.calls.aside("s1") },
        CallsCase("permissionRules", "GET", "/api/chats/s1/rules-in-force", null, words(Str.rules_err)) { it.calls.permissionRules("s1") },
        CallsCase("answerMenu", "POST", "/api/chats/s1/dialog", """{"dialogRef":"m1","selection":2,"alternate":true}""", words(Str.fault_general)) {
            it.calls.answerMenu("s1", "m1", 2, alt = true)
        },
        CallsCase("answerMenuFrom", "POST", "/api/chats/s1/dialog", """{"dialogRef":"m1","selection":1,"alternate":false,"appearTime":1234}""", null) {
            it.calls.answerMenuFrom("s1", "m1", 1, 1234L)
        },
        CallsCase("menuStep", "POST", "/api/chats/s1/dialog", """{"dialogRef":"m1","shift":-1}""", words(Str.fault_general)) { it.calls.menuStep("s1", "m1", move = -5) },
        CallsCase("setBrowseOutsideProjects", "POST", "/api/computer/browsing", """{"openBeyondWorkspaces":true}""", words(Str.fault_explore_setting)) {
            it.calls.setBrowseOutsideProjects(true)
        },
        CallsCase("setAutoUpdate", "POST", "/api/computer/upgrade", """{"selfUpgrade":false}""", words(Str.err_auto_update)) { it.calls.setAutoUpdate(false) },
        CallsCase("setServerDebug", "POST", "/api/computer/tracing", """{"engaged":true}""", words(Str.err_server_debug)) { it.calls.setServerDebug(true) },
        CallsCase("setMode", "POST", "/api/chats/s1/ask-mode", """{"askMode":"plan"}""", words(Str.fault_general), applied = "s1") { it.calls.setMode("s1", "plan") },
        CallsCase("setModel", "POST", "/api/chats/s1/llm", """{"llm":"m-new","okToPay":true,"okToSwitch":true}""", words(Str.fault_llm), applied = "s1") {
            it.calls.setModel("s1", "m-new", confirmPaid = true, confirmSwitch = true)
        },
        CallsCase("setEffort", "POST", "/api/chats/s1/depth", """{"depth":"high","okToSwitch":true}""", words(Str.err_effort), applied = "s1") {
            it.calls.setEffort("s1", "high", confirmSwitch = true)
        },
        CallsCase("answerApproval", "POST", "/api/permits/a1", """{"verdict":"grant"}""", null) { it.calls.answerApproval("a1", Ruling.Grant) },
        CallsCase("allowSeveral", "POST", "/api/chats/s1/grant-all", """{"refs":["a1","a2"]}""", words(Str.fault_verdict)) { it.calls.allowSeveral("s1", listOf("a1", "a2")) },
        CallsCase("renameSession", "POST", "/api/chats/s1/retitle", """{"handle":"New name"}""", words(Str.err_rename), applied = "s1") {
            it.calls.renameSession("s1", "  New name ")
        },
        CallsCase("stopSession", "POST", "/api/chats/s1/end", "{}", words(Str.err_stop_session), applied = "s1") { it.calls.stopSession("s1") },
        CallsCase("respawnSession", "POST", "/api/chats/s1/relaunch", "{}", words(Str.err_restart_session), applied = "s1") { it.calls.respawnSession("s1") },
        CallsCase("restartSession", "POST", "/api/chats/s1/reboot", "{}", words(Str.err_restart_session), applied = "s1") { it.calls.restartSession("s1") },
        CallsCase("respawnOutdated", "POST", "/api/background-jobs/relaunch", """{"refs":["s1","s2"]}""", words(Str.err_restart_jobs)) { it.calls.respawnOutdated(listOf("s1", "s2")) },
        CallsCase("deleteSession", "DELETE", "/api/chats/s1", null, words(Str.err_delete_session), applied = "s1") { it.calls.deleteSession("s1") },
        CallsCase(
            "start", "POST", "/api/chats",
            """{"prompt":"go","askMode":"default","workspacePath":"/p/app","backendRef":"p1","llm":"m1"}""",
            words(Str.fault_begin), applied = "s9",
        ) { it.calls.start(ChatOrder("/p/app", null, " go ", "p1", "m1", "default")) },
        CallsCase("terminal", "POST", "/api/chats/s1/tty", "{}", words(Str.fault_tty), ok = """{"link":"ws://127.0.0.1:1/t"}""") { it.calls.terminal("s1") },
        CallsCase("openOnMac", "POST", "/api/chats/s1/show-window", "{}", words(Str.fault_view_on_computer)) { it.calls.openOnMac("s1") },
        CallsCase("setClaudeAgents", "POST", "/api/claude-engine", """{"asJobs":true}""", words(Str.ag_claude_agents_err)) { it.calls.setClaudeAgents(true) },
        CallsCase("setLoginContinue", "POST", "/api/claude-engine", """{"loginContinue":false}""", words(Str.ag_claude_agents_err)) { it.calls.setLoginContinue(false) },
        CallsCase("setCodexEnabled", "POST", "/api/codex-engine", """{"isOn":true}""", words(Str.engine_fault_enable)) { it.calls.setCodexEnabled(true) },
        CallsCase("codexModels", "GET", "/api/codex-engine/llms", null, words(Str.engine_fault_llms)) { it.calls.codexModels() },
        CallsCase("setCodexModel", "POST", "/api/chats/s1/llm", """{"llm":null,"depth":"low"}""", words(Str.fault_llm), applied = "s1") {
            it.calls.setCodexModel("s1", null, "low")
        },
        CallsCase("switchPreview", "POST", "/api/chats/s1/move-engine/dry-run", """{"toward":"codex","carryOver":"latest"}""", words(Str.engine_fault_peek)) {
            it.calls.switchPreview("s1", "codex", "recent")
        },
        CallsCase(
            "switchAgent", "POST", "/api/chats/s1/move-engine", """{"toward":"codex","content":"carry on","llm":"gpt","askMode":"read-only"}""",
            words(Str.engine_fault_move), applied = "s7",
        ) { it.calls.switchAgent("s1", "codex", "carry on", "gpt", null, "read-only") },
        CallsCase("checkAccount", "POST", "/api/identity/verify", "{}", words(Str.fault_verify_identity)) { it.calls.checkAccount() },
        CallsCase("signIn", "POST", "/api/identity/signin", """{"place":"computer","signinWay":"plan_signin"}""", words(Str.fault_log_in)) { it.calls.signIn(true) },
        CallsCase("sendSignInCode", "POST", "/api/identity/signin/passcode", """{"passcode":"123456"}""", words(Str.fault_log_in_passcode)) { it.calls.sendSignInCode(" 123456 ") },
        CallsCase("cancelSignIn", "DELETE", "/api/identity/signin", null, words(Str.fault_general)) { it.calls.cancelSignIn() },
        CallsCase("switchProvider", "POST", "/api/chats/s1/backend", """{"backendRef":"p1"}""", words(Str.fault_move_backend), applied = "s1") {
            it.calls.switchProvider("s1", "p1")
        },
        CallsCase("blocked", "GET", "/api/chats/s1/stopped-calls", null, words(Str.blocked_err_load)) { it.calls.blocked("s1") },
        CallsCase("retryBlocked", "POST", "/api/chats/s1/stopped-calls/b1/again", "{}", words(Str.blocked_err_retry), applied = "s1") { it.calls.retryBlocked("s1", "b1") },
        CallsCase("dismissBlocked", "DELETE", "/api/chats/s1/stopped-calls/b1", null, words(Str.blocked_err_dismiss)) { it.calls.dismissBlocked("s1", "b1") },
        CallsCase("autoContinue", "POST", "/api/chats/s1/carry-on", """{"engaged":true}""", words(Str.pickup_broke), applied = "s1") { it.calls.autoContinue("s1", true) },
        CallsCase("continueAfterLimit", "POST", "/api/chats/s1/proceed", """{"cause":"cap_hit"}""", words(Str.fault_proceed), applied = "s1") {
            it.calls.continueAfterLimit("s1")
        },
        CallsCase("activityReport", "GET", "/api/stats?span=last7", null, words(Str.fault_general)) { it.calls.activityReport(Period.Week) },
        CallsCase("loadDeferred", "GET", "/api/later?chat=s1", null, words(Str.fault_general), ok = "[]") { it.calls.loadDeferred("s1") },
        CallsCase("loadScheduled", "GET", "/api/later", null, words(Str.fault_general), ok = """{"scheduled":[]}""") { it.calls.loadScheduled() },
        CallsCase("createProject", "POST", "/api/workspaces", """{"handle":"proj","isRepo":true}""", words(Str.fault_general), ok = """{"workspace":{"location":"/p/proj"}}""") {
            it.calls.createProject("proj")
        },
        CallsCase(
            "addDeferredNewSession", "POST", "/api/later",
            """{"startChat":{"directory":"/p/app","engine":"claude","askMode":null,"heading":null},"content":"later","schedule":{"category":"once","moment":5},"uploads":["/f/a"],"confirmRun":true}""",
            words(Str.fault_general),
        ) { it.calls.addDeferredNewSession("/p/app", "claude", null, "later", """{"category":"once","moment":5}""", listOf("/f/a"), confirmRun = true) },
        CallsCase("addDeferred", "POST", "/api/later", """{"chatRef":"s1","content":"later","schedule":{"category":"once","moment":5}}""", words(Str.fault_general)) {
            it.calls.addDeferred("s1", "later", """{"category":"once","moment":5}""")
        },
        CallsCase("editDeferred", "PUT", "/api/later/d%2F1", """{"content":"t2","uploads":[]}""", words(Str.fault_general)) {
            it.calls.editDeferred("d/1", text = "t2", attachments = emptyList())
        },
        CallsCase("cancelDeferred", "DELETE", "/api/later/d%2F1", null, words(Str.fault_general)) { it.calls.cancelDeferred("d/1") },
        CallsCase("retryDeferred", "POST", "/api/later/d%2F1/again", "{}", words(Str.fault_general)) { it.calls.retryDeferred("d/1") },
        CallsCase("sendDeferredNow", "POST", "/api/later/d%2F1/deliver-now", "{}", words(Str.fault_general)) { it.calls.sendDeferredNow("d/1") },
        CallsCase("checkProvider", "POST", "/api/backends/p1/try", "{}", words(Str.fault_general), ok = """{"backend":{"ref":"p1","handle":"Proxy"}}""") {
            it.calls.checkProvider("p1")
        },
        CallsCase("files", "GET", "/api/listing?location=%2Fp%2Fapp", null, words(Str.fault_documents)) { it.calls.files("/p/app") },
        CallsCase("folders", "GET", "/api/directories?location=%2Fp&dotfiles=1", null, words(Str.fault_documents)) { it.calls.folders("/p", hidden = true) },
        CallsCase("file", "GET", "/api/document?location=%2Fp%2Fa.txt", null, words(Str.fault_document), ok = "hello") { it.calls.file("/p/a.txt") },
        CallsCase("download", "GET", "/api/document?location=%2Fp%2Fa.txt&asFile=1", null, words(Str.fault_fetch), ok = "hello") {
            it.calls.download("/p/a.txt", File.createTempFile("calls-dl", ".bin", dir), null, {}, { _, _ -> })
        },
        CallsCase("preview", "POST", "/api/share-link", """{"location":"/p/index.html","listenOn":3000}""", words(Str.fault_peek), ok = """{"link":"/preview/1/"}""") {
            it.calls.preview("/p/index.html", 3000)
        },
        CallsCase(
            "saveProvider", "POST", "/api/backends",
            """{"handle":"Proxy","category":"self_hosted","endpoint":"https://proxy.test","secretKey":"k","llms":{"main":"m"}}""",
            words(Str.fault_backend_store), ok = """{"backend":{"ref":"p3"}}""",
        ) { it.calls.saveProvider(null, BackendForm(" Proxy ", "self_hosted", "https://proxy.test", "k", BackendLlms(main = "m"))) },
        CallsCase(
            "checkNewProvider", "POST", "/api/backends/try", """{"category":"self_hosted","endpoint":"https://proxy.test","secretKey":"k"}""",
            words(Str.fault_backend_verify), ok = """{"trial":{"condition":"fine"}}""",
        ) { it.calls.checkNewProvider("self_hosted", " https://proxy.test ", " k ", null) },
        CallsCase("deleteProvider", "DELETE", "/api/backends/p1", null, words(Str.fault_backend_erase)) { it.calls.deleteProvider("p1") },
        CallsCase("agentSettings", "GET", "/api/engines/preferences", null, words(Str.as_err)) { it.calls.agentSettings() },
        CallsCase("changeAgentSetting", "PUT", "/api/engines/preferences", """{"engine":"claude","field":"theme","setTo":"dark","expected":null}""", words(Str.as_edit_err)) {
            it.calls.changeAgentSetting("claude", "theme", "dark", null)
        },
        CallsCase("undoAgentSetting", "POST", "/api/engines/preferences/revert", """{"engine":"claude","expected":"h1"}""", words(Str.as_edit_err)) {
            it.calls.undoAgentSetting("claude", "h1")
        },
        CallsCase("agentExt", "POST", "/api/engines/x", """{"a":1}""", words(Str.as_edit_err)) { it.calls.agentExt("POST", "/api/engines/x", JSONObject().put("a", 1)) },
        CallsCase("sessionMcp", "GET", "/api/chats/s1/tool-servers", null, words(Str.sm_err)) { it.calls.sessionMcp("s1") },
        CallsCase("checklist", "GET", "/v1/qa", null, words(Str.fault_qa), ok = """{"url":"/qa?k=1"}""") { it.calls.checklist() },
        CallsCase("forget", "DELETE", "/api/phones/self", null, null, unpairs = false) { it.calls.forget() },
    )

    private fun succeeded(outcome: Any?): Boolean = when (outcome) {
        is Result<*> -> outcome.isSuccess
        is NotifySent -> outcome == NotifySent.Ok
        is Fetched -> outcome is Fetched.Report
        is Boolean -> outcome
        else -> false
    }

    /** The words a failed outcome carries; null for an outcome that carries none. */
    private fun message(outcome: Any?): String? = when (outcome) {
        is Result<*> -> outcome.exceptionOrNull()?.message ?: throw AssertionError("expected a failure, got $outcome")
        is Fetched.Failed -> outcome.why
        else -> null
    }

    private fun failed(outcome: Any?): Boolean = when (outcome) {
        is Result<*> -> outcome.isFailure
        is NotifySent -> outcome == NotifySent.Failed
        is Fetched -> outcome is Fetched.Failed
        is Boolean -> !outcome
        else -> false
    }

    private fun each(check: (CallsCase) -> Unit) {
        val problems = ArrayList<String>()
        for (c in cases) {
            try {
                check(c)
            } catch (e: Throwable) {
                problems += "${c.name}: ${e.message}"
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun withRig(block: suspend kotlinx.coroutines.test.TestScope.(CallsRig) -> Unit) {
        var failure: Throwable? = null
        runTest {
            val rig = CallsRig(backgroundScope)
            try {
                block(rig)
            } catch (e: Throwable) {
                failure = e
            } finally {
                rig.close()
            }
        }
        failure?.let { throw it }
    }

    @Test
    fun everyMemberIsCovered() {
        val members = HubCalls::class.java.declaredMethods
            .filter { java.lang.reflect.Modifier.isPublic(it.modifiers) }
            .map { it.name.substringBefore('$').substringBefore('-') }
            .toSet() - setOf("getClock", "setClock", "access")
        // interrupt, answer, answerAsync and answerSent run in the background: CallsApprovalsTest and CallsSessionsTest cover them.
        val elsewhere = setOf("interrupt", "answer", "answerAsync", "answerSent")
        val missing = members - cases.map { it.name }.toSet() - elsewhere
        assertTrue("not covered: $missing", missing.isEmpty())
    }

    @Test
    fun everyMemberSendsItsMethodPathAndExactBodyAndSucceeds() = each { c ->
        withRig { rig ->
            val ok = if (c.applied != null) JSONObject(c.ok).put("chat", JSONObject(CallsData.session(c.applied))).toString() else c.ok
            rig.answer(ok)
            val outcome = c.run(rig)
            assertTrue("expected success, got $outcome", succeeded(outcome))
            val req = rig.take()
            assertEquals("method", c.method, req.method)
            assertEquals("path", c.path, req.path)
            if (c.body != null) callsAssertBody(c.body, req)
            else if (c.method == "GET" || c.method == "DELETE") assertEquals("no body", 0L, req.bodySize)
            if (c.applied != null) assertEquals("the session applied", "Applied", rig.state.wire(c.applied)?.heading)
            assertEquals("nothing unpaired", 0, rig.unpaired)
        }
    }

    @Test
    fun everyMemberFailsWithTheServersWordsOnARefusal() = each { c ->
        withRig { rig ->
            rig.refuse(400, "nope", CallsData.REFUSED)
            val outcome = c.run(rig)
            assertTrue("expected a failure, got $outcome", failed(outcome))
            message(outcome)?.let { assertEquals(CallsData.REFUSED, it) }
            assertEquals(0, rig.unpaired)
        }
    }

    @Test
    fun everyMemberFailsWithItsFallbackWordsWhenTheRefusalSaysNothing() = each { c ->
        withRig { rig ->
            rig.refuse(400, "nope", null)
            val outcome = c.run(rig)
            assertTrue("expected a failure, got $outcome", failed(outcome))
            if (c.blank != null) assertEquals(c.blank, message(outcome))
        }
    }

    @Test
    fun everyMemberUnpairsOnA401ExceptTheQuietOnes() = each { c ->
        withRig { rig ->
            rig.refuse(401, "not_signed", "Who are you?")
            val outcome = c.run(rig)
            assertTrue("expected a failure, got $outcome", failed(outcome))
            assertEquals("unpaired", if (c.unpairs) 1 else 0, rig.unpaired)
        }
    }
}
