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
open class LinkSmallHub : Station {
    val theSession = Chat("aa", "s1", "One", "proj", ChatState.Resting, "opus", "default", "", 0L, workFolder = "/home/me/proj")
    override val computer = Computer("Studio", true, Computer.OVER_REMOTE)
    override val reach = Reach(ReachState.Open)
    override val allowance = Allowance(0f, 0f, 0L, 0L)
    override val chats = listOf(theSession)
    override val workspaces = emptyList<Workspace>()
    override val workspacesRoot: String? = null
    override val backends = emptyList<BackendInfo>()
    override fun chat(id: String): Chat? = chats.find { it.ref == id }
    override fun posts(id: String): List<Post> = emptyList()
    override fun takeReveal(s: Chat): Boolean = false
    override suspend fun deliver(sessionId: String, text: String, files: List<Enclosure>, replace: Boolean): Result<String> = Result.success("sent")
    override suspend fun transfer(file: Transfer): Result<Enclosure> = Result.failure(IllegalStateException())
    override suspend fun changeMode(sessionId: String, mode: String): Result<Boolean> = Result.success(true)
    override fun halt(sessionId: String) {}
    override suspend fun carryOn(sessionId: String): Result<String> = Result.success("r")
    override fun settle(sessionId: String, item: Post.Permit, answer: Ruling) {}
    override suspend fun begin(req: ChatOrder): Result<String> = Result.success("new")
    override suspend fun documents(path: String): Result<FolderPage> = Result.success(FolderPage(path, emptyList(), false, 0))
    override suspend fun document(path: String): Result<OpenedFile> = Result.failure(IllegalStateException())
    override suspend fun openPage(path: String?, port: Int?): Result<String> = Result.success("p")
    override suspend fun saveBackend(id: String?, input: BackendForm): Result<BackendStored> = Result.failure(IllegalStateException())
    override suspend fun deleteBackend(id: String): Result<Unit> = Result.success(Unit)
    override suspend fun qaList(): Result<String> = Result.success("[]")
}

class HubInterfaceTest {
    private val hub = LinkSmallHub()

    private fun <T> unsupported(r: Result<T>) {
        assertTrue("$r", r.exceptionOrNull() is UnsupportedOperationException)
    }

    @Test
    fun theSimpleMembers_haveTheirDefaults() = runBlocking {
        val h: Station = hub
        assertNull(h.replacedBy("s1"))
        assertNull(h.postsTrouble("s1"))
        assertNull(h.approval("s1"))
        assertNull(h.appUpgrade)
        assertNull(h.codex)
        assertNull(h.claude)
        assertSame(ChatTimes.Empty, h.chatTimes("s1"))
        assertFalse(h.fetchingPosts("s1"))
        assertFalse(h.hasOlder("s1"))
        assertFalse(h.fetchingOlder("s1"))
        assertFalse(h.delivering("s1"))
        assertFalse(h.editPending("w", "x"))
        assertFalse(h.answerApproval("a", Ruling.Grant))
        assertEquals(0, h.pendingCount("s1"))
        assertEquals(0, h.heldCount("s1"))
        assertEquals(0, h.agentSettingsVersion)
        h.refetchPosts("s1"); h.fetchOlder("s1"); h.viewed("s1"); h.removePending("w")
        h.cancelWaitingEdit(WaitingEdit("s1", "x")); h.tryAgain(); h.inView(true); h.shut()
        assertSame(WorkerBoard.Nothing, h.workers("s1"))
        assertTrue(h.pending("s1").isEmpty())
        assertTrue(h.strayPrompts().isEmpty())
        assertTrue(h.waitingAsks("s1").isEmpty())
        assertTrue(h.alerts.toList().isEmpty())
        assertSame(Identity.Fine, h.identity)
        assertEquals("[]", h.deferredJson("s1"))
        assertEquals("[]", h.scheduledJson())
        assertEquals(Fetched.TooOld, h.activityReport(Period.Week))
    }

