package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The session's pane uses the window's width: the list is a sidebar at the window's left, the same size however wide the window,
 * and the pane, its card and its chat have everything to the right of it (the owner, 2026-12-18). In one pane, as before.
 * Through the real screen against [FakeDaemon].
 */
@OptIn(ExperimentalTestApi::class)
class PaneWidthTest {
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("atlas", lan = true)
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up(open: Boolean = true) {
        d.snapshot = snapshot(
            "atlas",
            sessions = listOf(session("s1", state = "your_turn", title = name) { put("workspaceName", "invoices") }),
            approvals = listOf(approval("a1", "s1", summary = "Bash: ls") { put("function", "Bash").put("toolArgs", JSONObject().put("command", "npm run db:migrate")) }),
        )
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        if (open) choose(name)
        waitForIdle()
    }

    private fun ComposeUiTest.list() = onNodeWithTag(LIST_TAG).getBoundsInRoot()
    private fun ComposeUiTest.pane() = onNodeWithTag(PANE_TAG).getBoundsInRoot()

    /** The list is where and what it is at any width; the pane is everything to its right, and what's in it reaches the window's margin. */
    private fun ComposeUiTest.fills(window: Dp) {
        up()
        val list = list()
        val pane = pane()
        assertEquals("the list is the sidebar, at the window's left", 0.dp, list.left)
        assertEquals("the list is the width it is at every width", 460.dp, list.width)
        assertEquals("the pane starts where the list ends", list.right, pane.left)
        assertEquals("the pane's right edge is the window's", window, pane.right)
        // 16dp of margin, then the card's own 16dp, then the button.
        val allow = inPane(Ui.let.text()).getBoundsInRoot()
        assertTrue("the card reaches the margin: ${allow.right}", allow.right >= window - 34.dp && allow.right <= window - 16.dp)
        // The box too, its field and Send beside it.
        val box = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(PANE_TAG))).getBoundsInRoot()
        assertTrue("the box fills: ${box.right}", box.right > window - 140.dp)
    }

    @Test fun at1600() = runDesktopComposeUiTest(1600, 900) { fills(1600.dp) }

    @Test fun at2200() = runDesktopComposeUiTest(2200, 1000) { fills(2200.dp) }

    @Test fun at3000() = runDesktopComposeUiTest(3000, 1100) { fills(3000.dp) }

    @Test fun theListIsTheSameAtEveryWidth() {
        val seen = mutableListOf<Pair<Dp, Dp>>()
        for (w in listOf(1200, 1600, 2200, 3000)) {
            DesktopRig.reset()
            runDesktopComposeUiTest(w, 900) {
                up()
                seen += list().left to list().width
            }
        }
        assertEquals(listOf(0.dp to 460.dp), seen.distinct())
    }

    @Test fun inOnePaneTheChosenSessionHasTheWholeWindowAsBefore() = runDesktopComposeUiTest(700, 800) {
        up()
        val pane = pane()
        assertEquals(0.dp, pane.left)
        assertEquals(700.dp, pane.right)
    }

    @Test fun inOnePaneTheListHasTheWholeWindowAsBefore() = runDesktopComposeUiTest(700, 800) {
        up(open = false)
        assertEquals(0.dp, list().left)
        assertEquals(700.dp, list().right)
    }

    @Test fun theNewSessionPaneUsesTheWidthToo() = runDesktopComposeUiTest(2200, 1000) {
        up(open = false)
        main { shell.newSession = true }
        waitForIdle()
        val pane = pane()
        assertEquals(460.dp, list().right)
        assertEquals(2200.dp, pane.right)
        // Its first card is wider than the 800dp it was held to.
        val card = onNodeWithTag(PANE_TAG).fetchSemanticsNode().layoutInfo.width
        assertTrue("the pane is wide: $card", card > 1500)
    }

    private fun ComposeUiTest.picture(shot: String) {
        up()
        render(shot)
    }

    @Test fun picture1600() = runDesktopComposeUiTest(1600, 900) { picture("pane-width-1600x900") }

    @Test fun picture2200() = runDesktopComposeUiTest(2200, 1200) { picture("pane-width-2200x1200") }

    @Test fun picture3000() = runDesktopComposeUiTest(3000, 1400) { picture("pane-width-3000x1400") }

    @Test fun picture1200() = runDesktopComposeUiTest(1200, 800) { picture("pane-width-1200x800") }

    @Test fun pictureNewSession2200() = runDesktopComposeUiTest(2200, 1200) {
        up(open = false)
        main { shell.newSession = true }
        waitForIdle()
        render("pane-width-new-session-2200x1200")
    }
}
