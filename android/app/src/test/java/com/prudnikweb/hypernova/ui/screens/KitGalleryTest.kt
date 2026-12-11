package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.AnswerButtons
import com.prudnikweb.hypernova.ui.components.Banner
import com.prudnikweb.hypernova.ui.components.BannerKind
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.CheckRow
import com.prudnikweb.hypernova.ui.components.SheetButton
import com.prudnikweb.hypernova.ui.components.EmptyState
import com.prudnikweb.hypernova.ui.components.FactRow
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Heading
import com.prudnikweb.hypernova.ui.components.IconKey
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.SelectRow
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.components.NumberInput
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.PopupDialog
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.ui.components.RadioRow
import com.prudnikweb.hypernova.ui.components.SearchInput
import com.prudnikweb.hypernova.ui.components.Section
import com.prudnikweb.hypernova.ui.components.Segments
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.ui.components.TabRow
import com.prudnikweb.hypernova.ui.components.Tag
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.components.screenPadding
import com.prudnikweb.hypernova.ui.theme.Faces
import com.prudnikweb.hypernova.ui.theme.FontChoice
import com.prudnikweb.hypernova.ui.theme.Prose
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The kit's gallery (docs/DESIGN.md, "The kit"): every piece in every state, at the owner's width (about 378dp) and small
 * text size (0.85), so a change to any piece shows up in these pictures. Each state is under a quiet caption: default,
 * pressed (a press handed in through the piece's interaction source, as a finger held on it), disabled, error, and words too
 * long for one line, which wrap. The buttons and the text boxes are drawn in each choice of the Font setting; the pop-ups'
 * frames in their own windows.
 */
@RunWith(RobolectricTestRunner::class)
class KitGalleryTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    private enum class Page { Buttons, Inputs, Containers, Rows, Dialog, Sheet }

    /** None until the test shows one, so the first page is drawn after its presses are asked for. */
    private var page by mutableStateOf<Page?>(null)
    /** The sources of the pieces drawn pressed on the page on screen: pressed once it's drawn. */
    private val pressed = mutableListOf<MutableInteractionSource>()

    @Before fun setUp() = resetPrefs()

    @After fun tearDown() { Faces.choice = FontChoice.Console }

    @Config(qualifiers = "w378dp-h1500dp")
    @Test fun everyPieceInEveryState() {
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, 0.85f)) {
                    KitScreen { page?.let { Gallery(it) } }
                }
            }
        }
        for ((p, fonts) in listOf(
            Page.Buttons to FontChoice.entries,
            Page.Inputs to FontChoice.entries,
            Page.Containers to listOf(FontChoice.Console),
            Page.Rows to listOf(FontChoice.Console),
        )) {
            show(p)
            for (font in fonts) {
                rule.runOnIdle { Faces.choice = font }
                rule.waitForIdle()
                val name = "kit_gallery_${p.name.lowercase()}" + if (fonts.size > 1) "_${font.name.lowercase()}" else ""
                rule.onNodeWithTag("gallery").snap(name)
            }
        }
        rule.runOnIdle { Faces.choice = FontChoice.Console }
        for (p in listOf(Page.Dialog, Page.Sheet)) {
            show(p)
            rule.onNode(isDialog()).snap("kit_gallery_${p.name.lowercase()}")
        }
    }

    /** A pick row is one target: TalkBack hears what it's given, as one of several where it is one, chosen or not; disabled, a tap does nothing. */
    @Test fun aPickRowIsOneTargetWithItsRole() {
        var taps = 0
        rule.setContent {
            Harness(spy) {
                KitScreen {
                    Column {
                        SelectRow({ taps++ }, chosen = true, radio = true, said = "Opus 5.5, runs it") { Prose("Opus 5.5") }
                        SelectRow({ taps++ }, said = "Pair another", onClickLabel = "Pair") { Prose("Pair another") }
                        SelectRow({ taps++ }, said = "z3", onClickLabel = "Start on z3", enabled = false) { Prose("z3") }
                    }
                }
            }
        }
        rule.onNode(hasContentDescription("Opus 5.5, runs it"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).assertIsSelected().assertHasClickAction()
            .performClick()
        rule.onNode(hasContentDescription("Pair another"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertIsNotSelected()
            .assert(SemanticsMatcher("its click label is Pair") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Pair" })
            .performClick()
        rule.onNode(hasContentDescription("z3")).assertIsNotEnabled()
            .assert(SemanticsMatcher("its click label is still there") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Start on z3" })
            .performClick()
        rule.runOnIdle { assertEquals(2, taps) }
    }

    /** [p] on screen, its pressed pieces held down. */
    private fun show(p: Page) {
        rule.runOnIdle {
            pressed.clear()
            page = p
        }
        rule.waitForIdle()
        rule.runOnIdle { for (s in pressed) s.tryEmit(PressInteraction.Press(Offset.Zero)) }
        rule.waitForIdle()
    }

    /** A source for a piece drawn pressed. */
    private fun press(): MutableInteractionSource = MutableInteractionSource().also { pressed += it }

    @Composable
    private fun Gallery(p: Page) {
        when (p) {
            Page.Dialog -> PopupDialog(
                onDismiss = {}, title = "Turn on Bypass?", eyebrow = "Bypass",
                line = "Every command runs without asking, until you turn it off. Words this long wrap onto further lines, never cut.",
                secondary = SheetButton("Cancel", {}, CapsuleKind.Faint), primary = SheetButton("Turn on", {}, CapsuleKind.Risky),
                tint = kitLook().stop,
            )
            Page.Sheet -> PopupSheet("Swipe left", {}) {
                Section("Swipe left", note = "What a swipe on a Home card does.") {
                    RadioRow("Smart", chosen = true, onClick = {}, detail = "Open, Stop or Delete, as the card fits")
                    RadioRow("Nothing", chosen = false, onClick = {}, detail = "The card stays where it is")
                    SwitchRow("Ask first", checked = true, onChange = {})
                }
            }
            else -> Column(
                Modifier.fillMaxWidth().testTag("gallery").padding(screenPadding(top = 12.dp, bottom = 12.dp)),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (p) {
                    Page.Buttons -> Buttons()
                    Page.Inputs -> Inputs()
                    Page.Containers -> Containers()
                    else -> Rows()
                }
            }
        }
    }

    @Composable
    private fun Caption(text: String) {
        val look = kitLook()
        Prose(text, style = look.body, color = look.dim, modifier = Modifier.padding(top = 6.dp))
    }

    @Composable
    private fun ColumnScope.Buttons() {
        Heading("Buttons")
        for (kind in ButtonKind.entries) {
            Caption("${kind.name}: default, pressed, disabled")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(kind.name, {}, kind = kind)
                Button(kind.name, {}, kind = kind, interactionSource = press())
                Button(kind.name, {}, kind = kind, enabled = false)
            }
        }
        Caption("with a glyph, and words too long for one line")
        Button("New session", {}, kind = ButtonKind.Main, glyph = Mark.Add)
        Button("Send the whole debug log to the server you pick, with every line it holds", {}, Modifier.fillMaxWidth())
        Caption("icon keys: default, pressed, lit, a point, disabled, small")
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconKey(Mark.Magnifier, "Search", {})
            IconKey(Mark.Magnifier, "Search", {}, interactionSource = press())
            IconKey(Mark.Filter, "Filter", {}, lit = kitLook().live, dot = kitLook().live)
            IconKey(Mark.Add, "New session", {}, tint = kitLook().live)
            IconKey(Mark.Usage, "Usage", {}, enabled = false)
            IconKey(Mark.Usage, "Usage", {}, small = true)
        }
        Caption("Deny and Allow, and disabled")
        AnswerButtons("Deny", "Allow", {}, {})
        AnswerButtons("Deny", "Allow", {}, {}, enabled = false)
    }

    @Composable
    private fun ColumnScope.Inputs() {
        Heading("Text boxes")
        Caption("empty, with a label and a help line")
        TextInput("", {}, label = "Name", placeholder = "A name for this server", help = "Only this phone sees it.")
        Caption("filled")
        TextInput("vega", {}, label = "Name")
        Caption("an error")
        TextInput("vega vega", {}, label = "Name", error = "A name can't have a space in it.")
        Caption("disabled")
        TextInput("vega", {}, label = "Name", enabled = false)
        Caption("several lines, long words wrapping")
        MultiLineInput(
            "Find out why the release workflow skips the Mac packages when the same tag is pushed twice in an hour",
            {}, label = "Prompt", help = "Sent as it is.",
        )
        MultiLineInput("", {}, label = "Description", placeholder = "What it does", error = "Say what it does.", minLines = 2)
        Caption("search: empty, and with words")
        SearchInput("", {}, "Search ended sessions")
        SearchInput("release", {}, "Search ended sessions")
        Caption("a number, and an error")
        NumberInput("8080", {}, label = "Port")
        NumberInput("99999", {}, label = "Port", error = "A port is 1 to 65535.")
    }

    @Composable
    private fun ColumnScope.Containers() {
        Heading("Containers", count = 3)
        Caption("card: default, pressed, one that needs a look")
        Card(onClick = {}) { Prose("A card is one thing, one tap") }
        Card(onClick = {}, interactionSource = press()) { Prose("Held down") }
        Card(edge = kitLook().ask) { Prose("Needs a look: its outline in amber") }
        Caption("panel, with facts and a button")
        Panel {
            FactRow("Address", "https://192.168.1.20:47323")
            FactRow("Daemon", "0.28.120", code = true)
            Button("Forget this server", {}, kind = ButtonKind.Danger)
        }
        Caption("section, with a note and an end")
        Section("Display", note = "How the words look on this phone.", end = "2 settings") {
            ListRow("Text size", value = "Small", onClick = {})
            ListRow("Font", value = "Console", onClick = {})
        }
        Caption("notes: info, warning, error")
        Banner(BannerKind.Info, "A new app is ready", body = "0.29.0 is on vega.", action = "Update", onAction = {}, onDismiss = {})
        Banner(BannerKind.Warning, "vega is offline", body = "Its sessions are as they were last seen, so a title or a state may have changed since.")
        Banner(BannerKind.Error, "Couldn't send the log", body = "The server didn't answer.", action = "Try again", onAction = {})
        Caption("an empty list")
        EmptyState("Nothing ended yet", body = "Sessions that end show here, newest first.", glyph = Mark.Watch, action = "New session", onAction = {})
        Caption("pick rows, content of their own: chosen, not, disabled, long words")
        SelectRow({}, chosen = true, radio = true, said = "Opus 5.5", min = 56.dp) {
            Prose("Opus 5.5", Modifier.weight(1f))
            Tag("RUNS", tone = kitLook().ink)
        }
        SelectRow({}, radio = true, said = "Sonnet 5", min = 56.dp) { Prose("Sonnet 5", Modifier.weight(1f)) }
        SelectRow({}, enabled = false, min = 56.dp) { Prose("z3, not linked", Modifier.weight(1f)) }
        SelectRow({}, said = "Folder") {
            Prose("a-folder-whose-name-is-far-too-long-for-one-line-at-the-small-text-size", Modifier.weight(1f))
        }
    }

    @Composable
    private fun ColumnScope.Rows() {
        Heading("Rows and choices")
        Caption("list rows: default, pressed, a glyph and a value, disabled, long words")
        ListRow("Notifications", detail = "Which ones you get", onClick = {})
        ListRow("Notifications", detail = "Which ones you get", onClick = {}, interactionSource = press())
        ListRow("Server", glyph = Mark.Notebook, value = "vega", onClick = {})
        ListRow("Logs", detail = "Not on this phone", onClick = {}, enabled = false)
        ListRow(
            "Draw terminals with Ghostty, the trial of its terminal core", detail = "The next terminal you open uses it, and the one open now stays as it is.",
            value = "Off", onClick = {},
        )
        Caption("switches: on, off, pressed, disabled")
        SwitchRow("Stay connected", checked = true, onChange = {}, detail = "In the background")
        SwitchRow("Stay connected", checked = false, onChange = {})
        SwitchRow("Stay connected", checked = true, onChange = {}, interactionSource = press())
        SwitchRow("Stay connected", checked = true, onChange = {}, enabled = false)
        Caption("ticks and choices")
        CheckRow("Answers", checked = true, onChange = {})
        CheckRow("Finished", checked = false, onChange = {})
        RadioRow("Smart", chosen = true, onClick = {}, detail = "Open, Stop or Delete")
        RadioRow("Nothing", chosen = false, onClick = {})
        Caption("segments (one disabled), tabs, none chosen")
        Segments(listOf(1 to "Small", 2 to "Medium", 3 to "Large", 4 to "Largest"), 1, {}, enabled = { it != 4 })
        TabRow(listOf("Overview", "Permissions", "Agents", "MCP", "Commands"), 0, {})
        Segments(listOf("hypernova" to "hypernova", "infra" to "infra"), null, {})
        Caption("tags")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tag("RUN", tone = kitLook().live, filled = true)
            Tag("ASK", tone = kitLook().ask, filled = true)
            Tag("END")
            Tag("beta", tone = kitLook().ink)
        }
        Caption("facts: short, a long value, code")
        FactRow("App", "1.2.3 (build 4242)")
        FactRow("Address", "https://a-rather-long-host-name.example.internal:47323/v1/clients")
        FactRow("Path", "~/projects/hypernova/android/sharedui", code = true)
    }
}
