package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.ChatSpend
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.fx.AtlasBackground
import com.prudnikweb.hypernova.ui.fx.AtlasChart
import com.prudnikweb.hypernova.ui.home.StartScreen
import com.prudnikweb.hypernova.ui.session.ChatScreen
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Home and a chat drawn over the star chart, as the app draws them (the other screen tests draw over the plain
 * page colour): how the Console look's boxes read over the chart (docs/DESIGN.md, "The Console look").
 */
@RunWith(RobolectricTestRunner::class)
class ConsoleShotsTest {
    /** One moment for the chart's turn, so it draws the same in every run (it turns with the clock). */
    private val FIXED_TIME = 1_794_000_000_000L
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() {
        resetPrefs()
        // The mic's first tip shows once per run, so whether it's in the picture would depend on the tests before.
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        com.prudnikweb.hypernova.data.voice.SpeechSettings.of(context.storage).firstTipShown = true
    }

    @Config(qualifiers = "+h1100dp")
    @Test fun homeOverTheChart() {
        rule.setContent {
            Harness(spy) {
                Box(Modifier.fillMaxSize()) {
                    AtlasBackground(0.2f, Modifier.fillMaxSize(), chart = AtlasChart(), clock = { FIXED_TIME })
                    StartScreen(DemoStation(), project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {})
                }
            }
        }
        rule.waitForIdle()
        rule.snap("console_home_over_chart")
    }

    /** Home at the owner's width (about 378dp) and small text: the cards as the owner sees them. */
    @Config(qualifiers = "w378dp-h1100dp")
    @Test fun homeAtTheOwnersWidth() {
        rule.setContent {
            Harness(spy) {
                Box(Modifier.fillMaxSize()) {
                    AtlasBackground(0.2f, Modifier.fillMaxSize(), chart = AtlasChart(), clock = { FIXED_TIME })
                    // A long title and a long command beside the samples' mix of states and efforts.
                    val long = Samples.session("s-long", "A rather long title for a session that will not fit on one line", com.prudnikweb.hypernova.data.ChatState.Busy, 0,
                        activity = "Bash: " + (1..13).joinToString(" && ") { "echo step $it of the release script" }).copy(effort = "xhigh")
                    // A mix of modes, so the picture shows each one's glyph.
                    val modes = mapOf(Samples.PARSER to "acceptEdits", Samples.WIDGETS to "auto", Samples.ALPHA to "plan", Samples.MID to "bypassPermissions")
                    val sessions = (Samples.sessions() + long).map { s -> modes[s.ref]?.let { s.copy(permissionLevel = it) } ?: s }
                    StartScreen(DemoStation(sessions = sessions), project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {})
                }
            }
        }
        rule.waitForIdle()
        rule.snap("console_home_owner_width")
    }

    @Test fun aChatOverTheChart() {
        val reply = """
            |Found it: `split` drops the empty strings at the end, so a file's last blank lines vanish.
            |
            |- keep every line, blank ones too
            |- add a test for a file that ends in two blank lines
            |
            |```ts
            |export const parse = (s: string) => s.split(/\r?\n/)
            |```
            |
            |Shall I run the tests?
        """.trimMargin()
        val hub = DemoStation(transcripts = mapOf(Samples.ZETA to listOf(Post.Mine("u1", "The parser drops blank lines at the end of a file. Can you fix it?"), Post.Reply("a1", reply))))
        val usage = ChatSpend(
            llm = "claude-opus-5-5", modelCaption = "Opus 5.5", windowUsed = 84_000, windowSize = 200_000, windowPercent = 42, windowExact = true,
            promptUnits = 12_000, replyUnits = 3_400, cacheHits = 60_000, cacheFills = 8_000, workerUnits = 0, dollars = null, preciseCost = false,
        )
        rule.setContent {
            Harness(spy) {
                Box(Modifier.fillMaxSize()) {
                    // Behind a screen of text the chart steps back to 45%, as RootScreen.kt draws it.
                    AtlasBackground(0.2f, Modifier.fillMaxSize(), strength = { 0.45f }, chart = AtlasChart(), clock = { FIXED_TIME })
                    ChatScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> usage })
                }
            }
        }
        rule.waitForIdle()
        rule.snap("console_chat_over_chart")
    }
}
