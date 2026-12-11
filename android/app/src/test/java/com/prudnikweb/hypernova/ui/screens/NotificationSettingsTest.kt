package com.prudnikweb.hypernova.ui.screens

import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.StationViewModel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.data.NotificationPrefs
import com.prudnikweb.hypernova.data.NotificationPrefsStore
import com.prudnikweb.hypernova.data.NotifyGroup
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.Screen
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.LocalAffirm
import com.prudnikweb.hypernova.ui.components.AffirmDialog
import com.prudnikweb.hypernova.ui.settings.NotificationDefaults
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Settings' notification controls (ui/settings/NotificationControls.kt): the switches for all
 * servers on the Notifications page, and the confirm that says a prompt would wait silently. The
 * tab itself in SettingsTabTest; here its rows, on their own so the pictures show them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+h1000dp")
class NotificationSettingsTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val daemons = mutableListOf<FakeDaemon>()

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
    }

    @After fun tearDown() {
        Kernel.setNotifications(NotificationPrefs())
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        daemons.forEach { it.close() }
    }

    private fun prefs() = NotificationPrefsStore.get(AndroidCore.app.storage)

    private fun pair(name: String): String {
        val d = FakeDaemon(name).also(daemons::add)
        d.snapshot = snapshot(name)
        Kernel.enrolled(Enrolment(d.base, "tok-$name", name, "m-$name", "dev-$name"))
        return Kernel.activeId!!
    }

    private fun linked() {
        val deadline = System.nanoTime() + 10_000_000_000
        while (Kernel.allHubs.isEmpty() || !Kernel.allHubs.all { it.reach.condition == ReachState.Open && it.synced }) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() > deadline) fail("every server linked (${Kernel.statuses})")
            Thread.sleep(3)
        }
    }

    private fun isSwitch(name: String) = hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

    private fun click(text: String, index: Int = 0) {
        rule.onAllNodesWithText(text)[index].performClick()
        rule.waitForIdle()
    }

    private fun flip(name: String) {
        rule.onNode(isSwitch(name)).performClick()
        rule.waitForIdle()
    }

    private fun defaults() {
        rule.setContent {
            Harness(spy) {
                com.prudnikweb.hypernova.ui.components.KitScreen { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) { NotificationDefaults() } }
            }
        }
        rule.waitForIdle()
    }

    // ─── The defaults ───

    @Test fun theGroupsFoldUnderTheMasterAndAllSevenAreThere() {
        pair("vega")
        linked()
        defaults()
        rule.onNode(isSwitch(str(R.string.shade_prefs))).assertIsOn()
        rule.onNodeWithText(str(R.string.nc_which_all)).assertExists()
        rule.onNodeWithText(str(R.string.nc_answers)).assertDoesNotExist()
        rule.snap("settings_notifications_folded")
        click(str(R.string.nc_which))
        val rows = listOf(R.string.nc_answers, R.string.nc_finished, R.string.nc_waiting, R.string.nc_errors, R.string.nc_limits, R.string.nc_later, R.string.nc_updates).map(::str)
        for (name in rows) rule.onNode(isSwitch(name)).assertIsOn()
        rule.snap("settings_notifications_unfolded")
    }

    @Test fun aGroupOtherThanAnswersTurnsOffAtOnceAndTheFoldCountsIt() {
        pair("vega")
        linked()
        defaults()
        click(str(R.string.nc_which))
        flip(str(R.string.nc_finished))
        flip(str(R.string.nc_updates))
        assertTrue(spy.confirms.isEmpty())
        assertEquals(setOf(NotifyGroup.Finished, NotifyGroup.Updates), prefs().off)
        rule.onNode(isSwitch(str(R.string.nc_finished))).assertIsOff()
        rule.onNodeWithText(str(R.string.nc_which_some, 5, 7)).assertExists()
    }

    @Test fun needsYourAnswerAsksFirstAndNothingChangesUntilYes() {
        pair("vega")
        linked()
        defaults()
        click(str(R.string.nc_which))
        flip(str(R.string.nc_answers))
        val ask = spy.confirms.single()
        assertEquals(str(R.string.nc_ask_answers), ask.heading)
        assertEquals(str(R.string.nc_ask_body), ask.mainText)
        assertTrue(ask.mainText, ask.mainText.contains("wait silently"))
        assertTrue(ask.risky)
        assertTrue("not yet", prefs().allows(Alert.Sort.Permit))
        rule.onNode(isSwitch(str(R.string.nc_answers))).assertIsOn()
        ask.onYes()
        rule.waitForIdle()
        assertFalse(prefs().allows(Alert.Sort.Inquiry))
        rule.onNode(isSwitch(str(R.string.nc_answers))).assertIsOff()
        // Back on needs no asking.
        flip(str(R.string.nc_answers))
        assertEquals(1, spy.confirms.size)
        assertTrue(prefs().allows(Alert.Sort.Proposal))
    }

    @Test fun withNoServerPairedNothingNeedsAskingAbout() {
        defaults()
        click(str(R.string.nc_which))
        flip(str(R.string.nc_answers))
        assertTrue(spy.confirms.isEmpty())
        assertFalse(prefs().allows(Alert.Sort.Permit))
    }

    @Test fun theMasterAsksFirstThenSaysWhatStillShowsAndHidesTheGroups() {
        pair("vega")
        linked()
        defaults()
        flip(str(R.string.shade_prefs))
        val ask = spy.confirms.single()
        assertEquals(str(R.string.nc_ask_master), ask.heading)
        assertTrue(prefs().master)
        ask.onYes()
        rule.waitForIdle()
        assertFalse(prefs().master)
        rule.onNode(isSwitch(str(R.string.shade_prefs))).assertIsOff()
        rule.onNodeWithText(str(R.string.nc_master_off_desc), substring = true).assertExists()
        rule.onNodeWithText(str(R.string.nc_which)).assertDoesNotExist()
        rule.snap("settings_notifications_master_off")
        // Back on: no asking.
        flip(str(R.string.shade_prefs))
        assertEquals(1, spy.confirms.size)
        assertTrue(prefs().master)
    }

    /** The confirm as RootScreen.kt shows it. */
    @Test fun theConfirmSaysItPlainly() {
        pair("vega")
        linked()
        rule.setContent {
            var shown by remember { mutableStateOf<AreYouSure?>(null) }
            Harness(spy) {
                CompositionLocalProvider(LocalAffirm provides { shown = it }) {
                    com.prudnikweb.hypernova.ui.components.KitScreen { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) { NotificationDefaults() } }
                }
                shown?.let { c -> AffirmDialog(true, c.heading, c.mainText, c.intent, c.onYes, { shown = null }, danger = c.risky) }
            }
        }
        rule.waitForIdle()
        flip(str(R.string.shade_prefs))
        rule.onNode(isDialog()).assertExists()
        rule.onNodeWithText(str(R.string.nc_ask_body)).assertExists()
        rule.onNodeWithText(str(R.string.nc_ask_action)).assertExists()
        rule.onNode(isDialog()).snap("settings_notifications_confirm")
    }

    // ─── In the tab ───

    @Config(qualifiers = "+h2000dp")
    @Test fun oneSetOfSwitchesForAllServersAndNoneOnAServersPage() {
        val vega = pair("vega")
        pair("pico")
        linked()
        Kernel.switchTo(vega)
        Kernel.showAll()
        val vm = StationViewModel(AndroidCore.app)
        rule.setContent { Harness(spy) { SettingsHost(vm) } }
        rule.waitForIdle()
        // One master, on the Notifications page; the permission's ask is there too (Robolectric's phone hasn't granted it).
        click(str(R.string.shade_prefs))
        assertEquals(Screen.NotificationSettings, vm.navigator.current)
        rule.onNode(isSwitch(str(R.string.shade_prefs))).assertExists()
        rule.onNodeWithText(str(R.string.shade_let)).performScrollTo().assertExists()
        vm.navigator.home()
        rule.waitForIdle()
        // A server's own page has no notifications row of any kind.
        for (server in listOf("pico", "vega")) {
            click(server)
            rule.onNodeWithText(str(R.string.computer_address)).assertExists()
            rule.onNodeWithText(str(R.string.shade_prefs)).assertDoesNotExist()
            vm.navigator.home()
            rule.waitForIdle()
        }
    }
}
