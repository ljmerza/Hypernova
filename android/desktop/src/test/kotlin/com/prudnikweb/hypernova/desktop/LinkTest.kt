package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.linkOf
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.takesCode
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

/** A `hypernova://` link from outside the app, through the real shell and pairing page, to a [FakeDaemon] over real mutual TLS. */
@OptIn(ExperimentalTestApi::class)
class LinkTest {
    private val daemons = mutableListOf<FakeDaemon>()
    private var listening: Job? = null
    private fun daemon(name: String = "vega") = FakeDaemon(name, lan = true).also {
        daemons += it
        it.takesCode()
        it.snapshot = snapshot(name, sessions = listOf(session("s1", state = "busy", title = "On $name")))
    }

    @Before fun fresh() {
        DesktopRig.allowSlowCpu()
        DesktopRig.reset()
        main { shell.settings = false }
    }

    @After fun tearDown() {
        listening?.cancel()
        DesktopRig.reset()
        daemons.forEach { it.close() }
    }

    /** What main() does once the window is up. */
    private fun listen(first: String?) {
        main { listening = Kernel.jobs.launch { shell.takeLinks(LinkInbox(DesktopRig.home), first) } }
    }

    private fun ComposeUiTest.asked() = until("the ask") { runCatching { onNodeWithText(Ui.pair_offer_title.text()).assertExists() }.isSuccess }
    private fun ComposeUiTest.add() {
        until("Add waited") { runCatching { onNodeWithText(Ui.pair_offer_add.text()).assertIsEnabled() }.isSuccess }
        onNodeWithText(Ui.pair_offer_add.text()).performClick()
        waitForIdle()
    }

    @Test fun aLinkAsTheFirstArgumentAsksAndPairsOnlyOnAdd() = runDesktopComposeUiTest(1200, 800) {
        val d = daemon()
        val link = linkOf(d)
        setContent { RootScreen(shell, reduced = true) }
        listen(appLink(arrayOf(link)))
        asked()
        onNodeWithText("vega").assertExists()
        onNodeWithText("127.0.0.1:${d.lanPort}").assertExists()
        onNodeWithContentDescription(Ui.desk_pair_field.text()).assertExists()
        assertEquals("filled as if pasted", link, shell.link)
        waitForIdle()
        assertTrue("nothing went out", d.requests.isEmpty())
        assertNull(Kernel.enrolment)
        render("link-1200x800")
        add()
        until("paired") { Kernel.running?.chats?.isNotEmpty() == true }
        assertEquals(1, d.calls("POST", "/api/link-phone").size)
    }

    @Test fun addWaitsAMomentAndCancelAndEscapeSpendNothing() = runDesktopComposeUiTest(1200, 800) {
        val d = daemon()
        setContent { RootScreen(shell, reduced = true) }
        mainClock.autoAdvance = false
        main { shell.offerLink(linkOf(d)) }
        mainClock.advanceTimeBy(100)
        onNodeWithText(Ui.pair_offer_add.text()).assertIsNotEnabled()
        mainClock.autoAdvance = true
        onNodeWithText(Ui.abort.text()).performClick()
        waitForIdle()
        onNodeWithText(Ui.pair_offer_title.text()).assertDoesNotExist()
        assertEquals("", shell.link)
        main { shell.offerLink(linkOf(d)) }
        asked()
        onAllNodes(isRoot()).onLast().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithText(Ui.pair_offer_title.text()).assertDoesNotExist()
        assertTrue(d.requests.isEmpty())
    }

    @Test fun enterInTheShownLinkDoesntAdd() = runDesktopComposeUiTest(1200, 800) {
        val d = daemon()
        setContent { RootScreen(shell, reduced = true) }
        main { shell.offerLink(linkOf(d)) }
        asked()
        val field = onNodeWithContentDescription(Ui.desk_pair_field.text())
        field.performClick()
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("only Add pairs", PairState.Idle, shell.pair)
        onNodeWithText(Ui.pair_offer_title.text()).assertExists()
        assertTrue(d.requests.isEmpty())
    }