    @Test
    fun theSuspendMembers_haveTheirDefaults() = runBlocking {
        val h: Station = hub
        assertEquals(emptyList<Any>(), h.shortcuts(null).getOrThrow())
        assertEquals(emptyList<Any>(), h.llms().getOrThrow())
        assertEquals(emptyList<Any>(), h.codexLlms(true).getOrThrow())
        assertEquals(emptyList<Any>(), h.blocked("s1").getOrThrow())
        assertTrue(h.aside("s1").isSuccess && h.aside("s1").getOrNull() == null)
        assertTrue(h.searchHistory("q").isSuccess && h.searchHistory("q").getOrNull() == null)
        assertEquals(Unit, h.checkIdentity().getOrThrow())
        assertEquals(Unit, h.abandonLogIn().getOrThrow())
        assertTrue(h.sendClientLog(Transfer("log", "text/plain", 0) {}).exceptionOrNull() is ClientLogTooOld)

        val up = Transfer("f", "text/plain", 0) {}
        unsupported(h.workerPosts("s1", "a"))
        unsupported(h.startFromPending("w"))
        unsupported(h.editHeld("s1", "h", "x"))
        unsupported(h.removeHeld("s1", "h"))
        unsupported(h.askAside("s1", "q"))
        unsupported(h.permissionRules("s1"))
        unsupported(h.pickInDialog("s1", "m", 1))
        unsupported(h.menuStep("s1", "m"))
        unsupported(h.changeLlm("s1", "opus"))
        unsupported(h.setEffort("s1", "high"))
        unsupported(h.allowSeveral("s1", listOf("a")))
        unsupported(h.renameSession("s1", "n"))
        unsupported(h.stopSession("s1"))
        unsupported(h.deleteSession("s1"))
        unsupported(h.respawnSession("s1"))
        unsupported(h.restartSession("s1"))
        unsupported(h.respawnOutdated(listOf("s1")))
        unsupported(h.folders(null))
        unsupported(h.fetch("/x", File("build/tmp/never"), null, {}, { _, _ -> }))
        unsupported(h.tty("s1"))
        unsupported(h.openOnComputer("s1"))
        unsupported(h.logIn(true))
        unsupported(h.sendLogInCode("123"))
        unsupported(h.moveBackend("s1", "p"))
        unsupported(h.keepGoing("s1", true))
        unsupported(h.goOnAfterCap("s1"))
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
        unsupported(h.checkBackend("p"))
        unsupported(h.checkNewBackend("k", null, null, null))
        unsupported(h.allowBeyondWorkspaces(true))
        unsupported(h.setAutoUpdate(true))
        unsupported(h.setServerDebug(true))
        unsupported(h.setClaudeAgents(true))
        unsupported(h.setLoginContinue(true))
        unsupported(h.switchCodex(true))
        unsupported(h.changeCodexLlm("s1", null, null))
        unsupported(h.moveDryRun("s1", "codex", "c"))
        unsupported(h.moveEngine("s1", "codex", "t", null, null, null))
        unsupported(h.retryBlocked("s1", "b"))
        unsupported(h.dismissBlocked("s1", "b"))
        assertTrue(h.transfer(up).isFailure) // abstract: the test hub's own
    }

    @Test
    fun reopen_isUnsupportedByDefault() = runBlocking {
        val h: Station = hub
        val r = h.reopen("s1")
        assertTrue(r.isFailure)
        assertTrue("$r", r.exceptionOrNull() is UnsupportedOperationException)
        // A new exception each time, and resume is still the test hub's own.
        assertTrue(r.exceptionOrNull() !== h.reopen("s1").exceptionOrNull())
        assertEquals("r", h.carryOn("s1").getOrThrow())
    }

