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

    /** The server's refusal of a start in a folder Claude Code hasn't trusted, as CHANGE-12.md gives it. */
    private val untrustedJson = """
        {"refusal": {"cause": "folder_untrusted",
          "sentence": "Claude Code hasn’t been told to trust this folder yet, so it won’t start a session in it in the background.",
          "directory": "/tmp/hn/untrusted-notes",
          "caution": ["Quick safety check: Is this a project you created or one you trust? (Like your own code, a well-known open source project, or work from your team). If not, take a moment to review what's in this folder first.",
                      "Claude Code'll be able to read, edit, and execute files here."]}}
    """.trimIndent()

    private fun untrusted(fields: JSONObject.() -> Unit): CallerException {
        val err = JSONObject().put("cause", "folder_untrusted").put("sentence", "Trust it?").put("directory", "/w/notes")
        err.fields()
        return Caller.refusalOf(409, JSONObject().put("refusal", err).toString())
    }

    @Test
    fun `change 12 - the server's folder_untrusted refusal reads as the trust question`() {
        val asked = FolderTrustAsked.of(Caller.refusalOf(409, untrustedJson))!!
        assertEquals("/tmp/hn/untrusted-notes", asked.folder)
        assertEquals(
            listOf(
                "Quick safety check: Is this a project you created or one you trust? (Like your own code, a well-known open source project, or work from your team). If not, take a moment to review what's in this folder first.",
                "Claude Code'll be able to read, edit, and execute files here.",
            ),
            asked.words,
        )
        assertEquals(
            "Claude Code hasn’t been told to trust this folder yet, so it won’t start a session in it in the background.",
            asked.message,
        )
        assertTrue((asked as Exception) is StationException)
    }

    @Test
    fun `change 12 - a folder is kept as the server named it, not trimmed`() {
        assertEquals("  /w/with spaces ", FolderTrustAsked.of(untrusted { put("directory", "  /w/with spaces ") })!!.folder)
    }

    @Test
    fun `change 12 - a refusal that isn't the trust question gives null`() {
        assertNull(FolderTrustAsked.of(untrusted { put("cause", "confirm_switch") }))
        assertNull(FolderTrustAsked.of(Caller.refusalOf(400, untrustedJson)))
        assertNull(FolderTrustAsked.of(Caller.refusalOf(500, untrustedJson)))
        assertNull(FolderTrustAsked.of(untrusted { remove("directory") }))
        assertNull(FolderTrustAsked.of(untrusted { put("directory", "") }))
        assertNull(FolderTrustAsked.of(untrusted { put("directory", "   ") }))
        assertNull(FolderTrustAsked.of(untrusted { put("directory", 42) }))
        assertNull(FolderTrustAsked.of(untrusted { put("directory", JSONObject.NULL) }))
        assertNull(FolderTrustAsked.of(untrusted { put("directory", JSONArray().put("/w/notes")) }))
        assertNull(FolderTrustAsked.of(CallerException(Issue.NoRoute)))
        assertNull(FolderTrustAsked.of(CallerException(Issue.HostFault, 409, "folder_untrusted", "m")))
        // A confirm_switch refusal is still SwitchAsked's, and the trust question isn't.
        assertNull(SwitchAsked.of(Caller.refusalOf(409, untrustedJson)))
    }

    @Test
    fun `change 12 - the words are only caution's strings that aren't blank, trimmed`() {
        val none = FolderTrustAsked.of(untrusted { remove("caution") })!!
        assertEquals(emptyList<String>(), none.words)
        assertEquals("/w/notes", none.folder)
        assertEquals("Trust it?", none.message)
        assertEquals(emptyList<String>(), FolderTrustAsked.of(untrusted { put("caution", "read the folder first") })!!.words)
        assertEquals(emptyList<String>(), FolderTrustAsked.of(untrusted { put("caution", JSONObject().put("a", "b")) })!!.words)
        assertEquals(emptyList<String>(), FolderTrustAsked.of(untrusted { put("caution", JSONObject.NULL) })!!.words)
        val mixed = FolderTrustAsked.of(untrusted {
            put(
                "caution",
                JSONArray().put("  first  ").put("").put("   ").put(42).put(true).put(JSONObject.NULL)
                    .put(JSONObject().put("x", "y")).put(JSONArray().put("z")).put("\tsecond\n"),
            )
        })!!
        assertEquals(listOf("first", "second"), mixed.words)
        val noSentence = FolderTrustAsked.of(untrusted { remove("sentence") })!!
        assertEquals("", noSentence.message)
    }

    @Test
    fun `change 12 - yes is the same start again in the refusal's folder, trusting it`() {
        val file = Enclosure("/up/a.png", "a.png", "image/png", 3L)
        val start = ChatOrder(
            workspacePath = null,
            createWorkspace = "notes",
            firstWords = "hello",
            backendRef = "prov",
            llm = "opus",
            askMode = "plan",
            documents = listOf(file),
            engine = "codex",
            depth = "high",
        )
        assertNull(start.trustWorkspace)
        val asked = FolderTrustAsked.of(Caller.refusalOf(409, untrustedJson))!!
        val again = asked.yes(start)
        assertEquals("/tmp/hn/untrusted-notes", again.workspacePath)
        assertNull(again.createWorkspace)
        assertEquals("/tmp/hn/untrusted-notes", again.trustWorkspace)
        assertEquals(
            start.copy(workspacePath = "/tmp/hn/untrusted-notes", createWorkspace = null, trustWorkspace = "/tmp/hn/untrusted-notes"),
            again,
        )
        assertEquals("hello", again.firstWords)
        assertEquals("prov", again.backendRef)
        assertEquals("opus", again.llm)
        assertEquals("plan", again.askMode)
        assertEquals(listOf(file), again.documents)
        assertEquals("codex", again.engine)
        assertEquals("high", again.depth)
        // A start in an existing folder: the folder becomes the server's, as it named it.
        val existing = ChatOrder("/tmp/hn/untrusted-notes", null, "go", null, null, "default")
        assertEquals(
            ChatOrder("/tmp/hn/untrusted-notes", null, "go", null, null, "default", trustWorkspace = "/tmp/hn/untrusted-notes"),
            asked.yes(existing),
        )
        // The start itself isn't changed.
        assertEquals("notes", start.createWorkspace)
        assertNull(start.trustWorkspace)
    }

    @Test
    fun `change 12 - a ChatOrder made without trustWorkspace has null`() {
        assertNull(ChatOrder("/p", null, "go", null, null, "default").trustWorkspace)
        assertNull(ChatOrder("/p", null, "go", null, null, "default", emptyList(), "claude", null).trustWorkspace)
        assertEquals("/p", ChatOrder("/p", null, "go", null, null, "default", emptyList(), "claude", null, "/p").trustWorkspace)
    }

    @Test
    fun `change 13 - an order built without isolated has null and equals the order as built before`() {
        val file = Enclosure("/up/a.png", "a.png", "image/png", 3L)
        // Built as every caller built it before change 13: positionally with every earlier property, and by name.
        val positional = ChatOrder("/p", null, "go", "prov", "opus", "plan", listOf(file), "codex", "high", "/p")
        val named = ChatOrder(
            workspacePath = "/p",
            createWorkspace = null,
            firstWords = "go",
            backendRef = "prov",
            llm = "opus",
            askMode = "plan",
            documents = listOf(file),
            engine = "codex",
            depth = "high",
            trustWorkspace = "/p",
        )
        assertNull(positional.isolated)
        assertNull(named.isolated)
        assertEquals(positional, named)
        assertEquals(positional.hashCode(), named.hashCode())
        assertEquals(named, ChatOrder("/p", null, "go", "prov", "opus", "plan", listOf(file), "codex", "high", "/p", null))
        // The shortest form callers use still compiles and leaves it null.
        assertNull(ChatOrder("/p", null, "go", null, null, "default").isolated)
    }

    @Test
    fun `change 13 - an order built with an IsolatedAsk keeps it, a copy keeps it, and it counts for equality`() {
        val ask = IsolatedAsk(Isolation.LAN, listOf(IsolatedFolder("/data/shared", true), IsolatedFolder("/data/ref", false)))
        val plain = ChatOrder("/p", null, "go", null, null, "default")
        val isolated = ChatOrder("/p", null, "go", null, null, "default", isolated = ask)
        assertEquals(ask, isolated.isolated)
        assertEquals(ask, ChatOrder("/p", null, "go", null, null, "default", emptyList(), "claude", null, null, ask).isolated)
        // A copy keeps it, whatever else it changes.
        assertEquals(ask, isolated.copy().isolated)
        assertEquals(ask, isolated.copy(firstWords = "again", trustWorkspace = "/p").isolated)
        assertEquals(isolated, isolated.copy())
        // Orders that differ only in it aren't equal.
        assertFalse(plain == isolated)
        assertFalse(isolated == plain.copy(isolated = IsolatedAsk()))
        assertFalse(isolated == plain.copy(isolated = ask.copy(network = Isolation.INTERNET)))
        assertEquals(isolated, plain.copy(isolated = ask))
        assertNull(isolated.copy(isolated = null).isolated)
        assertEquals(plain, isolated.copy(isolated = null))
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
