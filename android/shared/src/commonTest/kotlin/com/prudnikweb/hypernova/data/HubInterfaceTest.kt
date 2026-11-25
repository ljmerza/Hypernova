package com.prudnikweb.hypernova.data

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import com.prudnikweb.hypernova.data.files.FolderPage
import com.prudnikweb.hypernova.data.activity.Fetched
import com.prudnikweb.hypernova.data.files.OpenedFile
import com.prudnikweb.hypernova.data.activity.Period
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A hub with only the abstract members. */
open class LinkSmallHub : Hub {
    val theSession = Session("aa", "s1", "One", "proj", SessionState.Idle, "opus", "default", "", 0L, cwd = "/home/me/proj")
    override val mac = Mac("Studio", true, Mac.VIA_REMOTE)
    override val link = Link(LinkState.Connected)
    override val usage = Usage(0f, 0f, 0L, 0L)
    override val sessions = listOf(theSession)
    override val projects = emptyList<Project>()
    override val projectsRoot: String? = null
    override val providers = emptyList<Provider>()
    override fun session(id: String): Session? = sessions.find { it.id == id }
    override fun transcript(id: String): List<Item> = emptyList()
    override fun consumeReveal(s: Session): Boolean = false
    override suspend fun send(sessionId: String, text: String, files: List<Attachment>, replace: Boolean): Result<String> = Result.success("sent")
    override suspend fun upload(file: Upload): Result<Attachment> = Result.failure(IllegalStateException())
    override suspend fun setMode(sessionId: String, mode: String): Result<Boolean> = Result.success(true)
    override fun interrupt(sessionId: String) {}
    override suspend fun resume(sessionId: String): Result<String> = Result.success("r")
    override fun answer(sessionId: String, item: Item.Approval, answer: Answer) {}
    override suspend fun start(req: NewSessionRequest): Result<String> = Result.success("new")
    override suspend fun files(path: String): Result<FolderPage> = Result.success(FolderPage(path, emptyList(), false, 0))
    override suspend fun file(path: String): Result<OpenedFile> = Result.failure(IllegalStateException())
    override suspend fun preview(path: String?, port: Int?): Result<String> = Result.success("p")
    override suspend fun saveProvider(id: String?, input: ProviderInput): Result<ProviderSaved> = Result.failure(IllegalStateException())
    override suspend fun deleteProvider(id: String): Result<Unit> = Result.success(Unit)
    override suspend fun checklist(): Result<String> = Result.success("[]")
}

class HubInterfaceTest {
    private val hub = LinkSmallHub()

    private fun <T> unsupported(r: Result<T>) {
        assertTrue("$r", r.exceptionOrNull() is UnsupportedOperationException)
    }

    @Test
    fun theSimpleMembers_haveTheirDefaults() = runBlocking {
        val h: Hub = hub
        assertNull(h.replacedBy("s1"))
        assertNull(h.transcriptError("s1"))
        assertNull(h.approval("s1"))
        assertNull(h.appUpdate)
        assertNull(h.codex)
        assertNull(h.claude)
        assertSame(ChatTimes.Empty, h.chatTimes("s1"))
        assertFalse(h.loadingTranscript("s1"))
        assertFalse(h.hasEarlier("s1"))
        assertFalse(h.loadingEarlier("s1"))
        assertFalse(h.sending("s1"))
        assertFalse(h.editWaiting("w", "x"))
        assertFalse(h.answerApproval("a", Answer.Allow))
        assertEquals(0, h.waitingCount("s1"))
        assertEquals(0, h.heldCount("s1"))
        assertEquals(0, h.agentSettingsVersion)
        h.reloadTranscript("s1"); h.loadEarlier("s1"); h.opened("s1"); h.removeWaiting("w")
        h.cancelWaitingEdit(WaitingEdit("s1", "x")); h.retry(); h.foreground(true); h.close()
        assertSame(AgentBoard.Empty, h.agents("s1"))
        assertTrue(h.waiting("s1").isEmpty())
        assertTrue(h.orphanedPrompts().isEmpty())
        assertTrue(h.waitingAsks("s1").isEmpty())
        assertTrue(h.notices.toList().isEmpty())
        assertSame(Account.Ok, h.account)
        assertEquals("[]", h.deferredJson("s1"))
        assertEquals("[]", h.scheduledJson())
        assertEquals(Fetched.TooOld, h.activityReport(Period.Week))
    }

