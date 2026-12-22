package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.msg
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Scheduled on the desktop: the other mouse button on Start, and the page, through the real screens over mutual TLS. */
@OptIn(ExperimentalTestApi::class)
class ScheduledTest {
    private lateinit var d: FakeDaemon
    private var second: FakeDaemon? = null
    private val path = "/home/dev/invoices"

    private fun project(p: String) = JSONObject().put("location", p).put("handle", p.substringAfterLast('/')).put("recentTime", 2_000).put("chatCount", 1)

    private fun item(id: String, text: String, kind: String = "once", status: String = "queued_up", why: String? = null, folder: String = path, sessionId: String? = null, last: String? = null) = JSONObject()
        .put("ref", id).put("chatRef", sessionId ?: JSONObject.NULL).put("content", text).put("progress", status)
        .put("schedule", if (kind == "weekly") JSONObject().put("category", "weekly").put("weekPattern", JSONArray(listOf(1, 2, 3))).put("clock", "09:00") else JSONObject().put("category", "once").put("moment", System.currentTimeMillis() + 3_600_000))
        .put("dueTime", System.currentTimeMillis() + 3_600_000).put("madeTime", 1).put("revisedTime", 1).put("because", why ?: JSONObject.NULL)
        .put("startChat", if (sessionId != null) JSONObject.NULL else JSONObject().put("directory", folder).put("engine", "claude").put("askMode", JSONObject.NULL).put("heading", JSONObject.NULL))
        .put("lastChatRef", last ?: JSONObject.NULL).put("documents", JSONArray())

    private fun answers(on: FakeDaemon, vararg items: JSONObject) = on.on("GET", "/api/later") { json(200, JSONObject().put("scheduled", JSONArray(items.toList()))) }

