package io.github.ljmerza.nebrio.ui.providers

import io.github.ljmerza.nebrio.data.providers.BackendWords
import io.github.ljmerza.nebrio.data.providers.ModelRole
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import io.github.ljmerza.nebrio.data.providers.BackendKind
import io.github.ljmerza.nebrio.data.providers.ModelOffer
import io.github.ljmerza.nebrio.data.providers.ModelPicks
import io.github.ljmerza.nebrio.data.providers.OfferedModel
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/** Change 5: the side margin comes from the host, as `ProvidersLook.side`. */
class SideMarginTest {
    @get:Rule
    val rule = createComposeRule()

    private val paper = Color.White
    private val pageWidth = 400.dp
    private val sides = listOf(12.dp, 24.dp)
    private var side by mutableStateOf(12.dp)
    private val look get() = TestLook.copy(side = side)

    private fun px(d: Dp): Float = with(rule.density) { d.toPx() }

    private fun assertAt(expected: Dp, actual: Float, what: String) {
        assertTrue(abs(px(expected) - actual) <= 0.5f, "$what: expected ${px(expected)} px from the start, was $actual")
    }

    /** The node that shows exactly [text] as its words. */
    private fun textNode(text: String): SemanticsNode =
        rule.allNodes().firstOrNull { n ->
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } && n.layout() != null
        } ?: fail("No text \"$text\" among ${rule.texts()}")

    /** Where the words of [text] start: the text node's own left, where its layout begins. */
    private fun wordsLeft(text: String): Float = textNode(text).boundsInRoot.left

    private fun buttonNamed(text: String): SemanticsNode =
        rule.onNode(
            hasText(text, substring = true) and hasClickAction() and
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button),
        ).fetchSemanticsNode()

    private fun assertFullWidth(node: SemanticsNode, what: String) {
        assertEquals(0f, node.boundsInRoot.left, "$what: touch target starts at the page's start edge")
        assertTrue(abs(node.boundsInRoot.width - px(pageWidth)) <= 0.5f, "$what: touch target spans the full width, was ${node.boundsInRoot.width}")
    }

    @Test
    fun overviewBandsAndRowsStartAtTheSide() {
        rule.setContent {
            Box(Modifier.background(paper)) {
                AgentsAndBackendsPage(
                    facts(claude = claude(background = true), backends = listOf(included, openRouter(picks = ModelPicks(main = "a/b")))),
                    look,
                    OverviewRecorder().host(),
                    1_000_000L,
                    Modifier.requiredWidth(pageWidth).then(Tall),
                )
            }
        }
        sides.forEach { s ->
            side = s
            rule.waitForIdle()
            val map = rule.onRoot().captureToImage().toPixelMap()
            listOf("Claude Code", "Codex", "Providers for Claude Code").forEach { name ->
                val node = rule.allNodes().first { n ->
                    n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == name } &&
                        n.config.contains(SemanticsProperties.Heading)
                }
                val y = node.boundsInRoot.center.y.toInt()
                val first = (0 until map.width).first { map[it, y] == TestLook.band }
                val last = (0 until map.width).last { map[it, y] == TestLook.band }
                assertAt(s, first.toFloat(), "$name band at $s")
                assertAt(s, (map.width - 1 - last).toFloat(), "$name band's end at $s")
                assertAt(s + 12.dp, node.boundsInRoot.left, "$name: 12 dp inside the band at $s")
            }
            // A provider's row: its name starts at the side, its touch target is the whole width.
            assertAt(s, wordsLeft("My OpenRouter"), "provider name at $s")
            assertAt(s, wordsLeft("Models: b"), "models line at $s")
            assertAt(s, wordsLeft("Key stored"), "status line at $s")
            assertFullWidth(buttonNamed("My OpenRouter"), "provider row at $s")
            // An agent's rows.
            assertAt(s, wordsLeft("Account on the web"), "link row at $s")
            assertFullWidth(rule.onAllNodes(hasText("Account on the web", substring = true) and hasClickAction()).fetchSemanticsNodes().first(), "link row at $s")
            val switch = rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch) and hasText("Run sessions under claude agents", substring = true)).fetchSemanticsNode()
            assertFullWidth(switch, "switch row at $s")
            assertAt(s, wordsLeft("Run sessions under claude agents"), "switch row's words at $s")
            // Lines of words and the buttons that start at the side.
            assertAt(s, wordsLeft("Anthropic, 2.1.0"), "maker line at $s")
            assertAt(s, wordsLeft("Using Claude Max."), "account line at $s")
            assertAt(s, wordsLeft("Connect OpenRouter"), "first button at $s")
            // The dividers still span the full width, as the rows do.
            val ruleRow = (0 until map.height).first { y -> map[map.width / 2, y] == TestLook.rule }
            assertEquals(TestLook.rule, map[0, ruleRow], "divider from the start edge at $s")
            assertEquals(TestLook.rule, map[map.width - 1, ruleRow], "divider to the end edge at $s")
        }
        rule.assertPlainText()
    }

    @Test
    fun aCommandStartsAtTheSide() {
        rule.setContent {
            AgentsAndBackendsPage(facts(codex = null), look, OverviewRecorder().host(), 1_000_000L, Modifier.requiredWidth(pageWidth).then(Tall))
        }
        sides.forEach { s ->
            side = s
            rule.waitForIdle()
            assertAt(s, wordsLeft("To install"), "command label at $s")
            assertAt(s, wordsLeft("npm i -g @openai/codex"), "command at $s")
        }
    }

    @Test
    fun editorFieldsAndTheirLabelsStartAtTheSide() {
        rule.setContent {
            val s = rememberBackendEditor(null, BackendKind.Compatible, emptyList(), EditorRecorder().host())
            BackendEditorPage(s, look, Modifier.requiredWidth(pageWidth).then(Tall))
        }
        sides.forEach { s ->
            side = s
            rule.waitForIdle()
            listOf("Name", "Address", "API key", "Main model").forEach { label ->
                assertAt(s, wordsLeft(label), "label \"$label\" at $s")
                val field = rule.onNode(hasContentDescription(label) and hasSetTextAction()).fetchSemanticsNode()
                assertAt(s, field.boundsInRoot.left, "field \"$label\" at $s")
                assertAt(s, px(pageWidth) - field.boundsInRoot.right, "field \"$label\" ends at the side, at $s")
            }
            assertAt(s, wordsLeft("Models"), "heading at $s")
            assertAt(s, wordsLeft("Test key"), "button at the side at $s")
            assertAt(s, wordsLeft("Save"), "Save at $s")
        }
    }

    @Test
    fun modelListRowsStartAtTheSideAndSpanTheWidth() {
        val rec = EditorRecorder()
        rec.offers = CompletableDeferred(
            listOf(ModelOffer("or", listOf(OfferedModel("vendor/one", null, "Model one"), OfferedModel("vendor/two", null, "vendor/two")))),
        )
        lateinit var state: BackendEditorState
        rule.setContent {
            val s = rememberBackendEditor("or", BackendKind.OpenRouter, listOf(openRouter()), rec.host())
            state = s
            BackendEditorPage(s, look, Modifier.requiredWidth(pageWidth).then(Tall))
        }
        rule.waitForIdle()
        // With `Choose` beside it, the field still starts at the side, and `Choose` ends at the side.
        sides.forEach { s ->
            side = s
            rule.waitForIdle()
            assertAt(s, wordsLeft("Main model"), "label beside Choose at $s")
            val choose = rule.onNode(hasContentDescription("Choose Main model from the list") and hasClickAction()).fetchSemanticsNode()
            assertTrue(px(pageWidth) - choose.boundsInRoot.right <= 0.5f, "Choose's touch area reaches the end edge at $s")
        }
        rule.runOnIdle { state.openPicker(ModelRole.Main) }
        sides.forEach { s ->
            side = s
            rule.waitForIdle()
            assertAt(s, wordsLeft("Model one"), "named row at $s")
            assertAt(s, wordsLeft("vendor/one"), "its id at $s")
            assertAt(s, wordsLeft("vendor/two"), "id-only row at $s")
            assertFullWidth(buttonNamed("Model one"), "named row at $s")
            assertFullWidth(buttonNamed("vendor/two"), "id-only row at $s")
            assertAt(s, wordsLeft("Back to the form"), "back button at $s")
            assertAt(s, wordsLeft("OpenRouter's models".let { textOf(it) }), "heading at $s")
            assertAt(s, wordsLeft("Filter by name or id"), "search placeholder at $s")
        }
    }

    /** The heading of the list names the existing backend. */
    private fun textOf(fallback: String): String =
        rule.texts().firstOrNull { it.endsWith("'s models") } ?: fallback

    @Test
    fun noSideStillWrapsWithoutEllipsis() {
        side = 0.dp
        rule.setContent {
            Box(Modifier.background(paper)) {
                AgentsAndBackendsPage(
                    facts(backends = listOf(included, openRouter())),
                    look,
                    OverviewRecorder().host(),
                    1_000_000L,
                    Modifier.requiredWidth(140.dp).then(Tall),
                )
            }
        }
        rule.waitForIdle()
        assertEquals(0f, wordsLeft("My OpenRouter"))
        val intro = textNode(BackendWords.providersIntro).layout()!!
        assertTrue(intro.lineCount > 1)
        assertFalse(intro.hasVisualOverflow)
        rule.assertPlainText()
    }
}