    @Test
    fun theSuspendMembers_haveTheirDefaults() = runBlocking {
        val h: Hub = hub
        assertEquals(emptyList<Any>(), h.commands(null).getOrThrow())
        assertEquals(emptyList<Any>(), h.models().getOrThrow())
        assertEquals(emptyList<Any>(), h.codexModels(true).getOrThrow())
        assertEquals(emptyList<Any>(), h.blocked("s1").getOrThrow())
        assertTrue(h.aside("s1").isSuccess && h.aside("s1").getOrNull() == null)
        assertTrue(h.searchHistory("q").isSuccess && h.searchHistory("q").getOrNull() == null)
        assertEquals(Unit, h.checkAccount().getOrThrow())
        assertEquals(Unit, h.cancelSignIn().getOrThrow())
        assertTrue(h.sendClientLog(Upload("log", "text/plain", 0) {}).exceptionOrNull() is ClientLogTooOld)

        val up = Upload("f", "text/plain", 0) {}
        unsupported(h.agentEvents("s1", "a"))
        unsupported(h.startFromWaiting("w"))
        unsupported(h.editHeld("s1", "h", "x"))
        unsupported(h.removeHeld("s1", "h"))
        unsupported(h.askAside("s1", "q"))
        unsupported(h.permissionRules("s1"))
        unsupported(h.answerMenu("s1", "m", 1))
        unsupported(h.menuStep("s1", "m"))
        unsupported(h.setModel("s1", "opus"))
        unsupported(h.setEffort("s1", "high"))
        unsupported(h.allowSeveral("s1", listOf("a")))
        unsupported(h.renameSession("s1", "n"))
        unsupported(h.stopSession("s1"))
        unsupported(h.deleteSession("s1"))
        unsupported(h.respawnSession("s1"))
        unsupported(h.restartSession("s1"))
        unsupported(h.respawnOutdated(listOf("s1")))
        unsupported(h.folders(null))
        unsupported(h.download("/x", File("build/tmp/never"), null, {}, { _, _ -> }))
        unsupported(h.terminal("s1"))
        unsupported(h.openOnMac("s1"))
        unsupported(h.signIn(true))
        unsupported(h.sendSignInCode("123"))
        unsupported(h.switchProvider("s1", "p"))
        unsupported(h.autoContinue("s1", true))
        unsupported(h.continueAfterLimit("s1"))
        unsupported(h.loadDeferred("s1"))
        unsupported(h.loadScheduled())
        unsupported(h.createProject("p"))
        unsupported(h.addDeferredNewSession("/f", "claude", null, "t", "{}"))
        unsupported(h.addDeferred("s1", "t", "{}"))
        unsupported(h.editDeferred("d"))
        unsupported(h.cancelDeferred("d"))
        unsupported(h.retryDeferred("d"))
        unsupported(h.sendDeferredNow("d"))
        unsupported(h.agentSettings())
        unsupported(h.changeAgentSetting("claude", "k", 1, null))
        unsupported(h.undoAgentSetting("claude", "e"))
        unsupported(h.agentExt("GET", "/x"))
        unsupported(h.sessionMcp("s1"))
        unsupported(h.checkProvider("p"))
        unsupported(h.checkNewProvider("k", null, null, null))
        unsupported(h.setBrowseOutsideProjects(true))
        unsupported(h.setAutoUpdate(true))
        unsupported(h.setServerDebug(true))
        unsupported(h.setClaudeAgents(true))
        unsupported(h.setLoginContinue(true))
        unsupported(h.setCodexEnabled(true))
        unsupported(h.setCodexModel("s1", null, null))
        unsupported(h.switchPreview("s1", "codex", "c"))
        unsupported(h.switchAgent("s1", "codex", "t", null, null, null))
        unsupported(h.retryBlocked("s1", "b"))
        unsupported(h.dismissBlocked("s1", "b"))
        assertTrue(h.upload(up).isFailure) // abstract: the test hub's own
    }

