package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.EncloseDrafts
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.choose
import io.github.ljmerza.nebrio.desktop.DesktopRig.inPane
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import io.github.ljmerza.nebrio.desktop.ui.BOX_TAG
import io.github.ljmerza.nebrio.desktop.ui.ChatDrafts
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** A message's menu, the phone's own, opened with the other mouse button, through the real screen over [FakeDaemon] on real mutual TLS. */
@OptIn(ExperimentalTestApi::class)
class MessageMenuTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"
    private fun word(key: Str) = DesktopStrings.getString(key)
    private val at = 1_780_000_000_000L

    private fun event(id: String, kind: String, text: String, ts: Long) = JSONObject().put("ref", id).put("category", kind).put("stamp", ts).put("content", text)

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices") }))
        d.ok(
            "GET", "/api/chats/s1/posts",
            JSONObject().put(
                "posts",
                JSONArray()
                    .put(event("u1", "user", "The first question", at))
                    .put(event("r1", "assistant", "The first answer", at + 1_000))
                    .put(event("u2", "user", "The second question", at + 2_000))
                    .put(event("r2", "assistant", "The second answer", at + 3_000)),
            ),
        )
        DesktopRig.main {
            ChatDrafts.set("s1", "")
            EncloseDrafts.reclaim("s1")
            shell.settings = false
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(name)
        until("its history") { Kernel.running?.fetchingPosts("s1") == false && d.count("GET", "/api/chats/s1/posts") > 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.menuOn(words: String) {
        inPane(words).performMouseInput { rightClick(center) }
        waitForIdle()
    }

    @Test fun theOtherButtonOpensItWithCopyQuoteAndNoSelect() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuOn("The first answer")
        onNodeWithText(word(Str.thread_clip)).assertIsDisplayed()
        onNodeWithText(word(Str.thread_cite)).assertIsDisplayed()
        // Not here: a page to select in, as a mouse selects the words where they are.
        onNodeWithText(word(Str.thread_mark)).assertDoesNotExist()
        // A reply has no rewind of its own.
        onNodeWithText(word(Str.thread_backtrack)).assertDoesNotExist()
    }

    @Test fun quoteGoesToTheHeadOfTheBox() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuOn("The first answer")
        onNodeWithText(word(Str.thread_cite)).performClick()
        waitForIdle()
        assertEquals("> The first answer\n\n", ChatDrafts.of("s1"))
        onNode(hasTestTag(BOX_TAG) and hasSetTextAction()).assertTextContains("The first answer", substring = true)
    }

    @Test fun aLaterMessageOffersRewindAndItAsksFirst() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuOn("The second question")
        onNodeWithText(word(Str.thread_backtrack)).performClick()
        waitForIdle()
        onNodeWithText(word(Str.thread_backtrack_documents)).assertIsDisplayed()
        onNodeWithText(word(Str.abort)).performClick()
        waitForIdle()
        assertEquals("nothing rewound", 0, d.count("POST", "/api/chats/s1/go-back"))
    }

    @Test fun theFirstMessageHasNoRewind() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuOn("The first question")
        onNodeWithText(word(Str.thread_clip)).assertIsDisplayed()
        onNodeWithText(word(Str.thread_backtrack)).assertDoesNotExist()
    }

    @Test fun copyGoesToTheClipboardAndSaysSo() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuOn("The first answer")
        onNodeWithText(word(Str.thread_clip)).performClick()
        waitForIdle()
        until("it says so") { shell.toast == word(Str.thread_clipped) }
    }
}
