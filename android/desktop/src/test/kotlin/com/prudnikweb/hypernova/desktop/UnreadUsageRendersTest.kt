package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.msg
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.usage
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.top
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Pictures of the unread point and the usage mark with its box (owner, 2026-12-16), in desktop/build/renders for someone to look at:
 * a wide window, an ordinary one and a narrow one. The data is invented. SessionUnreadTest and UsageMarkTest say what they do.
 */
@OptIn(ExperimentalTestApi::class)
class UnreadUsageRendersTest {
    private lateinit var d: FakeDaemon
    private val now = System.currentTimeMillis()

    private val long = "Rewrite the importer's error handling so a bad row names its line and the rest of the file still goes in"

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("atlas", lan = true)
        val codex = JSONObject().put("present", true).put("isOn", true).put("linked", true)
            .put("identity", JSONObject().put("loggedIn", true).put("tier", "plus"))
            .put("allowance", JSONObject().put("capped", false).put("seenTime", now).put("shortWindow", JSONObject().put("percentUsed", 12.0).put("refillTime", now + 3_600_000L * 2)).put("weeklyWindow", JSONObject().put("percentUsed", 41.0).put("refillTime", now + 86_400_000L * 5)))
        d.snapshot = snapshot(
            "atlas", usage = usage(31.0, 84.0, now + 3 * 3_600_000L, now + 4 * 86_400_000L),
            sessions = listOf(
                session("a1", state = "your_turn", title = "Add idempotency keys to the payments webhook") { put("workspaceName", "ledgerline") },
                session("a2", state = "busy", title = "Wrong cursor position when pasting into a list") { put("workspaceName", "editorkit") },
                session("a3", state = "resting", title = long, lastActivityAt = 5_000) { put("workspaceName", "parcelkit") },
                session("a4", state = "resting", title = "Landing page copy", lastActivityAt = 5_000) { put("workspaceName", "site") },
                session("a5", state = "resting", title = "Release notes", lastActivityAt = 5_000) { put("workspaceName", "site") },
            ),
        ) { put("codex", codex) }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 5 }
        waitForIdle()
        // Two finished ones got replies after this start; one of them is open, so it's read.
        for ((id, title) in listOf("a3" to long, "a4" to "Landing page copy")) {
            val at = System.currentTimeMillis()
            d.push(msg("chat.changed") { put("chat", session(id, state = "resting", title = title, lastActivityAt = at) { put("workspaceName", if (id == "a3") "parcelkit" else "site") }) })
            until("the reply") { Kernel.running?.chat(id)?.touchedTime == at }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.picture(shot: String) {
        up()
        render("unread-usage-$shot-point")
        onNodeWithLimits().performClick()
        waitForIdle()
        assertTrue(render("unread-usage-$shot-box").length() > 0)
        // The box goes with a click outside; a session opened is read, so its point is gone, and the box under the mark again beside the chat.
        top().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        choose("Landing page copy")
        render("unread-usage-$shot-chat")
        onNodeWithLimits().performClick()
        waitForIdle()
        render("unread-usage-$shot-chat-and-box")
    }

    private fun ComposeUiTest.onNodeWithLimits() = onNode(hasContentDescription("Limits", substring = true))

    @Test fun wide() = runDesktopComposeUiTest(1600, 900) { picture("1600x900") }

    @Test fun ordinary() = runDesktopComposeUiTest(1200, 800) { picture("1200x800") }

    @Test fun narrow() = runDesktopComposeUiTest(600, 700) { picture("600x700") }
}
