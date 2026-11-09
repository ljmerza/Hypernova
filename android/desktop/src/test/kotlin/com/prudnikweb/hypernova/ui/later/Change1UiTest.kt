package com.prudnikweb.hypernova.ui.later

import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.later.EVERY_DAY
import com.prudnikweb.hypernova.data.later.LaterStatus
import com.prudnikweb.hypernova.data.later.LaterWhy
import com.prudnikweb.hypernova.data.later.LocalLaterTime
import com.prudnikweb.hypernova.data.later.MON_10AM
import com.prudnikweb.hypernova.data.later.SendWhen
import com.prudnikweb.hypernova.data.later.UTC
import com.prudnikweb.hypernova.data.later.WEEKDAYS
import com.prudnikweb.hypernova.data.later.WaitingItem
import com.prudnikweb.hypernova.data.later.item
import com.prudnikweb.hypernova.data.later.newItem
import com.prudnikweb.hypernova.data.later.nov
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val isButton1 = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

@OptIn(ExperimentalTestApi::class)
private fun ui1(block: ComposeUiTest.() -> Unit) = runComposeUiTest { block() }

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.show1(content: @Composable () -> Unit) =
    setContent { CompositionLocalProvider(LocalLaterTime provides UTC) { content() } }

@OptIn(ExperimentalTestApi::class)
class NewSessionChooserTest {
    private fun ComposeUiTest.chooser(limited: Boolean = false, resetsAt: Long? = null, chosen: MutableList<SendWhen> = mutableListOf()) =
        show1 {
            SendLaterChooser(
                look(), sessionBusy = true, limited = limited, limitResetsAtMs = resetsAt, nowMs = MON_10AM,
                onChoose = { chosen += it }, onCancel = {}, forNewSession = true,
            )
        }

    @Test
    fun titleAndChoices() = ui1 {
        val chosen = mutableListOf<SendWhen>()
        chooser(chosen = chosen)
        onNodeWithText("Start later").assertExists()
        onNodeWithText("Send later").assertDoesNotExist()
        onNodeWithText("When this finishes").assertDoesNotExist()
        onNodeWithText("Right after its current work.").assertDoesNotExist()
        onNodeWithText("No limit right now, so this starts at once.").assertExists()
        listOf("When my limit resets", "At a time…", "Repeat…").forEach {
            onNodeWithText(it).assert(isButton1).assertHeightIsAtLeast(52.dp)
        }
        onNodeWithText("When my limit resets").performClick()
        assertEquals(listOf<SendWhen>(SendWhen.WhenLimitResets), chosen)
    }

    @Test
    fun limitSecondLineStarts() = ui1 {
        chooser(limited = true, resetsAt = nov(3, 16))
        onNodeWithText("Starts about 4:00 PM").assertExists()
        onNodeWithText("About 4:00 PM").assertDoesNotExist()
    }

    @Test
    fun stepsStillWork() = ui1 {
        chooser()
        onNodeWithText("Repeat…").performClick()
        onNodeWithText("Weekdays").performClick()
        onNodeWithText("Weekdays at 9:00 AM").assertExists()
        onNodeWithText("Start later").assertExists()
    }

    @Test
    fun defaultIsUnchanged() = ui1 {
        show1 { SendLaterChooser(look(), true, false, null, MON_10AM, onChoose = {}, onCancel = {}) }
        onNodeWithText("Send later").assertExists()
        onNodeWithText("When this finishes").assertExists()
        onNodeWithText("No limit right now, so this sends at once.").assertExists()
    }
}

@OptIn(ExperimentalTestApi::class)
class NewSessionRowTest {
    private fun ComposeUiTest.rowTexts(i: WaitingItem): List<String> {
        show1 { WaitingRow(i, look(), MON_10AM, onOpen = {}) }
        val row = onNode(hasClickAction())
        row.assert(isButton1).assertHeightIsAtLeast(48.dp)
        return row.fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
    }

