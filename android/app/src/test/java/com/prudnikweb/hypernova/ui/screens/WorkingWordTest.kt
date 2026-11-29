package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.ChatSpend
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.home.HomeScreen
import com.prudnikweb.hypernova.ui.session.SessionScreen
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Claude Code's own working words (docs/DECISIONS.md, "Claude Code's own working words"): where a Working card and the
 * chat's working panel said "Thinking", they say the word the server sends for the turn, with Claude Code's "…", whole,
 * and TalkBack reads it. At the owner's width (about 378dp) and small text size (0.85).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h900dp")
class WorkingWordTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    private companion object {
        const val SMALL = 0.85f
        const val LONG = "Reticulating the splines of the very long word list"
    }

    @Before fun setUp() {
        resetPrefs()
        com.prudnikweb.hypernova.data.voice.SpeechSettings.of(context.storage).firstTipShown = true
    }

    private fun working(id: String, name: String, activity: String, verb: String?, ago: Long) =
        Samples.session(id, name, ChatState.Working, ago, activity = activity).copy(verb = verb)

    @Test fun homeCardsSayTheWordInPlaceOfThinking() {
        val sessions = listOf(
            working("s-word", "Fix the parser", "Thinking", "Pondering", 1),
            working("s-long", "Port the plugin", "Thinking", LONG, 2),
            working("s-tool", "Run the checks", "Bash: npm test", "Musing", 3),
            working("s-none", "Older server", "Thinking", null, 4),
        )
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    HomeScreen(DemoStation(sessions = sessions), project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {})
                }
            }
        }
        rule.waitForIdle()
        // In the merged tree, which is what TalkBack reads.
        rule.onAllNodes(hasText("Pondering…", substring = true)).assertCountEquals(1)
        rule.onAllNodes(hasText("$LONG…", substring = true)).assertCountEquals(1)
        // A tool's line keeps its own words; a session with no word says Thinking as before.
        rule.onAllNodes(hasText("Musing", substring = true)).assertCountEquals(0)
        rule.onAllNodes(hasText("npm test", substring = true)).assertCountEquals(1)
        rule.onAllNodesWithText("Thinking", substring = true).assertCountEquals(1)
        rule.snap("home_working_word")
    }

    @Test fun theWorkingPanelSaysTheWordAndTalkBackReadsIt() {
        val s = working("s-chat", "Fix the parser", "Thinking", "Pondering", 0)
        val usage = ChatSpend(
            llm = "claude-opus-5-5", modelCaption = "Opus 5.5", windowUsed = 84_000, windowSize = 200_000, windowPercent = 42, windowExact = true,
            promptUnits = 12_000, replyUnits = 3_400, cacheHits = 60_000, cacheFills = 8_000, workerUnits = 0, dollars = null, preciseCost = false,
        )
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    SessionScreen(DemoStation(sessions = listOf(s), transcripts = mapOf("s-chat" to emptyList())), "s-chat", onBack = {}, usageOf = { _, _ -> usage })
                }
            }
        }
        rule.waitForIdle()
        rule.onAllNodes(hasText("Pondering…", substring = true), useUnmergedTree = true).fetchSemanticsNodes().let {
            check(it.isNotEmpty()) { "the panel's head line says the word" }
        }
        rule.onAllNodesWithText(str(R.string.status_thinking)).assertCountEquals(0)
        // TalkBack's sentence for the head line has the word in it.
        val said = rule.onAllNodes(hasText("Pondering…", substring = true) or hasContentDescription("Pondering…", substring = true)).fetchSemanticsNodes()
        check(said.isNotEmpty()) { "TalkBack hears the word" }
        rule.snap("chat_working_word")
    }
}
