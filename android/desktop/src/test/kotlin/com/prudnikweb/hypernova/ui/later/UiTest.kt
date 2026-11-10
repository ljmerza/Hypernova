package com.prudnikweb.hypernova.ui.later

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.prudnikweb.hypernova.data.later.nov
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

fun look(reducedMotion: Boolean = true, side: Dp = 16.dp) = LaterLook(
    ink = Color(0xFF111111), muted = Color(0xFF666666), faint = Color(0xFF999999), accent = Color(0xFF2255DD),
    warning = Color(0xFFB07000), danger = Color(0xFFC02020), rule = Color(0xFFDDDDDD), raised = Color(0xFFF0F0F0),
    title = TextStyle(fontSize = 20.sp), body = TextStyle(fontSize = 16.sp), small = TextStyle(fontSize = 13.sp),
    figure = TextStyle(fontSize = 24.sp), reducedMotion = reducedMotion, side = side,
)

private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

@OptIn(ExperimentalTestApi::class)
private fun ui(block: ComposeUiTest.() -> Unit) = runComposeUiTest { block() }

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.show(content: @Composable () -> Unit) =
    setContent { CompositionLocalProvider(LocalLaterTime provides UTC) { content() } }

private class Chosen {
    val choices = mutableListOf<SendWhen>()
    var cancels = 0
}

@OptIn(ExperimentalTestApi::class)
class ChooserTest {
    private fun ComposeUiTest.chooser(
        busy: Boolean = true,
        limited: Boolean = false,
        resetsAt: Long? = null,
        now: Long = MON_10AM,
        initial: SendWhen? = null,
        reducedMotion: Boolean = true,
    ): Chosen {
        val c = Chosen()
        show {
            SendLaterChooser(
                look(reducedMotion), sessionBusy = busy, limited = limited, limitResetsAtMs = resetsAt, nowMs = now,
                initial = initial, onChoose = { c.choices += it }, onCancel = { c.cancels++ },
            )
        }
        return c
    }

    @Test
    fun showsTitleAndChoices() = ui {
        chooser()
        onNodeWithText("Send later").assertExists()
        listOf("When this finishes", "When my limit resets", "At a time…", "Repeat…").forEach {
            onNodeWithText(it).assert(isButton).assertHeightIsAtLeast(52.dp)
        }
        onNodeWithText("Right after its current work.").assertExists()
        onNodeWithText("No limit right now, so this sends at once.").assertExists()
    }

    @Test
    fun secondLinesWhenIdleAndLimited() = ui {
        chooser(busy = false, limited = true, resetsAt = nov(3, 16))
        onNodeWithText("It isn't working right now, so this sends at once.").assertExists()
        onNodeWithText("About 4:00 PM").assertExists()
        onNodeWithText("Right after its current work.").assertDoesNotExist()
    }

    @Test
    fun knownResetTimeShownEvenWhenNotLimited() = ui {
        chooser(limited = false, resetsAt = nov(4, 16))
        onNodeWithText("About tomorrow at 4:00 PM").assertExists()
    }

    @Test
    fun limitedWithoutATime() = ui {
        chooser(limited = true, resetsAt = null)
        onNodeWithText("As soon as it resets.").assertExists()
        onNodeWithText("No limit right now, so this sends at once.").assertDoesNotExist()
    }

    @Test
    fun firstTwoChooseAtOnce() = ui {
        val c = chooser()
        onNodeWithText("When this finishes").performClick()
        onNodeWithText("When my limit resets").performClick()
        assertEquals(listOf(SendWhen.WhenFinished, SendWhen.WhenLimitResets), c.choices)
    }

    @Test
    fun cancel() = ui {
        val c = chooser()
        onNodeWithText("Cancel").assert(isButton).performClick()
        assertEquals(1, c.cancels)
        assertTrue(c.choices.isEmpty())
    }

    @Test
    fun atStepQuickChoices() = ui {
        val c = chooser()
        onNodeWithText("At a time…").performClick()
        listOf("In 1 hour", "In 3 hours", "Tonight at 9", "Tomorrow at 9").forEach { onNodeWithText(it).assert(isButton) }
        onNodeWithText("Tonight at 9").performClick()
        onNodeWithText("In 3 hours").performClick()
        assertEquals(listOf<SendWhen>(SendWhen.At(nov(3, 21)), SendWhen.At(nov(3, 13))), c.choices)
    }

