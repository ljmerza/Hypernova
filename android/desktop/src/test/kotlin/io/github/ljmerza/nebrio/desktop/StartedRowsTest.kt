package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.row
import io.github.ljmerza.nebrio.desktop.DesktopRig.shell
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/** An isolated session under the one that started it (data/Family.kt) in the window's list, through the real screen and hub. */
@OptIn(ExperimentalTestApi::class)
class StartedRowsTest {
    private lateinit var d: FakeDaemon
    private val before = "Alpha release"
    private val starter = "Release notes"
    private val child = "Check the links"
    private val after = "Zeta cleanup"

    private fun sessions(childAsks: Boolean) = listOf(
        session("s1", state = "resting", title = before),
        session("s2", state = "resting", title = starter),
        session("s3", state = if (childAsks) "your_turn" else "busy", title = child) {
            put("isolation", JSONObject().put("network", "internet").put("directories", JSONArray()).put("startedBy", "s2"))
        },
        session("s4", state = "resting", title = after),
    )

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up(childAsks: Boolean = false) {
        d.snapshot = snapshot("vega", sessions = sessions(childAsks))
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 4 }
        // The isolated sessions are under their starter once its fold is open (data/AgentFold.kt): what these tests are about.
        DesktopRig.openFold("s2")
        waitForIdle()
    }

    private fun ComposeUiTest.box(name: String) = row(name).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.picture(name: String) {
        val image = onAllNodes(isRoot()).onLast().captureToImage().toAwtImage()
        ImageIO.write(image, "png", File("build/renders/$name.png").also { it.parentFile.mkdirs() })
    }

    @Test fun itSitsIndentedRightBelowItsStarter() = runDesktopComposeUiTest(1200, 900) {
        up()
        picture("55-started-rows")
        // Its isolated session works, so the starter stands in Working (data/Family.kt), above the two in Completed.
        val tops = listOf(starter, child, before, after).map { box(it).top }
        assertEquals("in this order down the list", tops.sorted(), tops)
        assertTrue("indented", box(child).left > box(starter).left)
        assertEquals("the others aren't", box(starter).left, box(after).left)
    }

    @Test fun theArrowKeysWalkTheRowsAsTheyAreDrawn() = runDesktopComposeUiTest(1200, 900) {
        up()
        // The starter and its working isolated session in Working, then the two in Completed.
        for (name in listOf(starter, child, before, after)) {
            onAllNodes(isRoot()).onLast().performKeyInput { pressKey(Key.DirectionDown) }
            waitForIdle()
            row(name).assertIsSelected()
        }
    }

    @Test fun oneThatNeedsThePersonStandsAloneAndSaysWhoStartedIt() = runDesktopComposeUiTest(1200, 900) {
        up(childAsks = true)
        picture("56-started-needs-input")
        assertTrue("above its starter, in Needs input", box(child).top < box(before).top)
        assertEquals("not indented", box(starter).left, box(child).left)
        onNode(hasText("from", substring = true) and hasText(starter, substring = true), useUnmergedTree = true).assertExists()
    }

    /** The menu is the child's own, not its starter's. */
    @Test fun theOtherButtonOnAChildOpensItsOwnMenu() = runDesktopComposeUiTest(1200, 900) {
        up()
        row(child).performMouseInput { rightClick(center) }
        waitForIdle()
        onNode(hasText(DesktopStrings.getString(Str.session_rename)) and hasClickAction() and hasAnyAncestor(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, child))).assertExists()
    }
}
