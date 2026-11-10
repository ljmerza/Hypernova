package com.prudnikweb.hypernova.ui.later

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.later.EVERY_DAY
import com.prudnikweb.hypernova.data.later.LaterStatus
import com.prudnikweb.hypernova.data.later.LaterWhy
import com.prudnikweb.hypernova.data.later.LocalLaterTime
import com.prudnikweb.hypernova.data.later.MON_10AM
import com.prudnikweb.hypernova.data.later.SendWhen
import com.prudnikweb.hypernova.data.later.UTC
import com.prudnikweb.hypernova.data.later.item
import com.prudnikweb.hypernova.data.later.newItem
import com.prudnikweb.hypernova.data.later.nov
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** Change 2: the side margin comes from the host through `LaterLook.side`. */
@OptIn(ExperimentalTestApi::class)
class SideMarginTest {
    private val sides = listOf(12.dp, 24.dp, 0.dp, 16.dp)
    private val width = 360.dp

    private fun ui2(block: ComposeUiTest.() -> Unit) = runComposeUiTest { block() }

    private fun ComposeUiTest.show2(content: @Composable () -> Unit) =
        setContent { CompositionLocalProvider(LocalLaterTime provides UTC) { content() } }

    private fun close(expected: Dp, actual: Dp, what: String) =
        assertTrue(abs(expected.value - actual.value) < 0.6f, "$what: expected $expected, was $actual")

    private fun SemanticsNodeInteraction.box(): DpRect = getUnclippedBoundsInRoot()

    /** [inner] starts [side] from [outer]'s start edge and ends [side] from its end edge. */
    private fun assertInset(outer: DpRect, inner: DpRect, side: Dp, what: String) {
        close(outer.left + side, inner.left, "$what start")
        close(outer.right - side, inner.right, "$what end")
    }

    private fun assertFullWidth(outer: DpRect, row: DpRect, what: String) {
        close(outer.left, row.left, "$what touch target start")
        close(outer.right, row.right, "$what touch target end")
    }

    @Test
    fun waitingRowWordsUseSideAndRowSpansFullWidth() {
        for (side in sides) ui2 {
            val i = item(SendWhen.At(nov(3, 21))).copy(text = "Check the build")
            show2 { Box(Modifier.width(width).testTag("host")) { WaitingRow(i, look(side = side), MON_10AM, onOpen = {}) } }
            val host = onNodeWithTag("host").box()
            assertInset(host, onNodeWithText("Check the build", useUnmergedTree = true).box(), side, "title at $side")
            assertInset(host, onNodeWithText("Today at 9:00 PM", useUnmergedTree = true).box(), side, "when at $side")
            assertFullWidth(host, onNode(hasClickAction() and hasText("Check the build")).box(), "row at $side")
        }
    }

    @Test
    fun newSessionRowWordsUseSide() {
        for (side in sides) ui2 {
            val i = newItem(SendWhen.At(nov(3, 21)), title = "Nightly tidy")
            show2 { Box(Modifier.width(width).testTag("host")) { WaitingRow(i, look(side = side), MON_10AM, onOpen = {}) } }
            val host = onNodeWithTag("host").box()
            assertInset(host, onNodeWithText("Nightly tidy", useUnmergedTree = true).box(), side, "title at $side")
            assertInset(host, onNodeWithText("dashboard, today at 9:00 PM", useUnmergedTree = true).box(), side, "place at $side")
        }
    }

    @Test
    fun listRowsAndHeadingsUseSide() {
        for (side in sides) ui2 {
            val items = listOf(
                item(SendWhen.WhenFinished, LaterStatus.Held, LaterWhy.NeedsPerson).copy(id = "a", text = "held one"),
                item(SendWhen.Repeat(EVERY_DAY, 9, 0), nextAt = nov(4, 9)).copy(id = "b", text = "repeat one"),
                item(SendWhen.At(nov(3, 21))).copy(id = "c", text = "once one"),
            )
            show2 {
                ScheduledList(
                    items, { null }, look(side = side), MON_10AM, onOpen = {},
                    modifier = Modifier.width(width).height(600.dp).testTag("list"),
                )
            }
            val list = onNodeWithTag("list").box()
            for (h in listOf("Needs you", "Repeating", "Once")) {
                assertInset(list, onNodeWithText(h).box(), side, "heading $h at $side")
            }
            for (t in listOf("held one", "repeat one", "once one")) {
                assertInset(list, onNodeWithText(t, useUnmergedTree = true).box(), side, "row words $t at $side")
                assertFullWidth(list, onNode(hasClickAction() and hasText(t)).box(), "row $t at $side")
            }
            assertInset(list, onNodeWithText("A session, today at 9:00 PM", useUnmergedTree = true).box(), side, "second line at $side")
        }
    }

    @Test
    fun emptyMessageUsesSide() {
        for (side in sides) ui2 {
            show2 {
                ScheduledList(emptyList(), { null }, look(side = side), MON_10AM, onOpen = {}, modifier = Modifier.width(width).testTag("list"))
            }
            val list = onNodeWithTag("list").box()
            assertInset(list, onNodeWithText("Nothing is scheduled.").box(), side, "empty at $side")
            assertInset(
                list, onNodeWithText("Hold Send on a message, or Start on a new session, to pick when.").box(), side, "hint at $side",
            )
            // The space above stays as it was.
            close(list.top + 16.dp, onNodeWithText("Nothing is scheduled.").box().top, "empty top at $side")
        }
    }

    @Test
    fun contentPaddingStillGoesAroundTheList() = ui2 {
        val side = 24.dp
        show2 {
            ScheduledList(
                listOf(item(SendWhen.At(nov(3, 21))).copy(text = "padded")), { null }, look(side = side), MON_10AM, onOpen = {},
                modifier = Modifier.width(width).height(400.dp).testTag("list"),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
            )
        }
        val list = onNodeWithTag("list").box()
        val inside = DpRect(list.left + 8.dp, list.top, list.right - 8.dp, list.bottom)
        assertInset(inside, onNodeWithText("Once").box(), side, "heading")
        assertInset(inside, onNodeWithText("padded", useUnmergedTree = true).box(), side, "row words")
        assertFullWidth(inside, onNode(hasClickAction() and hasText("padded")).box(), "row")
        close(list.top + 10.dp + 16.dp, onNodeWithText("Once").box().top, "heading top")
    }

    @Test
    fun longWordsStillEllipsiseWithAWideSide() = ui2 {
        val long = "word ".repeat(60).trim()
        show2 { Box(Modifier.width(width).testTag("host")) { WaitingRow(item().copy(text = long), look(side = 48.dp), MON_10AM, onOpen = {}) } }
        val host = onNodeWithTag("host").box()
        val title = onNodeWithText(long, useUnmergedTree = true).box()
        assertInset(host, title, 48.dp, "long title")
        assertTrue(title.bottom - title.top < 40.dp, "still one line")
    }
}