    @Test
    fun pastQuickChoicesLeftOut() = ui {
        chooser(now = nov(3, 22))
        onNodeWithText("At a time…").performClick()
        onNodeWithText("Tonight at 9").assertDoesNotExist()
        onNodeWithText("In 1 hour").assertExists()
        onNodeWithText("Tomorrow at 9").assertExists()
    }

    @Test
    fun atStepDayRowSteppersAndSet() = ui {
        val c = chooser()
        onNodeWithText("At a time…").performClick()
        listOf("Today", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { onNodeWithText(it).assertExists() }
        onNodeWithText("Today").assertIsSelected()
        onNodeWithText("Mon 3 Nov at 11:00 AM").assertExists()
        onNodeWithText("Wed").performClick()
        onNodeWithText("Wed").assertIsSelected()
        onNodeWithContentDescription("Later hour").assert(isButton).performClick()
        onNodeWithContentDescription("Later minute").performClick()
        onNodeWithContentDescription("Later minute").performClick()
        onNodeWithText("Wed 5 Nov at 12:10 PM").assertExists()
        onNodeWithText("Set").assertIsEnabled().performClick()
        assertEquals(listOf<SendWhen>(SendWhen.At(nov(5, 12, 10))), c.choices)
    }

    @Test
    fun steppersWrap() = ui {
        chooser(initial = SendWhen.At(nov(4, 23, 55)))
        onNodeWithText("Tue 4 Nov at 11:55 PM").assertExists()
        onNodeWithContentDescription("Later minute").performClick()
        onNodeWithText("Tue 4 Nov at 11:00 PM").assertExists()
        onNodeWithContentDescription("Later hour").performClick()
        onNodeWithText("Tue 4 Nov at 12:00 AM").assertExists()
        onNodeWithContentDescription("Earlier minute").performClick()
        onNodeWithText("Tue 4 Nov at 12:55 AM").assertExists()
        onNodeWithContentDescription("Earlier hour").performClick()
        onNodeWithText("Tue 4 Nov at 11:55 PM").assertExists()
        onNodeWithContentDescription("Hour 11 PM").assertExists()
        onNodeWithContentDescription("Minute 55").assertExists()
    }

    @Test
    fun longPressRepeats() = ui {
        chooser()
        onNodeWithText("At a time…").performClick()
        onNodeWithContentDescription("Later hour").assertExists()
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Later hour").performTouchInput { down(center) }
        mainClock.advanceTimeBy(1_000)
        onNodeWithContentDescription("Later hour").performTouchInput { up() }
        mainClock.autoAdvance = true
        waitForIdle()
        val hour = onNodeWithContentDescription("Hour", substring = true).fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.ContentDescription)!!.single()
        // One step on press, then several more while held: well past noon.
        val shown = hour.removePrefix("Hour ")
        assertTrue(shown != "11 AM" && shown != "12 PM", "expected several steps, got $shown")
    }

    @Test
    fun setDisabledForAPastTime() = ui {
        chooser(initial = SendWhen.At(nov(3, 9)))
        onNodeWithText("Mon 3 Nov at 9:00 AM").assertExists()
        onNodeWithText("Set").assertIsNotEnabled()
        onNodeWithText("That time has passed").assertExists()
        onNodeWithContentDescription("Later hour").performClick()
        onNodeWithText("Set").assertIsNotEnabled()
        onNodeWithContentDescription("Later hour").performClick()
        onNodeWithText("Set").assertIsEnabled()
        onNodeWithText("That time has passed").assertDoesNotExist()
    }

    @Test
    fun initialAtOpensItsStep() = ui {
        chooser(initial = SendWhen.At(nov(6, 14, 30)))
        onNodeWithText("Thu").assertIsSelected()
        onNodeWithText("Thu 6 Nov at 2:30 PM").assertExists()
        onNodeWithText("Back").assert(isButton).performClick()
        onNodeWithText("When this finishes").assertExists()
    }

    @Test
    fun initialSimpleChoiceIsMarked() = ui {
        chooser(initial = SendWhen.WhenLimitResets)
        onNodeWithText("When my limit resets").assertIsSelected()
    }