    @Test
    fun reopen_isUnsupportedByDefault() = runBlocking {
        val h: Hub = hub
        val r = h.reopen("s1")
        assertTrue(r.isFailure)
        assertTrue("$r", r.exceptionOrNull() is UnsupportedOperationException)
        // A new exception each time, and resume is still the test hub's own.
        assertTrue(r.exceptionOrNull() !== h.reopen("s1").exceptionOrNull())
        assertEquals("r", h.resume("s1").getOrThrow())
    }

    @Test
    fun agentTranscript_isItemsBuildOfTheEvents() {
        val events = listOf<WEvent>(
            WEvent.User("e1", 1_000L, "look at this"),
            WEvent.Assistant("e2", 2_000L, "looking", streaming = false),
        )
        val got = hub.agentTranscript("s1", "ag", events)
        val want = Items.build(events, emptyMap(), emptyMap(), emptyMap(), "s1", "/home/me/proj", System.currentTimeMillis(), active = false, board = AgentBoard.Empty, orphans = false)
        assertEquals(want, got)
        assertTrue(got.isNotEmpty())

        // With the agent on the board and running: active, and the board passed along.
        val agent = WAgent("ag", "s1", "tu1", null, null, null, "Explore", "general", null, false, "in_flight", null, 0L, null, 0L, null, null, null)
        val boarded = object : LinkSmallHub() {
            override fun agents(sessionId: String) = AgentBoard(mapOf("ag" to agent), emptyMap())
        }
        val board = boarded.agents("s1")
        val got2 = boarded.agentTranscript("s1", "ag", events)
        val want2 = Items.build(events, emptyMap(), emptyMap(), emptyMap(), "s1", "/home/me/proj", System.currentTimeMillis(), active = true, board = board, orphans = false)
        assertEquals(want2, got2)
        // An unknown session: no cwd.
        val want3 = Items.build(events, emptyMap(), emptyMap(), emptyMap(), "zz", null, System.currentTimeMillis(), active = false, board = AgentBoard.Empty, orphans = false)
        assertEquals(want3, hub.agentTranscript("zz", "ag", events))
    }

    /** A hub that records what the waiting-edit defaults call. */
    private class EditingHub(private val editOk: Boolean) : LinkSmallHub() {
        val calls = ArrayList<String>()
        override fun editWaiting(waitingId: String, text: String): Boolean { calls += "editWaiting $waitingId [$text]"; return editOk }
        override suspend fun editHeld(sessionId: String, heldId: String, text: String): Result<Unit> { calls += "editHeld $sessionId $heldId [$text]"; return Result.success(Unit) }
        override fun removeWaiting(waitingId: String) { calls += "removeWaiting $waitingId" }
        override suspend fun removeHeld(sessionId: String, heldId: String): Result<Unit> { calls += "removeHeld $sessionId $heldId"; return Result.failure(HubException("held")) }
    }

    @Test
    fun openWaitingEdit_describesTheRow() = runBlocking {
        val file = Attachment("/f.png", "f.png", "image/png", 3)
        val waiting = Item.User("waiting:w1", "hello", SendStatus.WaitingMac, listOf(file), waitingId = "w1")
        assertEquals(WaitingEdit("s1", "hello", waitingId = "w1", heldId = null, emptyOk = true), hub.openWaitingEdit("s1", waiting).getOrThrow())
        val noFiles = Item.User("waiting:w2", "hi", SendStatus.WaitingMac, waitingId = "w2")
        assertEquals(WaitingEdit("s1", "hi", waitingId = "w2"), hub.openWaitingEdit("s1", noFiles).getOrThrow())
        val held = Item.User("held:h1", "later", SendStatus.Held, listOf(file), heldId = "h1")
        assertEquals(WaitingEdit("s1", "later", heldId = "h1", emptyOk = false), hub.openWaitingEdit("s1", held).getOrThrow())
    }

    @Test
    fun saveWaitingEdit_goesToTheWaitingOrHeldPrompt() = runBlocking {
        val ok = EditingHub(editOk = true)
        assertTrue(ok.saveWaitingEdit(WaitingEdit("s1", "a", waitingId = "w1", heldId = "h1"), " new ").isSuccess)
        assertEquals(listOf("editWaiting w1 [ new ]"), ok.calls)
        val refused = EditingHub(editOk = false)
        val r = refused.saveWaitingEdit(WaitingEdit("s1", "a", waitingId = "w1"), "x")
        assertEquals(HubException::class.java, r.exceptionOrNull()?.javaClass)
        assertEquals("", r.exceptionOrNull()?.message)
        val held = EditingHub(editOk = true)
        assertTrue(held.saveWaitingEdit(WaitingEdit("s1", "a", heldId = "h1"), "  trimmed \n").isSuccess)
        assertEquals(listOf("editHeld s1 h1 [trimmed]"), held.calls)
        unsupported(held.saveWaitingEdit(WaitingEdit("s1", "a"), "x"))
    }

