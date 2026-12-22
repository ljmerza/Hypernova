package com.prudnikweb.hypernova.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.EnrolmentStore
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.BOX_TAG
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * "All servers" in the Sessions list: every paired server's sessions in the phone's four groups, each row naming its server,
 * and what a row does going to its own server, through the real screen and two [FakeDaemon]s over mutual TLS. Both servers have a
 * session `s1` and an approval `a1`, as two servers may: nothing here can go to the wrong one and look right.
 */
@OptIn(ExperimentalTestApi::class)
class AllServersTest {
    private lateinit var d: FakeDaemon
    private lateinit var e: FakeDaemon

    private val billing = "Fix billing"
    private val invoices = "Ship the invoices"
    private val oldChat = "Old chat"
    private val docs = "Write docs"
    private val release = "Plan release"

    private fun project(p: String) = JSONObject().put("location", p).put("handle", p.substringAfterLast('/')).put("recentTime", 2_000).put("chatCount", 1)

    private fun ask(command: String) = approval("a1", "s1", summary = "Bash: $command") { put("function", "Bash").put("toolArgs", JSONObject().put("command", command)) }

    private fun started(title: String) = JSONObject().put("chat", session("n1", state = "busy", title = title) { put("workspaceName", "atlas-site") })

    @Before fun fresh() {
        DesktopRig.reset()
        ChatDefaults.typed = ""
        platform.storage.prefs("hypernova").edit().clear().apply()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(
                session("s1", state = "your_turn", title = billing) { put("workspaceName", "invoices") },
                session("s2", state = "resting", title = invoices) { put("workspaceName", "invoices").put("reviewPrCount", 2) },
                session("s4", state = "resting", title = oldChat) { put("workspaceName", "invoices") },
            ),
            approvals = listOf(ask("npm run db:migrate")),
        ) {
            put("workspaces", JSONArray().put(project("/home/dev/invoices")))
            put("workspacesBase", "/home/dev")
        }
        e = FakeDaemon("atlas", lan = true)
        e.snapshot = snapshot(
            "atlas",
            sessions = listOf(
                session("s1", state = "your_turn", title = docs) { put("workspaceName", "atlas-site") },
                session("s3", state = "busy", title = release) { put("workspaceName", "atlas-site") },
            ),
            approvals = listOf(ask("npm run build")),
        ) {
            put("workspaces", JSONArray().put(project("/home/dev/atlas-site")))
            put("workspacesBase", "/home/dev")
        }
    }

    @After fun tearDown() {
        main { Kernel.activeId?.let(Kernel::switchTo) }
        DesktopRig.reset()
        d.close()
        e.close()
    }

    private fun ComposeUiTest.up(shell: Shell = DesktopRig.shell) {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        pairedWith(e)
        until("two servers with their sessions") { Kernel.everyHub.size == 2 && Kernel.everyHub.all { it.second.chats.isNotEmpty() } }
        waitForIdle()
    }

    /** The pill that says every server, beside the server pills: the same one Statistics and Scheduled have. */
    private fun ComposeUiTest.allPill() = onNode(hasText(Ui.servers_all.text()) and hasClickAction())

    /** A server's pill: its name, and how many need you beside it. Not a row of the list. */
    private fun ComposeUiTest.serverPill(name: String) =
        onNode(hasText(name, substring = true) and hasClickAction() and !hasAnyAncestor(hasTestTag(LIST_TAG)))

    private fun ComposeUiTest.showAll() {
        allPill().performClick()
        waitForIdle()
    }

    /** A row of the list with its server's name on it. */
    private fun ComposeUiTest.rowOn(name: String, server: String) = onNode(hasText(name) and hasText(server) and hasAnyAncestor(hasTestTag(LIST_TAG)))

    private fun ComposeUiTest.menuOn(name: String) {
        row(name).performMouseInput { rightClick(center) }
        waitForIdle()
    }

    private fun title(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, text)

    // ─── The list ───

    @Test fun allServersShowsBothServersSessionsInTheFourGroupsEachNamingItsServer() = runDesktopComposeUiTest(1200, 1500) {
        up()
        // One server on screen at first: the one paired last.
        row(docs).assertExists()
        row(billing).assertDoesNotExist()
        showAll()
        rowOn(billing, "vega").assertExists()
        rowOn(invoices, "vega").assertExists()
        rowOn(oldChat, "vega").assertExists()
        rowOn(docs, "atlas").assertExists()
        rowOn(release, "atlas").assertExists()
        // The phone's groups, each server's sessions together under them.
        for (group in listOf(Ui.group_review, Ui.group_needs, Ui.group_working, Ui.group_done)) {
            onAllNodesWithText(group.text()).assertCountEquals(1)
        }
        val top = { name: String -> row(name).getBoundsInRoot().top }
        assertTrue("review, then needs input", top(invoices) < top(billing) && top(invoices) < top(docs))
        assertTrue("needs input, then working", top(billing) < top(release) && top(docs) < top(release))
        assertTrue("working, then completed", top(release) < top(oldChat))
        render("all-servers-groups")
    }

    @Test fun theWordForAServerThatIsntLinkedIsThePhones() {
        // The phone's tag (Str.servers_tag_offline): the server's name and "offline". A link that has really been cut takes a minute or more here.
        assertEquals("atlas offline", serverTag("atlas", live = false))
        assertEquals("atlas", serverTag("atlas", live = true))
    }

    // ─── A row ───

    @Test fun aRowOfTheSecondServerOpensAndAllowReachesOnlyThatServer() = runDesktopComposeUiTest(1200, 1500) {
        e.ok("POST", "/api/permits/a1")
        d.ok("POST", "/api/permits/a1")
        up()
        showAll()
        choose(docs)
        onNodeWithText("$ npm run build").assertExists()
        onAllNodesWithText("$ npm run db:migrate").assertCountEquals(0)
        onNodeWithText(Ui.let.text()).performClick()
        until("the answer") { e.count("POST", "/api/permits/a1") == 1 }
        assertEquals("grant", e.calls("POST", "/api/permits/a1").last().json.getString("verdict"))
        assertEquals("with atlas's own token", "Bearer device-token-atlas", e.calls("POST", "/api/permits/a1").last().auth)
        assertEquals("nothing for vega", 0, d.count("POST", "/api/permits/a1"))
        // All servers is still what's shown.
        rowOn(billing, "vega").assertExists()
    }

    @Test fun theMenuOfARowRenamesOnItsOwnServer() = runDesktopComposeUiTest(1200, 1500) {
        e.ok("POST", "/api/chats/s1/retitle", JSONObject().put("chat", session("s1", state = "your_turn", title = "Write the docs")))
        up()
        showAll()
        menuOn(docs)
        onNode(hasText(DesktopStrings.getString(Str.session_rename)) and hasClickAction() and hasAnyAncestor(title(docs))).performClick()
        waitForIdle()
        val box = onNode(hasSetTextAction() and androidx.compose.ui.test.hasContentDescription(DesktopStrings.getString(Str.session_name)))
        box.performTextClearance()
        box.performTextInput("Write the docs")
        onNodeWithText(DesktopStrings.getString(Str.store)).performClick()
        until("the rename") { e.count("POST", "/api/chats/s1/retitle") == 1 }
        assertEquals("nothing for vega", 0, d.count("POST", "/api/chats/s1/retitle"))
        until("the new name") { Kernel.everyHub.first { it.first.name == "atlas" }.second.chat("s1")?.name == "Write the docs" }
        assertEquals("vega's s1 keeps its name", billing, Kernel.everyHub.first { it.first.name == "vega" }.second.chat("s1")?.name)
    }

    // ─── New session ───

    @Test fun newSessionAsksWhichServerFirstAndStartsOnTheOneChosen() = runDesktopComposeUiTest(1200, 1500) {
        e.ok("POST", "/api/chats", started("Docs, again"))
        d.ok("POST", "/api/chats", started("Wrong one"))
        up()
        showAll()
        onNodeWithText(Ui.fresh_chat.text()).performClick()
        waitForIdle()
        // Which server, in a small box: each server by name, and nothing of a form yet.
        val which = title(DesktopStrings.getString(Str.servers_new_on))
        onNode(which).assertExists()
        onNode(hasText("vega") and hasAnyAncestor(which)).assertExists()
        onNode(hasText("atlas") and hasAnyAncestor(which)).assertExists()
        inPane("~/atlas-site").assertDoesNotExist()
        render("all-servers-new-session-asks")
        onNode(hasText("atlas") and hasAnyAncestor(which)).performClick()
        waitForIdle()
        until("atlas's form") { runCatching { inPane("~/atlas-site").assertExists() }.isSuccess }
        onAllNodes(which).assertCountEquals(0)
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(com.prudnikweb.hypernova.desktop.ui.PANE_TAG)) and !hasTestTag(BOX_TAG)).performTextInput("Write the docs again")
        waitForIdle()
        inPane(Ui.begin.text()).performClick()
        until("it started") { e.count("POST", "/api/chats") == 1 }
        assertEquals("nothing for vega", 0, d.count("POST", "/api/chats"))
    }

    // ─── Choosing and keeping it ───

    @Test fun choosingOneServerAgainShowsOnlyItsSessions() = runDesktopComposeUiTest(1200, 1500) {
        up()
        showAll()
        rowOn(docs, "atlas").assertExists()
        serverPill("vega").performClick()
        waitForIdle()
        row(billing).assertExists()
        row(docs).assertDoesNotExist()
        // One server's list names no server on its rows.
        onAllNodes(hasText("vega") and hasAnyAncestor(hasTestTag(LIST_TAG))).assertCountEquals(0)
        allPill().performClick()
        waitForIdle()
        rowOn(docs, "atlas").assertExists()
    }

    @Test fun theChoiceIsKeptAndTheWindowOpenedAgainStillShowsAllServers() = runDesktopComposeUiTest(1200, 1500) {
        var window by mutableStateOf(DesktopRig.shell)
        setContent { RootScreen(window, reduced = true) }
        pairedWith(d)
        pairedWith(e)
        until("two servers with their sessions") { Kernel.everyHub.size == 2 && Kernel.everyHub.all { it.second.chats.isNotEmpty() } }
        waitForIdle()
        showAll()
        // What the next start reads, kept where the phone keeps it.
        assertTrue("kept", EnrolmentStore(platform.storage).servers.all)
        // A window opened again: a shell with nothing in it but what was kept.
        window = Shell(platform)
        waitForIdle()
        rowOn(billing, "vega").assertExists()
        rowOn(docs, "atlas").assertExists()
        allPill().assertIsSelected()
        // And choosing a server is kept as well.
        serverPill("vega").performClick()
        waitForIdle()
        assertTrue("not kept as All", !EnrolmentStore(platform.storage).servers.all)
    }

    // ─── What counts what needs you ───

    @Test fun theTitleCountsWhatNeedsYouOnEveryServer() = runDesktopComposeUiTest(1200, 1500) {
        up()
        showAll()
        until("both asks counted") { Kernel.statuses.sumOf { it.needsYou } == 2 }
        assertEquals("(2) $APP_NAME", windowTitle(Kernel.statuses.sumOf { it.needsYou }))
    }

    // ─── Drawn ───

    private fun ComposeUiTest.shot(name: String) {
        up()
        showAll()
        choose(docs)
        render(name)
    }

    @Test fun drawnWide() = runDesktopComposeUiTest(1600, 900) { shot("all-servers-1600x900") }

    @Test fun drawnOrdinary() = runDesktopComposeUiTest(1200, 800) { shot("all-servers-1200x800") }

    @Test fun drawnNarrow() = runDesktopComposeUiTest(600, 700) {
        up()
        showAll()
        render("all-servers-600x700")
        choose(docs)
        render("all-servers-600x700-open")
    }
}