    @Test
    fun titleAndFolderFirst() = ui1 {
        val texts = rowTexts(newItem(SendWhen.Repeat(WEEKDAYS, 9, 0), title = "Morning sweep"))
        assertEquals(listOf("Morning sweep", "dashboard, weekdays at 9:00 AM"), texts)
    }

    @Test
    fun messageWhenNoTitle() = ui1 {
        val texts = rowTexts(newItem(SendWhen.At(nov(3, 21))))
        assertEquals(listOf("Look over the open issues", "dashboard, today at 9:00 PM"), texts)
    }

    @Test
    fun folderGone() = ui1 {
        val texts = rowTexts(newItem(status = LaterStatus.Failed, why = LaterWhy.FolderGone))
        assertEquals("dashboard, that folder is gone", texts[1])
    }
}

@OptIn(ExperimentalTestApi::class)
class NewSessionDetailTest {
    private fun ComposeUiTest.detail(i: WaitingItem, withOpenLast: Boolean = true): MutableList<String> {
        val log = mutableListOf<String>()
        show1 {
            WaitingDetail(
                i, look(), MON_10AM,
                onSaveText = { log += "save" }, onChangeWhen = { log += "change" }, onCancelIt = { log += "cancel" },
                onTryAgain = { log += "try" }, onClose = { log += "close" },
                onOpenLast = if (withOpenLast) ({ log += "last" }) else null,
            )
        }
        return log
    }

    @Test
    fun startNowAndFolder() = ui1 {
        val log = detail(newItem())
        onNodeWithText("In /home/me/code/dashboard").assertExists()
        onNodeWithText("Send now").assertDoesNotExist()
        onNodeWithText("Start now").assert(isButton1).performClick()
        onNodeWithText("Open the last one").assertDoesNotExist()
        assertEquals(listOf("try"), log)
    }

    @Test
    fun heldReadsStartIt() = ui1 {
        val log = detail(newItem(status = LaterStatus.Held, why = LaterWhy.Limited))
        onNodeWithText("Send it").assertDoesNotExist()
        onNodeWithText("Start it").assert(isButton1).performClick()
        assertEquals(listOf("try"), log)
    }

    @Test
    fun sessionGoneDoesNotApply() = ui1 {
        detail(newItem(status = LaterStatus.Failed, why = LaterWhy.SessionGone))
        onNodeWithText("Start it").assertExists()
    }

    @Test
    fun folderGoneHasNoStart() = ui1 {
        val log = detail(newItem(status = LaterStatus.Failed, why = LaterWhy.FolderGone))
        onNodeWithText("That folder is gone").assertExists()
        onNodeWithText("Start it").assertDoesNotExist()
        onNodeWithText("Start now").assertDoesNotExist()
        onNodeWithText("Cancel it").performClick()
        onNodeWithText("Cancel this message?").assertExists()
        onNodeWithText("Cancel it").performClick()
        assertEquals(listOf("cancel"), log)
    }

    @Test
    fun openTheLastOne() = ui1 {
        val log = detail(newItem(SendWhen.Repeat(EVERY_DAY, 9, 0), lastSessionId = "s5"))
        onNodeWithText("Open the last one").assert(isButton1).performClick()
        assertEquals(listOf("last"), log)
    }

    @Test
    fun openTheLastOneNeedsTheCallbackAndALastSession() = ui1 {
        detail(newItem(SendWhen.Repeat(EVERY_DAY, 9, 0), lastSessionId = "s5"), withOpenLast = false)
        onNodeWithText("Open the last one").assertDoesNotExist()
    }

    @Test
    fun noLastSessionNoAction() = ui1 {
        detail(newItem(SendWhen.Repeat(EVERY_DAY, 9, 0), lastSessionId = null))
        onNodeWithText("Open the last one").assertDoesNotExist()
    }

