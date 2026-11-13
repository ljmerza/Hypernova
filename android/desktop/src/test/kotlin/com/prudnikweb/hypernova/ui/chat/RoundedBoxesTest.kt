package com.prudnikweb.hypernova.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.DiffLine
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.Tone
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The rounded boxes, drawn on white and read back pixel by pixel. */
class RoundedBoxesTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = testSetUp()

    private var density = 1f

    private fun onWhite(content: @androidx.compose.runtime.Composable (Modifier) -> Unit) {
        rule.setContent {
            density = LocalDensity.current.density
            Box(Modifier.background(Color.White).padding(8.dp)) {
                content(Modifier.width(300.dp).testTag("box"))
            }
        }
        rule.waitForIdle()
    }

    private fun Color.isWhite() = red > 0.95f && green > 0.95f && blue > 0.95f
    private fun Color.isDark() = red < 0.3f && green < 0.3f && blue < 0.3f

    /** The outermost corner pixel shows the white behind; a pixel just inside the top edge, mid-width, shows the dark fill. */
    private fun assertRoundedDark() {
        val px = rule.onNodeWithTag("box").captureToImage().toPixelMap()
        val inset = (2 * density).toInt()
        assertTrue("corner ${px[0, 0]}", px[0, 0].isWhite())
        assertTrue("near corner ${px[inset, inset]}", px[inset, inset].isWhite())
        assertTrue("right corner ${px[px.width - 1, 0]}", px[px.width - 1, 0].isWhite())
        assertTrue("bottom corner ${px[0, px.height - 1]}", px[0, px.height - 1].isWhite())
        val y = (4 * density).toInt()
        assertTrue("fill ${px[px.width / 2, y]}", px[px.width / 2, y].isDark())
    }

    private fun term(running: Boolean) =
        Item.Terminal("t", "npm run build", listOf("a", "b"), running, if (running) null else 0, elapsedMs = 1000, ports = emptyList(), stopped = false)

    @Test fun terminalCornersAreClipped() {
        onWhite { MiniTerminal(term(running = false), it) }
        assertRoundedDark()
    }

    @Test fun runningTerminalCornersAreClipped() {
        onWhite { MiniTerminal(term(running = true), it) }
        assertRoundedDark()
    }

    @Test fun diffCornersAreClipped() {
        onWhite { DiffCard(Item.Diff("d", "a.kt", added = 1, removed = 0, lines = listOf(DiffLine('+', "x")), path = null, verb = null), it) }
        assertRoundedDark()
    }

    @Test fun noticeCornersAreClipped() {
        onWhite { NoticeRow(Item.Notice("n", "Hook failed", Tone.Warn), it) }
        val px = rule.onNodeWithTag("box").captureToImage().toPixelMap()
        assertTrue("corner ${px[0, 0]}", px[0, 0].isWhite())
        assertTrue("near corner ${px[(2 * density).toInt(), (2 * density).toInt()]}", px[(2 * density).toInt(), (2 * density).toInt()].isWhite())
        // Mid-width on the top edge is the 1 dp outline, tinted (not white).
        assertTrue("edge ${px[px.width / 2, 0]}", !px[px.width / 2, 0].isWhite())
    }
}
