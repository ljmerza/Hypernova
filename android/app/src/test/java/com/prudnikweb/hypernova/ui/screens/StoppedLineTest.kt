package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Mood
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.ui.session.ChatScreen
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A stopped turn's one line in the chat (owner, 2026-12-03): who stopped it, in the app's own words, as a quiet line and
 * not a boxed notice. At the owner's width (about 378dp) and small text size (0.85).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h840dp")
class StoppedLineTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() = resetPrefs()

    private fun stopped(ref: String, by: String?) = Post.Alert(ref, "Stopped.", Mood.Plain, haltedBy = by)

    private val chat: List<Post> = listOf(
        Post.Mine("u1", "Run the whole test suite and fix what fails"),
        Post.Reply("a1", "Running the suite now."),
        stopped("halt:1", "person"),
        Post.Mine("u2", "Try only the parser tests"),
        stopped("s2", "other_chat"),
        Post.Mine("u3", "Again, with the cache cleared"),
        stopped("s3", "claude_code"),
        Post.Mine("u4", "Once more"),
        stopped("s4", "unclear"),
        Post.Alert("n5", "Claude Code restarted", Mood.Alert),
    )

    private fun show() {
        val hub = DemoStation(transcripts = mapOf(Samples.ZETA to chat))
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 0.85f)) {
                    ChatScreen(
                        hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> null },
                        todosOf = { Result.success(emptyList()) }, gitOf = { Result.failure<ChangeList>(IllegalStateException("none")) },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
    }

    @Test fun eachStoppedTurnSaysWhoInTheAppsWordsAsAQuietLine() {
        show()
        for (id in listOf(R.string.turn_stopped_by_you, R.string.turn_stopped_by_session, R.string.turn_stopped_by_claude, R.string.turn_stopped)) {
            rule.onNodeWithText(str(id)).performScrollTo().assertExists()
        }
        // The server's own words show only on the line that doesn't say who; every other line has the app's.
        rule.onAllNodesWithText("Stopped.").assertCountEquals(1)
        // Any other notice is the boxed notice, as before.
        rule.onNodeWithText("Claude Code restarted").performScrollTo().assertExists()
        rule.onNodeWithText(str(R.string.turn_stopped_by_session)).performScrollTo()
        rule.waitForIdle()
        rule.snap("chat_stopped_lines")
    }
}