    @Test
    fun repeatStep() = ui {
        val c = chooser()
        onNodeWithText("Repeat…").performClick()
        val order = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val lefts = order.map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot.left }
        assertEquals(lefts.sorted(), lefts, "toggles start on Monday")
        order.forEach { onNodeWithText(it).assertIsOff() }
        onNodeWithText("Set").assertIsNotEnabled()
        onNodeWithText("Choose at least one day").assertExists()
        onNodeWithText("Mon").performClick()
        onNodeWithText("Thu").performClick()
        onNodeWithText("Mon").assertIsOn()
        onNodeWithText("Mon and Thu at 9:00 AM").assertExists()
        onNodeWithContentDescription("Later minute").performClick()
        onNodeWithText("Set").assertIsEnabled().performClick()
        assertEquals(listOf<SendWhen>(SendWhen.Repeat(setOf(1, 4), 9, 5)), c.choices)
    }

    @Test
    fun repeatShortcuts() = ui {
        chooser()
        onNodeWithText("Repeat…").performClick()
        onNodeWithText("Weekdays").assert(isButton).performClick()
        onNodeWithText("Weekdays at 9:00 AM").assertExists()
        onNodeWithText("Fri").assertIsOn()
        onNodeWithText("Sat").assertIsOff()
        onNodeWithText("Every day").performClick()
        onNodeWithText("Every day at 9:00 AM").assertExists()
        onNodeWithText("Sun").assertIsOn()
        onNodeWithText("Sun").performClick()
        onNodeWithText("Mon, Tue, Wed, Thu, Fri and Sat at 9:00 AM").assertExists()
    }

    @Test
    fun initialRepeatOpensItsStep() = ui {
        val c = chooser(initial = SendWhen.Repeat(WEEKDAYS, 7, 30))
        onNodeWithText("Weekdays at 7:30 AM").assertExists()
        onNodeWithText("Tue").assertIsOn()
        onNodeWithText("Sun").assertIsOff()
        onNodeWithText("Set").performClick()
        assertEquals(listOf<SendWhen>(SendWhen.Repeat(WEEKDAYS, 7, 30)), c.choices)
    }

    @Test
    fun worksWithMotion() = ui {
        chooser(reducedMotion = false)
        onNodeWithText("Repeat…").performClick()
        waitForIdle()
        onNodeWithText("Every day").performClick()
        onNodeWithText("Every day at 9:00 AM").assertExists()
        onNodeWithText("Back").performClick()
        waitForIdle()
        onNodeWithText("At a time…").assertExists()
    }
}

@OptIn(ExperimentalTestApi::class)
class RowTest {
    @Test
    fun rowIsOneButtonReadingBoth() = ui {
        var opened = 0
        val i = item(SendWhen.At(nov(3, 21)))
        show { WaitingRow(i, look(), MON_10AM, onOpen = { opened++ }) }
        val row = onNode(hasClickAction())
        row.assert(isButton).assertHeightIsAtLeast(48.dp)
        val texts = row.fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertEquals(listOf("Run the tests again", "Today at 9:00 PM"), texts)
        row.performClick()
        assertEquals(1, opened)
    }

    @Test
    fun rowShowsStatusWords() = ui {
        val i = item(status = LaterStatus.Failed, why = LaterWhy.SessionGone)
        show { WaitingRow(i, look(), MON_10AM, onOpen = {}) }
        onNode(hasText("That session has ended")).assertExists()
    }
}

@OptIn(ExperimentalTestApi::class)
class DetailTest {
    private class Calls {
        val saved = mutableListOf<String>()
        val log = mutableListOf<String>()
    }

    private fun ComposeUiTest.detail(i: WaitingItem): Calls {
        val c = Calls()
        show {
            WaitingDetail(
                i, look(), MON_10AM,
                onSaveText = { c.saved += it; c.log += "save" },
                onChangeWhen = { c.log += "change" },
                onCancelIt = { c.log += "cancel" },
                onTryAgain = { c.log += "try" },
                onClose = { c.log += "close" },
            )
        }
        return c
    }

    @Test
    fun waitingItemActions() = ui {
        val c = detail(item(SendWhen.At(nov(4, 9))))
        onNodeWithText("Waiting message").assertExists()
        onNode(hasSetTextAction()).assertTextEquals("Run the tests again", includeEditableText = true)
        onNodeWithText("Tomorrow at 9:00 AM").assertExists()
        onNodeWithText("Send it").assertDoesNotExist()
        onNodeWithText("Change when").assert(isButton).performClick()
        onNodeWithText("Send now").assert(isButton).performClick()
        onNodeWithText("Close").assert(isButton).performClick()
        assertEquals(listOf("change", "try", "close"), c.log)
    }

