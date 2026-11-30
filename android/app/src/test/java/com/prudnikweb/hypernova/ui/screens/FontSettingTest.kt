package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ShortcutCall
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.ChatSpend
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.fx.AtlasBackground
import com.prudnikweb.hypernova.ui.fx.AtlasChart
import com.prudnikweb.hypernova.ui.home.HomeScreen
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import com.prudnikweb.hypernova.ui.theme.consoleCodeLook
import com.prudnikweb.hypernova.ui.session.SessionScreen
import com.prudnikweb.hypernova.ui.settings.DisplaySection
import com.prudnikweb.hypernova.ui.theme.Faces
import com.prudnikweb.hypernova.ui.theme.FontChoice
import com.prudnikweb.hypernova.ui.theme.FontPref
import com.prudnikweb.hypernova.ui.theme.JetBrainsMono
import com.prudnikweb.hypernova.ui.theme.PlusJakartaSans
import com.prudnikweb.hypernova.ui.theme.NotoSans
import com.prudnikweb.hypernova.ui.theme.Type
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Settings → Display → Font (owner, 2026-11-10; docs/DESIGN.md, "Type"): Console (the default), Plus Jakarta Sans (the
 * "original" choice; owner, 2026-11-17) and Noto Sans. The
 * choice is kept, every screen's words follow it at once through Type and the Console and chat looks, and code stays
 * JetBrains Mono in each. The pictures are Home, a chat and the setting in each font at the owner's small text size (0.85).
 */
@RunWith(RobolectricTestRunner::class)
class FontSettingTest {
    /** One moment for the chart's turn, as ConsoleShotsTest has it. */
    private val FIXED_TIME = 1_794_000_000_000L
    @get:org.junit.Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() {
        resetPrefs()
        com.prudnikweb.hypernova.data.voice.SpeechSettings.of(context.storage).firstTipShown = true
    }

    @After fun tearDown() = FontPref.set(context, FontChoice.Console)

    @Test fun consoleUntilPickedAndAPickIsKept() {
        assertEquals(FontChoice.Console, FontChoice.of(null))
        assertEquals(FontChoice.Console, FontChoice.of("a font from a newer build"))
        FontPref.set(context, FontChoice.Original)
        Faces.choice = FontChoice.Console
        FontPref.load(context)
        assertEquals(FontChoice.Original, Faces.choice)
        FontPref.set(context, FontChoice.Noto)
        Faces.choice = FontChoice.Console
        FontPref.load(context)
        assertEquals(FontChoice.Noto, Faces.choice)
    }

    @Test fun eachChoicesFacesAndCodeStaysMono() {
        // The three faces are real, different families: the app installed its fonts before this ran.
        assertNotEquals(PlusJakartaSans, JetBrainsMono)
        assertNotEquals(NotoSans, PlusJakartaSans)
        for ((choice, words, sans) in listOf(
            Triple(FontChoice.Console, JetBrainsMono, PlusJakartaSans),
            Triple(FontChoice.Original, PlusJakartaSans, PlusJakartaSans),
            Triple(FontChoice.Noto, NotoSans, NotoSans),
        )) {
            Faces.choice = choice
            assertEquals("$choice: the Console pieces' and the chat's words", words, Faces.words)
            assertEquals("$choice: Atlas's screens' words", sans, Type.body.fontFamily)
            assertEquals(sans, Type.label.fontFamily)
            assertEquals("$choice: code", JetBrainsMono, Faces.code)
            assertEquals(JetBrainsMono, Type.mono.fontFamily)
            assertEquals(JetBrainsMono, Type.monoSmall.fontFamily)
        }
    }

    @Test fun theConsoleAndChatLooksFollowAndCommandsStayMono() {
        val seen = mutableListOf<Triple<FontFamily?, FontFamily?, FontFamily?>>()
        rule.setContent {
            Harness(spy) {
                val look = atlasConsoleLook()
                val chat = com.prudnikweb.hypernova.ui.chat.chatLook()
                seen += Triple(look.mono, consoleCodeLook(look).mono, chat.text.fontFamily)
                assertEquals(JetBrainsMono, chat.code.fontFamily)
            }
        }
        rule.waitForIdle()
        for (choice in listOf(FontChoice.Original, FontChoice.Noto, FontChoice.Console)) {
            rule.runOnIdle { Faces.choice = choice }
            rule.waitForIdle()
        }
        assertEquals(
            listOf(
                Triple(JetBrainsMono, JetBrainsMono, JetBrainsMono),
                Triple(PlusJakartaSans, JetBrainsMono, PlusJakartaSans),
                Triple(NotoSans, JetBrainsMono, NotoSans),
                Triple(JetBrainsMono, JetBrainsMono, JetBrainsMono),
            ),
            // Each change as it was drawn, a redraw of the same one counted once.
            seen.filterIndexed { i, t -> i == 0 || seen[i - 1] != t },
        )
    }