    @Test
    fun agentTranscript_isItemsBuildOfTheEvents() {
        val events = listOf<PostRecord>(
            PostRecord.Mine("e1", 1_000L, "look at this"),
            PostRecord.Reply("e2", 2_000L, "looking", stillComing = false),
        )
        val got = hub.workerTranscript("s1", "ag", events)
        val want = Posts.assemble(events, emptyMap(), emptyMap(), emptyMap(), "s1", "/home/me/proj", System.currentTimeMillis(), active = false, board = WorkerBoard.Nothing, orphans = false)
        assertEquals(want, got)
        assertTrue(got.isNotEmpty())

        // With the agent on the board and running: active, and the board passed along.
        val agent = WorkerRecord("ag", "s1", "tu1", null, null, null, "Explore", "general", null, false, "in_flight", null, 0L, null, 0L, null, null, null)
        val boarded = object : LinkSmallHub() {
            override fun workers(sessionId: String) = WorkerBoard(mapOf("ag" to agent), emptyMap())
        }
        val board = boarded.workers("s1")
        val got2 = boarded.workerTranscript("s1", "ag", events)
        val want2 = Posts.assemble(events, emptyMap(), emptyMap(), emptyMap(), "s1", "/home/me/proj", System.currentTimeMillis(), active = true, board = board, orphans = false)
        assertEquals(want2, got2)
        // An unknown session: no cwd.
        val want3 = Posts.assemble(events, emptyMap(), emptyMap(), emptyMap(), "zz", null, System.currentTimeMillis(), active = false, board = WorkerBoard.Nothing, orphans = false)
        assertEquals(want3, hub.workerTranscript("zz", "ag", events))
    }

    /** A hub that records what the waiting-edit defaults call. */
    private class EditingHub(private val editOk: Boolean) : LinkSmallHub() {
        val calls = ArrayList<String>()
        override fun editPending(waitingId: String, text: String): Boolean { calls += "editWaiting $waitingId [$text]"; return editOk }
        override suspend fun editHeld(sessionId: String, heldId: String, text: String): Result<Unit> { calls += "editHeld $sessionId $heldId [$text]"; return Result.success(Unit) }
        override fun removePending(waitingId: String) { calls += "removeWaiting $waitingId" }
        override suspend fun removeHeld(sessionId: String, heldId: String): Result<Unit> { calls += "removeHeld $sessionId $heldId"; return Result.failure(StationException("held")) }
    }

    @Test
    fun openWaitingEdit_describesTheRow() = runBlocking {
        val file = Enclosure("/f.png", "f.png", "image/png", 3)
        val waiting = Post.Mine("waiting:w1", "hello", Delivery.AwaitingComputer, listOf(file), pendingId = "w1")
        assertEquals(WaitingEdit("s1", "hello", waitingId = "w1", heldId = null, emptyOk = true), hub.openWaitingEdit("s1", waiting).getOrThrow())
        val noFiles = Post.Mine("waiting:w2", "hi", Delivery.AwaitingComputer, pendingId = "w2")
        assertEquals(WaitingEdit("s1", "hi", waitingId = "w2"), hub.openWaitingEdit("s1", noFiles).getOrThrow())
        val held = Post.Mine("held:h1", "later", Delivery.Held, listOf(file), heldId = "h1")
        assertEquals(WaitingEdit("s1", "later", heldId = "h1", emptyOk = false), hub.openWaitingEdit("s1", held).getOrThrow())
    }

    @Test
    fun saveWaitingEdit_goesToTheWaitingOrHeldPrompt() = runBlocking {
        val ok = EditingHub(editOk = true)
        assertTrue(ok.saveWaitingEdit(WaitingEdit("s1", "a", waitingId = "w1", heldId = "h1"), " new ").isSuccess)
        assertEquals(listOf("editWaiting w1 [ new ]"), ok.calls)
        val refused = EditingHub(editOk = false)
        val r = refused.saveWaitingEdit(WaitingEdit("s1", "a", waitingId = "w1"), "x")
        assertEquals(StationException::class.java, r.exceptionOrNull()?.javaClass)
        assertEquals("", r.exceptionOrNull()?.message)
        val held = EditingHub(editOk = true)
        assertTrue(held.saveWaitingEdit(WaitingEdit("s1", "a", heldId = "h1"), "  trimmed \n").isSuccess)
        assertEquals(listOf("editHeld s1 h1 [trimmed]"), held.calls)
        unsupported(held.saveWaitingEdit(WaitingEdit("s1", "a"), "x"))
    }

