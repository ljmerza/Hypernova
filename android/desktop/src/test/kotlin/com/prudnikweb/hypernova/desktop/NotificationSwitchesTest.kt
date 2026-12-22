package com.prudnikweb.hypernova.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.NotificationPrefs
import com.prudnikweb.hypernova.data.NotificationPrefsStore
import com.prudnikweb.hypernova.data.NotifyGroup
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.alerts
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.ui.AtlasTheme
import com.prudnikweb.hypernova.desktop.ui.DeskNotifications
import com.prudnikweb.hypernova.ui.LocalAffirm
import com.prudnikweb.hypernova.ui.theme.Hue
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The desktop's notification switches on their own: the phone's, in the shared drawing, as the Settings page will hold them. */
@OptIn(ExperimentalTestApi::class)
class NotificationSwitchesTest {
    private var asked: AreYouSure? = null

    @Before fun fresh() {
        DesktopRig.allowSlowCpu()
        shell
        DesktopRig.reset()
        alerts.available = true
        main { NotificationPrefsStore.set(platform.storage, NotificationPrefs()) }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        alerts.available = true
        main { NotificationPrefsStore.set(platform.storage, NotificationPrefs()) }
    }

    private fun words(k: Str) = DesktopStrings.text(k)

    private fun prefs() = NotificationPrefsStore.get(platform.storage)

    private fun ComposeUiTest.show() {
        setContent {
            AtlasTheme(reduced = true) {
                CompositionLocalProvider(LocalAffirm provides { asked = it }) {
                    Box(Modifier.fillMaxSize().background(Hue.ground).padding(16.dp), contentAlignment = Alignment.TopCenter) {
                        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) { DeskNotifications() }
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.row(k: Str) = onNodeWithText(words(k))

    private fun ComposeUiTest.press(k: Str) {
        row(k).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.top(k: Str) = row(k).fetchSemanticsNode().positionInRoot

    @Test fun everyGroupHasItsSwitchAndWhatItSaysIsKept() = runDesktopComposeUiTest(1200, 800) {
        show()
        for (k in listOf(Str.nc_answers, Str.nc_finished, Str.nc_waiting, Str.nc_errors, Str.nc_limits, Str.nc_later, Str.nc_updates)) row(k).assertIsOn()
        press(Str.nc_finished)
        row(Str.nc_finished).assertIsOff()
        assertEquals(setOf(NotifyGroup.Finished), prefs().off)
        // Kept on the computer, as the phone keeps its own.
        assertEquals(setOf(NotifyGroup.Finished), NotificationPrefs.load(com.prudnikweb.hypernova.data.PrefsKeyValue(platform.storage.prefs("hypernova"))).off)
        press(Str.nc_finished)
        row(Str.nc_finished).assertIsOn()
        assertTrue(prefs().off.isEmpty())
    }

    @Test fun aSwitchIsFlippedByTheKeyboard() = runDesktopComposeUiTest(1200, 800) {
        show()
        row(Str.nc_errors).performSemanticsAction(SemanticsActions.RequestFocus)
        row(Str.nc_errors).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(setOf(NotifyGroup.Errors), prefs().off)
    }

    @Test fun theMasterOffHidesTheGroupsAndSaysWhatStaysInThisWindowsWords() = runDesktopComposeUiTest(1200, 800) {
        show()
        press(Str.shade_prefs)
        assertEquals("nothing paired, nothing to ask about", null, asked)
        assertEquals(false, prefs().master)
        onNodeWithText(Ui.desk_nc_master_off.text()).assertExists()
        row(Str.nc_answers).assertDoesNotExist()
        press(Str.shade_prefs)
        row(Str.nc_answers).assertExists()
    }

    @Test fun silencingPromptsAsksFirstWhileAServerIsPaired() = runDesktopComposeUiTest(1200, 800) {
        val d = FakeDaemon("vega", lan = true)
        try {
            d.snapshot = snapshot("vega")
            show()
            pairedWith(d)
            press(Str.nc_answers)
            assertEquals(words(Str.nc_ask_answers), asked?.heading)
            assertTrue("not yet", prefs().off.isEmpty())
            main { asked!!.onYes() }
            waitForIdle()
            assertEquals(setOf(NotifyGroup.Answers), prefs().off)
        } finally {
            main { for (s in Kernel.servers.map { it.id }) Kernel.forget(s) }
            d.close()
        }
    }

    @Test fun withNoTrayTheySaySo() = runDesktopComposeUiTest(1200, 800) {
        alerts.available = false
        show()
        onNodeWithText(Ui.desk_alerts_no_tray.text()).assertExists()
        press(Str.nc_finished)
        assertEquals("still the owner's to set", setOf(NotifyGroup.Finished), prefs().off)
    }

    @Test fun withATrayThereIsNoSuchLine() = runDesktopComposeUiTest(1200, 800) {
        show()
        row(Str.nc_finished).assertExists()
        onNodeWithText(Ui.desk_alerts_no_tray.text()).assertDoesNotExist()
    }

    @Test fun inAWideWindowTwoStandBesideEachOther() = runDesktopComposeUiTest(1200, 800) {
        show()
        assertEquals(top(Str.nc_answers).y, top(Str.nc_finished).y)
        assertTrue(top(Str.nc_answers).x < top(Str.nc_finished).x)
        sideBySideAreEvenAndAllOfThemShow()
    }

    /** The pairs' boxes are as tall as each other and no taller than their words need: all seven are in the window. */
    private fun ComposeUiTest.sideBySideAreEvenAndAllOfThemShow() {
        fun box(k: Str) = row(k).fetchSemanticsNode().boundsInRoot
        for ((a, b) in listOf(Str.nc_answers to Str.nc_finished, Str.nc_waiting to Str.nc_errors, Str.nc_limits to Str.nc_later)) {
            assertEquals("$a and $b", box(a).height, box(b).height, 0.5f)
        }
        assertTrue("short rows: ${box(Str.nc_answers).height}", box(Str.nc_answers).height < 110f)
        assertTrue(box(Str.nc_updates).bottom <= 700f)
    }

    @Test fun theyStayEvenWhereTheWordsWrapMore() = runDesktopComposeUiTest(600, 700) {
        show()
        sideBySideAreEvenAndAllOfThemShow()
    }

    @Test fun inANarrowWindowTheyStandUnderEachOther() = runDesktopComposeUiTest(480, 900) {
        show()
        assertTrue(top(Str.nc_answers).y < top(Str.nc_finished).y)
        assertEquals(top(Str.nc_answers).x, top(Str.nc_finished).x)
    }

    private fun draw(w: Int, h: Int, name: String, tray: Boolean = true) = runDesktopComposeUiTest(w, h) {
        alerts.available = tray
        main { NotificationPrefsStore.set(platform.storage, NotificationPrefs(off = setOf(NotifyGroup.Waiting))) }
        show()
        render(name)
    }

    @Test fun drawnWide() = draw(1600, 900, "notifications-wide")

    @Test fun drawnOrdinary() = draw(1200, 800, "notifications-ordinary")

    @Test fun drawnNarrow() = draw(600, 700, "notifications-narrow")

    @Test fun drawnWithNoTray() = draw(600, 700, "notifications-no-tray", tray = false)
}