    @Config(qualifiers = "+h320dp")
    @Test fun pickingAFontShowsAtOnce() {
        settings()
        rule.snap("settings_font_console")
        // Settings is in the kit (docs/DESIGN.md, "The kit"): its words are the Console pieces' face, JetBrains Mono with Console.
        assertEquals(JetBrainsMono, rule.onNodeWithText(str(R.string.st_font)).family())
        rule.onNodeWithText(str(R.string.st_font_noto)).performClick()
        rule.waitForIdle()
        assertEquals(FontChoice.Noto, Faces.choice)
        assertEquals(NotoSans, rule.onNodeWithText(str(R.string.st_font)).family())
        assertEquals("noto", context.getSharedPreferences("hypernova_display", android.content.Context.MODE_PRIVATE).getString("font", null))
        rule.snap("settings_font_noto")
        rule.onNodeWithText(str(R.string.st_font_original)).performClick()
        rule.waitForIdle()
        assertEquals(FontChoice.Original, Faces.choice)
        assertEquals(PlusJakartaSans, rule.onNodeWithText(str(R.string.st_font)).family())
        // Named for its font now (owner, 2026-11-17), and still kept as "original", so a phone that had picked it keeps it.
        assertEquals("Plus Jakarta Sans", str(R.string.st_font_original))
        assertEquals("original", context.getSharedPreferences("hypernova_display", android.content.Context.MODE_PRIVATE).getString("font", null))
    }

    @Config(qualifiers = "+h1100dp")
    @Test fun homeInConsole() = home(FontChoice.Console, "font_home_console")

    @Config(qualifiers = "+h1100dp")
    @Test fun homeInOriginal() = home(FontChoice.Original, "font_home_original")

    @Config(qualifiers = "+h1100dp")
    @Test fun homeInNoto() = home(FontChoice.Noto, "font_home_noto")

    @Config(qualifiers = "+h1100dp")
    @Test fun chatInConsole() = chat(FontChoice.Console, "font_chat_console")

    @Config(qualifiers = "+h1100dp")
    @Test fun chatInOriginal() = chat(FontChoice.Original, "font_chat_original")

    @Config(qualifiers = "+h1100dp")
    @Test fun chatInNoto() = chat(FontChoice.Noto, "font_chat_noto")

    /** The Display section alone, at the owner's small text size. */
    private fun settings() {
        rule.setContent {
            Harness(spy) {
                Small {
                    com.prudnikweb.hypernova.ui.components.KitScreen { Column(Modifier.padding(horizontal = 12.dp, vertical = 16.dp)) { DisplaySection() } }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun home(choice: FontChoice, name: String) {
        FontPref.set(context, choice)
        rule.setContent {
            Harness(spy) {
                Small {
                    Box(Modifier.fillMaxSize()) {
                        AtlasBackground(0.2f, Modifier.fillMaxSize(), chart = AtlasChart(), clock = { FIXED_TIME })
                        HomeScreen(DemoStation(), project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {})
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.snap(name)
    }

    private fun chat(choice: FontChoice, name: String) {
        FontPref.set(context, choice)
        val reply = """
            |Found it: `split` drops the empty strings at the end, so `parse.ts` loses a file's last blank lines.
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
        val items = listOf(
            Post.Mine("u1", "The parser drops blank lines at the end of a file. Can you fix it?"),
            Post.Call("t1", "Read", "src/parser.ts", location = "/home/me/app/src/parser.ts"),
            Post.Call("t2", "Bash", "npm test -- --grep 'blank lines'"),
            Post.Reply("a1", reply),
            Post.Mine("u2", "/effort high", invocation = ShortcutCall("effort", "high", "local")),
            Post.Mine("u3", "!git status --short", invocation = ShortcutCall("!", "git status --short", "bash")),
        )
        val hub = DemoStation(transcripts = mapOf(Samples.ZETA to items))
        val usage = ChatSpend(
            llm = "claude-opus-5-5", modelCaption = "Opus 5.5", windowUsed = 84_000, windowSize = 200_000, windowPercent = 42, windowExact = true,
            promptUnits = 12_000, replyUnits = 3_400, cacheHits = 60_000, cacheFills = 8_000, workerUnits = 0, dollars = null, preciseCost = false,
        )
        rule.setContent {
            Harness(spy) {
                Small {
                    Box(Modifier.fillMaxSize()) {
                        AtlasBackground(0.2f, Modifier.fillMaxSize(), strength = { 0.45f }, chart = AtlasChart(), clock = { FIXED_TIME })
                        SessionScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> usage })
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.snap(name)
    }

    /** The owner's small text size: the app's Small (0.85) over a phone at its default. */
    @androidx.compose.runtime.Composable
    private fun Small(content: @androidx.compose.runtime.Composable () -> Unit) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, 0.85f), content = content)
    }

    /** The family [this] text was laid out in. */
    private fun SemanticsNodeInteraction.family(): FontFamily? {
        val results = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.first().layoutInput.style.fontFamily
    }
}