    @Test
    fun removeWaitingMessage_goesToTheWaitingOrHeldPrompt() = runBlocking {
        val h = EditingHub(editOk = true)
        assertTrue(h.removeWaitingMessage("s1", Post.Mine("k", "t", Delivery.AwaitingComputer, pendingId = "w1", heldId = "h1")).isSuccess)
        assertEquals(listOf("removeWaiting w1"), h.calls)
        h.calls.clear()
        assertEquals("held", h.removeWaitingMessage("s1", Post.Mine("k", "t", Delivery.Held, heldId = "h1")).exceptionOrNull()?.message)
        assertEquals(listOf("removeHeld s1 h1"), h.calls)
        unsupported(h.removeWaitingMessage("s1", Post.Mine("k", "t")))
    }

    @Test
    fun aHubCanBeDelegated() {
        val wrapped: Station = object : Station by hub {}
        assertEquals("Studio", wrapped.computer.name)
        assertEquals("[]", wrapped.scheduledJson())
    }

    @Test
    fun switchAsked_of_a409ConfirmSwitch() {
        val err = JSONObject().put("cause", "confirm_switch").put("sentence", "Switch now?").put("heading", "Switch agent")
            .put("caution", JSONArray().put(" loses context ").put("   ").put(42).put(JSONObject.NULL))
        val asked = SwitchAsked.of(CallerException(Issue.HostFault, 409, "confirm_switch", "Switch now?", trouble = err))!!
        assertEquals("Switch now?", asked.message)
        assertEquals("Switch agent", asked.title)
        assertEquals(listOf("loses context", "42"), asked.warning)
    }

    @Test
    fun switchAsked_of_withoutTitleOrWarning() {
        val bare = SwitchAsked.of(CallerException(Issue.HostFault, 409, "confirm_switch", null, trouble = JSONObject().put("cause", "confirm_switch")))!!
        assertEquals("", bare.message)
        assertNull(bare.title)
        assertEquals(emptyList<String>(), bare.warning)
        val blankTitle = SwitchAsked.of(CallerException(Issue.HostFault, 409, "confirm_switch", "m", trouble = JSONObject().put("heading", "  ").put("caution", "not a list")))!!
        assertNull(blankTitle.title)
        assertEquals(emptyList<String>(), blankTitle.warning)
        val noError = SwitchAsked.of(CallerException(Issue.HostFault, 409, "confirm_switch", "m"))!!
        assertNull(noError.title)
        assertEquals(emptyList<String>(), noError.warning)
    }

    @Test
    fun switchAsked_of_otherRefusals_isNull() {
        assertNull(SwitchAsked.of(CallerException(Issue.HostFault, 409, "conflict", "m")))
        assertNull(SwitchAsked.of(CallerException(Issue.HostFault, 400, "confirm_switch", "m")))
        assertNull(SwitchAsked.of(CallerException(Issue.NoRoute)))
    }

    @Test
    fun theSmallTypes() {
        assertEquals(ReachState.entries.map { it.name }, listOf("Opening", "Open", "Reopening", "Cut", "Unenrolled"))
        assertEquals(Reach(ReachState.Cut, null, null, false, null, null, null), Reach(ReachState.Cut))
        assertNull(Reach(ReachState.Cut).offer)
        val req = ChatOrder("/p", null, "go", null, null, "default")
        assertEquals("claude", req.engine)
        assertTrue(req.documents.isEmpty())
        assertNull(req.depth)
        assertEquals("x", (DeferredTooOld("x") as StationException).message)
        assertEquals("starting", AgentStarting().message)
        assertEquals("p", TtyBusy("m", "p").unsentText)
        assertEquals(Ruling.AlwaysAs(AlwaysScope.Project, listOf("Bash(ls)")), Ruling.AlwaysAs(AlwaysScope.Project, listOf("Bash(ls)")))
        assertEquals(BackendLlms(), BackendLlms())
    }
}
