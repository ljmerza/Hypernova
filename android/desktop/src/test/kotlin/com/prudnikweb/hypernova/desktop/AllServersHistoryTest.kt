package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.BOX_TAG
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * History with "All servers": every paired server's ended sessions in one list by the days they ended, through the real
 * screen and two [FakeDaemon]s over mutual TLS. Both servers have an ended session `e1`, as two servers may.
 */
@OptIn(ExperimentalTestApi::class)
class AllServersHistoryTest {
    private lateinit var d: FakeDaemon
    private lateinit var e: FakeDaemon
    private val day = 86_400_000L
    private val at = System.currentTimeMillis()

    private val widget = "Fix the widget crash"
    private val keys = "Rotate the signing keys"
    private val copy = "Landing page copy"
    private val archive = "Archive the reports"

    private fun ended(id: String, title: String, ago: Long, project: String) =
        session(id, state = "over", title = title, lastActivityAt = at - ago) { put("workspaceName", project).put("workFolder", "/home/dev/$project") }

    @Before fun fresh() {
        DesktopRig.reset()
        platform.storage.prefs("hypernova").edit().clear().apply()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(
                session("s1", state = "busy", title = "Stream invoice exports"),
                ended("e1", widget, 1_000, "hypernova"),
                ended("e2", copy, 3 * day, "site"),
            ),
        )
        e = FakeDaemon("atlas", lan = true)
        e.snapshot = snapshot(
            "atlas",
            sessions = listOf(
                session("s1", state = "busy", title = "Plan release"),
                ended("e1", keys, 2_000, "atlas-site"),
                ended("e4", archive, 3 * day + 1_000, "hypernova"),
            ),
        )
    }

    @After fun tearDown() {
        DesktopRig.main { Kernel.activeId?.let(Kernel::switchTo) }
        DesktopRig.reset()
        d.close()
        e.close()
    }

    /** A window of its own, so no search or chosen row is left from the test before. vega is paired first, atlas is on screen. */
    private fun ComposeUiTest.up(all: Boolean = true) {
        DesktopRig.shell
        val window = Shell(platform)
        setContent { RootScreen(window, reduced = true) }
        pairedWith(d)
        pairedWith(e)
        until("two servers with their sessions") { Kernel.everyHub.size == 2 && Kernel.everyHub.all { it.second.chats.isNotEmpty() } }
        waitForIdle()
        // Chosen where the pill always was: History has whatever was chosen there.
        if (all) {
            allPill().performClick()
            waitForIdle()
        }
        onNodeWithText(Ui.past.text()).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.allPill() = onNode(hasText(Ui.servers_all.text()) and hasClickAction())

    private fun ComposeUiTest.serverPill(name: String) =
        onNode(hasText(name, substring = true) and hasClickAction() and !hasAnyAncestor(hasTestTag(LIST_TAG)))

    private fun ComposeUiTest.rowOn(name: String, server: String) = onNode(hasText(name) and hasText(server) and hasAnyAncestor(hasTestTag(LIST_TAG)))

    private fun ComposeUiTest.search() = onNode(hasSetTextAction() and !hasTestTag(BOX_TAG))

    private fun ComposeUiTest.key(k: Key) {
        onRoot().performKeyInput { pressKey(k) }
        waitForIdle()
    }

    private fun activeName() = Kernel.activeId?.let(Kernel::nameOf)

    private fun hit(id: String, snippet: String, partial: Boolean = false) = JSONObject().put("incomplete", partial).put(
        "hits",
        JSONArray().put(JSONObject().put("ref", id).put("snippet", snippet).put("speaker", "assistant").put("hitCount", 1).put("highlights", JSONArray())),
    )

    // ─── 1. One list ───

    @Test fun bothServersEndedSessionsAreOneListByDayEachNamingItsServer() = runDesktopComposeUiTest(1200, 900) {
        up()
        rowOn(widget, "vega").assertIsDisplayed()
        rowOn(copy, "vega").assertIsDisplayed()
        rowOn(keys, "atlas").assertIsDisplayed()
        rowOn(archive, "atlas").assertIsDisplayed()
        onNode(hasText(Ui.past_trail.format(4))).assertIsDisplayed()
        // One heading a day, whichever server: today, and three days ago.
        onAllNodes(hasText(Ui.past_today.text().uppercase())).assertCountEquals(1)
        val top = { t: String -> row(t).getBoundsInRoot().top }
        assertTrue("by time, not by server", top(widget) < top(keys) && top(keys) < top(copy) && top(copy) < top(archive))
        // The pill is on History's page too, and says it's chosen.
        allPill().assertIsSelected()
    }

    @Test fun theSameIdOnTwoServersIsTwoRows() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(widget)
        row(widget).assertIsSelected()
        row(keys).assertIsNotSelected()
        choose(keys)
        row(keys).assertIsSelected()
        row(widget).assertIsNotSelected()
    }

    @Test fun theSearchAndTheChipsCoverEveryServer() = runDesktopComposeUiTest(1200, 900) {
        up()
        // hypernova is a project on both: one chip, both rows.
        onAllNodes(hasText("hypernova") and hasClickAction() and hasAnyAncestor(hasTestTag(LIST_TAG))).onFirst().performClick()
        waitForIdle()
        row(widget).assertIsDisplayed()
        row(archive).assertIsDisplayed()
        row(keys).assertDoesNotExist()
        row(copy).assertDoesNotExist()
        onAllNodes(hasText("hypernova") and hasClickAction() and hasAnyAncestor(hasTestTag(LIST_TAG))).onFirst().performClick()
        waitForIdle()
        search().performTextInput("the")
        waitForIdle()
        row(widget).assertIsDisplayed()
        row(keys).assertIsDisplayed()
        row(archive).assertIsDisplayed()
        row(copy).assertDoesNotExist()
    }

    @Test fun eachServerIsAskedForTheWordsInside() = runDesktopComposeUiTest(1200, 900) {
        d.ok("GET", "/api/past/find", hit("e2", "a cold start on vega"))
        e.ok("GET", "/api/past/find", hit("e4", "a cold start on atlas", partial = true))
        up()
        // Words no title or project has, so only what the servers found can show.
        search().performTextInput("qzvk")
        until("both asked") { d.count("GET", "/api/past/find") >= 1 && e.count("GET", "/api/past/find") >= 1 }
        until("both hits") { runCatching { row("a cold start on vega").assertExists(); row("a cold start on atlas").assertExists() }.isSuccess }
        rowOn(copy, "vega").assertIsDisplayed()
        rowOn(archive, "atlas").assertIsDisplayed()
        onNode(hasText(Ui.history_partial.text())).assertIsDisplayed()
        row(widget).assertDoesNotExist()
    }

    @Test fun aServerThatIsntLinkedIsSaidAndItsRowsSayOffline() = runDesktopComposeUiTest(1200, 900) {
        up()
        // The brightest point of vega's row: its title's ink.
        val ink = { row(widget).captureToImage().toPixelMap().let { p -> (0 until p.height).maxOf { y -> (0 until p.width).maxOf { x -> p[x, y].red } } } }
        val before = ink()
        e.on("GET", "/api/live") { FakeDaemon.json(401, JSONObject().put("refusal", "unauthorized")) }
        e.closeSocket()
        until("atlas unpaired") { Kernel.everyHub.first { it.first.name == "atlas" }.second.reach.condition == ReachState.Unenrolled }
        waitForIdle()
        rowOn(keys, serverTag("atlas", live = false)).assertIsDisplayed()
        rowOn(widget, "vega").assertIsDisplayed()
        // atlas is the one on screen, and vega's rows aren't faint for it: they're as vega has them.
        assertEquals("vega's row is as bright as before", before, ink(), 0.05f)
        onNodeWithText(DesktopStrings.quantityNamed("history_all_offline", 1).format("atlas")).assertIsDisplayed()
        render("history-all-offline")
    }

    // ─── 2. A row ───

    @Test fun aRowOfAnotherServerPutsItOnScreenAndOpensItThere() = runDesktopComposeUiTest(1200, 900) {
        up()
        assertEquals("atlas", activeName())
        choose(widget)
        assertEquals("vega", activeName())
        inPane(widget).assertIsDisplayed()
        inPane("/home/dev/hypernova").assertIsDisplayed()
        until("vega's chat is read") { d.count("GET", "/api/chats/e1/posts") >= 1 }
        // All servers is still what's shown.
        allPill().assertIsSelected()
        rowOn(keys, "atlas").assertIsDisplayed()
        choose(keys)
        assertEquals("atlas", activeName())
        inPane(keys).assertIsDisplayed()
        until("atlas's chat is read") { e.count("GET", "/api/chats/e1/posts") >= 1 }
    }

    @Test fun theArrowsWalkEveryServersRows() = runDesktopComposeUiTest(1200, 900) {
        up()
        key(Key.DirectionDown)
        inPane(widget).assertIsDisplayed()
        key(Key.DirectionDown)
        inPane(keys).assertIsDisplayed()
        key(Key.DirectionDown)
        inPane(copy).assertIsDisplayed()
        key(Key.DirectionDown)
        inPane(archive).assertIsDisplayed()
        key(Key.DirectionUp)
        inPane(copy).assertIsDisplayed()
        key(Key.Escape)
        inPane(Ui.desk_pane_none.text()).assertIsDisplayed()
    }

    // ─── 3. The menu ───

    private fun ComposeUiTest.mcpFromTheMenu() {
        onNode(hasText(DesktopStrings.getString(Str.as_mcp)) and hasClickAction()).performClick()
        waitForIdle()
    }

    private fun FakeDaemon.askedMcp(id: String) = count("GET", "/api/chats/$id/tool-servers")

    @Test fun theRightClickMenuIsTheRowsOwnServers() = runDesktopComposeUiTest(1200, 900) {
        up()
        // atlas is on screen; this row is vega's.
        row(widget).performMouseInput { rightClick(center) }
        waitForIdle()
        mcpFromTheMenu()
        until("vega asked") { d.askedMcp("e1") >= 1 }
        assertEquals("nothing for atlas", 0, e.askedMcp("e1"))
    }

    @Test fun inANarrowWindowTheMenuKeyIsTheRowsOwnServers() = runDesktopComposeUiTest(600, 700) {
        up()
        key(Key.DirectionDown)
        key(Key.Menu)
        mcpFromTheMenu()
        until("vega asked") { d.askedMcp("e1") >= 1 }
        assertEquals("nothing for atlas", 0, e.askedMcp("e1"))
    }

    // ─── 4. All servers off ───

    @Test fun withAllServersOffItsOneServersAsItWas() = runDesktopComposeUiTest(1200, 900) {
        up(all = false)
        row(keys).assertIsDisplayed()
        row(widget).assertDoesNotExist()
        onNode(hasText(Ui.past_trail.format(2))).assertIsDisplayed()
        // No server name on its rows.
        onAllNodes(hasText("atlas") and hasAnyAncestor(hasTestTag(LIST_TAG))).assertCountEquals(0)
        allPill().performClick()
        waitForIdle()
        row(widget).assertIsDisplayed()
        serverPill("vega").performClick()
        waitForIdle()
        row(widget).assertIsDisplayed()
        row(keys).assertDoesNotExist()
        onNode(hasText(Ui.past_trail.format(2))).assertIsDisplayed()
        onAllNodes(hasText("vega") and hasAnyAncestor(hasTestTag(LIST_TAG))).assertCountEquals(0)
    }

    // ─── Drawn ───

    private fun ComposeUiTest.shot(size: String) {
        up()
        render("history-all-$size")
        choose(widget)
        render("history-all-$size-open")
    }

    @Test fun drawnWide() = runDesktopComposeUiTest(1600, 900) { shot("1600x900") }

    @Test fun drawnOrdinary() = runDesktopComposeUiTest(1200, 800) { shot("1200x800") }

    @Test fun drawnNarrow() = runDesktopComposeUiTest(600, 700) {
        up()
        render("history-all-600x700")
        choose(widget)
        inPane(widget).assertIsDisplayed()
        onNode(hasTestTag(PANE_TAG)).assertExists()
        render("history-all-600x700-open")
    }
}