    @Test
    fun oneOffWithLastSessionHasNoAction() = ui1 {
        detail(newItem(SendWhen.At(nov(4, 9)), lastSessionId = "s5"))
        onNodeWithText("Open the last one").assertDoesNotExist()
    }
}

@OptIn(ExperimentalTestApi::class)
class ScheduledListTest {
    private fun s(id: String, wh: SendWhen, status: LaterStatus = LaterStatus.Waiting, nextAt: Long? = null, createdAt: Long = 0, text: String = id) =
        item(wh, status, nextAt = nextAt).copy(id = id, createdAt = createdAt, text = text)

    private val names: (String) -> String? = { if (it == "s1") "Fixing login" else null }

    @Test
    fun groupsHeadingsAndOrder() = ui1 {
        val items = listOf(
            s("idle", SendWhen.WhenFinished),
            s("sent one", SendWhen.At(nov(3, 9)), LaterStatus.Sent),
            s("held", SendWhen.WhenFinished, LaterStatus.Held, createdAt = 50).copy(why = LaterWhy.NeedsPerson),
            s("failed", SendWhen.At(nov(3, 9)), LaterStatus.Failed, createdAt = 10).copy(why = LaterWhy.DeliveryFailed),
            s("rep late", SendWhen.Repeat(EVERY_DAY, 9, 0), nextAt = nov(5, 9)),
            newItem(SendWhen.Repeat(WEEKDAYS, 9, 0), nextAt = nov(4, 9), id = "rep soon", title = "rep soon"),
            s("at late", SendWhen.At(nov(6, 9))),
            s("at soon", SendWhen.At(nov(3, 12))),
        )
        val opened = mutableListOf<String>()
        show1 { ScheduledList(items, names, look(), MON_10AM, onOpen = { opened += it.id }, modifier = Modifier.height(2000.dp)) }
        val order = listOf(
            "Needs you", "failed", "held", "Repeating", "rep soon", "rep late", "Once", "at soon", "at late", "idle",
        )
        val tops = order.map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops, "order on screen")
        listOf("Needs you", "Repeating", "Once").forEach { onNodeWithText(it).assert(isHeading()) }
        onNodeWithText("sent one").assertDoesNotExist()
        onNodeWithText("Fixing login, couldn't send it").assertExists()
        onNodeWithText("dashboard, weekdays at 9:00 AM, next tomorrow").assertExists()
        onNode(hasText("rep late") and hasClickAction()).performClick()
        assertEquals(listOf("rep late"), opened)
    }

    @Test
    fun unnamedSessionAndEmptyGroupsLeftOut() = ui1 {
        val items = listOf(s("only", SendWhen.At(nov(3, 21))).copy(sessionId = "zz"))
        show1 { ScheduledList(items, names, look(), MON_10AM, onOpen = {}) }
        onNodeWithText("A session, today at 9:00 PM").assertExists()
        onNodeWithText("Once").assertExists()
        onNodeWithText("Needs you").assertDoesNotExist()
        onNodeWithText("Repeating").assertDoesNotExist()
    }

    @Test
    fun scrollsByItself() = ui1 {
        val items = (0 until 40).map { s("m$it", SendWhen.At(nov(4, 9) + it * 60_000L)) }
        show1 { ScheduledList(items, names, look(), MON_10AM, onOpen = {}, modifier = Modifier.height(300.dp)) }
        onNode(hasScrollAction()).performScrollToNode(hasText("m39"))
        onNodeWithText("m39").assertExists()
    }

    @Test
    fun emptyAndOnlySent() = ui1 {
        show1 { ScheduledList(listOf(s("x", SendWhen.WhenFinished, LaterStatus.Sent)), names, look(), MON_10AM, onOpen = {}) }
        onNodeWithText("Nothing is scheduled.").assertExists()
        onNodeWithText("Hold Send on a message, or Start on a new session, to pick when.").assertExists()
        onNodeWithText("x").assertDoesNotExist()
        assertTrue(onAllNodesWithText("Once").fetchSemanticsNodes().isEmpty())
    }
}
