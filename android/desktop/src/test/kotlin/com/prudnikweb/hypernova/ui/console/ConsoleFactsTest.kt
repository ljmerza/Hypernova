package com.prudnikweb.hypernova.ui.console

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.prudnikweb.hypernova.ui.TestFonts

/** Change 13: facts whose values line up. */
@OptIn(ExperimentalTestApi::class)
class ConsoleFactsTest {
    private val back = Color(0xFF151413)
    private val look = ConsoleLook(
        ground = Color(0xFF101010),
        panel = Color(0xFF202020),
        pressed = Color(0xFF404040),
        line = Color(0xFF606060),
        ink = Color(0xFFEEEEEE),
        muted = Color(0xFFAAAAAA),
        dim = Color(0xFF777777),
        ask = Color(0xFFFFB000),
        live = Color(0xFF70E080),
        stop = Color(0xFFE05050),
        idle = Color(0xFF888070),
        mono = TestFonts.code,
        textScale = 1f,
        side = 16.dp,
    )
    private val long = "an-extraordinarily-long-unbroken-identifier-that-goes-on"
    private val server = listOf(
        "Address" to "https://example.net:8443",
        "Daemon" to "0.28.125",
        "Claude Code" to "2.1.323",
        "Codex" to "0.167.0",
    )

    // ---- helpers ----

