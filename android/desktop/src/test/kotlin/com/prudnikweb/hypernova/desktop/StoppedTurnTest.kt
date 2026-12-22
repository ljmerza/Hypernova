package com.prudnikweb.hypernova.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.CHAT_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * A stopped turn's one line in the desktop's chat (owner, 2026-12-03): who stopped it, in the app's words, from the server's
 * `haltedBy`, through the real screen over [FakeDaemon] on real mutual TLS, at the owner's small text size (0.85).
 */
@OptIn(ExperimentalTestApi::class)
class StoppedTurnTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"

    private fun post(ref: String, category: String, content: String) =
        JSONObject().put("ref", ref).put("category", category).put("stamp", System.currentTimeMillis()).put("content", content)
    private fun stopped(ref: String, by: String) = post(ref, "heads_up", "Stopped.").put("mood", "plain").put("haltedBy", by)

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices") }))
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 0.85f)) { RootScreen(shell, reduced = true) }
        }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(name)
        until("its history") { Kernel.running?.fetchingPosts("s1") == false && d.count("GET", "/api/chats/s1/posts") > 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.inChat(text: String) = onNode(hasText(text) and hasAnyAncestor(hasTestTag(CHAT_TAG)))

    @Test fun eachStoppedTurnSaysWhoAtSmallText() = runDesktopComposeUiTest(1100, 900) {
        d.ok(
            "GET", "/api/chats/s1/posts",
            JSONObject().put(
                "posts",
                JSONArray(
                    listOf(
                        post("u1", "user", "Stream the CSV instead of building it"),
                        post("r1", "assistant", "Reading the export code first."),
                        stopped("halt:1", "person"),
                        post("u2", "user", "Only the invoices table"),
                        stopped("s2", "other_chat"),
                        post("u3", "user", "Again, with the cache cleared"),
                        stopped("s3", "claude_code"),
                        post("u4", "user", "Once more"),
                        stopped("s4", "unclear"),
                    ),
                ),
            ),
        )
        up()
        val posts = Kernel.running?.posts("s1").orEmpty().filterIsInstance<Post.Alert>()
        assertEquals(listOf("person", "other_chat", "claude_code", "unclear"), posts.map { it.haltedBy })
        for (s in listOf(Str.turn_stopped_by_you, Str.turn_stopped_by_session, Str.turn_stopped_by_claude, Str.turn_stopped)) {
            inChat(DesktopStrings.text(s)).performScrollTo().assertIsDisplayed()
        }
        // The server's "Stopped." shows only where the app's word is the same: the line that doesn't say who.
        onAllNodes(hasText("Stopped.") and hasAnyAncestor(hasTestTag(CHAT_TAG))).assertCountEquals(1)
        inChat(DesktopStrings.text(Str.turn_stopped_by_session)).performScrollTo()
        waitForIdle()
        render("chat-stopped-lines")
    }
}