    @Before fun fresh() {
        DesktopRig.reset()
        ChatDefaults.typed = ""
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "Old one"))) {
            put("workspaces", JSONArray().put(project(path)))
            put("workspacesBase", "/home/dev")
        }
        answers(d)
    }

    @After fun tearDown() {
        main { shell.statsAll = false }
        DesktopRig.reset()
        d.close()
        second?.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the session") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
    }

    private fun ComposeUiTest.seen(words: String) = until("\"$words\"") { onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.page() {
        main { shell.page = Page.Scheduled }
        waitForIdle()
    }

    @Test fun thePageGroupsItemsAndLiveUpdatesReachIt() = runDesktopComposeUiTest(1200, 900) {
        answers(d, item("h", "Fix it", status = "stalled", why = "capped"), item("r", "Daily check", kind = "weekly"), item("o", "One report"))
        up()
        page()
        seen("Needs you")
        seen("Repeating")
        seen("Once")
        seen("invoices")
        // The server changed: the feed has every item now.
        d.push(msg("later.changed") { put("scheduled", JSONArray().put(item("n", "A new one"))) })
        seen("A new one")
        until("the old ones to go") { onAllNodesWithText("Fix it").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun nothingScheduledSaysSo() = runDesktopComposeUiTest(1200, 900) {
        up()
        page()
        seen("Nothing is scheduled.")
    }

    @Test fun allServersListsEachOnesItems() = runDesktopComposeUiTest(1200, 900) {
        answers(d, item("a", "From vega"))
        val e = FakeDaemon("atlas", lan = true).also { second = it }
        e.snapshot = snapshot("atlas", sessions = emptyList())
        answers(e, item("b", "From atlas", folder = "/srv/atlas"))
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        pairedWith(e)
        until("two servers") { Kernel.statuses.size == 2 }
        waitForIdle()
        main {
            shell.page = Page.Scheduled
            shell.statsAll = true
        }
        seen("From vega")
        seen("From atlas")
    }

    @Test fun eachRowOpensTheDetailWithItsActions() = runDesktopComposeUiTest(1200, 900) {
        answers(d, item("a", "Do it"), item("r", "Daily", kind = "weekly", last = "s1"))
        for (route in listOf("POST /api/later/a/deliver-now", "PUT /api/later/a", "DELETE /api/later/a")) {
            val (method, p) = route.split(" ")
            d.ok(method, p, JSONObject().put("planned", item("a", "Do it")))
        }
        up()
        page()
        seen("Do it")
        onNodeWithText("Do it").performClick()
        waitForIdle()
        onNodeWithText("Start now").performClick()
        until("started now") { d.count("POST", "/api/later/a/deliver-now") == 1 }
        // Editing goes to its own route.
        onNode(hasSetTextAction()).performTextInput("Now ")
        waitForIdle()
        onNodeWithText("Save").performClick()
        until("edited") { d.count("PUT", "/api/later/a") == 1 }
        assertEquals("Now Do it", d.calls("PUT", "/api/later/a").last().json.getString("content"))
        // Change when, for a new-session item: no "When this finishes".
        onNodeWithText("Change when").performClick()
        waitForIdle()
        seen("Start later")
        assertTrue(onAllNodesWithText("When this finishes").fetchSemanticsNodes().isEmpty())
        onNodeWithText("Back").performClick()
        waitForIdle()
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        // Cancel asks first.
        onNodeWithText("Cancel it").performClick()
        waitForIdle()
        seen("Cancel this message?")
        onNodeWithText("Cancel it").performClick()
        until("cancelled") { d.count("DELETE", "/api/later/a") == 1 }
    }

    @Test fun aFailedOneIsTriedAgain() = runDesktopComposeUiTest(1200, 900) {
        answers(d, item("h", "Held one", status = "broke", why = "delivery_failed"))
        d.ok("POST", "/api/later/h/again", JSONObject().put("planned", item("h", "Held one")))
        up()
        page()
        seen("Held one")
        onNodeWithText("Held one").performClick()
        waitForIdle()
        onNodeWithText("Start it").performClick()
        until("retried") { d.count("POST", "/api/later/h/again") == 1 }
    }

    @Test fun aRefusalStaysInTheSheet() = runDesktopComposeUiTest(1200, 900) {
        answers(d, item("a", "Do it"))
        d.on("POST", "/api/later/a/deliver-now") { refusal(409, "in_flight", "That message is being sent right now.") }
        up()
        page()
        seen("Do it")
        onNodeWithText("Do it").performClick()
        waitForIdle()
        onNodeWithText("Start now").performClick()
        seen("That message is being sent right now.")
    }

    @Test fun openTheLastOneGoesToThatSession() = runDesktopComposeUiTest(1200, 900) {
        answers(d, item("r", "Daily", kind = "weekly", last = "s1"))
        up()
        page()
        seen("Daily")
        onNodeWithText("Daily").performClick()
        waitForIdle()
        onNodeWithText("Open the last one").performClick()
        waitForIdle()
        assertEquals(Page.Sessions, shell.page)
        assertEquals("s1", shell.chosen(Kernel.statuses.single().id))
    }

    // ── The other button on Start ──

    private fun ComposeUiTest.openForm() {
        main { shell.newSession = true }
        waitForIdle()
    }

    private fun ComposeUiTest.typed(words: String) {
        onNode(hasContentDescription(Ui.request.text())).performTextInput(words)
        waitForIdle()
    }

    private fun ComposeUiTest.chooser() {
        onNodeWithText(Ui.begin.text()).performMouseInput { rightClick(center) }
        waitForIdle()
    }

    @Test fun theOtherButtonOnStartPostsTheFormThenClosesIt() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/api/later", JSONObject().put("planned", item("n", "Run it")))
        up()
        openForm()
        typed("Run it")
        chooser()
        seen("Start later")
        assertTrue(onAllNodesWithText("When this finishes").fetchSemanticsNodes().isEmpty())
        onNodeWithText("When my limit resets").performClick()
        until("it's kept") { d.count("POST", "/api/later") == 1 }
        val body = d.calls("POST", "/api/later").last().json
        assertEquals("Run it", body.getString("content"))
        val ns = body.getJSONObject("startChat")
        assertEquals(path, ns.getString("directory"))
        assertEquals("claude", ns.getString("engine"))
        assertEquals("cap_hit", body.getJSONObject("schedule").getString("category"))
        assertFalse(body.has("chatRef"))
        assertFalse(body.has("confirmRun"))
        until("the form closes") { !shell.newSession }
    }

    @Test fun nothingWrittenOpensNoChooser() = runDesktopComposeUiTest(1200, 900) {
        up()
        openForm()
        chooser()
        assertTrue(onAllNodesWithText("Start later").fetchSemanticsNodes().isEmpty())
    }

    @Test fun aRefusalStaysAndTheFormStays() = runDesktopComposeUiTest(1200, 900) {
        d.on("POST", "/api/later") { refusal(409, "over_count", "Too many messages are waiting already. Cancel some first.") }
        up()
        openForm()
        typed("Run it")
        chooser()
        onNodeWithText("When my limit resets").performClick()
        seen("Too many messages are waiting already.")
        assertTrue(shell.newSession)
    }

    @Test fun aNewProjectIsMadeThenItsFolderIsScheduled() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "Old one"))) {
            put("workspaces", JSONArray())
            put("workspacesBase", "/home/dev")
        }
        d.ok("POST", "/api/workspaces", JSONObject().put("workspace", project("/home/dev/fresh")))
        d.ok("POST", "/api/later", JSONObject().put("planned", item("n", "Run it")))
        up()
        openForm()
        typed("Run it")
        // The new project's name is set through the folder page; here the sheet's default (a new project) needs one.
        onNodeWithText(Ui.starter_alter.text()).performClick()
        waitForIdle()
        onNodeWithText(Ui.fresh_workspace.text()).performClick()
        waitForIdle()
        // The list's search box is on screen too.
        onNode(hasSetTextAction() and !hasContentDescription(Ui.home_search.text())).performTextInput("fresh")
        waitForIdle()
        onNodeWithText(Ui.starter_employ_naming.text()).performClick()
        waitForIdle()
        chooser()
        onNodeWithText("When my limit resets").performClick()
        until("it's kept") { d.count("POST", "/api/later") == 1 }
        assertEquals("fresh", d.calls("POST", "/api/workspaces").last().json.getString("handle"))
        assertEquals("/home/dev/fresh", d.calls("POST", "/api/later").last().json.getJSONObject("startChat").getString("directory"))
    }
}