    private fun ComposeUiTest.show(width: Dp, rtl: Boolean = false, content: @Composable () -> Unit) {
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                Box(Modifier.width(width).background(back)) { content() }
            }
        }
    }

    private fun near(expected: Dp, actual: Dp, tolerance: Dp = 1.dp, what: String = "") =
        assertTrue(abs(expected.value - actual.value) <= tolerance.value, "$what: expected $expected got $actual")

    private fun SemanticsNodeInteraction.box(): DpRect = getUnclippedBoundsInRoot()

    private fun ComposeUiTest.text(t: String): DpRect = onNodeWithText(t, useUnmergedTree = true).box()

    private fun ComposeUiTest.allNodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) { out += n; n.children.forEach(::walk) }
        walk(onNode(SemanticsMatcher("root") { it.parent == null }, useUnmergedTree = true).fetchSemanticsNode())
        return out
    }

    private fun layoutOfNode(node: SemanticsNode): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    private fun ComposeUiTest.layoutOf(t: String): TextLayoutResult =
        layoutOfNode(onNodeWithText(t, useUnmergedTree = true).fetchSemanticsNode())

    private fun ComposeUiTest.colourOf(t: String): Color = layoutOf(t).layoutInput.style.color

    private fun ComposeUiTest.assertNoTextOverflow() {
        val texts = allNodes().filter { SemanticsActions.GetTextLayoutResult in it.config }
        assertTrue(texts.isNotEmpty())
        texts.forEach { node ->
            assertFalse(layoutOfNode(node).hasVisualOverflow, "overflow in ${node.config.getOrNull(SemanticsProperties.Text)}")
        }
    }

    private fun texts(node: SemanticsNodeInteraction): List<String> =
        node.fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    /** The width of [t] on one line, as a plain fact draws its key when it has room. */
    private fun ComposeUiTest.oneLineWidth(t: String): Dp {
        show(2000.dp) { ConsoleFact(t, "v", look) }
        return text(t).width
    }

    // ---- tests ----

    @Test
    fun valuesStartAtOnePlace() = runComposeUiTest {
        val widest = oneLineWidth("Claude Code")
        show(392.dp) {
            ConsoleFacts(look, Modifier.testTag("facts")) {
                server.forEachIndexed { i, (k, v) -> fact(k, v, Modifier.testTag("f$i")) }
            }
        }
        val box = onNodeWithTag("facts").box()
        near(392.dp, box.width, what = "as wide as it's given")
        val starts = server.map { text(it.second).left }
        val px = 1f / density.density
        starts.forEach { near(starts[0], it, px.dp, "every value starts at the same x") }
        near(text("Claude Code").right, box.left + widest, px.dp, "the widest key on one line")
        near(box.left + widest + 16.dp, starts[0], px.dp, "the widest key's end + 16")
        server.forEach { (k, v) ->
            near(box.left, text(k).left, what = "key at the start")
            near(text(k).top, text(v).top, what = "top-aligned")
            assertEquals(look.dim, colourOf(k))
            assertEquals(look.ink, colourOf(v))
            assertEquals(1, layoutOf(k).lineCount, "$k on one line")
        }
        // Stacked with nothing between them, and nothing else drawn.
        for (i in 0 until 3) near(onNodeWithTag("f$i").box().bottom, onNodeWithTag("f${i + 1}").box().top, what = "no extra space")
        near(box.top, onNodeWithTag("f0").box().top)
        near(box.bottom, onNodeWithTag("f3").box().bottom)
        assertNoTextOverflow()
    }

    @Test
    fun valuesLineUpRightToLeft() = runComposeUiTest {
        val widest = oneLineWidth("Claude Code")
        show(392.dp, rtl = true) {
            ConsoleFacts(look, Modifier.testTag("facts")) {
                server.forEach { (k, v) -> fact(k, v) }
            }
        }
        val box = onNodeWithTag("facts").box()
        val px = 1f / density.density
        val ends = server.map { text(it.second).right }
        ends.forEach { near(ends[0], it, px.dp, "every value starts (at the right) at the same x") }
        near(box.right - widest - 16.dp, ends[0], px.dp, "mirrored column")
        server.forEach { near(box.right, text(it.first).right, what = "key at the right edge") }
    }

    @Test
    fun aLongKeyWrapsInTheColumn() = runComposeUiTest {
        val longKey = "a-very-long-key-that-would-take-the-row-and-then-some"
        show(300.dp) {
            ConsoleFacts(look, Modifier.testTag("facts")) {
                fact("model", "Opus")
                fact(longKey, "v", Modifier.testTag("long"))
                fact("branch", "main")
            }
        }
        val box = onNodeWithTag("facts").box()
        val col = (300 * 0.45f).toInt().dp
        val k = text(longKey)
        assertTrue(k.width <= col + 0.5.dp, "key at most 45%: ${k.width}")
        assertTrue(layoutOf(longKey).lineCount > 1, "the long key wraps")
        assertFalse(layoutOf(longKey).hasVisualOverflow)
        listOf("Opus", "v", "main").forEach { near(box.left + col + 16.dp, text(it).left, what = "$it after the column") }
        near(6.dp, k.top - onNodeWithTag("long").box().top, what = "6 above")
        near(6.dp, onNodeWithTag("long").box().bottom - k.bottom, what = "6 below")
    }

    @Test
    fun aLongValueWrapsUnderItsOwnStart() = runComposeUiTest {
        val path = "/home/someone/projects/$long/src/main/kotlin"
        show(320.dp) {
            ConsoleFacts(look) {
                fact("Address", "x")
                fact("Path", path, tone = look.live)
            }
        }
        val v = text(path)
        near(text("x").left, v.left, what = "starts in the column")
        val r = layoutOf(path)
        assertTrue(r.lineCount >= 2, "wraps")
        for (i in 0 until r.lineCount) near(0.dp, (r.getLineLeft(i) / density.density).dp, what = "line $i starts under the value")
        assertTrue(v.left > text("Path").right, "not under the key")
        assertTrue(v.right <= 320.dp + 0.5.dp)
        assertEquals(look.live, colourOf(path))
        assertNoTextOverflow()
    }

    @Test
    fun eachFactKeepsItsRules() = runComposeUiTest {
        var taps = 0
        var longs = 0
        show(300.dp) {
            ConsoleFacts(look) {
                fact("Daemon", "0.28.125", Modifier.testTag("plain"))
                fact("Address", "https://example.net", Modifier.testTag("t"),
                    onClick = { taps++ }, onClickLabel = "copy", onLongClick = { longs++ }, onLongClickLabel = "more")
                fact("Codex", "0.167.0", Modifier.testTag("l"), onLongClick = { longs++ })
            }
        }
        val plain = onNodeWithTag("plain")
        near(32.dp, plain.box().height, what = "32 dp minimum")
        assertEquals(listOf("Daemon", "0.28.125"), texts(plain), "one element, key then value")
        assertNull(plain.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick))
        assertNull(plain.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        val t = onNodeWithTag("t")
        near(48.dp, t.box().height, what = "48 dp target")
        near(300.dp, t.box().width)
        val c = t.fetchSemanticsNode().config
        assertEquals(Role.Button, c[SemanticsProperties.Role])
        assertEquals("copy", c[SemanticsActions.OnClick].label)
        assertEquals("more", c[SemanticsActions.OnLongClick].label)
        assertEquals(listOf("Address", "https://example.net"), texts(t))
        val k = text("Address")
        near(t.box().top + t.box().height / 2, k.top + k.height / 2, what = "words centred in the target")
        t.performClick()
        assertEquals(1, taps)
        t.performTouchInput { longClick() }
        assertEquals(1, longs)
        near(48.dp, onNodeWithTag("l").box().height, what = "a long press alone is a target too")
        onNodeWithTag("l").performTouchInput { longClick() }
        assertEquals(2, longs)
        assertEquals(1, taps)
    }

    @Test
    fun aPlainFactIsUnchanged() = runComposeUiTest {
        show(392.dp) {
            Column {
                ConsoleFact("Codex", "0.167.0", look, Modifier.testTag("alone"))
                ConsoleFacts(look) {
                    fact("Claude Code", "2.1.323")
                    fact("Codex", "1.0.0")
                }
            }
        }
        val alone = onNodeWithTag("alone").box()
        near(32.dp, alone.height)
        val k = layoutOf("0.167.0")
        assertEquals(1, k.lineCount)
        // Its value starts after its own key, not after the column of the facts below.
        val codexKeys = allNodes().filter { it.config.getOrNull(SemanticsProperties.Text)?.map { t -> t.text } == listOf("Codex") }
        val plainKeyRight = codexKeys.map { it.boundsInRoot.right / density.density }.minOrNull()!!.dp
        near(plainKeyRight + 16.dp, text("0.167.0").left, what = "plain: own key + 16")
        near(text("2.1.323").left, text("1.0.0").left, what = "facts: the column")
        assertTrue(text("1.0.0").left > text("0.167.0").left + 10.dp, "the plain fact doesn't use the column")
        near(alone.left, plainKeyRight - text("Claude Code").width * (5f / 11f), 2.dp, "plain key at the start")
    }

    @Test
    fun aComposableBetweenFactsTakesTheFullWidth() = runComposeUiTest {
        var withLine by mutableStateOf(true)
        show(392.dp) {
            ConsoleFacts(look, Modifier.testTag("facts")) {
                fact("Address", "https://example.net")
                if (withLine) BasicText(AnnotatedString("A line of words between the facts, long enough to be wide"), Modifier.testTag("between"), style = look.body)
                fact("Claude Code", "2.1.323")
            }
        }
        val box = onNodeWithTag("facts").box()
        val between = onNodeWithTag("between").box()
        near(box.left, between.left, what = "starts at the start")
        near(box.width, between.width, what = "the full width")
        val withX = text("https://example.net").left
        near(text("2.1.323").left, withX, what = "values still line up")
        near(text("Address").bottom + 6.dp, between.top, what = "under the fact's 6 dp (+ the 32 dp minimum)", tolerance = 3.dp)
        withLine = false
        waitForIdle()
        near(withX, text("https://example.net").left, what = "the line doesn't change the column")
        near(withX, text("2.1.323").left)
    }

    @Test
    fun theColumnFollowsAChangedKey() = runComposeUiTest {
        var key by mutableStateOf("Claude Code")
        show(392.dp) {
            ConsoleFacts(look) {
                fact("Codex", "0.167.0")
                fact(key, "2.1.323")
            }
        }
        val before = text("0.167.0").left
        key = "Claude Code Desktop"
        waitForIdle()
        val after = text("0.167.0").left
        assertTrue(after > before + 20.dp, "the column grows with the widest key: $before -> $after")
        near(text("2.1.323").left, after, (1f / density.density).dp)
    }

    @Test
    fun narrowAndLargeText() = runComposeUiTest {
        val big = look.copy(textScale = 1.3f)
        show(320.dp) {
            ConsoleFacts(big) {
                fact(long, "$long/$long")
                fact("Address", "https://example.net/$long", onClick = {})
                BasicText(AnnotatedString("$long $long"), style = big.body)
                fact("k", "v")
            }
        }
        assertNoTextOverflow()
        val texts = allNodes().filter { SemanticsActions.GetTextLayoutResult in it.config }.map { it.boundsInRoot }
        texts.forEach { assertTrue(it.left >= -0.5f && it.right <= 320f * density.density + 0.5f, "text past the edge: $it") }
        for (i in texts.indices) for (j in i + 1 until texts.size) {
            assertFalse(texts[i].deflate(0.5f).overlaps(texts[j].deflate(0.5f)), "texts overlap: ${texts[i]} ${texts[j]}")
        }
        near(text("$long/$long").left, text("v").left)
    }
}