    @Test
    fun readyHasSendNow() = ui {
        val c = detail(item(status = LaterStatus.Ready))
        onNodeWithText("Going next").assertExists()
        onNodeWithText("Send now").performClick()
        assertEquals(listOf("try"), c.log)
    }

    @Test
    fun saveOnlyWhenChangedAndNotBlank() = ui {
        val c = detail(item())
        onNodeWithText("Save").assertDoesNotExist()
        onNode(hasSetTextAction()).performTextReplacement("Run them once more")
        onNodeWithText("Save").assert(isButton).performClick()
        assertEquals(listOf("Run them once more"), c.saved)
        onNode(hasSetTextAction()).performTextReplacement("   ")
        onNodeWithText("Save").assertDoesNotExist()
        onNode(hasSetTextAction()).performTextReplacement("Run the tests again")
        onNodeWithText("Save").assertDoesNotExist()
    }

    @Test
    fun sendNowKeepsAnUnsavedEdit() = ui {
        val c = detail(item())
        onNode(hasSetTextAction()).performTextReplacement("Edited")
        onNodeWithText("Send now").performClick()
        assertEquals(listOf("save", "try"), c.log)
        assertEquals(listOf("Edited"), c.saved)
    }

    @Test
    fun cancelAsksFirst() = ui {
        val c = detail(item())
        onNodeWithText("Cancel this message?").assertDoesNotExist()
        onNodeWithText("Cancel it").assert(isButton).performClick()
        onNodeWithText("Cancel this message?").assertExists()
        assertTrue(c.log.isEmpty())
        onNodeWithText("Keep it").assert(isButton).performClick()
        onNodeWithText("Cancel this message?").assertDoesNotExist()
        assertTrue(c.log.isEmpty())
        onNodeWithText("Cancel it").performClick()
        onAllNodesWithText("Cancel it").assertCountEquals(1)
        onNodeWithText("Cancel it").performClick()
        assertEquals(listOf("cancel"), c.log)
    }

    @Test
    fun heldAndFailedReadSendIt() = ui {
        var current by mutableStateOf(item(status = LaterStatus.Held, why = LaterWhy.Missed))
        val log = mutableListOf<String>()
        show {
            WaitingDetail(current, look(), MON_10AM, {}, {}, {}, onTryAgain = { log += "try" }, onClose = {})
        }
        onNodeWithText("Missed its time. Send it or cancel it?").assertExists()
        onNodeWithText("Send now").assertDoesNotExist()
        onNodeWithText("Send it").assert(isButton).performClick()
        current = item(status = LaterStatus.Failed, why = LaterWhy.DeliveryFailed)
        waitForIdle()
        onNodeWithText("Couldn't send it").assertExists()
        onNodeWithText("Send it").performClick()
        assertEquals(listOf("try", "try"), log)
    }

    @Test
    fun sessionGoneHasNoSend() = ui {
        val c = detail(item(status = LaterStatus.Failed, why = LaterWhy.SessionGone))
        onNodeWithText("That session has ended").assertExists()
        onNodeWithText("Send it").assertDoesNotExist()
        onNodeWithText("Send now").assertDoesNotExist()
        onNodeWithText("Cancel it").performClick()
        onNodeWithText("Cancel it").performClick()
        assertEquals(listOf("cancel"), c.log)
    }

    @Test
    fun sentItemIsReadOnlyWithOnlyClose() = ui {
        val c = detail(item(status = LaterStatus.Sent, lastSentAt = MON_10AM - 2 * 60_000))
        onNodeWithText("Run the tests again").assertExists()
        onNodeWithText("Sent 2 minutes ago").assertExists()
        onNode(hasSetTextAction()).assertDoesNotExist()
        onAllNodes(hasClickAction()).assertCountEquals(1)
        onNodeWithText("Close").assert(isButton).performClick()
        assertEquals(listOf("close"), c.log)
    }

    @Test
    fun repeatShowsTimesSent() = ui {
        detail(item(SendWhen.Repeat(EVERY_DAY, 9, 0), timesSent = 3))
        onNodeWithText("Sent 3 times so far.").assertExists()
    }

    @Test
    fun repeatNeverSentShowsNoCount() = ui {
        detail(item(SendWhen.Repeat(EVERY_DAY, 9, 0)))
        onNodeWithText("so far", substring = true).assertDoesNotExist()
        onNode(hasContentDescription("Message")).assertExists()
    }
}
