package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.AccountsBook
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Settings' accounts drawn at three window sizes in desktop/build/renders (accounts-*.png), for someone to look at. The data is invented. */
@OptIn(ExperimentalTestApi::class)
class AccountsRendersTest {
    private lateinit var d: FakeDaemon
    private val server = AccountsServer()
    private fun word(s: Str) = DesktopStrings.text(s)

    @Before fun fresh() {
        DesktopRig.reset()
        shell.settings = false
        DesktopRig.allowSlowCpu()
        platform.storage.prefs("hypernova").edit().clear().apply()
        AccountsBook.forget()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "An old one")))
        server.install(d)
    }

    @After fun tearDown() {
        DesktopRig.reset()
        shell.settings = false
        AccountsBook.forget()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
        onNode(hasText(Ui.desk_settings.text()) and hasClickAction()).performClick()
        waitForIdle()
        until("the accounts") { onAllNodes(hasText(word(Str.acc_title_codex))).fetchSemanticsNodes().isNotEmpty() }
        toTheEnd()
    }

    /** The page as far down as it goes, so the accounts stand in the middle of the picture and not at its edge. */
    private fun ComposeUiTest.toTheEnd() {
        onAllNodes(hasScrollAction()).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        waitForIdle()
    }

    private fun ComposeUiTest.pictures(size: String) {
        up()
        assertTrue(render("accounts-$size-list").length() > 0)
        onAllNodes(hasText(word(Str.acc_switch)) and hasClickAction()).onFirst().performClick()
        until("the ask") { onAllNodes(hasText("none is stopped or restarted", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        render("accounts-$size-ask")
        onAllNodes(hasText(word(Str.acc_cancel)) and hasClickAction()).onFirst().performClick()
        waitForIdle()
        onAllNodes(hasContentDescription(DesktopStrings.getString(Str.acc_actions_spoken, "Work"))).onFirst().performClick()
        until("the menu") { onAllNodes(hasText(word(Str.acc_rename))).fetchSemanticsNodes().isNotEmpty() }
        render("accounts-$size-menu")
        onAllNodes(hasText(word(Str.acc_rename))).onFirst().performClick()
        until("the name box") { onAllNodes(hasText(word(Str.acc_rename_title), substring = true)).fetchSemanticsNodes().isNotEmpty() }
        render("accounts-$size-name")
    }

    @Test fun wide() = runDesktopComposeUiTest(1600, 900) { pictures("wide") }

    @Test fun ordinary() = runDesktopComposeUiTest(1200, 800) { pictures("ordinary") }

    @Test fun narrow() = runDesktopComposeUiTest(600, 700) { pictures("narrow") }
}
