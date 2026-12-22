package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReadState
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.msg
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.ui.theme.Hue
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The phone's unread point on the session list (owner, 2026-12-16): a Completed row whose latest reply came after the session was
 * last opened on this computer has the mint point before its title, and a screen reader hears "Unread reply". Through the real
 * screen and hub over real mutual TLS, as SessionSearchTest does. The rules and the marks are the phone's (data/Unread.kt).
 */
@OptIn(ExperimentalTestApi::class)
class SessionUnreadTest {
    private lateinit var d: FakeDaemon
    /** What the window's focus is, as this scene's [LocalWindowInfo] says it. */
    private val focused = mutableStateOf(true)

    private val old = "The old finished one"
    private val reply = "The one that gets a reply"
    private val working = "Still working"
    /** What a screen reader hears; the phone's words (`unread_said`). */
    private val unread = "Unread reply"

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(
                session("s1", state = "resting", title = old, lastActivityAt = 5_000),
                session("s2", state = "resting", title = reply, lastActivityAt = 5_000),
                session("s3", state = "busy", title = working, lastActivityAt = 5_000),
            ),
        )
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent {
            val real = LocalWindowInfo.current
            val info = remember(real) { object : WindowInfo by real { override val isWindowFocused: Boolean get() = focused.value } }
            CompositionLocalProvider(LocalWindowInfo provides info) { RootScreen(shell, reduced = true) }
        }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 3 }
        waitForIdle()
        // The window has the focus, whatever a test's scene starts with.
        focus(true)
    }

    private fun ComposeUiTest.focus(on: Boolean) {
        focused.value = on
        waitForIdle()
    }

    /** Session [id] has a later activity: a reply (or work) on the server. */
    private fun ComposeUiTest.activity(id: String, title: String, state: String = "resting"): Long {
        val at = System.currentTimeMillis()
        d.push(msg("chat.changed") { put("chat", session(id, state = state, title = title, lastActivityAt = at)) })
        until("the hub has it") { Kernel.running?.chat(id)?.touchedTime == at }
        waitForIdle()
        return at
    }

    private fun ComposeUiTest.pointOn(name: String) = onNode(hasText(name) and hasContentDescription(unread) and hasAnyAncestor(hasTestTag(LIST_TAG)))

    private fun ComposeUiTest.points() = onAllNodes(hasContentDescription(unread) and hasAnyAncestor(hasTestTag(LIST_TAG)))

    private fun marks() = ReadState.of(DesktopRig.platform.storage, checkNotNull(Kernel.activeId))

    // ─── 1. The point ───

    @Test fun theFirstStartMarksNothingUnreadThatEndedBeforeIt() = runDesktopComposeUiTest(1200, 900) {
        up()
        points().assertCountEquals(0)
    }

    @Test fun aReplyAfterTheFirstStartGivesAFinishedRowTheMintPointBeforeItsTitle() = runDesktopComposeUiTest(1200, 900) {
        up()
        val height = row(reply).getBoundsInRoot().let { it.bottom - it.top }
        activity("s2", reply)
        pointOn(reply).assertExists()
        points().assertCountEquals(1)
        assertEquals("nothing else on the row changes: it's as tall", height.value, row(reply).getBoundsInRoot().let { it.bottom - it.top }.value, 0.5f)
        // The point's before the title, on its line, and mint.
        val dot = onNode(hasContentDescription(unread) and hasAnyAncestor(hasTestTag(LIST_TAG)), useUnmergedTree = true).getBoundsInRoot()
        val title = onNode(hasText(reply) and hasAnyAncestor(hasTestTag(LIST_TAG)), useUnmergedTree = true).getBoundsInRoot()
        assertTrue("before the title: $dot, $title", dot.right <= title.left + 0.5f.dp)
        assertTrue("on the title's first line: $dot, $title", dot.top >= title.top - 0.5f.dp && dot.bottom <= title.top + 24.dp)
        val shot = onRoot().captureToImage().toAwtImage()
        val at = (dot.left + (dot.right - dot.left) / 2).value.toInt() to (dot.top + (dot.bottom - dot.top) / 2).value.toInt()
        val mint = Hue.highlight
        val got = shot.getRGB(at.first, at.second)
        assertEquals("mint red", (mint.red * 255).toDouble(), ((got shr 16) and 0xff).toDouble(), 3.0)
        assertEquals("mint green", (mint.green * 255).toDouble(), ((got shr 8) and 0xff).toDouble(), 3.0)
        assertEquals("mint blue", (mint.blue * 255).toDouble(), (got and 0xff).toDouble(), 3.0)
    }

    @Test fun onlyAFinishedRowHasItWhateverTheOthersDid() = runDesktopComposeUiTest(1200, 900) {
        up()
        activity("s3", working, state = "busy")
        points().assertCountEquals(0)
        activity("s2", reply)
        points().assertCountEquals(1)
        pointOn(old).assertDoesNotExist()
    }

    // ─── 2. Opening reads it ───

    @Test fun openingTheSessionReadsItAndItsReplyWhileItIsOpenAndTheWindowHasTheFocusStaysRead() = runDesktopComposeUiTest(1200, 900) {
        up()
        val first = activity("s2", reply)
        pointOn(reply).assertExists()
        choose(reply)
        pointOn(reply).assertDoesNotExist()
        assertEquals(first, marks().readUpTo("s2"))
        // A reply while it's open, on screen, with the focus: read as it comes.
        val second = activity("s2", reply)
        pointOn(reply).assertDoesNotExist()
        assertEquals(second, marks().readUpTo("s2"))
    }

    @Test fun aReplyWhileAnotherSessionIsOpenIsNotRead() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(old)
        activity("s2", reply)
        pointOn(reply).assertExists()
        assertNull(marks().readUpTo("s2"))
    }

    @Test fun aReplyWhileTheWindowIsBehindStaysUnreadUntilTheWindowHasTheFocusAgainWithItOpen() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(reply)
        focus(false)
        val at = activity("s2", reply)
        pointOn(reply).assertExists()
        assertNotEquals(at, marks().readUpTo("s2"))
        focus(true)
        pointOn(reply).assertDoesNotExist()
        assertEquals(at, marks().readUpTo("s2"))
    }

    @Test fun theFocusComingBackReadsOnlyWhatIsOpen() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(old)
        focus(false)
        activity("s2", reply)
        focus(true)
        pointOn(reply).assertExists()
    }

    // ─── 3. Kept on this computer, for each server ───

    @Test fun theMarksAreKeptInAFileForThisServerAndTheFirstStartIsKeptToo() = runDesktopComposeUiTest(1200, 900) {
        up()
        val id = checkNotNull(Kernel.activeId)
        val at = activity("s2", reply)
        choose(reply)
        DesktopRig.platform.folder.flush()
        val file = DesktopRig.home.toFile().walkTopDown().firstOrNull { it.isFile && it.name.contains("hypernova.read.$id") }
        assertTrue("a file of this server's marks", file != null)
        val text = file!!.readText()
        assertTrue("the session's mark is in it: $text", text.contains("read.s2") && text.contains(at.toString()))
        assertTrue("and when it began to keep them: $text", text.contains("since"))
        assertEquals("what is kept is what the rules read", at, marks().readUpTo("s2"))
    }

    @Test fun aServerPairedAnewStartsFresh() = runDesktopComposeUiTest(1200, 900) {
        up()
        val before = checkNotNull(Kernel.activeId)
        val at = activity("s2", reply)
        pointOn(reply).assertExists()
        // It forgets the server, which still has that reply, and pairs it again.
        d.snapshot = snapshot("vega", sessions = listOf(session("s2", state = "resting", title = reply, lastActivityAt = at)))
        DesktopRig.reset()
        waitForIdle()
        pairedWith(d)
        until("the session") { Kernel.running?.chat("s2") != null }
        waitForIdle()
        assertNotEquals(before, Kernel.activeId)
        points().assertCountEquals(0)
    }
}
