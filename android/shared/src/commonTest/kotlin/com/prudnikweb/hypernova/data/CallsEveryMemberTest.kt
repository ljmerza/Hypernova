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
        CallsCase("upload", "POST", "/v1/attachments?name=a+b.txt", null, words(Str.err_upload), ok = """{"attachment":{"path":"/up/a b.txt"}}""") {
            it.calls.upload(Upload("a b.txt", "text/plain", 3) { o -> o.write("abc".toByteArray()) })
        },
        CallsCase("sendClientLog", "POST", "/v1/client-logs", null, words(Str.debuglog_send_failed), ok = """{"log":{"path":"/logs/x"}}""") {
            it.calls.sendClientLog(Upload("log.txt", "text/plain", 3) { o -> o.write("abc".toByteArray()) })
        },
        CallsCase("resume", "POST", "/v1/sessions/s1/continue", "{}", words(Str.err_continue), applied = "s1") { it.calls.resume("s1") },
        CallsCase("reopen", "POST", "/v1/sessions/s1/resume", "{}", words(Str.err_reopen), applied = "s1") { it.calls.reopen("s1") },
        CallsCase("models", "GET", "/v1/models", null, words(Str.err_models)) { it.calls.models() },
        CallsCase("searchHistory", "GET", "/v1/history/search?q=hello+world", null, null, unpairs = false) { it.calls.searchHistory("  hello world ") },
        CallsCase("commands", "GET", "/v1/commands?project=%2Fp%2Fapp", null, words(Str.err_commands)) { it.calls.commands("/p/app") },
        CallsCase("askAside", "POST", "/v1/sessions/s1/btw", """{"question":"why?"}""", words(Str.aside_err_ask), ok = """{"aside":{"id":"b1","question":"why?"}}""") {
            it.calls.askAside("s1", "  why? ")
        },
        CallsCase("aside", "GET", "/v1/sessions/s1/btw", null, words(Str.aside_err_read)) { it.calls.aside("s1") },
        CallsCase("permissionRules", "GET", "/v1/sessions/s1/permissions", null, words(Str.rules_err)) { it.calls.permissionRules("s1") },
        CallsCase("answerMenu", "POST", "/v1/sessions/s1/menu", """{"menuId":"m1","choice":2,"alt":true}""", words(Str.err_generic)) {
            it.calls.answerMenu("s1", "m1", 2, alt = true)
        },
        CallsCase("answerMenuFrom", "POST", "/v1/sessions/s1/menu", """{"menuId":"m1","choice":1,"alt":false,"shownAt":1234}""", null) {
            it.calls.answerMenuFrom("s1", "m1", 1, 1234L)
        },
        CallsCase("menuStep", "POST", "/v1/sessions/s1/menu", """{"menuId":"m1","move":-1}""", words(Str.err_generic)) { it.calls.menuStep("s1", "m1", move = -5) },
        CallsCase("setBrowseOutsideProjects", "POST", "/v1/mac/files", """{"browseOutsideProjects":true}""", words(Str.err_browse_setting)) {
            it.calls.setBrowseOutsideProjects(true)
        },
        CallsCase("setAutoUpdate", "POST", "/v1/mac/update", """{"autoUpdate":false}""", words(Str.err_auto_update)) { it.calls.setAutoUpdate(false) },
        CallsCase("setServerDebug", "POST", "/v1/mac/debug", """{"on":true}""", words(Str.err_server_debug)) { it.calls.setServerDebug(true) },
        CallsCase("setMode", "POST", "/v1/sessions/s1/mode", """{"permissionMode":"plan"}""", words(Str.err_generic), applied = "s1") { it.calls.setMode("s1", "plan") },
        CallsCase("setModel", "POST", "/v1/sessions/s1/model", """{"model":"m-new","confirmPaid":true,"confirmSwitch":true}""", words(Str.err_model), applied = "s1") {
            it.calls.setModel("s1", "m-new", confirmPaid = true, confirmSwitch = true)
        },
        CallsCase("setEffort", "POST", "/v1/sessions/s1/effort", """{"effort":"high","confirmSwitch":true}""", words(Str.err_effort), applied = "s1") {
            it.calls.setEffort("s1", "high", confirmSwitch = true)
        },
        CallsCase("answerApproval", "POST", "/v1/approvals/a1", """{"decision":"allow"}""", null) { it.calls.answerApproval("a1", Answer.Allow) },
        CallsCase("allowSeveral", "POST", "/v1/sessions/s1/allow", """{"ids":["a1","a2"]}""", words(Str.err_answer)) { it.calls.allowSeveral("s1", listOf("a1", "a2")) },
        CallsCase("renameSession", "POST", "/v1/sessions/s1/rename", """{"name":"New name"}""", words(Str.err_rename), applied = "s1") {
            it.calls.renameSession("s1", "  New name ")
        },
        CallsCase("stopSession", "POST", "/v1/sessions/s1/stop", "{}", words(Str.err_stop_session), applied = "s1") { it.calls.stopSession("s1") },
        CallsCase("respawnSession", "POST", "/v1/sessions/s1/respawn", "{}", words(Str.err_restart_session), applied = "s1") { it.calls.respawnSession("s1") },
        CallsCase("restartSession", "POST", "/v1/sessions/s1/restart", "{}", words(Str.err_restart_session), applied = "s1") { it.calls.restartSession("s1") },
        CallsCase("respawnOutdated", "POST", "/v1/jobs/respawn", """{"ids":["s1","s2"]}""", words(Str.err_restart_jobs)) { it.calls.respawnOutdated(listOf("s1", "s2")) },
        CallsCase("deleteSession", "DELETE", "/v1/sessions/s1", null, words(Str.err_delete_session), applied = "s1") { it.calls.deleteSession("s1") },
        CallsCase(
            "start", "POST", "/v1/sessions",
            """{"prompt":"go","permissionMode":"default","projectPath":"/p/app","providerId":"p1","model":"m1"}""",
            words(Str.err_start), applied = "s9",
        ) { it.calls.start(NewSessionRequest("/p/app", null, " go ", "p1", "m1", "default")) },
        CallsCase("terminal", "POST", "/v1/sessions/s1/terminal", "{}", words(Str.err_terminal), ok = """{"url":"ws://127.0.0.1:1/t"}""") { it.calls.terminal("s1") },
        CallsCase("openOnMac", "POST", "/v1/sessions/s1/open", "{}", words(Str.err_open_on_mac)) { it.calls.openOnMac("s1") },
        CallsCase("setClaudeAgents", "POST", "/v1/claude", """{"agents":true}""", words(Str.ag_claude_agents_err)) { it.calls.setClaudeAgents(true) },
        CallsCase("setLoginContinue", "POST", "/v1/claude", """{"loginContinue":false}""", words(Str.ag_claude_agents_err)) { it.calls.setLoginContinue(false) },
        CallsCase("setCodexEnabled", "POST", "/v1/codex", """{"enabled":true}""", words(Str.cx_err_turn_on)) { it.calls.setCodexEnabled(true) },
        CallsCase("codexModels", "GET", "/v1/codex/models", null, words(Str.cx_err_models)) { it.calls.codexModels() },
        CallsCase("setCodexModel", "POST", "/v1/sessions/s1/model", """{"model":null,"effort":"low"}""", words(Str.err_model), applied = "s1") {
            it.calls.setCodexModel("s1", null, "low")
        },
        CallsCase("switchPreview", "POST", "/v1/sessions/s1/switch/preview", """{"to":"codex","context":"recent"}""", words(Str.cx_err_preview)) {
            it.calls.switchPreview("s1", "codex", "recent")
        },
        CallsCase(
            "switchAgent", "POST", "/v1/sessions/s1/switch", """{"to":"codex","text":"carry on","model":"gpt","permissionMode":"read-only"}""",
            words(Str.cx_err_switch), applied = "s7",
        ) { it.calls.switchAgent("s1", "codex", "carry on", "gpt", null, "read-only") },
        CallsCase("checkAccount", "POST", "/v1/account/check", "{}", words(Str.err_check_account)) { it.calls.checkAccount() },
        CallsCase("signIn", "POST", "/v1/account/login", """{"where":"mac","method":"subscription"}""", words(Str.err_sign_in)) { it.calls.signIn(true) },
        CallsCase("sendSignInCode", "POST", "/v1/account/login/code", """{"code":"123456"}""", words(Str.err_sign_in_code)) { it.calls.sendSignInCode(" 123456 ") },
        CallsCase("cancelSignIn", "DELETE", "/v1/account/login", null, words(Str.err_generic)) { it.calls.cancelSignIn() },
        CallsCase("switchProvider", "POST", "/v1/sessions/s1/provider", """{"providerId":"p1"}""", words(Str.err_switch_provider), applied = "s1") {
            it.calls.switchProvider("s1", "p1")
        },
        CallsCase("blocked", "GET", "/v1/sessions/s1/blocked", null, words(Str.blocked_err_load)) { it.calls.blocked("s1") },
        CallsCase("retryBlocked", "POST", "/v1/sessions/s1/blocked/b1/retry", "{}", words(Str.blocked_err_retry), applied = "s1") { it.calls.retryBlocked("s1", "b1") },
        CallsCase("dismissBlocked", "DELETE", "/v1/sessions/s1/blocked/b1", null, words(Str.blocked_err_dismiss)) { it.calls.dismissBlocked("s1", "b1") },
        CallsCase("autoContinue", "POST", "/v1/sessions/s1/auto-continue", """{"on":true}""", words(Str.resume_failed), applied = "s1") { it.calls.autoContinue("s1", true) },
        CallsCase("continueAfterLimit", "POST", "/v1/sessions/s1/continue", """{"reason":"limit"}""", words(Str.err_continue), applied = "s1") {
            it.calls.continueAfterLimit("s1")
        },
        CallsCase("activityReport", "GET", "/v2/activity?period=week", null, words(Str.err_generic)) { it.calls.activityReport(Period.Week) },
        CallsCase("loadDeferred", "GET", "/v2/deferred?session=s1", null, words(Str.err_generic), ok = "[]") { it.calls.loadDeferred("s1") },
        CallsCase("loadScheduled", "GET", "/v2/deferred", null, words(Str.err_generic), ok = """{"items":[]}""") { it.calls.loadScheduled() },
        CallsCase("createProject", "POST", "/v1/projects", """{"name":"proj","git":true}""", words(Str.err_generic), ok = """{"project":{"path":"/p/proj"}}""") {
            it.calls.createProject("proj")
        },
        CallsCase(
            "addDeferredNewSession", "POST", "/v2/deferred",
            """{"newSession":{"folder":"/p/app","agent":"claude","permissionMode":null,"title":null},"text":"later","when":{"kind":"at","at":5},"attachments":["/f/a"],"confirmRun":true}""",
            words(Str.err_generic),
        ) { it.calls.addDeferredNewSession("/p/app", "claude", null, "later", """{"kind":"at","at":5}""", listOf("/f/a"), confirmRun = true) },
        CallsCase("addDeferred", "POST", "/v2/deferred", """{"sessionId":"s1","text":"later","when":{"kind":"at","at":5}}""", words(Str.err_generic)) {
            it.calls.addDeferred("s1", "later", """{"kind":"at","at":5}""")
        },
        CallsCase("editDeferred", "PUT", "/v2/deferred/d%2F1", """{"text":"t2","attachments":[]}""", words(Str.err_generic)) {
            it.calls.editDeferred("d/1", text = "t2", attachments = emptyList())
        },
        CallsCase("cancelDeferred", "DELETE", "/v2/deferred/d%2F1", null, words(Str.err_generic)) { it.calls.cancelDeferred("d/1") },
        CallsCase("retryDeferred", "POST", "/v2/deferred/d%2F1/retry", "{}", words(Str.err_generic)) { it.calls.retryDeferred("d/1") },
        CallsCase("sendDeferredNow", "POST", "/v2/deferred/d%2F1/send-now", "{}", words(Str.err_generic)) { it.calls.sendDeferredNow("d/1") },
        CallsCase("checkProvider", "POST", "/v1/providers/p1/check", "{}", words(Str.err_generic), ok = """{"provider":{"id":"p1","name":"Proxy"}}""") {
            it.calls.checkProvider("p1")
        },
        CallsCase("files", "GET", "/v1/files?path=%2Fp%2Fapp", null, words(Str.err_files)) { it.calls.files("/p/app") },
        CallsCase("folders", "GET", "/v1/folders?path=%2Fp&hidden=1", null, words(Str.err_files)) { it.calls.folders("/p", hidden = true) },
        CallsCase("file", "GET", "/v1/file?path=%2Fp%2Fa.txt", null, words(Str.err_file), ok = "hello") { it.calls.file("/p/a.txt") },
        CallsCase("download", "GET", "/v1/file?path=%2Fp%2Fa.txt&download=1", null, words(Str.err_download), ok = "hello") {
            it.calls.download("/p/a.txt", File.createTempFile("calls-dl", ".bin", dir), null, {}, { _, _ -> })
        },
        CallsCase("preview", "POST", "/v1/preview", """{"path":"/p/index.html","port":3000}""", words(Str.err_preview), ok = """{"url":"/preview/1/"}""") {
            it.calls.preview("/p/index.html", 3000)
        },
        CallsCase(
            "saveProvider", "POST", "/v1/providers",
            """{"name":"Proxy","kind":"custom","baseUrl":"https://proxy.test","apiKey":"k","models":{"default":"m"}}""",
            words(Str.err_provider_save), ok = """{"provider":{"id":"p3"}}""",
        ) { it.calls.saveProvider(null, ProviderInput(" Proxy ", "custom", "https://proxy.test", "k", ProviderModels(default = "m"))) },
        CallsCase(
            "checkNewProvider", "POST", "/v1/providers/check", """{"kind":"custom","baseUrl":"https://proxy.test","apiKey":"k"}""",
            words(Str.err_provider_check), ok = """{"check":{"state":"ok"}}""",
        ) { it.calls.checkNewProvider("custom", " https://proxy.test ", " k ", null) },
        CallsCase("deleteProvider", "DELETE", "/v1/providers/p1", null, words(Str.err_provider_delete)) { it.calls.deleteProvider("p1") },
        CallsCase("agentSettings", "GET", "/v1/agents/settings", null, words(Str.as_err)) { it.calls.agentSettings() },
        CallsCase("changeAgentSetting", "PUT", "/v1/agents/settings", """{"agent":"claude","key":"theme","value":"dark","expected":null}""", words(Str.as_edit_err)) {
            it.calls.changeAgentSetting("claude", "theme", "dark", null)
        },
        CallsCase("undoAgentSetting", "POST", "/v1/agents/settings/undo", """{"agent":"claude","expected":"h1"}""", words(Str.as_edit_err)) {
            it.calls.undoAgentSetting("claude", "h1")
        },
        CallsCase("agentExt", "POST", "/v1/agents/x", """{"a":1}""", words(Str.as_edit_err)) { it.calls.agentExt("POST", "/v1/agents/x", JSONObject().put("a", 1)) },
        CallsCase("sessionMcp", "GET", "/v1/sessions/s1/mcp", null, words(Str.sm_err)) { it.calls.sessionMcp("s1") },
        CallsCase("checklist", "GET", "/v1/qa", null, words(Str.err_checklist), ok = """{"url":"/qa?k=1"}""") { it.calls.checklist() },
        CallsCase("forget", "DELETE", "/v1/devices/me", null, null, unpairs = false) { it.calls.forget() },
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
            val ok = if (c.applied != null) JSONObject(c.ok).put("session", JSONObject(CallsData.session(c.applied))).toString() else c.ok
            rig.answer(ok)
            val outcome = c.run(rig)
            assertTrue("expected success, got $outcome", succeeded(outcome))
            val req = rig.take()
            assertEquals("method", c.method, req.method)
            assertEquals("path", c.path, req.path)
            if (c.body != null) callsAssertBody(c.body, req)
            else if (c.method == "GET" || c.method == "DELETE") assertEquals("no body", 0L, req.bodySize)
            if (c.applied != null) assertEquals("the session applied", "Applied", rig.state.wire(c.applied)?.title)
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
            rig.refuse(401, "unauthorized", "Who are you?")
            val outcome = c.run(rig)
            assertTrue("expected a failure, got $outcome", failed(outcome))
            assertEquals("unpaired", if (c.unpairs) 1 else 0, rig.unpaired)
        }
    }
}
