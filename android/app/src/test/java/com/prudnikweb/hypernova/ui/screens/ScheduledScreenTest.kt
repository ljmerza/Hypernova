package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.ui.home.NewChatSheet
import com.prudnikweb.hypernova.ui.settings.ScheduledScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Scheduled on the phone: a held Start, and the page of everything waiting, with a fake hub. */
@RunWith(RobolectricTestRunner::class)
class ScheduledScreenTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val hub = FeatureHub()
    private val project = "/home/owner/projects/hypernova"

    @Before fun setUp() {
        resetPrefs()
        ChatDefaults.typed = ""
    }

    private fun item(id: String, text: String, whenJson: JSONObject, status: String = "queued_up", why: String? = null, session: String? = null, folder: String? = "/home/owner/projects/dashboard", last: String? = null, nextAt: Long? = null, files: List<String> = emptyList()) = JSONObject()
        .put("ref", id).put("chatRef", session ?: JSONObject.NULL).put("content", text).put("progress", status)
        .put("schedule", whenJson).put("madeTime", 1).put("revisedTime", 1).put("because", why ?: JSONObject.NULL)
        .put("lastChatRef", last ?: JSONObject.NULL).put("dueTime", nextAt ?: JSONObject.NULL)
        .put("startChat", if (session != null) JSONObject.NULL else JSONObject().put("directory", folder).put("engine", "claude").put("askMode", JSONObject.NULL).put("heading", JSONObject.NULL))
        .put("documents", JSONArray(files.map { JSONObject().put("location", "/support/attachments/0123456789ab/$it").put("handle", it).put("mediaType", "application/pdf").put("byteCount", 1200) }))

    private val later = System.currentTimeMillis() + 3_600_000
    private val atLater = JSONObject().put("category", "once").put("moment", later)
    private val every = JSONObject().put("category", "weekly").put("weekPattern", JSONArray(listOf(1, 2, 3, 4, 5))).put("clock", "09:00")
    private fun list(vararg items: JSONObject) { hub.scheduledList = JSONArray(items.toList()).toString() }

    private fun page(allServers: List<Pair<ServerStatus, Station>>? = null, onOpen: (Station, String) -> Unit = { _, _ -> }) {
        rule.setContent { Harness(spy) { ScheduledScreen(hub, onBack = {}, every = allServers, onOpenSession = onOpen) } }
        rule.waitForIdle()
    }

    @Test fun nothingScheduledSaysSoAndHow() {
        page()
        rule.onNodeWithText("Nothing is scheduled.").assertExists()
        rule.onNodeWithText("Hold Send on a message, or Start on a new session, to pick when.").assertExists()
    }

    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    @Test fun threeGroupsAcrossItemsFromEachKind() {
        list(
            // No clock on any row: this is a picture, and it mustn't move with the hour it's drawn.
            item("held", "Fix the build", atLater, status = "stalled", why = "capped"),
            item("rep", "Check the deploy", every),
            item("once", "Run the report", JSONObject().put("category", "cap_hit"), folder = "/home/owner/projects/reports"),
            item("mine", "After this one", JSONObject().put("category", "resting"), session = Samples.BUILD),
        )
        page()
        rule.onNodeWithText("Needs you").assertExists()
        rule.onNodeWithText("Repeating").assertExists()
        rule.onNodeWithText("Once").assertExists()
        rule.onNodeWithText("Check the deploy").assertExists()
        rule.onNodeWithText("Run the report").assertExists()
        rule.snap("scheduled")
    }

    @Test fun everyServerMeansEachOnesItems() {
        list(item("a", "From this one", atLater))
        val other = FeatureHub()
        other.scheduledList = JSONArray().put(item("b", "From another server", atLater)).toString()
        page(listOf(ServerStatus("s1", "vega", ReachState.Open, 0, true) to hub, ServerStatus("s2", "atlas", ReachState.Open, 0, false) to other))
        rule.onNodeWithText("From this one").assertExists()
        rule.onNodeWithText("From another server").assertExists()
        assertTrue(hub.calls.contains("loadScheduled()") && other.calls.contains("loadScheduled()"))
    }

    private fun open(text: String) {
        rule.onNodeWithText(text).performClick()
        rule.waitForIdle()
    }

    @Test fun aRowOpensTheDetailAndStartingNowGoesToTheServer() {
        list(item("a", "Do it", atLater))
        page()
        open("Do it")
        rule.onNodeWithText("Start now").performClick()
        rule.waitForIdle()
        assertEquals(listOf("sendDeferredNow(a)"), hub.calls.filter { it.startsWith("sendDeferred") })
    }

    @Test fun aHeldOneIsTriedAgain() {
        list(item("a", "Do it", atLater, status = "stalled", why = "capped"))
        page()
        open("Do it")
        rule.onNodeWithText("Start it").performClick()
        rule.waitForIdle()
        assertEquals(listOf("retryDeferred(a)"), hub.calls.filter { it.startsWith("retry") })
    }

    @Test fun editingAndChangingWhen() {
        list(item("a", "Do it", atLater))
        page()
        open("Do it")
        rule.onNode(hasSetTextAction()).performTextInput("Now ")
        rule.waitForIdle()
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.any { it.startsWith("editDeferred(a, Now Do it") })
        rule.onNodeWithText("Change when").performClick()
        rule.waitForIdle()
        // It opens on its own kind of time, and Back goes to the list of them.
        rule.onNodeWithText("Back").performClick()
        rule.waitForIdle()
        // forNewSession: it starts, and "When this finishes" isn't offered.
        rule.onNodeWithText("Start later").assertExists()
        rule.onNodeWithText("When this finishes").assertDoesNotExist()
        rule.onNodeWithText("When my limit resets").performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.any { it.startsWith("editDeferred(a, null, {\"category\":\"cap_hit\"}") })
    }

    @Test fun cancellingAsksFirst() {
        list(item("a", "Do it", atLater))
        page()
        open("Do it")
        rule.onNodeWithText("Cancel it").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Cancel this message?").assertExists()
        assertTrue(hub.calls.none { it.startsWith("cancelDeferred") })
        rule.onNodeWithText("Cancel it").performClick()
        rule.waitForIdle()
        assertEquals(listOf("cancelDeferred(a)"), hub.calls.filter { it.startsWith("cancelDeferred") })
    }

    @Test fun aFileComesOffAndTheWordsStay() {
        list(item("a", "Do it", atLater, files = listOf("notes.pdf")))
        page()
        open("Do it")
        rule.onNodeWithContentDescription(str(R.string.enclose_drop, "notes.pdf")).performClick()
        rule.waitForIdle()
        assertEquals(listOf("editDeferred(a, null, null, [])"), hub.calls.filter { it.startsWith("editDeferred") })
    }

    @Test fun aRefusalStaysInTheSheet() {
        hub.deferredAnswer = Result.failure(Exception("It went already."))
        list(item("a", "Do it", atLater))
        page()
        open("Do it")
        rule.onNodeWithText("Start now").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("It went already.").assertExists()
        rule.onNodeWithText("Start now").assertExists()
    }

    @Test fun openTheLastOneOpensTheSessionItStarted() {
        list(item("a", "Do it", every, last = "s-started", nextAt = later))
        val opened = mutableListOf<String>()
        page { _, id -> opened += id }
        open("Do it")
        rule.onNodeWithText("Open the last one").performClick()
        rule.waitForIdle()
        assertEquals(listOf("s-started"), opened)
    }

    @Test fun aRowOfFilesAloneShowsTheirNames() {
        list(item("a", "", atLater, files = listOf("notes.pdf")))
        page()
        rule.onNodeWithText("notes.pdf").assertExists()
    }

    // ── A held Start ──

    private fun sheet(onScheduled: () -> Unit = {}) {
        rule.setContent { Harness(spy) { NewChatSheet(hub, initialProject = project, onStarted = {}, onScheduled = onScheduled) } }
        rule.waitForIdle()
    }

    private fun holdStart(prompt: String = "Run the report") {
        rule.onNode(hasSetTextAction()).performTextInput(prompt)
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.begin)).performTouchInput { longClick() }
        rule.waitForIdle()
    }

    @Test fun holdingStartOpensTheChooserAndChoosingPostsTheFormThenClosesIt() {
        var closed = 0
        sheet { closed++ }
        holdStart()
        rule.onNodeWithText("Start later").assertExists()
        rule.onNodeWithText("When this finishes").assertDoesNotExist()
        rule.onNodeWithText("When my limit resets").performClick()
        rule.waitForIdle()
        assertEquals(1, hub.calls.count { it.startsWith("addDeferredNewSession") })
        val call = hub.calls.first { it.startsWith("addDeferredNewSession") }
        assertTrue(call, call.startsWith("addDeferredNewSession($project, claude, default, Run the report, {\"category\":\"cap_hit\"}, [], false"))
        assertEquals(1, closed)
    }

    @Test fun aHoldWithNothingWrittenOpensNothing() {
        sheet()
        rule.onNodeWithText(str(R.string.begin)).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("Start later").assertDoesNotExist()
    }

    @Test fun aRefusalStaysInTheSheetAndTheFormStays() {
        hub.deferredAnswer = Result.failure(Exception("Too many are waiting."))
        var closed = 0
        sheet { closed++ }
        holdStart()
        rule.onNodeWithText("When my limit resets").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Too many are waiting.").assertExists()
        assertEquals(0, closed)
    }

    @Test fun bypassHereComesWithTheThinkTwiceCardsConfirmation() {
        sheet()
        rule.onNode(hasContentDescription(str(R.string.starter_level_spoken, str(R.string.level_caption_standard)), substring = true) and isPlaced()).performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.level_heading_bypass) + ".", substring = true) and isPlaced()).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.caution_employ_bypass)).performClick()
        rule.waitForIdle()
        holdStart()
        rule.onNodeWithText("When my limit resets").performClick()
        rule.waitForIdle()
        val call = hub.calls.first { it.startsWith("addDeferredNewSession") }
        assertTrue(call, call.contains("bypassPermissions") && call.endsWith("true)"))
    }
}
