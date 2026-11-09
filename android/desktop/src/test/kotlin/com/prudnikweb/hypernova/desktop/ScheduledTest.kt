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
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Core
import com.prudnikweb.hypernova.data.NewSessionMemory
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
import com.prudnikweb.hypernova.desktop.ui.App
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

    private fun project(p: String) = JSONObject().put("path", p).put("name", p.substringAfterLast('/')).put("lastActivityAt", 2_000).put("sessionCount", 1)

    private fun item(id: String, text: String, kind: String = "at", status: String = "waiting", why: String? = null, folder: String = path, sessionId: String? = null, last: String? = null) = JSONObject()
        .put("id", id).put("sessionId", sessionId ?: JSONObject.NULL).put("text", text).put("status", status)
        .put("when", if (kind == "repeat") JSONObject().put("kind", "repeat").put("days", JSONArray(listOf(1, 2, 3))).put("time", "09:00") else JSONObject().put("kind", "at").put("at", System.currentTimeMillis() + 3_600_000))
        .put("nextAt", System.currentTimeMillis() + 3_600_000).put("createdAt", 1).put("updatedAt", 1).put("why", why ?: JSONObject.NULL)
        .put("newSession", if (sessionId != null) JSONObject.NULL else JSONObject().put("folder", folder).put("agent", "claude").put("permissionMode", JSONObject.NULL).put("title", JSONObject.NULL))
        .put("lastSessionId", last ?: JSONObject.NULL).put("files", JSONArray())

    private fun answers(on: FakeDaemon, vararg items: JSONObject) = on.on("GET", "/v2/deferred") { json(200, JSONObject().put("items", JSONArray(items.toList()))) }

    @Before fun fresh() {
        DesktopRig.reset()
        NewSessionMemory.draft = ""
        d = FakeDaemon("z2", lan = true)
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "idle", title = "Old one"))) {
            put("projects", JSONArray().put(project(path)))
            put("projectsRoot", "/home/dev")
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
        setContent { App(shell, reduced = true) }
        pairedWith(d)
        until("the session") { (Core.live?.sessions?.size ?: 0) >= 1 }
        waitForIdle()
    }

    private fun ComposeUiTest.seen(words: String) = until("\"$words\"") { onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.page() {
        main { shell.page = Page.Scheduled }
        waitForIdle()
    }

    @Test fun thePageGroupsItemsAndLiveUpdatesReachIt() = runDesktopComposeUiTest(1200, 900) {
        answers(d, item("h", "Fix it", status = "held", why = "limited"), item("r", "Daily check", kind = "repeat"), item("o", "One report"))
        up()
        page()
        seen("Needs you")
        seen("Repeating")
        seen("Once")
        seen("invoices")
        // The server changed: the feed has every item now.
        d.push(msg("deferred") { put("items", JSONArray().put(item("n", "A new one"))) })
        seen("A new one")
        until("the old ones to go") { onAllNodesWithText("Fix it").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun nothingScheduledSaysSo() = runDesktopComposeUiTest(1200, 900) {
        up()
        page()
        seen("Nothing is scheduled.")
    }

    @Test fun allServersListsEachOnesItems() = runDesktopComposeUiTest(1200, 900) {
        answers(d, item("a", "From z2"))
        val e = FakeDaemon("gym", lan = true).also { second = it }
        e.snapshot = snapshot("gym", sessions = emptyList())
        answers(e, item("b", "From gym", folder = "/srv/gym"))
        setContent { App(shell, reduced = true) }
        pairedWith(d)
        pairedWith(e)
        until("two servers") { Core.statuses.size == 2 }
        waitForIdle()
        main {
            shell.page = Page.Scheduled
            shell.statsAll = true
        }
        seen("From z2")
        seen("From gym")
    }

    @Test fun eachRowOpensTheDetailWithItsActions() = runDesktopComposeUiTest(1200, 900) {
        answers(d, item("a", "Do it"), item("r", "Daily", kind = "repeat", last = "s1"))
        for (route in listOf("POST /v2/deferred/a/send-now", "PUT /v2/deferred/a", "DELETE /v2/deferred/a")) {
            val (method, p) = route.split(" ")
            d.ok(method, p, JSONObject().put("item", item("a", "Do it")))
        }
        up()
        page()
        seen("Do it")
        onNodeWithText("Do it").performClick()
        waitForIdle()
        onNodeWithText("Start now").performClick()
        until("started now") { d.count("POST", "/v2/deferred/a/send-now") == 1 }
        // Editing goes to its own route.
        onNode(hasSetTextAction()).performTextInput("Now ")
        waitForIdle()
        onNodeWithText("Save").performClick()
        until("edited") { d.count("PUT", "/v2/deferred/a") == 1 }
        assertEquals("Now Do it", d.calls("PUT", "/v2/deferred/a").last().json.getString("text"))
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
        until("cancelled") { d.count("DELETE", "/v2/deferred/a") == 1 }
    }

    @Test fun aFailedOneIsTriedAgain() = runDesktopComposeUiTest(1200, 900) {
        answers(d, item("h", "Held one", status = "failed", why = "delivery_failed"))
        d.ok("POST", "/v2/deferred/h/retry", JSONObject().put("item", item("h", "Held one")))
        up()
        page()
        seen("Held one")
        onNodeWithText("Held one").performClick()
        waitForIdle()
        onNodeWithText("Start it").performClick()
        until("retried") { d.count("POST", "/v2/deferred/h/retry") == 1 }
    }

    @Test fun aRefusalStaysInTheSheet() = runDesktopComposeUiTest(1200, 900) {
        answers(d, item("a", "Do it"))
        d.on("POST", "/v2/deferred/a/send-now") { refusal(409, "in_flight", "That message is being sent right now.") }
        up()
        page()
        seen("Do it")
        onNodeWithText("Do it").performClick()
        waitForIdle()
        onNodeWithText("Start now").performClick()
        seen("That message is being sent right now.")
    }

    @Test fun openTheLastOneGoesToThatSession() = runDesktopComposeUiTest(1200, 900) {
        answers(d, item("r", "Daily", kind = "repeat", last = "s1"))
        up()
        page()
        seen("Daily")
        onNodeWithText("Daily").performClick()
        waitForIdle()
        onNodeWithText("Open the last one").performClick()
        waitForIdle()
        assertEquals(Page.Sessions, shell.page)
        assertEquals("s1", shell.chosen(Core.statuses.single().id))
    }

    // ── The other button on Start ──

    private fun ComposeUiTest.openForm() {
        main { shell.newSession = true }
        waitForIdle()
    }

    private fun ComposeUiTest.typed(words: String) {
        onNode(hasContentDescription(Ui.prompt.text())).performTextInput(words)
        waitForIdle()
    }

    private fun ComposeUiTest.chooser() {
        onNodeWithText(Ui.start.text()).performMouseInput { rightClick(center) }
        waitForIdle()
    }

    @Test fun theOtherButtonOnStartPostsTheFormThenClosesIt() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/v2/deferred", JSONObject().put("item", item("n", "Run it")))
        up()
        openForm()
        typed("Run it")
        chooser()
        seen("Start later")
        assertTrue(onAllNodesWithText("When this finishes").fetchSemanticsNodes().isEmpty())
        onNodeWithText("When my limit resets").performClick()
        until("it's kept") { d.count("POST", "/v2/deferred") == 1 }
        val body = d.calls("POST", "/v2/deferred").last().json
        assertEquals("Run it", body.getString("text"))
        val ns = body.getJSONObject("newSession")
        assertEquals(path, ns.getString("folder"))
        assertEquals("claude", ns.getString("agent"))
        assertEquals("limit", body.getJSONObject("when").getString("kind"))
        assertFalse(body.has("sessionId"))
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
        d.on("POST", "/v2/deferred") { refusal(409, "too_many", "Too many messages are waiting already. Cancel some first.") }
        up()
        openForm()
        typed("Run it")
        chooser()
        onNodeWithText("When my limit resets").performClick()
        seen("Too many messages are waiting already.")
        assertTrue(shell.newSession)
    }

    @Test fun aNewProjectIsMadeThenItsFolderIsScheduled() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = snapshot("z2", sessions = listOf(session("s1", state = "idle", title = "Old one"))) {
            put("projects", JSONArray())
            put("projectsRoot", "/home/dev")
        }
        d.ok("POST", "/v1/projects", JSONObject().put("project", project("/home/dev/fresh")))
        d.ok("POST", "/v2/deferred", JSONObject().put("item", item("n", "Run it")))
        up()
        openForm()
        typed("Run it")
        // The new project's name is set through the folder page; here the sheet's default (a new project) needs one.
        onNodeWithText(Ui.ns_change.text()).performClick()
        waitForIdle()
        onNodeWithText(Ui.new_project.text()).performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("fresh")
        waitForIdle()
        onNodeWithText(Ui.ns_use_name.text()).performClick()
        waitForIdle()
        chooser()
        onNodeWithText("When my limit resets").performClick()
        until("it's kept") { d.count("POST", "/v2/deferred") == 1 }
        assertEquals("fresh", d.calls("POST", "/v1/projects").last().json.getString("name"))
        assertEquals("/home/dev/fresh", d.calls("POST", "/v2/deferred").last().json.getJSONObject("newSession").getString("folder"))
    }
}