    @Test
    fun removeWaitingMessage_goesToTheWaitingOrHeldPrompt() = runBlocking {
        val h = EditingHub(editOk = true)
        assertTrue(h.removeWaitingMessage("s1", Item.User("k", "t", SendStatus.WaitingMac, waitingId = "w1", heldId = "h1")).isSuccess)
        assertEquals(listOf("removeWaiting w1"), h.calls)
        h.calls.clear()
        assertEquals("held", h.removeWaitingMessage("s1", Item.User("k", "t", SendStatus.Held, heldId = "h1")).exceptionOrNull()?.message)
        assertEquals(listOf("removeHeld s1 h1"), h.calls)
        unsupported(h.removeWaitingMessage("s1", Item.User("k", "t")))
    }

    @Test
    fun aHubCanBeDelegated() {
        val wrapped: Hub = object : Hub by hub {}
        assertEquals("Studio", wrapped.mac.name)
        assertEquals("[]", wrapped.scheduledJson())
    }

    @Test
    fun switchAsked_of_a409ConfirmSwitch() {
        val err = JSONObject().put("cause", "confirm_switch").put("sentence", "Switch now?").put("heading", "Switch agent")
            .put("caution", JSONArray().put(" loses context ").put("   ").put(42).put(JSONObject.NULL))
        val asked = SwitchAsked.of(ApiException(Problem.Server, 409, "confirm_switch", "Switch now?", error = err))!!
        assertEquals("Switch now?", asked.message)
        assertEquals("Switch agent", asked.title)
        assertEquals(listOf("loses context", "42"), asked.warning)
    }

    @Test
    fun switchAsked_of_withoutTitleOrWarning() {
        val bare = SwitchAsked.of(ApiException(Problem.Server, 409, "confirm_switch", null, error = JSONObject().put("cause", "confirm_switch")))!!
        assertEquals("", bare.message)
        assertNull(bare.title)
        assertEquals(emptyList<String>(), bare.warning)
        val blankTitle = SwitchAsked.of(ApiException(Problem.Server, 409, "confirm_switch", "m", error = JSONObject().put("heading", "  ").put("caution", "not a list")))!!
        assertNull(blankTitle.title)
        assertEquals(emptyList<String>(), blankTitle.warning)
        val noError = SwitchAsked.of(ApiException(Problem.Server, 409, "confirm_switch", "m"))!!
        assertNull(noError.title)
        assertEquals(emptyList<String>(), noError.warning)
    }

    @Test
    fun switchAsked_of_otherRefusals_isNull() {
        assertNull(SwitchAsked.of(ApiException(Problem.Server, 409, "conflict", "m")))
        assertNull(SwitchAsked.of(ApiException(Problem.Server, 400, "confirm_switch", "m")))
        assertNull(SwitchAsked.of(ApiException(Problem.Unreachable)))
    }

    @Test
    fun theSmallTypes() {
        assertEquals(LinkState.entries.map { it.name }, listOf("Connecting", "Connected", "Reconnecting", "Offline", "Unpaired"))
        assertEquals(Link(LinkState.Offline, null, null, false, null, null, null), Link(LinkState.Offline))
        assertNull(Link(LinkState.Offline).offer)
        val req = NewSessionRequest("/p", null, "go", null, null, "default")
        assertEquals("claude", req.agent)
        assertTrue(req.files.isEmpty())
        assertNull(req.effort)
        assertEquals("x", (DeferredTooOld("x") as HubException).message)
        assertEquals("starting", AgentStarting().message)
        assertEquals("p", TerminalBusy("m", "p").pending)
        assertEquals(Answer.AlwaysAs(AlwaysScope.Project, listOf("Bash(ls)")), Answer.AlwaysAs(AlwaysScope.Project, listOf("Bash(ls)")))
        assertEquals(ProviderModels(), ProviderModels())
    }
}
