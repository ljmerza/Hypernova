package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.NotificationPrefs
import com.prudnikweb.hypernova.data.NotificationPrefsStore
import com.prudnikweb.hypernova.data.NotifyGroup
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.msg
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.alerts
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/** Each kind of the phone's alerts, from the daemon's message to what the tray is told, through the real window and hub. */
@OptIn(ExperimentalTestApi::class)
class NotifyAlertsTest {
    private lateinit var d: FakeDaemon
    private var e: FakeDaemon? = null

    @Before fun fresh() {
        DesktopRig.allowSlowCpu()
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        alerts.shown.clear()
        alerts.available = true
    }

    @After fun tearDown() {
        main { Kernel.markInView(true); shell.settings = false }
        DesktopRig.reset()
        NotificationPrefsStore.set(platform.storage, NotificationPrefs())
        d.close()
        e?.close()
    }

    private val name = "Migrate the payments table"
    private val secret = "the password is hunter2-do-not-show"

    private fun busy(id: String = "s1", title: String = name) = session(id, state = "busy", title = title)

    private fun moved(state: String, id: String = "s1", title: String = name, at: Long = 2_000L) =
        msg("chat.changed") { put("chat", session(id, state = state, title = title, lastActivityAt = at) { put("latestWords", secret) }) }

    private fun ComposeUiTest.open(vararg sessions: JSONObject = arrayOf(busy())) {
        d.snapshot = snapshot("vega", sessions = sessions.toList())
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("its sessions") { Kernel.running?.chats?.size == sessions.size }
    }

    private fun looking(on: Boolean) = main { Kernel.markInView(on) }

    /** Past the hub's own wait before it calls a session moved. */
    private fun settle() = Thread.sleep(2_200)

    private fun ComposeUiTest.said(title: String, text: String) {
        until("the alert $title") { alerts.shown.isNotEmpty() }
        assertEquals(title to text, alerts.shown.last())
        assertFalse("never what", alerts.shown.any { (a, b) -> "hunter2" in a + b })
    }

    @Test fun aFinishedSessionIsSaidOnce() = runDesktopComposeUiTest(900, 700) {
        open()
        looking(false)
        d.push(moved("resting"))
        said(Ui.alert_heading_wrapped.format(name), Ui.desk_alert_done.text())
        d.push(moved("busy"))
        d.push(moved("resting"))
        settle()
        assertEquals(1, alerts.shown.size)
    }

    @Test fun aWaitingSessionIsSaid() = runDesktopComposeUiTest(900, 700) {
        open()
        looking(false)
        d.push(moved("your_turn"))
        said(Ui.alert_heading_pending.format(name), Ui.desk_alert_body.text())
    }

    @Test fun aFailedSessionIsSaid() = runDesktopComposeUiTest(900, 700) {
        open()
        looking(false)
        d.push(moved("broke"))
        said(Ui.alert_heading_fault.format(name), Ui.desk_alert_broke.text())
    }

    @Test fun aDeadJobIsSaidOnce() = runDesktopComposeUiTest(900, 700) {
        open()
        looking(false)
        val died = msg("job.died") { put("chatRef", "s1").put("chore", "j1").put("cause", secret).put("moment", 5_000L) }
        d.push(died)
        said(Ui.alert_heading_fault.format(name), Ui.desk_alert_broke.text())
        d.push(died)
        settle()
        assertEquals(1, alerts.shown.size)
    }

    private fun updateFailed() = msg("upgrade.changed") {
        put(
            "upgrade",
            JSONObject().put("automatic", true).put("present", true).put("condition", "resting").put(
                "failure", JSONObject().put("marker", "v0.9.0").put("because", secret).put("moment", 5_000L).put("remedy", 9_000L),
            ),
        )
    }

    @Test fun aServersUpdateThatFailedIsSaidOnce() = runDesktopComposeUiTest(900, 700) {
        open()
        looking(false)
        d.push(updateFailed())
        said("vega", Ui.desk_alert_update.text())
        d.push(updateFailed())
        settle()
        assertEquals(1, alerts.shown.size)
    }

    private fun note() = msg("notice.raised") {
        put("notice", JSONObject().put("ref", "no_1").put("handle", "Waiting message").put("content", secret).put("toward", "handset"))
    }

    @Test fun aMessageThatIsStillWaitingIsSaidOnce() = runDesktopComposeUiTest(900, 700) {
        // The notes this computer has seen are kept: one of this run's own.
        open()
        looking(false)
        d.push(note())
        said("Waiting message", Ui.desk_alert_note.text())
        d.push(note())
        settle()
        assertEquals(1, alerts.shown.size)
    }

    @Test fun theSessionOnScreenInTheFrontWindowIsNeverAnAlert() = runDesktopComposeUiTest(900, 700) {
        open()
        choose(name)
        d.push(moved("resting"))
        settle()
        d.push(moved("broke", at = 3_000L))
        settle()
        assertEquals(emptyList<Pair<String, String>>(), alerts.shown.toList())
    }

    @Test fun aGroupTurnedOffIsQuietAndTheOthersAreNot() = runDesktopComposeUiTest(900, 700) {
        open()
        main { NotificationPrefsStore.set(platform.storage, NotificationPrefs(off = setOf(NotifyGroup.Finished, NotifyGroup.Updates))) }
        looking(false)
        d.push(moved("resting"))
        d.push(updateFailed())
        settle()
        assertEquals(emptyList<Pair<String, String>>(), alerts.shown.toList())
        d.push(moved("busy"))
        d.push(moved("broke", at = 3_000L))
        said(Ui.alert_heading_fault.format(name), Ui.desk_alert_broke.text())
    }

    @Test fun aClickOpensThatSessionFromWhereverTheWindowWas() = runDesktopComposeUiTest(900, 700) {
        open(busy(), busy("s2", "Another one"))
        choose("Another one")
        looking(false)
        d.push(moved("resting"))
        until("the alert") { alerts.shown.size == 1 }
        main { shell.settings = true; shell.page = Page.History }
        var raised = 0
        main { shell.raise = { raised++ } }
        main { alerts.clicked() }
        waitForIdle()
        assertEquals("brought to the front", 1, raised)
        assertFalse(shell.settings)
        assertEquals(Page.Sessions, shell.page)
        assertEquals("s1", shell.chosen(Kernel.activeId!!))
        inPane(name, substring = true).assertExists()
        main { shell.raise = {} }
    }

    @Test fun anotherServersAlertNamesItAndItsClickPutsItOnScreen() = runDesktopComposeUiTest(900, 700) {
        open()
        val first = Kernel.activeId!!
        val other = FakeDaemon("atlas", lan = true).also { e = it }
        other.snapshot = snapshot("atlas", sessions = listOf(busy("s1", "Index the archive")))
        pairedWith(other)
        val second = Kernel.activeId!!
        main { Kernel.switchTo(first) }
        until("its sessions") { Kernel.hub(second)?.chats?.size == 1 }
        // In front, with the first server on screen: the second's still alerts.
        other.push(moved("resting", title = "Index the archive"))
        said(Ui.alert_heading_wrapped.format("Index the archive"), "atlas\n" + Ui.desk_alert_done.text())
        main { alerts.clicked() }
        waitForIdle()
        assertEquals(second, Kernel.activeId)
        assertEquals("s1", shell.chosen(second))
        inPane("Index the archive", substring = true).assertExists()
    }

    @Test fun withNoTrayNothingBreaks() = runDesktopComposeUiTest(900, 700) {
        alerts.available = false
        open()
        looking(false)
        d.push(moved("resting"))
        settle()
        assertFalse(Kernel.alerts.mayAlert())
    }
}