    @Test fun aSecondStartHandsItsLinkToTheWindowThatsThereAndEnds() = runDesktopComposeUiTest(1200, 800) {
        val d = daemon()
        var raised = 0
        main { shell.raise = { raised++ } }
        assertTrue("the first copy goes on", startOrHandOver(DesktopRig.home, null))
        setContent { RootScreen(shell, reduced = true) }
        listen(null)
        assertFalse("the second ends", startOrHandOver(DesktopRig.home, appLink(arrayOf(linkOf(d)))))
        asked()
        assertTrue("the window came to the front", raised > 0)
        assertTrue(d.requests.isEmpty())
        until("nothing left on disk") { Files.walk(DesktopRig.home).use { s -> s.filter(Files::isRegularFile).noneMatch { "c0de-1234" in String(Files.readAllBytes(it)) } } }
        main { shell.raise = {} }
    }

    @Test fun whatIsntSuchALinkIsDroppedWithoutAWord() = runDesktopComposeUiTest(1200, 800) {
        setContent { RootScreen(shell, reduced = true) }
        val good = "hypernova://pair?v=1&u=https://10.0.0.5:47323&c=C1&n=Studio"
        assertEquals(good, appLink(arrayOf(good)))
        for (wrong in listOf(
            "", "--help", "/home/dev/notes.txt", "https://10.0.0.5/pair?c=W1", "intent://pair?v=1&u=https://10.0.0.5&c=C1#Intent;end",
            "hypernova://other?u=https://10.0.0.5&c=C1", "hypernova://pair?u=https://10.0.0.5", "see $good", "$good and more", good + "x".repeat(MAX_LINK),
        )) assertNull(wrong, appLink(arrayOf(wrong)))
        assertNull(appLink(emptyArray()))
        assertNull("only the first argument", appLink(arrayOf("x", good)))
        // Whatever else is left in the inbox goes the same way.
        LinkInbox(DesktopRig.home).leave("good morning")
        LinkInbox(DesktopRig.home).leave("hypernova://pair?u=https://10.0.0.5")
        listen(null)
        until("taken") { Files.list(DesktopRig.home.resolve("links")).use { s -> s.count() == 0L } }
        waitForIdle()
        onNodeWithText(Ui.pair_offer_title.text()).assertDoesNotExist()
        onNodeWithText(Ui.enrol_invalid_tether.text()).assertDoesNotExist()
        assertEquals("", shell.link)
    }

    @Test fun aLinkForAServerAlreadyPairedAsksOverTheSessionsAndAddsNoSecondOne() = runDesktopComposeUiTest(1200, 800) {
        val d = daemon()
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        val calls = d.count("POST", "/api/link-phone")
        main { shell.settings = true; shell.offerLink(linkOf(d)) }
        asked()
        onNodeWithText(Ui.abort.text()).performClick()
        waitForIdle()
        assertTrue("back where it was", shell.settings)
        assertFalse(shell.adding)
        assertEquals(calls, d.count("POST", "/api/link-phone"))
        main { shell.offerLink(linkOf(d)) }
        asked()
        add()
        until("paired again") { d.count("POST", "/api/link-phone") == calls + 1 && shell.pair == PairState.Idle && !shell.adding }
        assertEquals(1, Kernel.servers.size)
    }

    private fun picture(width: Int, height: Int) = runDesktopComposeUiTest(width, height) {
        setContent { RootScreen(shell, reduced = true) }
        main { shell.offerLink("hypernova://pair?v=1&u=https%3A%2F%2Fstudio.example.com%3A47323&c=c0de&n=A%20long%20server%20name%20for%20the%20studio&fp=${"ab".repeat(32)}&lan=192.168.1.20,10.0.0.5,10.8.0.2,172.20.1.4,192.168.7.7&lp=47323") }
        asked()
        mainClock.advanceTimeBy(1_000)
        render("link-ask-${width}x$height")
    }

    @Test fun picturesWide() = picture(1600, 900)
    @Test fun picturesOrdinary() = picture(1200, 800)
    @Test fun picturesNarrow() = picture(600, 700)
}
