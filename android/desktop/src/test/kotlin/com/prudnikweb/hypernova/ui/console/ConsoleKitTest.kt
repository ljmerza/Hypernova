package com.prudnikweb.hypernova.ui.console

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.prudnikweb.hypernova.ui.TestFonts

@OptIn(ExperimentalTestApi::class)
class ConsoleKitTest {
    private val back = Color(0xFF151413)
    private val look = ConsoleLook(
        ground = Color(0xFF101010),
        panel = Color(0xFF202020),
        pressed = Color(0xFF303030),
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

    // ---- helpers ----

    private fun ComposeUiTest.show(width: Dp, content: @Composable () -> Unit) {
        setContent {
            Box(Modifier.width(width).background(back)) { content() }
        }
    }

    private fun near(expected: Dp, actual: Dp, tolerance: Dp = 1.dp, what: String = "") =
        assertTrue(abs(expected.value - actual.value) <= tolerance.value, "$what expected $expected got $actual")

    private fun SemanticsNodeInteraction.box(): DpRect = getUnclippedBoundsInRoot()

    private fun ComposeUiTest.text(t: String): DpRect = onNodeWithText(t, useUnmergedTree = true).box()

    private fun ComposeUiTest.px(dp: Dp): Int = with(density) { dp.roundToPx() }

    private fun sameColour(expected: Color, actual: Color, tol: Float = 0.03f): Boolean =
        abs(expected.red - actual.red) <= tol && abs(expected.green - actual.green) <= tol &&
            abs(expected.blue - actual.blue) <= tol

    private fun assertColour(expected: Color, actual: Color, what: String) =
        assertTrue(sameColour(expected, actual), "$what: expected $expected got $actual")

    private fun overlaps(a: DpRect, b: DpRect): Boolean =
        a.left < b.right - 0.5.dp && b.left < a.right - 0.5.dp && a.top < b.bottom - 0.5.dp && b.top < a.bottom - 0.5.dp

    private fun contains(a: DpRect, b: DpRect): Boolean =
        a.left <= b.left + 0.5.dp && a.top <= b.top + 0.5.dp && a.right >= b.right - 0.5.dp && a.bottom >= b.bottom - 0.5.dp

    private fun ComposeUiTest.allNodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) { out += n; n.children.forEach(::walk) }
        walk(onNode(SemanticsMatcher("root") { it.parent == null }, useUnmergedTree = true).fetchSemanticsNode())
        return out
    }

    private fun ComposeUiTest.assertNoTextOverflow() {
        val texts = allNodes().filter { SemanticsActions.GetTextLayoutResult in it.config }
        assertTrue(texts.isNotEmpty())
        texts.forEach { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
            val r = results.single()
            assertFalse(r.hasVisualOverflow, "overflow in ${node.config.getOrNull(SemanticsProperties.Text)} w=${r.didOverflowWidth} h=${r.didOverflowHeight} size=${r.size} c=${r.layoutInput.constraints} lines=${r.lineCount} mi=${r.multiParagraph.width} ${r.multiParagraph.height}")
        }
    }

    private fun Rect.toDp(d: Float) = DpRect((left / d).dp, (top / d).dp, (right / d).dp, (bottom / d).dp)

    private fun SemanticsNode.whole(d: Float): DpRect =
        Rect(positionInRoot, androidx.compose.ui.geometry.Size(size.width.toFloat(), size.height.toFloat())).toDp(d)

    // ---- styles ----

    @Test
    fun textStylesHaveTheirSizesAndWeights() {
        fun check(look: ConsoleLook, s: Float) {
            val table = listOf(
                Triple(look.body, FontWeight.W400, 12f to 17f),
                Triple(look.strong, FontWeight.W700, 12f to 17f),
                Triple(look.title, FontWeight.W700, 14f to 19f),
                Triple(look.heading, FontWeight.W700, 17f to 22f),
                Triple(look.tag, FontWeight.W700, 11f to 14f),
                Triple(look.button, FontWeight.W700, 13f to 18f),
            )
            table.forEach { (style, weight, sizes) ->
                assertEquals(weight, style.fontWeight)
                assertEquals(look.mono, style.fontFamily)
                assertEquals((sizes.first * s).sp, style.fontSize)
                assertEquals((sizes.second * s).sp, style.lineHeight)
            }
        }
        check(look, 1f)
        check(look.copy(textScale = 1.3f), 1.3f)
        check(look.copy(textScale = 2f), 2f)
    }

    // ---- tag ----

    @Test
    fun tagFilledAndOutlined() = runComposeUiTest {
        show(392.dp) {
            Column {
                ConsoleTag("ASK", look.ask, look, Modifier.testTag("filled"))
                ConsoleTag("RUN", look.live, look, Modifier.testTag("open"), filled = false)
                ConsoleTag("WAITING-FOR-YOU", look.ask, look, Modifier.testTag("long"))
            }
        }
        val filled = onNodeWithTag("filled").box()
        near(40.dp, filled.width, what = "short tag is 40 wide")
        val word = text("ASK")
        near(word.height + 2.dp, filled.height, what = "tag height is the word's plus 1 above and below")
        near(filled.left + filled.width / 2, word.left + word.width / 2, what = "word centred")

        val long = onNodeWithTag("long").box()
        val longWord = text("WAITING-FOR-YOU")
        assertTrue(long.width > 40.dp)
        near(longWord.width + 12.dp, long.width, what = "6 dp at each side")

        val p = px(2.dp)
        val f = onNodeWithTag("filled").captureToImage().toPixelMap()
        assertColour(look.ask, f[p, f.height / 2], "filled tag fill")
        val o = onNodeWithTag("open").captureToImage().toPixelMap()
        assertColour(look.live, o[0, o.height / 2], "outlined tag edge")
        assertColour(back, o[p + 1, o.height / 2], "outlined tag has no fill")
        onNodeWithText("ASK").assertExists()
    }

    // ---- state line ----

    @Test
    fun stateLinePartsAndReading() = runComposeUiTest {
        show(392.dp) {
            ConsoleStateLine("ASK", look.ask, "needs your answer", look, Modifier.testTag("line"), end = "3m")
        }
        val line = onNodeWithTag("line")
        val texts = line.fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertEquals(listOf("ASK", "needs your answer", "3m"), texts)
        val row = line.box()
        val tagWord = text("ASK")
        val words = text("needs your answer")
        val end = text("3m")
        assertTrue(words.left > tagWord.right)
        near(row.right, end.right, what = "end at the end edge")
        assertTrue(end.left >= words.right)
        // tag and end level with the first line of the words: centres close
        assertTrue(abs((words.top + 8.5.dp - (tagWord.top + tagWord.height / 2)).value) <= 2f)
        near(words.top, end.top, what = "end level with words")
    }

    @Test
    fun stateLineWordsWrap() = runComposeUiTest {
        show(200.dp) {
            ConsoleStateLine("RUN", look.live, "working for a long long while on many things", look, end = "now")
        }
        val words = text("working for a long long while on many things")
        assertTrue(words.height > 30.dp)
        near(200.dp, text("now").right)
        assertNoTextOverflow()
    }

    // ---- words ----

    @Test
    fun whereLineAndCommandKeepTheirWords() = runComposeUiTest {
        show(392.dp) {
            Column {
                ConsoleWhere("hypernova", look, place = "vega", after = "c7")
                ConsoleWhere("infra", look)
                ConsoleLine("Edit: Widget.kt", look, mark = ">", after = "[3/7]")
                ConsoleCommand("npm test\n  --watch", look, Modifier.testTag("cmd"))
                ConsoleTitle("Deploy check", look)
            }
        }
        onNodeWithText("hypernova@vega c7").assertExists()
        onNodeWithText("infra").assertExists()
        onNodeWithText("> Edit: Widget.kt [3/7]").assertExists()
        onNodeWithText("$ npm test\n  --watch").assertExists()
        onNodeWithText("Deploy check").assertExists()
        val cmd = onNodeWithTag("cmd").box()
        val inside = text("$ npm test\n  --watch")
        near(cmd.left + 8.dp, inside.left)
        near(cmd.top + 6.dp, inside.top)
        near(cmd.bottom - 6.dp, inside.bottom)
        near(392.dp, cmd.width)
        assertTrue(inside.height > 30.dp, "line break kept")
    }

    // ---- pairs ----

    @Test
    fun pairsWrapBetweenPairs() = runComposeUiTest {
        show(220.dp) {
            ConsolePairs(
                listOf(ConsolePair("model", "sonnet-4.5"), ConsolePair("effort", "medium"), ConsolePair("mode", "auto")),
                look,
            )
        }
        val a = text("model sonnet-4.5")
        val b = text("effort medium")
        val c = text("mode auto")
        // each pair is on one line
        listOf(a, b, c).forEach { near(17.dp, it.height, what = "pair on one line") }
        assertTrue(abs(a.top.value - b.top.value) < 1f || b.top > a.bottom)
        val lines = listOf(a, b, c).map { it.top }.distinct().size
        assertTrue(lines >= 2, "wrapped at 220 dp")
        // a pair that starts a line starts at 0; neighbours on a line are 12 apart
        listOf(a, b, c).zipWithNext().forEach { (x, y) ->
            if (abs(x.top.value - y.top.value) < 1f) near(x.right + 12.dp, y.left)
            else { near(0.dp, y.left); near(x.bottom + 2.dp, y.top, what = "2 dp between lines") }
        }
        assertNoTextOverflow()
    }

    @Test
    fun overlongPairValueWraps() = runComposeUiTest {
        show(120.dp) {
            ConsolePairs(listOf(ConsolePair("model", "an-extremely-long-model-name-that-will-not-fit")), look)
        }
        val v = text("model an-extremely-long-model-name-that-will-not-fit")
        assertTrue(v.width <= 120.dp)
        assertTrue(v.height > 30.dp)
        assertNoTextOverflow()
    }

    @Test
    fun emptyPairsDrawNothing() = runComposeUiTest {
        show(120.dp) { Column(Modifier.testTag("col")) { ConsolePairs(emptyList(), look) } }
        near(0.dp, onNodeWithTag("col").box().height)
    }

    // ---- heading ----

    @Test
    fun headingSpacesAndSemantics() = runComposeUiTest {
        show(392.dp) {
            Column {
                Spacer(Modifier.height(10.dp).testTag("before"))
                ConsoleHeading("needs you", 2, look)
                Spacer(Modifier.height(10.dp).testTag("after"))
                ConsoleHeading("working", null, look, said = "working, two sessions")
            }
        }
        val node = onNodeWithText("needs you 2")
        assertTrue(SemanticsProperties.Heading in node.fetchSemanticsNode().config)
        val before = onNodeWithTag("before").box()
        val after = onNodeWithTag("after").box()
        near(20.dp + 22.dp + 8.dp, after.top - before.bottom, what = "20 above, 8 below one line")
        onNodeWithContentDescription("working, two sessions").assertExists()
        assertTrue(
            SemanticsProperties.Heading in onNodeWithContentDescription("working, two sessions").fetchSemanticsNode().config,
        )
        onNodeWithText("working").assertExists()
    }

    @Test
    fun headingSitsOnSide() = runComposeUiTest {
        show(392.dp) { ConsoleHeading("completed", 3, look.copy(side = 24.dp)) }
        val n = onNodeWithText("completed 3").fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        n.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        val textWidth = with(density) { layouts.single().size.width.toDp() }
        near(392.dp - 48.dp, textWidth, what = "text runs from side to side")
    }

    // ---- card ----

    @Test
    fun cardClickLongClickLabelsAndRole() = runComposeUiTest {
        var clicks = 0
        var longs = 0
        var buttonClicks = 0
        show(392.dp) {
            ConsoleCard(
                look, Modifier.testTag("card"),
                onClick = { clicks++ }, onClickLabel = "open session",
                onLongClick = { longs++ }, onLongClickLabel = "session menu",
            ) {
                ConsoleTitle("Fix the build", look)
                ConsoleButton("deny", { buttonClicks++ }, look.stop, look)
            }
        }
        val card = onNodeWithTag("card")
        val config = card.fetchSemanticsNode().config
        assertEquals(Role.Button, config[SemanticsProperties.Role])
        assertEquals("open session", config[SemanticsActions.OnClick].label)
        assertEquals("session menu", config[SemanticsActions.OnLongClick].label)
        card.performClick()
        assertEquals(1, clicks)
        card.performTouchInput { longClick() }
        assertEquals(1, longs)
        onNodeWithText("deny").performClick()
        assertEquals(1, buttonClicks)
        assertEquals(1, clicks)
        val box = card.box()
        val title = text("Fix the build")
        near(box.left + 12.dp, title.left)
        near(box.top + 10.dp, title.top)
    }

    @Test
    fun cardEdgeAndOutline() = runComposeUiTest {
        show(300.dp) {
            Column {
                ConsoleCard(look, Modifier.testTag("plain")) { ConsoleTitle("a", look) }
                ConsoleCard(look, Modifier.testTag("edged"), edge = look.ask) { ConsoleTitle("b", look) }
            }
        }
        val plain = onNodeWithTag("plain").captureToImage().toPixelMap()
        assertColour(look.line, plain[0, plain.height / 2], "plain outline")
        assertColour(look.panel, plain[px(4.dp), plain.height / 2], "panel fill")
        val edged = onNodeWithTag("edged").captureToImage().toPixelMap()
        assertColour(look.ask.copy(alpha = 0.55f).compositeOver(look.panel), edged[0, edged.height / 2], "edge at 55%")
    }

    @Test
    fun cardWithoutClickHasNoAction() = runComposeUiTest {
        show(300.dp) { ConsoleCard(look, Modifier.testTag("c")) { ConsoleTitle("a", look) } }
        assertNull(onNodeWithTag("c").fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick))
    }

    // ---- button ----

    @Test
    fun buttonSizesFillsAndStates() = runComposeUiTest {
        var taps = 0
        show(392.dp) {
            Column {
                ConsoleButton("ok", { taps++ }, look.live, look, Modifier.testTag("filled"), filled = true)
                ConsoleButton("no", { taps++ }, look.stop, look, Modifier.testTag("open"))
                ConsoleButton("off", { taps++ }, look.stop, look, Modifier.testTag("off"), enabled = false)
                Box(Modifier.width(110.dp)) {
                    ConsoleButton("supercalifragilistic-expialidocious", {}, look.live, look, Modifier.testTag("long"))
                }
            }
        }
        val filled = onNodeWithTag("filled")
        near(48.dp, filled.box().height)
        assertTrue(filled.box().width >= 48.dp)
        assertEquals(Role.Button, filled.fetchSemanticsNode().config[SemanticsProperties.Role])
        filled.performClick()
        assertEquals(1, taps)
        val f = filled.captureToImage().toPixelMap()
        assertColour(look.live, f[px(2.dp), px(2.dp)], "filled")
        val o = onNodeWithTag("open").captureToImage().toPixelMap()
        assertColour(look.stop.copy(alpha = 0.75f).compositeOver(back), o[0, o.height / 2], "outline at 75%")
        assertColour(back, o[px(3.dp), px(3.dp)], "no fill")
        val off = onNodeWithTag("off")
        off.assertIsNotEnabled()
        off.performClick()
        assertEquals(1, taps)
        val long = onNodeWithTag("long").box()
        assertTrue(long.height > 48.dp, "long word wraps and grows")
        assertTrue(long.width <= 110.dp)
        assertNoTextOverflow()
    }

    @Test
    fun buttonMarkBeforeWord() = runComposeUiTest {
        var tint: Color? = null
        show(392.dp) {
            ConsoleButton("allow", {}, look.live, look, filled = true, mark = { t ->
                tint = t
                Box(Modifier.size(13.dp).testTag("mark"))
            })
        }
        assertEquals(look.ground, tint)
        near(text("allow").left - 8.dp, onNodeWithTag("mark", useUnmergedTree = true).box().right)
    }

    // ---- answers ----

    @Test
    fun answersWidthsGapAndHeights() = runComposeUiTest {
        var deny = 0
        var allow = 0
        show(360.dp) { ConsoleAnswers("deny", "allow", { deny++ }, { allow++ }, look) }
        val d = onNodeWithText("deny").box()
        val a = onNodeWithText("allow").box()
        near(d.width * 1.5f, a.width, 1.5.dp, "allow 1.5 times deny")
        near(28.dp, a.left - d.right, what = "28 apart")
        assertTrue(d.left < a.left, "deny on the left")
        assertTrue(d.height >= 48.dp)
        near(d.height, a.height)
        near(d.top, a.top)
        onNodeWithText("deny").performClick()
        onNodeWithText("allow").performClick()
        assertEquals(1, deny)
        assertEquals(1, allow)
    }

    @Test
    fun answersStayLevelWhenOneWraps() = runComposeUiTest {
        show(200.dp) { ConsoleAnswers("refuse-this-request-entirely", "ok", {}, {}, look.copy(textScale = 1.3f)) }
        val d = onNodeWithText("refuse-this-request-entirely").box()
        val a = onNodeWithText("ok").box()
        assertTrue(d.height > 48.dp)
        near(d.height, a.height)
        near(d.top, a.top)
        assertNoTextOverflow()
    }

    // ---- key ----

    @Test
    fun keyTargetBoxLabelRole() = runComposeUiTest {
        var taps = 0
        show(392.dp) {
            Column(Modifier.background(back)) {
                ConsoleKey("search", { taps++ }, look) { Box(Modifier.size(16.dp)) }
                ConsoleKey("all sessions", {}, look, wide = true) { Box(Modifier.size(60.dp, 16.dp)) }
                ConsoleKey("lit", {}, look, lit = look.live) { Box(Modifier.size(16.dp)) }
                ConsoleKey("dot", {}, look, dot = look.ask) { Box(Modifier.size(16.dp)) }
                ConsoleKey("off", { taps++ }, look, enabled = false) { Box(Modifier.size(16.dp)) }
            }
        }
        val key = onNodeWithContentDescription("search")
        val k = key.box()
        near(48.dp, k.width)
        near(48.dp, k.height)
        assertEquals(Role.Button, key.fetchSemanticsNode().config[SemanticsProperties.Role])
        assertEquals("search", key.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        assertEquals("all sessions", onNodeWithContentDescription("all sessions").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        assertEquals("off", onNodeWithContentDescription("off").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        key.performClick()
        assertEquals(1, taps)
        val img = key.captureToImage().toPixelMap()
        val six = px(6.dp)
        val mid = img.height / 2
        assertColour(look.line, img[six, mid], "box starts 6 in")
        assertColour(back, img[six - 1, mid], "target margin is clear")
        assertColour(look.line, img[six + px(36.dp) - 1, mid], "box is 36 wide")
        assertColour(back, img[six + px(36.dp), mid], "box ends at 36")
        assertColour(look.line, img[img.width / 2, six], "box is 36 tall")
        assertColour(back, img[img.width / 2, six - 1], "box is 36 tall")
        assertColour(look.panel, img[img.width / 2, mid], "panel fill")

        val wide = onNodeWithContentDescription("all sessions").box()
        near(60.dp + 20.dp + 12.dp, wide.width, what = "wide key")
        near(48.dp, wide.height)

        val lit = onNodeWithContentDescription("lit").captureToImage().toPixelMap()
        assertColour(look.live.copy(alpha = 0.6f).compositeOver(look.live.copy(alpha = 0.1f).compositeOver(look.panel)), lit[six, mid], "lit outline")
        assertColour(look.live.copy(alpha = 0.1f).compositeOver(look.panel), lit[lit.width / 2, mid], "lit fill")

        val dot = onNodeWithContentDescription("dot").captureToImage().toPixelMap()
        assertColour(look.ask, dot[six + px(36.dp) + 1, six - 2], "dot outside top end corner")
        assertColour(look.ask, dot[six + px(36.dp) - 2, six + 1], "dot inside top end corner")

        val off = onNodeWithContentDescription("off")
        off.assertIsNotEnabled()
        off.performClick()
        assertEquals(1, taps)
    }

    @Test
    fun keyClickLabelSeparateFromDescription() = runComposeUiTest {
        var taps = 0
        show(392.dp) {
            Column(Modifier.background(back)) {
                ConsoleKey("Filter on", { taps++ }, look, lit = look.live, clickLabel = "Filter sessions") { Box(Modifier.size(16.dp)) }
                ConsoleKey("Sorted by Recent", {}, look, wide = true, clickLabel = "Sort sessions") { Box(Modifier.size(60.dp, 16.dp)) }
                ConsoleKey("Usage", {}, look) { Box(Modifier.size(16.dp)) }
                ConsoleKey("Off key", {}, look, enabled = false, clickLabel = "Do nothing") { Box(Modifier.size(16.dp)) }
            }
        }
        // Given: the tap is labelled with clickLabel, the description stays label.
        val filter = onNodeWithContentDescription("Filter on")
        val fc = filter.fetchSemanticsNode().config
        assertEquals("Filter sessions", fc[SemanticsActions.OnClick].label)
        assertEquals(listOf("Filter on"), fc[SemanticsProperties.ContentDescription])
        assertEquals(Role.Button, fc[SemanticsProperties.Role])
        near(48.dp, filter.box().width)
        near(48.dp, filter.box().height)
        filter.performClick()
        assertEquals(1, taps)
        val sort = onNodeWithContentDescription("Sorted by Recent").fetchSemanticsNode().config
        assertEquals("Sort sessions", sort[SemanticsActions.OnClick].label)
        assertEquals(listOf("Sorted by Recent"), sort[SemanticsProperties.ContentDescription])
        val off = onNodeWithContentDescription("Off key")
        assertEquals("Do nothing", off.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        off.assertIsNotEnabled()
        // Not given: the tap is labelled with label, as before.
        val usage = onNodeWithContentDescription("Usage").fetchSemanticsNode().config
        assertEquals("Usage", usage[SemanticsActions.OnClick].label)
        assertEquals(listOf("Usage"), usage[SemanticsProperties.ContentDescription])
    }

    @Test
    fun keyTintIsInkOrLit() = runComposeUiTest {
        val tints = mutableListOf<Color>()
        show(200.dp) {
            Column {
                ConsoleKey("a", {}, look) { t -> tints += t }
                ConsoleKey("b", {}, look, lit = look.live) { t -> tints += t }
            }
        }
        assertTrue(look.ink in tints)
        assertTrue(look.live in tints)
    }

    // ---- bar ----

    @Composable
    private fun bar(look: ConsoleLook, n: Int, leadIsKey: Boolean = false, leadWidth: Dp? = null, middle: String? = null) {
        ConsoleBar(
            look = look,
            lead = {
                if (leadIsKey) ConsoleKey("back", {}, look) { Box(Modifier.size(16.dp)) }
                else if (leadWidth != null) Box(Modifier.size(leadWidth, 20.dp).testTag("lead"))
                else BasicText(AnnotatedString("hn:~"), Modifier.testTag("lead"), style = look.strong)
            },
            keys = (0 until n).map { i -> @Composable { ConsoleKey("k$i", {}, look) { Box(Modifier.size(16.dp)) } } },
            leadIsKey = leadIsKey,
            middle = middle?.let { m -> @Composable { BasicText(AnnotatedString(m), style = look.title) } },
        )
    }

    @Test
    fun barWideOnSide() {
        for (side in listOf(12.dp, 24.dp)) runComposeUiTest {
            val l = look.copy(side = side)
            show(392.dp) { bar(l, 3) }
            near(side, onNodeWithTag("lead", useUnmergedTree = true).box().left, what = "lead on side")
            val keys = (0 until 3).map { onNodeWithContentDescription("k$it").box() }
            near(392.dp - side + 6.dp, keys.last().right, what = "last target 6 past side")
            keys.zipWithNext().forEach { (a, b) -> near(6.dp, b.left - a.right, what = "targets 6 apart, boxes 18") }
            keys.forEach { near(48.dp, it.width); near(48.dp, it.height) }
        }
    }

    @Test
    fun barLeadIsKey() = runComposeUiTest {
        show(392.dp) { bar(look.copy(side = 12.dp), 1, leadIsKey = true) }
        near(6.dp, onNodeWithContentDescription("back").box().left, what = "target 6 before side")
    }

    @Test
    fun barMiddleWraps() = runComposeUiTest {
        val m = "Refactor the parser so blank lines survive at the end of every file"
        show(392.dp) { bar(look, 2, leadIsKey = true, middle = m) }
        val mid = text(m)
        val back = onNodeWithContentDescription("back").box()
        val k0 = onNodeWithContentDescription("k0").box()
        near(back.right + 8.dp, mid.left, what = "8 after lead")
        assertTrue(mid.right <= k0.left - 8.dp + 0.5.dp, "8 before keys")
        assertTrue(mid.height > 30.dp, "middle wraps")
        // keys centred on the first line
        near(mid.top + mid.height / 2, k0.top + k0.height / 2)
        assertNoTextOverflow()
    }

    @Test
    fun barNarrowGapsShrinkThenWrap() {
        runComposeUiTest {
            // room = (320 - 12 + 6) - (12 + 50) = 252; five keys = 240 -> gaps of 3
            show(320.dp) { bar(look.copy(side = 12.dp), 5, leadWidth = 50.dp) }
            val keys = (0 until 5).map { onNodeWithContentDescription("k$it").box() }
            keys.zipWithNext().forEach { (a, b) ->
                val gap = b.left - a.right
                assertTrue(gap >= (-0.5).dp && gap < 6.dp, "gap shrank: $gap")
                near(a.top, b.top, what = "one line")
            }
            near(314.dp, keys.last().right)
            assertTrue(keys.first().left >= onNodeWithTag("lead", useUnmergedTree = true).box().right - 0.5.dp)
        }
        runComposeUiTest {
            show(320.dp) { Column { bar(look.copy(side = 12.dp), 7, leadWidth = 50.dp); Spacer(Modifier.testTag("below")) } }
            val keys = (0 until 7).map { onNodeWithContentDescription("k$it").box() }
            val lines = keys.map { it.top }.distinct()
            assertTrue(lines.size >= 2, "keys wrapped")
            keys.forEach { near(48.dp, it.width); near(48.dp, it.height) }
            for (i in keys.indices) for (j in i + 1 until keys.size) assertFalse(overlaps(keys[i], keys[j]), "keys $i and $j overlap")
            val lead = onNodeWithTag("lead", useUnmergedTree = true).box()
            keys.forEach { assertFalse(overlaps(it, lead)) }
            // every line ends at the same place
            lines.forEach { top -> near(314.dp, keys.filter { it.top == top }.maxOf { it.right }) }
            near(lines[0] + 48.dp + 4.dp, lines[1], what = "4 dp between lines")
            assertTrue(onNodeWithTag("below").box().top >= keys.maxOf { it.bottom } - 0.5.dp, "bar grew taller")
        }
    }

    // ---- tabs ----

    @Test
    fun tabsSharesSelectionAndRole() = runComposeUiTest {
        val picked = mutableListOf<Int>()
        var selected by mutableStateOf(0)
        show(392.dp) { ConsoleTabs(listOf("sessions", "history", "settings"), selected, { picked += it }, look) }
        val tabs = listOf("sessions", "history", "settings").map { onNodeWithText(it) }
        val boxes = tabs.map { it.box() }
        near(16.dp, boxes.first().left)
        near(392.dp - 16.dp, boxes.last().right)
        boxes.forEach { near(boxes[0].width, it.width); near(48.dp, it.height) }
        boxes.zipWithNext().forEach { (a, b) -> near(8.dp, b.left - a.right) }
        tabs.forEach { assertEquals(Role.Tab, it.fetchSemanticsNode().config[SemanticsProperties.Role]) }
        listOf("sessions", "history", "settings").zip(tabs).forEach { (label, tab) ->
            assertEquals(label, tab.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        }
        tabs[0].assertIsSelected()
        tabs[1].assertIsNotSelected()
        tabs[0].performClick()
        tabs[2].performClick()
        assertEquals(listOf(0, 2), picked)
        selected = 7
        waitForIdle()
        tabs.forEach { it.assertIsNotSelected() }
    }

    @Test
    fun tabsEmptyDrawsNothing() = runComposeUiTest {
        show(392.dp) { Column(Modifier.testTag("col")) { ConsoleTabs(emptyList(), 0, {}, look) } }
        near(0.dp, onNodeWithTag("col").box().height)
    }

    @Test
    fun tabMarkAndDescription() = runComposeUiTest {
        show(392.dp) { ConsoleTabs(listOf("sessions", "history"), 0, {}, look, marks = mapOf(1 to "new items")) }
        onNode(hasContentDescription("history, new items")).assertExists()
        assertEquals("history", onNode(hasContentDescription("history, new items")).fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        val tab = onNode(hasContentDescription("history, new items")).captureToImage().toPixelMap()
        // the mark is drawn in live somewhere
        var found = false
        for (x in 0 until tab.width) for (y in 0 until tab.height) if (sameColour(look.live, tab[x, y], 0.01f)) found = true
        assertTrue(found, "live mark drawn")
        val word = text("history")
        val n = onNode(hasContentDescription("history, new items")).box()
        assertTrue(word.right < n.right - 10.dp)
    }

    @Test
    fun longTabLabelWrapsWithoutGrowingShare() = runComposeUiTest {
        show(320.dp) {
            ConsoleTabs(listOf("sessions", "an-unusually-long-history-label", "settings"), 1, {}, look.copy(textScale = 1.3f))
        }
        val boxes = listOf("sessions", "an-unusually-long-history-label", "settings").map { onNodeWithText(it).box() }
        boxes.forEach { near(boxes[0].width, it.width); near(boxes[0].height, it.height) }
        assertTrue(boxes[1].height > 48.dp)
        assertNoTextOverflow()
    }

    // ---- status ----

    @Composable
    private fun seg(i: Int, w: Dp) = Box(Modifier.size(w, 17.dp).testTag("s$i"))

    @Test
    fun statusBandSegmentsAndRules() = runComposeUiTest {
        var clicks = 0
        show(392.dp) {
            ConsoleStatus(
                look, listOf({ seg(0, 60.dp) }, { seg(1, 60.dp) }, { seg(2, 60.dp) }),
                Modifier.testTag("band"), onClick = { clicks++ }, onClickLabel = "session details",
            )
        }
        val band = onNodeWithTag("band")
        near(0.dp, band.box().left)
        near(392.dp, band.box().right)
        val s = (0 until 3).map { onNodeWithTag("s$it", useUnmergedTree = true).box() }
        near(16.dp, s[0].left)
        near(s[0].right + 17.dp, s[1].left)
        assertEquals(Role.Button, band.fetchSemanticsNode().config[SemanticsProperties.Role])
        assertEquals("session details", band.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        band.performClick()
        assertEquals(1, clicks)
        val img = band.captureToImage().toPixelMap()
        val y = px(s[0].top + 8.dp)
        assertColour(look.line, img[px(s[0].right + 8.dp), y], "rule between segments")
        assertColour(look.panel, img[px(s[0].right + 4.dp), y], "space before rule")
        assertColour(look.line, img[img.width / 2, img.height - 1], "rule under band")
        assertColour(look.panel, img[img.width / 2, 1], "band fill")
    }

    // Change 4: the band stays on one line and scrolls sideways.

    @Composable
    private fun inkSeg(i: Int, w: Dp) = Box(Modifier.size(w, 17.dp).background(look.ink).testTag("s$i"))

    private fun ComposeUiTest.scrollRanges() = allNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) }

    @Test
    fun statusShortLineHasNoScrollingAndNoFade() = runComposeUiTest {
        // Three segments that end exactly on side: 16 + 3*100 + 2*17 + 16 = 366.
        show(366.dp) {
            ConsoleStatus(look, listOf({ inkSeg(0, 100.dp) }, { inkSeg(1, 100.dp) }, { inkSeg(2, 100.dp) }), Modifier.testTag("band"))
        }
        val s = (0 until 3).map { onNodeWithTag("s$it", useUnmergedTree = true).box() }
        near(16.dp, s[0].left)
        near(366.dp - 16.dp, s[2].right)
        scrollRanges().forEach { assertEquals(0f, it.maxValue(), "nothing to scroll") }
        val img = onNodeWithTag("band").captureToImage().toPixelMap()
        val y = px(s[0].top + 8.dp)
        assertColour(look.ink, img[px(16.dp) + 1, y], "no fade at the start")
        assertColour(look.ink, img[px(366.dp - 16.dp) - 2, y], "no fade at the end")
    }

    @Composable
    private fun longStatus(onClick: () -> Unit) {
        ConsoleStatus(
            look, (0 until 6).map { i -> @Composable { inkSeg(i, 90.dp) } },
            Modifier.testTag("band"), onClick = onClick, onClickLabel = "details",
        )
    }

    @Test
    fun statusLongLineStaysOneLineAndScrolls() = runComposeUiTest {
        var clicks = 0
        show(320.dp) { longStatus { clicks++ } }
        val band = onNodeWithTag("band").box()
        near(320.dp, band.width)
        near(48.dp, band.height, what = "one line tall (47 + rule)")
        var s = (0 until 6).map { onNodeWithTag("s$it", useUnmergedTree = true).box() }
        near(16.dp, s[0].left, what = "first segment on side")
        s.forEach { near(s[0].top, it.top, what = "one line") }
        s.zipWithNext().forEach { (a, b) -> near(a.right + 17.dp, b.left, what = "8 + rule + 8") }
        assertTrue(scrollRanges().any { it.maxValue() > 0f }, "the line can scroll")
        // At rest only the end fades.
        var img = onNodeWithTag("band").captureToImage().toPixelMap()
        val y = px(s[0].top - band.top + 8.dp)
        assertColour(look.ink, img[px(18.dp), y], "no fade at the start at rest")
        assertColour(look.panel, img[img.width - 1, y], "the end fades to the band's fill")
        assertFalse(sameColour(look.ink, img[px(320.dp - 12.dp), y]), "fading within the last 24 dp")
        assertColour(look.ink, img[px(320.dp - 30.dp), y], "no fade before the last 24 dp")
        // Rules between segments only, never at the line's ends.
        val first = px(s[0].left)
        for (x in 0 until first) assertColour(look.panel, img[x, y], "nothing before the first segment, x=$x")
        assertColour(look.line, img[px(s[0].right + 8.dp), y], "rule between")
        // Drag to the end: no click, last segment ends on side.
        repeat(4) { onNodeWithTag("band").performTouchInput { swipeLeft() } }
        waitForIdle()
        assertEquals(0, clicks, "a drag doesn't click")
        s = (0 until 6).map { onNodeWithTag("s$it", useUnmergedTree = true).box() }
        near(320.dp - 16.dp, s[5].right, what = "last segment ends on side")
        near(band.top, onNodeWithTag("band").box().top, what = "the band doesn't move")
        near(band.left, onNodeWithTag("band").box().left)
        img = onNodeWithTag("band").captureToImage().toPixelMap()
        for (x in px(s[5].right) until img.width) assertColour(look.panel, img[x, y], "no rule after the last, x=$x")
        assertColour(look.ink, img[px(320.dp - 18.dp), y], "no fade at the end once scrolled to it")
        // Scrolled 321 dp, a segment spans 16..106 dp on screen: its first 8 dp are in the fade.
        assertFalse(sameColour(look.ink, img[px(18.dp), y]), "the start fades once scrolled")
        assertFalse(sameColour(look.panel, img[px(18.dp), y]), "partly faded")
        assertColour(look.ink, img[px(30.dp), y], "no fade past 24 dp")
        // A tap still clicks.
        onNodeWithTag("band").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun statusKeyInsideKeepsItsOwnTap() = runComposeUiTest {
        var band = 0
        var key = 0
        show(320.dp) {
            ConsoleStatus(
                look,
                listOf<@Composable () -> Unit>(
                    { ConsoleTag("RUN", look.live, look) },
                    { ConsoleKey("Usage", { key++ }, look, Modifier.testTag("key")) { Box(Modifier.size(16.dp)) } },
                ) + (0 until 4).map { i -> @Composable { inkSeg(i, 90.dp) } },
                Modifier.testTag("band"), onClick = { band++ }, onClickLabel = "details",
            )
        }
        onNodeWithTag("key").performClick()
        assertEquals(1, key)
        assertEquals(0, band)
        onNodeWithText("RUN", useUnmergedTree = true).performClick()
        assertEquals(1, band)
        assertEquals(1, key)
    }

    @Test
    fun statusEmptyIsJustTheBand() = runComposeUiTest {
        show(300.dp) { ConsoleStatus(look, emptyList(), Modifier.testTag("band")) }
        val b = onNodeWithTag("band").box()
        near(300.dp, b.width)
        near(13.dp, b.height)
    }

    // ---- message box ----

    @Composable
    private fun messageBox(width: Dp, text: String, start: Boolean = true, top: Boolean = false, mark: String? = ">") {
        Box(Modifier.width(width)) {
            ConsoleMessageBox(
                look = look,
                field = { BasicText(AnnotatedString(text), Modifier.testTag("field"), style = look.body) },
                end = { Box(Modifier.fillMaxSize().testTag("end")) },
                modifier = Modifier.testTag("box"),
                start = if (start) ({ Box(Modifier.fillMaxSize().testTag("start")) }) else null,
                top = if (top) ({ Box(Modifier.size(100.dp, 30.dp).testTag("top")) }) else null,
                mark = mark,
            )
        }
    }

    @Test
    fun messageBoxStartAndEnd() = runComposeUiTest {
        show(392.dp) { messageBox(392.dp, "message this session") }
        val box = onNodeWithTag("box").box()
        val start = onNodeWithTag("start", useUnmergedTree = true).box()
        val end = onNodeWithTag("end", useUnmergedTree = true).box()
        listOf(start, end).forEach { near(48.dp, it.width); near(48.dp, it.height) }
        near(box.left, start.left)
        near(box.right, end.right)
        near(box.width, end.right - start.left, what = "the box's width apart")
        near(48.dp, box.height)
        val field = onNodeWithTag("field", useUnmergedTree = true).box()
        near(box.top + 24.dp, field.top + field.height / 2, what = "one line centred")
        val mark = text(">")
        near(field.top, mark.top, what = "mark level")
        near(start.right + 1.dp + 12.dp, mark.left)
        near(mark.right + 8.dp, field.left)
        near(end.left - 12.dp, field.left + (box.width - 48.dp - 1.dp - 12.dp - mark.width - 8.dp - 12.dp - 48.dp), 1.5.dp)
    }

    @Test
    fun messageBoxGrowsWithButtonsAtBottom() = runComposeUiTest {
        show(392.dp) { messageBox(392.dp, "one\ntwo\nthree\nfour\nfive", top = true) }
        val box = onNodeWithTag("box").box()
        val start = onNodeWithTag("start", useUnmergedTree = true).box()
        val end = onNodeWithTag("end", useUnmergedTree = true).box()
        val top = onNodeWithTag("top", useUnmergedTree = true).box()
        val field = onNodeWithTag("field", useUnmergedTree = true).box()
        assertTrue(box.height > 100.dp)
        near(box.bottom, start.bottom)
        near(box.bottom, end.bottom)
        near(box.top, top.top)
        assertTrue(start.top >= top.bottom)
        assertTrue(field.top >= top.bottom)
        near(field.top, text(">").top, what = "mark level with the first line")
    }

    @Test
    fun messageBoxWithoutStartOrMark() = runComposeUiTest {
        show(392.dp) {
            Column {
                messageBox(392.dp, "no start", start = false)
            }
        }
        onNodeWithTag("start", useUnmergedTree = true).assertDoesNotExist()
        val mark = text(">")
        near(12.dp, mark.left)
        near(392.dp, onNodeWithTag("end", useUnmergedTree = true).box().right)
    }

    @Test
    fun messageBoxWithoutMark() = runComposeUiTest {
        show(392.dp) { messageBox(392.dp, "no mark", start = false, mark = null) }
        onAllNodesWithText(">").assertCountEquals(0)
        near(12.dp, onNodeWithTag("field", useUnmergedTree = true).box().left)
    }

    // ---- Change 2: the message box stays inside the room it's given ----

    private val manyLines = (1..30).joinToString("\n") { "line $it of a long message" }

    @Composable
    private fun tightMessageBox(room: Dp, top: Boolean, scroll: Boolean, onEnd: () -> Unit) {
        Box(Modifier.width(320.dp).height(room).testTag("room")) {
            ConsoleMessageBox(
                look = look,
                field = {
                    val m = if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier
                    Box(m.testTag("fieldArea")) {
                        BasicText(AnnotatedString(manyLines), Modifier.testTag("field"), style = look.body)
                    }
                },
                end = {
                    ConsoleKey("Send", onEnd, look, Modifier.testTag("endKey")) { Box(Modifier.size(13.dp)) }
                },
                modifier = Modifier.testTag("box"),
                start = { Box(Modifier.fillMaxSize().testTag("start")) },
                top = if (top) ({ Box(Modifier.fillMaxWidth().height(30.dp).testTag("top")) }) else null,
            )
        }
    }

    private fun ComposeUiTest.assertInsideRoom(room: Dp, top: Boolean, scroll: Boolean) {
        var sent = 0
        show(320.dp) { tightMessageBox(room, top, scroll) { sent++ } }
        val roomBox = onNodeWithTag("room").box()
        val box = onNodeWithTag("box").box()
        val start = onNodeWithTag("start", useUnmergedTree = true).box()
        val end = onNodeWithTag("endKey").box()
        near(room, roomBox.height)
        assertTrue(box.height <= room + 0.5.dp, "box ${box.height} taller than room $room")
        assertTrue(box.bottom <= roomBox.bottom + 0.5.dp, "box bottom ${box.bottom} below ${roomBox.bottom}")
        listOf(start, end).forEach {
            assertTrue(it.top >= roomBox.top - 0.5.dp && it.bottom <= roomBox.bottom + 0.5.dp, "$it outside $roomBox")
            near(box.bottom, it.bottom, what = "at the box's bottom")
        }
        near(48.dp, end.width)
        near(48.dp, end.height)
        near(box.right, end.right)
        near(box.left, start.left)
        val area = onNodeWithTag("fieldArea", useUnmergedTree = true).box()
        assertTrue(area.height <= box.height - (if (top) 30.dp else 0.dp) - 24.dp + 0.5.dp, "field area ${area.height}")
        if (top) {
            val t = onNodeWithTag("top", useUnmergedTree = true).box()
            near(box.top, t.top)
            near(30.dp, t.height)
            assertTrue(start.top >= t.bottom - 0.5.dp && area.top >= t.bottom - 0.5.dp)
        }
        onNodeWithTag("endKey").assert(hasClickAction()).performClick()
        assertEquals(1, sent)
    }

    @Test
    fun messageBoxStaysInsideAFixedHeight() = runComposeUiTest { assertInsideRoom(120.dp, top = false, scroll = false) }

    @Test
    fun messageBoxWithTopStaysInsideAFixedHeight() = runComposeUiTest { assertInsideRoom(130.dp, top = true, scroll = false) }

    @Test
    fun messageBoxScrollingFieldScrollsInsideAFixedHeight() = runComposeUiTest {
        assertInsideRoom(120.dp, top = true, scroll = true)
        val area = onNodeWithTag("fieldArea", useUnmergedTree = true).box()
        val text = onNodeWithTag("field", useUnmergedTree = true).box()
        assertTrue(text.height > area.height, "the field's words are taller than the room it scrolls in")
        near(120.dp - 30.dp - 24.dp, area.height, what = "field gets the height that's left")
    }

    @Test
    fun messageBoxKeepsARowOf48WhenTopIsTall() = runComposeUiTest {
        show(320.dp) {
            Box(Modifier.width(320.dp).height(100.dp).testTag("room")) {
                ConsoleMessageBox(
                    look = look,
                    field = { BasicText(AnnotatedString("hi"), Modifier.testTag("field"), style = look.body) },
                    end = { Box(Modifier.fillMaxSize().testTag("end")) },
                    modifier = Modifier.testTag("box"),
                    top = { Box(Modifier.fillMaxWidth().height(300.dp).testTag("top")) },
                )
            }
        }
        val box = onNodeWithTag("box").box()
        val end = onNodeWithTag("end", useUnmergedTree = true).box()
        near(100.dp, box.height)
        near(48.dp, end.height)
        near(box.bottom, end.bottom)
    }

    @Test
    fun messageBoxGrowsUpToTheRoomGiven() = runComposeUiTest {
        show(320.dp) {
            Box(Modifier.width(320.dp).height(400.dp)) { messageBox(320.dp, "one\ntwo\nthree") }
        }
        val box = onNodeWithTag("box").box()
        val field = onNodeWithTag("field", useUnmergedTree = true).box()
        near(field.height + 24.dp, box.height, what = "grows with its field")
        assertTrue(box.height < 400.dp)
    }

    // ---- Change 4: the button's long press ----

    @Test
    fun buttonLongPressAndItsLabel() = runComposeUiTest {
        var taps = 0
        var longs = 0
        show(392.dp) {
            Column {
                ConsoleButton("rename", { taps++ }, look.live, look, Modifier.testTag("b"), onLongClick = { longs++ }, longClickLabel = "more actions")
                ConsoleButton("plain", { taps++ }, look.live, look, Modifier.testTag("plain"))
                ConsoleButton("off", { taps++ }, look.live, look, Modifier.testTag("off"), enabled = false, onLongClick = { longs++ }, longClickLabel = "more")
            }
        }
        val b = onNodeWithTag("b")
        val config = b.fetchSemanticsNode().config
        assertEquals(Role.Button, config[SemanticsProperties.Role])
        assertEquals("more actions", config[SemanticsActions.OnLongClick].label)
        near(48.dp, b.box().height)
        b.performClick()
        assertEquals(1, taps)
        assertEquals(0, longs)
        b.performTouchInput { longClick() }
        assertEquals(1, longs)
        assertEquals(1, taps)
        assertNull(onNodeWithTag("plain").fetchSemanticsNode().config.getOrNull(SemanticsActions.OnLongClick))
        val off = onNodeWithTag("off")
        off.assertIsNotEnabled()
        off.performClick()
        off.performTouchInput { longClick() }
        assertEquals(1, taps)
        assertEquals(1, longs)
    }

    // ---- Change 4: rows ----

    @Composable
    private fun fullRow(chosen: Boolean?, tag: String, onClick: (() -> Unit)? = {}, enabled: Boolean = true, tints: MutableMap<String, Color>? = null) {
        ConsoleRow(
            "Title $tag", look, Modifier.testTag(tag),
            detail = "detail $tag",
            lead = { t -> tints?.set("lead$tag", t); Box(Modifier.size(16.dp).testTag("lead$tag")) },
            end = "end $tag",
            trail = { t -> tints?.set("trail$tag", t); Box(Modifier.size(24.dp, 12.dp).testTag("trail$tag")) },
            chosen = chosen,
            enabled = enabled,
            onClick = onClick, onClickLabel = "pick $tag",
        )
    }

    @Test
    fun rowHeightPaddingAndPartsInOrder() = runComposeUiTest {
        show(392.dp) {
            Column {
                ConsoleRow("Only a title", look, Modifier.testTag("short"), onClick = {})
                fullRow(null, "a")
            }
        }
        val short = onNodeWithTag("short").box()
        near(392.dp, short.width)
        near(48.dp, short.height, what = "at least 48 tall")
        val row = onNodeWithTag("a").box()
        val lead = onNodeWithTag("leada", useUnmergedTree = true).box()
        val title = text("Title a")
        val detail = text("detail a")
        val end = text("end a")
        val trail = onNodeWithTag("traila", useUnmergedTree = true).box()
        near(row.left + 12.dp + 2.dp, lead.left, what = "lead centred in its 20 dp slot")
        near(title.top + 17.dp / 2, lead.top + lead.height / 2, what = "lead level with the title's first line")
        near(row.left + 12.dp + 20.dp + 10.dp, title.left, what = "title after lead")
        near(row.top + 8.dp, title.top, what = "8 above")
        near(row.bottom - 8.dp, detail.bottom, what = "8 below")
        near(title.bottom + 2.dp, detail.top, what = "2 between title and detail")
        near(title.left, detail.left)
        near(title.top, end.top, what = "end level with the title")
        assertTrue(end.left >= title.right + 10.dp - 0.5.dp)
        near(end.right + 10.dp, trail.left, what = "10 before trail")
        near(row.right - 12.dp, trail.right, what = "trail at the end without chosen")
        near(row.top + row.height / 2, trail.top + trail.height / 2, what = "trail centred")
        val node = onNodeWithTag("a").fetchSemanticsNode().config
        assertEquals(Role.Button, node[SemanticsProperties.Role])
        assertNull(node.getOrNull(SemanticsProperties.Selected))
        assertEquals(listOf("Title a", "detail a", "end a"), node[SemanticsProperties.Text].map { it.text }, "read as one, in order")
        val img = onNodeWithTag("a").captureToImage().toPixelMap()
        assertColour(look.line, img[0, img.height / 2], "outline")
        assertColour(look.panel, img[px(4.dp), img.height / 2], "panel fill")
    }

    @Test
    fun rowChosenAndNotLineUp() = runComposeUiTest {
        var picked = ""
        val tints = mutableMapOf<String, Color>()
        show(392.dp) {
            Column {
                fullRow(true, "on", onClick = { picked = "on" }, tints = tints)
                Spacer(Modifier.height(8.dp))
                fullRow(false, "off", onClick = { picked = "off" }, tints = tints)
            }
        }
        val on = onNodeWithTag("on")
        val off = onNodeWithTag("off")
        listOf(on, off).forEach { assertEquals(Role.RadioButton, it.fetchSemanticsNode().config[SemanticsProperties.Role]) }
        on.assertIsSelected()
        off.assertIsNotSelected()
        assertEquals(look.live, tints["leadon"])
        assertEquals(look.ink, tints["leadoff"])
        assertEquals(look.dim, tints["trailon"])
        // The words of both rows line up, and the trail leaves 10 + 14 for the tick.
        near(text("Title on").left, text("Title off").left)
        near(text("end on").right, text("end off").right)
        val trailOn = onNodeWithTag("trailon", useUnmergedTree = true).box()
        near(trailOn.left, onNodeWithTag("trailoff", useUnmergedTree = true).box().left)
        near(on.box().right - 12.dp - 14.dp - 10.dp, trailOn.right, what = "room for the tick")
        val onImg = on.captureToImage().toPixelMap()
        val fill = look.live.copy(alpha = 0.1f).compositeOver(look.panel)
        assertColour(fill, onImg[px(4.dp), onImg.height - px(3.dp)], "chosen fill")
        assertColour(look.live.copy(alpha = 0.6f).compositeOver(fill), onImg[0, onImg.height / 2], "chosen outline")
        var tick = false
        val tx = px(on.box().width - 12.dp - 14.dp)
        for (x in tx until tx + px(14.dp)) for (y in 0 until onImg.height) if (sameColour(look.live, onImg[x, y], 0.05f)) tick = true
        assertTrue(tick, "a tick in live")
        val offImg = off.captureToImage().toPixelMap()
        assertColour(look.panel, offImg[px(4.dp), offImg.height - px(3.dp)], "unchosen fill")
        assertColour(look.line, offImg[0, offImg.height / 2], "unchosen outline")
        for (x in tx until tx + px(14.dp)) for (y in 1 until offImg.height - 1) assertColour(look.panel, offImg[x, y], "no tick when unchosen")
        off.performClick()
        assertEquals("off", picked)
        on.performClick()
        assertEquals("on", picked)
    }

    @Test
    fun rowLabelsLongPressAndDisabled() = runComposeUiTest {
        var taps = 0
        var longs = 0
        show(392.dp) {
            Column {
                ConsoleRow("Session", look, Modifier.testTag("r"), onClick = { taps++ }, onClickLabel = "open",
                    onLongClick = { longs++ }, onLongClickLabel = "session menu")
                ConsoleRow("Long only", look, Modifier.testTag("lo"), onLongClick = { longs++ }, onLongClickLabel = "menu")
                ConsoleRow("Off", look, Modifier.testTag("off"), detail = "not now", enabled = false, onClick = { taps++ })
                ConsoleRow("Just words", look, Modifier.testTag("words"), detail = "read")
            }
        }
        val r = onNodeWithTag("r").fetchSemanticsNode().config
        assertEquals("open", r[SemanticsActions.OnClick].label)
        assertEquals("session menu", r[SemanticsActions.OnLongClick].label)
        onNodeWithTag("r").performClick()
        assertEquals(1, taps)
        onNodeWithTag("r").performTouchInput { longClick() }
        assertEquals(1, longs)
        assertEquals("menu", onNodeWithTag("lo").fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)
        onNodeWithTag("lo").performTouchInput { longClick() }
        assertEquals(2, longs)
        val off = onNodeWithTag("off")
        off.assertIsNotEnabled()
        off.performClick()
        assertEquals(1, taps)
        assertEquals(listOf("Off", "not now"), off.fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }, "still read")
        val offImg = off.captureToImage().toPixelMap()
        assertColour(look.panel.copy(alpha = 0.4f).compositeOver(back), offImg[px(4.dp), offImg.height - px(3.dp)], "40%")
        val words = onNodeWithTag("words").fetchSemanticsNode().config
        assertNull(words.getOrNull(SemanticsActions.OnClick), "no target without a tap")
        assertNull(words.getOrNull(SemanticsProperties.Role), "no role without a tap")
        assertEquals(listOf("Just words", "read"), words[SemanticsProperties.Text].map { it.text })
    }

    @Test
    fun rowLongWordsWrapAt320() = runComposeUiTest {
        val big = look.copy(textScale = 1.3f)
        val long = "an-extraordinarily-long-unbroken-identifier-that-goes-on"
        show(320.dp) {
            ConsoleRow(long, big, Modifier.testTag("r"), detail = "$long $long", end = long,
                lead = { Box(Modifier.size(16.dp)) }, trail = { Box(Modifier.size(20.dp)) }, chosen = true, onClick = {})
        }
        val row = onNodeWithTag("r").box()
        assertTrue(row.height > 100.dp, "grows: ${row.height}")
        near(320.dp, row.width)
        val endBox = onAllNodesWithText(long, useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.whole(density.density) }.maxBy { it.left }
        assertTrue(endBox.width <= (320.dp - 24.dp) / 2 + 0.5.dp, "end in at most half: ${endBox.width}")
        assertTrue(endBox.right <= row.right - 12.dp - 20.dp - 10.dp - 14.dp - 10.dp + 0.5.dp)
        assertNoTextOverflow()
    }

    // ---- Change 4: choices ----

    @Test
    fun choicesOneLineStretchesToFullWidth() = runComposeUiTest {
        val picked = mutableListOf<Int>()
        show(392.dp) { ConsoleChoices(listOf("day", "week", "month"), 1, { picked += it }, look, Modifier.testTag("c")) }
        val boxes = listOf("day", "week", "month").map { onNodeWithText(it).box() }
        near(0.dp, boxes.first().left)
        near(392.dp, boxes.last().right)
        boxes.zipWithNext().forEach { (a, b) -> near(8.dp, b.left - a.right); near(a.top, b.top) }
        boxes.forEach { near(48.dp, it.height) }
        // Leftover shared equally: each box is its word + 24 dp + the same share.
        val words = listOf("day", "week", "month").map { text(it).width }
        val shares = boxes.zip(words).map { (b, w) -> b.width - w - 24.dp }
        shares.forEach { near(shares[0], it, 1.5.dp, "equal share") }
        onNodeWithText("week").assertIsSelected()
        onNodeWithText("day").assertIsNotSelected()
        listOf("day", "week", "month").forEach {
            val c = onNodeWithText(it).fetchSemanticsNode().config
            assertEquals(Role.RadioButton, c[SemanticsProperties.Role])
            assertEquals(it, c[SemanticsActions.OnClick].label)
        }
        onNodeWithText("week").performClick()
        onNodeWithText("month").performClick()
        assertEquals(listOf(1, 2), picked)
        val sel = onNodeWithText("week").captureToImage().toPixelMap()
        assertColour(look.ink, sel[px(2.dp), px(2.dp)], "selected filled ink")
        val other = onNodeWithText("day").captureToImage().toPixelMap()
        assertColour(look.line, other[0, other.height / 2], "outline")
        assertColour(look.panel, other[px(3.dp), px(3.dp)], "panel")
        assertTrue(onNodeWithTag("c").fetchSemanticsNode().config.contains(SemanticsProperties.SelectableGroup))
    }

    @Test
    fun choicesWrapOntoFullLinesAt320() = runComposeUiTest {
        val labels = (1..5).map { "option-$it" }
        show(320.dp) { ConsoleChoices(labels, 0, {}, look, tabs = true) }
        val boxes = labels.map { onNodeWithText(it).box() }
        val lines = boxes.groupBy { it.top.value.toInt() }.values.toList()
        assertEquals(2, lines.size, "two lines")
        lines.forEach { line ->
            near(0.dp, line.first().left)
            near(320.dp, line.last().right, what = "line runs the full width")
            line.zipWithNext().forEach { (a, b) -> near(8.dp, b.left - a.right) }
            // Change 15: with `tabs` each target is 48 dp around a 40 dp drawn box, and the
            // targets of neighbouring lines meet (the drawn boxes stay 8 dp apart).
            line.forEach { near(48.dp, it.height) }
        }
        near(lines[0].first().bottom, lines[1].first().top, what = "targets meet between lines")
        assertTrue(lines[0].size >= lines[1].size)
        labels.forEach { assertEquals(Role.Tab, onNodeWithText(it).fetchSemanticsNode().config[SemanticsProperties.Role]) }
        assertNoTextOverflow()
    }

    // ---- Change 15: shorter drawn boxes for tabs inside a box ----

    /** The drawn box's top and bottom (in dp, from the node's top) found by its edge column. */
    private fun ComposeUiTest.drawnSpan(node: SemanticsNodeInteraction): Pair<Dp, Dp> {
        val img = node.captureToImage().toPixelMap()
        val rows = (0 until img.height).filter { !sameColour(back, img[1, it]) }
        val d = density.density
        return (rows.first() / d).dp to ((rows.last() + 1) / d).dp
    }

    @Test
    fun tabsDrawShorterBoxesInFullTargets() = runComposeUiTest {
        val labels = listOf("chat", "files", "git")
        show(392.dp) { ConsoleChoices(labels, 1, {}, look, Modifier.testTag("c"), tabs = true) }
        labels.forEach {
            val target = onNodeWithText(it).box()
            near(48.dp, target.height, what = "target")
            val (top, bottom) = drawnSpan(onNodeWithText(it))
            near(4.dp, top, what = "reach above")
            near(40.dp, bottom - top, what = "drawn box")
            near(4.dp, target.height - bottom, what = "reach below")
        }
        near(48.dp, onNodeWithTag("c").box().height, what = "one line: 4 + 40 + 4")
        val boxes = labels.map { onNodeWithText(it).box() }
        near(0.dp, boxes.first().left)
        near(392.dp, boxes.last().right)
        boxes.zipWithNext().forEach { (a, b) -> near(8.dp, b.left - a.right) }
        // The word is centred in the drawn box.
        labels.forEach { val b = onNodeWithText(it).box(); val t = text(it); near((b.top + b.bottom) / 2, (t.top + t.bottom) / 2, what = "centred") }
        val sel = onNodeWithText("files").captureToImage().toPixelMap()
        assertColour(look.ink, sel[px(2.dp), px(6.dp)], "selected filled ink")
        assertColour(back, sel[px(2.dp), px(2.dp)], "reach not drawn")
        val other = onNodeWithText("chat").captureToImage().toPixelMap()
        assertColour(look.line, other[0, other.height / 2], "outline")
        assertColour(look.panel, other[px(3.dp), px(8.dp)], "panel")
    }

    @Test
    fun tabsOnTwoLinesKeepDrawnGapsAndTargetsApart() = runComposeUiTest {
        val labels = listOf("chat", "files", "git", "terminal", "notes", "usage", "settings")
        show(320.dp) { ConsoleChoices(labels, 0, {}, look, Modifier.testTag("c"), tabs = true) }
        val targets = labels.map { onNodeWithText(it).box() }
        val lines = targets.withIndex().groupBy { it.value.top.value.toInt() }.values.toList()
        assertEquals(2, lines.size, "two lines")
        near(96.dp, onNodeWithTag("c").box().height, what = "two lines: 4 + 40 + 8 + 40 + 4")
        val first = lines[0].first()
        val second = lines[1].first()
        val (t0, b0) = drawnSpan(onNodeWithText(labels[first.index]))
        val (t1, _) = drawnSpan(onNodeWithText(labels[second.index]))
        near(8.dp, (second.value.top + t1) - (first.value.top + b0), what = "8 between drawn boxes")
        near(40.dp, b0 - t0)
        near(0.dp, first.value.top - onNodeWithTag("c").box().top + t0 - 4.dp, what = "4 above the first line")
        for (i in targets.indices) for (j in i + 1 until targets.size) {
            assertFalse(overlaps(targets[i], targets[j]), "targets overlap: ${targets[i]} ${targets[j]}")
        }
        targets.forEach { near(48.dp, it.height) }
        near(first.value.bottom, second.value.top, what = "targets meet")
    }

    @Test
    fun tabsTapInTheReachSelectsThatBox() = runComposeUiTest {
        val picked = mutableListOf<Int>()
        val labels = listOf("chat", "files", "git", "terminal", "notes", "usage", "settings")
        show(320.dp) { ConsoleChoices(labels, 0, { picked += it }, look, tabs = true) }
        val target = onNodeWithText("usage").box()
        val lineOne = labels.map { onNodeWithText(it).box() }.minOf { it.top }
        assertTrue(target.top > lineOne, "usage is on the second line")
        val (top, _) = drawnSpan(onNodeWithText("usage"))
        // 3 dp above the drawn top, inside the reach (and inside the 8 dp gap between drawn boxes).
        val y = top - 3.dp
        onNodeWithText("usage").performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, y.toPx())) }
        assertEquals(listOf(labels.indexOf("usage")), picked)
    }

    @Test
    fun tabsLongLabelStillWrapsAndGrowsItsLine() = runComposeUiTest {
        val long = "an-extraordinarily-long-unbroken-tab-label"
        show(200.dp) { ConsoleChoices(listOf("a", long, "b"), 1, {}, look.copy(textScale = 1.3f), tabs = true) }
        val box = onNodeWithText(long).box()
        near(200.dp, box.width)
        val (top, bottom) = drawnSpan(onNodeWithText(long))
        assertTrue(bottom - top > 40.dp, "grows: ${bottom - top}")
        near(4.dp, top, what = "reach above")
        near(4.dp, box.height - bottom, what = "reach below")
        assertTrue(text(long).height > 30.dp, "wraps")
        val a = onNodeWithText("a").box()
        val b = onNodeWithText("b").box()
        near(a.bottom, box.top, what = "targets meet")
        near(box.bottom, b.top, what = "targets meet")
        assertNoTextOverflow()
    }

    // ---- Change 16: a tab's drawn box fills its share again ----

    /** The runs of drawn (not background) pixels across [img]'s row [y], as start and end in px. */
    private fun drawnRuns(img: androidx.compose.ui.graphics.PixelMap, y: Int): List<Pair<Int, Int>> {
        val runs = mutableListOf<Pair<Int, Int>>()
        var start = -1
        for (x in 0 until img.width) {
            val drawn = !sameColour(back, img[x, y])
            if (drawn && start < 0) start = x
            if (!drawn && start >= 0) { runs += start to x; start = -1 }
        }
        if (start >= 0) runs += start to img.width
        return runs
    }

    @Test
    fun tabsDrawnBoxesFillTheirSharesOnEveryLine() = runComposeUiTest {
        val labels = listOf("Overview", "BTW", "Permissions", "Agents", "MCP", "Commands", "Session")
        show(322.dp) { ConsoleChoices(labels, 0, {}, look, Modifier.testTag("c"), tabs = true) }
        val row = onNodeWithTag("c").box()
        val targets = labels.map { onNodeWithText(it).box() }
        val lines = targets.withIndex().groupBy { it.value.top.value.toInt() }.values.toList()
        assertEquals(2, lines.size, "two lines")
        // Where the lines split depends on the font; what matters is that every line has room left
        // over, so each target is wider than its word plus 12 dp at each side.
        lines.forEach { line ->
            assertTrue(line.any { it.value.width > text(labels[it.index]).width + 24.dp + 2.dp }, "room left over on the line")
        }
        val img = onNodeWithTag("c").captureToImage().toPixelMap()
        val d = density.density
        lines.forEach { line ->
            // Two rows of pixels inside the drawn boxes, clear of the words: 1 dp under the drawn
            // top (the outline) and 2.5 dp under it (the fill).
            val (top, _) = drawnSpan(onNodeWithText(labels[line.first().index]))
            val lineTop = line.first().value.top - row.top
            listOf(1.5.dp, 3.dp).forEach { under ->
                val y = ((lineTop + top + under).value * d).toInt()
                val runs = drawnRuns(img, y).map { (a, b) -> (a / d).dp to (b / d).dp }
                assertEquals(line.size, runs.size, "one drawn box per tab at $under: $runs")
                near(0.dp, runs.first().first, what = "drawn line starts at the row's start")
                near(row.width, runs.last().second, what = "drawn line ends at the row's end")
                runs.zipWithNext().forEach { (a, b) -> near(8.dp, b.first - a.second, what = "8 between drawn boxes") }
                runs.zip(line).forEach { (run, t) ->
                    val target = t.value
                    near(target.width, run.second - run.first, what = "drawn width = target width (${labels[t.index]})")
                    near(target.left - row.left, run.first, what = "drawn left = target left")
                }
            }
            // The fill of an unselected box spans its whole drawn width (outline at its edges).
            line.filter { it.index != 0 }.forEach { t ->
                val y = ((lineTop + top + 3.dp).value * d).toInt()
                val left = ((t.value.left - row.left).value * d).toInt()
                val right = ((t.value.right - row.left).value * d).toInt() - 1
                assertColour(look.line, img[left, y], "outline at the target's left (${labels[t.index]})")
                assertColour(look.line, img[right, y], "outline at the target's right (${labels[t.index]})")
                assertColour(look.panel, img[left + px(3.dp), y], "fill inside the left edge")
                assertColour(look.panel, img[right - px(3.dp), y], "fill inside the right edge")
            }
        }
        // The selected box is filled with ink across its whole target width.
        val sel = onNodeWithText("Overview").captureToImage().toPixelMap()
        assertColour(look.ink, sel[0, px(6.dp)], "selected fill at its left")
        assertColour(look.ink, sel[sel.width - 1, px(6.dp)], "selected fill at its right")
        // Heights stay as Change 15 made them.
        targets.forEach { near(48.dp, it.height) }
        labels.forEach { val (t, b) = drawnSpan(onNodeWithText(it)); near(4.dp, t); near(40.dp, b - t) }
        near(96.dp, row.height)
    }

    @Test
    fun choicesWithoutTabsKeep48dpBoxes() = runComposeUiTest {
        val labels = (1..5).map { "option-$it" }
        show(320.dp) { ConsoleChoices(labels, 0, {}, look, Modifier.testTag("c")) }
        val boxes = labels.map { onNodeWithText(it).box() }
        val lines = boxes.groupBy { it.top.value.toInt() }.values.toList()
        assertEquals(2, lines.size)
        lines.forEach { line -> line.forEach { near(48.dp, it.height) } }
        near(0.dp, lines[0].first().top - onNodeWithTag("c").box().top)
        near(lines[0].first().bottom + 8.dp, lines[1].first().top, what = "8 between lines")
        near(104.dp, onNodeWithTag("c").box().height)
        labels.forEach {
            val (top, bottom) = drawnSpan(onNodeWithText(it))
            near(0.dp, top); near(48.dp, bottom, what = "drawn the full 48 dp")
            assertEquals(Role.RadioButton, onNodeWithText(it).fetchSemanticsNode().config[SemanticsProperties.Role])
        }
    }

    @Test
    fun choicesOverlongLabelWrapsItsWords() = runComposeUiTest {
        val long = "an-extraordinarily-long-unbroken-choice-label"
        show(200.dp) { ConsoleChoices(listOf("a", long, "b"), 1, {}, look.copy(textScale = 1.3f)) }
        val box = onNodeWithText(long).box()
        near(0.dp, box.left)
        near(200.dp, box.width)
        assertTrue(box.height > 48.dp)
        val a = onNodeWithText("a").box()
        val b = onNodeWithText("b").box()
        near(200.dp, a.width, what = "alone on its line")
        assertTrue(box.top >= a.bottom + 8.dp - 0.5.dp && b.top >= box.bottom + 8.dp - 0.5.dp, "in order on their own lines")
        assertNoTextOverflow()
    }

    @Test
    fun choicesDisabledOutOfRangeAndEmpty() = runComposeUiTest {
        val picked = mutableListOf<Int>()
        var selected by mutableStateOf(0)
        show(392.dp) {
            Column(Modifier.testTag("col")) {
                ConsoleChoices(listOf("one", "two", "three"), selected, { picked += it }, look, enabled = { it != 1 })
                ConsoleChoices(emptyList(), 0, {}, look, Modifier.testTag("empty"))
            }
        }
        val two = onNodeWithText("two")
        two.assertIsNotEnabled()
        two.performClick()
        assertTrue(picked.isEmpty())
        val img = two.captureToImage().toPixelMap()
        assertColour(look.panel.copy(alpha = 0.4f).compositeOver(back), img[px(3.dp), px(3.dp)], "40%")
        onNodeWithText("one").performClick()
        assertEquals(listOf(0), picked)
        selected = 9
        waitForIdle()
        listOf("one", "two", "three").forEach { onNodeWithText(it).assertIsNotSelected() }
        onNodeWithTag("empty").assertDoesNotExist()
        near(48.dp, onNodeWithTag("col").box().height, what = "empty draws nothing")
    }

    // ---- Change 4: switch and check ----

    private fun ComposeUiTest.assertNoSemanticsOfItsOwn(tag: String) {
        // Only the test's tag, and the drawing `Shape` that `background` publishes: nothing a screen
        // reader says or acts on (no text, description, role, state or action).
        val allowed = setOf(SemanticsProperties.TestTag, SemanticsProperties.Shape)
        fun walk(n: SemanticsNode) {
            val keys = n.config.map { it.key }.filterNot { it in allowed }
            assertTrue(keys.isEmpty(), "semantics of its own: $keys")
            n.children.forEach(::walk)
        }
        walk(onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
        onNodeWithTag(tag).assert(SemanticsMatcher("no action") { SemanticsActions.OnClick !in it.config })
    }

    @Test
    fun switchSizeKnobAndColours() = runComposeUiTest {
        show(200.dp) {
            Column {
                Box(Modifier.testTag("off")) { ConsoleSwitch(false, look) }
                Box(Modifier.testTag("on")) { ConsoleSwitch(true, look) }
                Box(Modifier.testTag("dis")) { ConsoleSwitch(true, look, enabled = false) }
            }
        }
        listOf("off", "on").forEach {
            near(40.dp, onNodeWithTag(it).box().width)
            near(22.dp, onNodeWithTag(it).box().height)
            assertNoSemanticsOfItsOwn(it)
        }
        val off = onNodeWithTag("off").captureToImage().toPixelMap()
        val mid = px(11.dp)
        assertColour(look.line, off[0, mid], "off outline")
        assertColour(look.dim, off[px(11.dp), mid], "knob at the start")
        assertColour(back, off[px(29.dp), mid], "no fill at the end")
        assertColour(back, off[px(2.dp), mid], "3 dp clear")
        assertColour(look.dim, off[px(4.dp), mid], "knob 3 dp inside the outline")
        val on = onNodeWithTag("on").captureToImage().toPixelMap()
        val tinted = look.live.copy(alpha = 0.15f).compositeOver(back)
        assertColour(look.live, on[0, mid], "on outline")
        assertColour(look.live, on[px(29.dp), mid], "knob at the end")
        assertColour(look.live, on[px(35.dp), mid], "knob 3 dp inside the outline")
        assertColour(tinted, on[px(37.dp), mid], "3 dp clear")
        assertColour(tinted, on[px(11.dp), mid], "box filled live at 15%")
        val dis = onNodeWithTag("dis").captureToImage().toPixelMap()
        assertColour(look.live.copy(alpha = 0.4f).compositeOver(back), dis[px(29.dp), mid], "40%")
    }

    @Test
    fun checkBothKinds() = runComposeUiTest {
        show(200.dp) {
            Column {
                Box(Modifier.testTag("box0")) { ConsoleCheck(false, look) }
                Box(Modifier.testTag("box1")) { ConsoleCheck(true, look) }
                Box(Modifier.testTag("one0")) { ConsoleCheck(false, look, one = true) }
                Box(Modifier.testTag("one1")) { ConsoleCheck(true, look, one = true) }
                Box(Modifier.testTag("dis")) { ConsoleCheck(false, look, enabled = false) }
            }
        }
        listOf("box0", "box1", "one0", "one1").forEach {
            near(18.dp, onNodeWithTag(it).box().width)
            near(18.dp, onNodeWithTag(it).box().height)
            assertNoSemanticsOfItsOwn(it)
        }
        val m = px(9.dp)
        val b0 = onNodeWithTag("box0").captureToImage().toPixelMap()
        assertColour(look.muted, b0[0, m], "unticked outline")
        assertColour(back, b0[m, m], "unticked no fill")
        val b1 = onNodeWithTag("box1").captureToImage().toPixelMap()
        assertColour(look.live, b1[px(2.dp), px(2.dp)], "ticked fill")
        var ground = false
        for (x in 0 until b1.width) for (y in 0 until b1.height) if (sameColour(look.ground, b1[x, y], 0.05f)) ground = true
        assertTrue(ground, "a tick in ground")
        val o0 = onNodeWithTag("one0").captureToImage().toPixelMap()
        assertColour(look.muted, o0[0, m], "unpicked outline")
        assertColour(back, o0[m, m], "unpicked empty")
        val o1 = onNodeWithTag("one1").captureToImage().toPixelMap()
        assertColour(look.live, o1[0, m], "picked outline")
        assertColour(look.live, o1[m, m], "8 dp square in the middle")
        assertColour(look.live, o1[px(5.dp), m], "square from 5 dp")
        assertColour(back, o1[px(3.dp), m], "clear around the square")
        assertColour(back, o1[px(14.dp), m], "square ends at 13 dp")
        val dis = onNodeWithTag("dis").captureToImage().toPixelMap()
        assertColour(look.muted.copy(alpha = 0.4f).compositeOver(back), dis[0, m], "40%")
    }

    // ---- title line (Change 5) ----

    private fun ComposeUiTest.layoutOf(t: String): TextLayoutResult {
        val node = onNodeWithText(t, useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    /** The first baseline of a text node, in dp from the root's top. */
    private fun ComposeUiTest.baseline(t: String): Dp = text(t).top + (layoutOf(t).firstBaseline / density.density).dp

    /** The bounds of every pixel of [colour] in [tag]'s picture, in dp relative to that node. */
    private fun ComposeUiTest.pixelsOf(tag: String, colour: Color): DpRect? {
        val img = onNodeWithTag(tag).captureToImage().toPixelMap()
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var b = -1
        for (y in 0 until img.height) for (x in 0 until img.width) {
            if (sameColour(colour, img[x, y], 0.02f)) { l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x); b = maxOf(b, y) }
        }
        if (r < 0) return null
        val d = density.density
        return DpRect((l / d).dp, (t / d).dp, ((r + 1) / d).dp, ((b + 1) / d).dp)
    }

    @Test
    fun titleLinePartsInOrderAndReading() = runComposeUiTest {
        show(392.dp) {
            ConsoleTitleLine("ASK", look.ask, "Deploy check", look, Modifier.testTag("line"), place = "vega", end = "3m")
        }
        val line = onNodeWithTag("line")
        val node = line.fetchSemanticsNode()
        assertEquals(listOf("ASK", "Deploy check@vega", "3m"), node.config[SemanticsProperties.Text].map { it.text })
        assertFalse(SemanticsActions.OnClick in node.config, "not a touch target")
        assertFalse(SemanticsActions.OnLongClick in node.config, "not a touch target")
        val row = line.box()
        near(392.dp, row.width, what = "as wide as it's given")
        val tagWord = text("ASK")
        near(row.left + 20.dp, tagWord.left + tagWord.width / 2, what = "the 40 dp tag at the start")
        val name = text("Deploy check@vega")
        near(row.left + 40.dp + 8.dp, name.left, what = "the name 8 dp after the tag")
        val end = text("3m")
        near(row.right, end.right, what = "end at the end edge")
        assertTrue(end.left >= name.right + 8.dp - 0.5.dp)
        assertNoTextOverflow()
    }

    @Test
    fun titleLineSharesOneBaseline() = runComposeUiTest {
        show(392.dp) {
            ConsoleTitleLine("RUN", look.live, "Deploy check", look, place = "vega", end = "3m", point = look.stop)
        }
        val b = baseline("Deploy check@vega")
        near(b, baseline("RUN"), 1.dp, "tag's word on the name's baseline")
        near(b, baseline("3m"), 1.dp, "end on the name's baseline")
    }

    @Test
    fun titleLineBaselineWithWrappingNameAndLargeText() = runComposeUiTest {
        val big = look.copy(textScale = 1.3f)
        show(320.dp) {
            ConsoleTitleLine("ASK", big.ask, "a long session name that wraps onto lines", big, place = "hypernova", end = "3 days")
        }
        assertTrue(layoutOf("a long session name that wraps onto lines@hypernova").lineCount >= 2)
        val b = baseline("a long session name that wraps onto lines@hypernova")
        near(b, baseline("ASK"), 1.dp, "tag on the first line's baseline")
        near(b, baseline("3 days"), 1.dp, "end on the first line's baseline")
    }

    @Test
    fun titleLinePlaceIsDimAndRegularWeight() = runComposeUiTest {
        show(392.dp) { ConsoleTitleLine("IDLE", look.idle, "Deploy check", look, place = "vega") }
        val r = layoutOf("Deploy check@vega")
        val input = r.layoutInput
        assertEquals(look.ink, input.style.color, "the name in ink")
        assertEquals(FontWeight.W700, input.style.fontWeight, "the name in title weight")
        assertEquals(look.title.fontSize, input.style.fontSize)
        assertEquals(look.title.lineHeight, input.style.lineHeight)
        val span = input.text.spanStyles.single()
        assertEquals("@vega", input.text.text.substring(span.start, span.end))
        assertEquals(look.dim, span.item.color)
        assertEquals(FontWeight.W400, span.item.fontWeight)
        assertTrue(span.item.fontSize == androidx.compose.ui.unit.TextUnit.Unspecified, "title's size")
        // without place, just the name
        assertTrue(input.text.text.startsWith("Deploy check"))
    }

    @Test
    fun titleLineWithoutPlaceIsJustTheName() = runComposeUiTest {
        show(392.dp) { ConsoleTitleLine("IDLE", look.idle, "Deploy check", look, Modifier.testTag("line")) }
        assertEquals(listOf("IDLE", "Deploy check"), onNodeWithTag("line").fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text })
        assertTrue(layoutOf("Deploy check").layoutInput.text.spanStyles.isEmpty())
    }

    @Test
    fun titleLinePointBeforeTheName() = runComposeUiTest {
        val dot = Color(0xFF3060FF)
        show(392.dp) {
            Column {
                ConsoleTitleLine("RUN", look.live, "Deploy check", look, Modifier.testTag("with"), point = dot)
                ConsoleTitleLine("RUN", look.live, "Deploy check", look, Modifier.testTag("without"))
            }
        }
        val with = onNodeWithTag("with").box()
        val sq = assertNotNull(pixelsOf("with", dot), "the point is drawn")
        near(6.dp, sq.width, 0.01.dp, "6 dp wide")
        near(6.dp, sq.height, 0.01.dp, "6 dp tall")
        near(48.dp, sq.left, 0.01.dp, "8 dp after the 40 dp tag")
        // square: every pixel of its box is the point's colour (no rounding)
        val img = onNodeWithTag("with").captureToImage().toPixelMap()
        assertColour(dot, img[px(sq.left), px(sq.top)], "corner filled")
        assertColour(dot, img[px(sq.right) - 1, px(sq.bottom) - 1], "corner filled")
        val names = onAllNodesWithText("Deploy check", useUnmergedTree = true)
        val named = names.fetchSemanticsNodes().map { it.whole(density.density) }.sortedBy { it.top }
        val nameWith = named[0]
        val nameWithout = named[1]
        near(sq.right + 6.dp, nameWith.left - with.left, what = "6 dp after the point")
        // level with the middle of the name's first line (19 dp line)
        near(nameWith.top - with.top + 9.5.dp, sq.top + 3.dp, what = "point level with the first line's middle")
        val without = onNodeWithTag("without").box()
        near(48.dp, nameWithout.left - without.left, what = "without a point, the name 8 dp after the tag")
        assertNull(pixelsOf("without", dot))
    }

    @Test
    fun titleLineLongNameWrapsBesideTheTagAt320() = runComposeUiTest {
        val big = look.copy(textScale = 1.3f)
        val long = "an-extraordinarily-long-unbroken-session-name that goes on and on past the edge"
        val full = "$long@a-rather-long-computer-name"
        show(320.dp) {
            ConsoleTitleLine("WAITING", big.ask, long, big, Modifier.testTag("line"), place = "a-rather-long-computer-name",
                end = "3 days ago", point = big.live)
        }
        val line = onNodeWithTag("line").box()
        val name = text(full)
        val r = layoutOf(full)
        assertTrue(r.lineCount >= 3, "wraps onto several lines: ${r.lineCount}")
        assertNoTextOverflow()
        // the name starts after the tag, the point and its gaps, and all its lines start there
        val tagWord = text("WAITING")
        assertTrue(name.left > tagWord.right + 8.dp + 6.dp + 6.dp - 1.dp)
        for (i in 0 until r.lineCount) near(0.dp, (r.getLineLeft(i) / density.density).dp, 0.5.dp, "line $i starts under the first letter")
        assertTrue(name.right <= text("3 days ago").left - 8.dp + 0.5.dp, "the name keeps clear of end")
        near(320.dp, text("3 days ago").right)
        assertTrue(name.bottom <= line.bottom + 0.5.dp, "the line grows to hold the name")
        assertTrue(line.right <= 320.dp + 0.5.dp)
    }

    // ---- pairs without a key, and an end (Change 5) ----

    @Test
    fun pairWithEmptyKeyDrawsOnlyItsValue() = runComposeUiTest {
        show(392.dp) {
            Column {
                ConsoleValue(ConsolePair("", "Opus 5.5 / high"), look)
                ConsolePairs(listOf(ConsolePair("ctx", "42%"), ConsolePair("", "Sonnet 5.5", look.live), ConsolePair("mode", "ask")), look)
            }
        }
        val alone = layoutOf("Opus 5.5 / high")
        assertEquals("Opus 5.5 / high", alone.layoutInput.text.text)
        assertEquals(look.ink, alone.layoutInput.style.color)
        assertTrue(alone.layoutInput.text.spanStyles.isEmpty(), "no key drawn")
        val among = layoutOf("Sonnet 5.5")
        assertEquals("Sonnet 5.5", among.layoutInput.text.text)
        assertEquals(look.live, among.layoutInput.style.color, "in its tone")
        near(text("ctx 42%").right + 12.dp, text("Sonnet 5.5").left, what = "laid out like any pair")
        near(text("Sonnet 5.5").right + 12.dp, text("mode ask").left)
        // a pair with a key is unchanged
        assertEquals("ctx 42%", layoutOf("ctx 42%").layoutInput.text.text)
    }

    @Test
    fun pairsEndOnTheLastLineWhenItFits() = runComposeUiTest {
        show(392.dp) {
            ConsolePairs(listOf(ConsolePair("ctx", "42%"), ConsolePair("mode", "ask")), look, Modifier.testTag("pairs"),
                end = ConsolePair("", "Opus 5.5 / high"))
        }
        val pairs = onNodeWithTag("pairs").box()
        near(392.dp, pairs.width, what = "as wide as the room")
        val e = text("Opus 5.5 / high")
        near(392.dp, e.right, what = "against the end edge")
        near(text("mode ask").top, e.top, what = "on the last line")
        near(17.dp, pairs.height, what = "one line")
    }

    @Test
    fun pairsEndOnItsOwnLineWhenItDoesNotFit() = runComposeUiTest {
        val big = look.copy(textScale = 1.3f)
        show(320.dp) {
            ConsolePairs(
                listOf(ConsolePair("model", "sonnet-4.5"), ConsolePair("effort", "medium")), big, Modifier.testTag("pairs"),
                end = ConsolePair("age", "3 days ago"),
            )
        }
        val last = text("effort medium")
        val e = text("age 3 days ago")
        assertTrue(last.right + 12.dp + e.width > 320.dp, "precondition: it doesn't fit on the last line")
        near(320.dp, e.right, what = "against the end edge")
        near(last.bottom + 2.dp, e.top, what = "a line of its own, 2 dp below")
        near(e.bottom, onNodeWithTag("pairs").box().bottom)
        assertNoTextOverflow()
    }

    @Test
    fun pairsEndAloneAndWrappingWhenTooWide() = runComposeUiTest {
        show(200.dp) {
            Column {
                ConsolePairs(emptyList(), look, Modifier.testTag("alone"), end = ConsolePair("", "3m"))
                ConsolePairs(emptyList(), look, Modifier.testTag("wide"),
                    end = ConsolePair("note", "a very long fact that is wider than one whole line"))
            }
        }
        val alone = onNodeWithTag("alone").box()
        near(200.dp, text("3m").right, what = "alone at the end edge")
        near(alone.top, text("3m").top)
        near(17.dp, alone.height, what = "one line")
        val wide = text("note a very long fact that is wider than one whole line")
        assertTrue(wide.height > 30.dp, "wraps its words")
        assertTrue(wide.width <= 200.dp + 0.5.dp)
        near(200.dp, wide.right)
        assertNoTextOverflow()
    }

    @Test
    fun pairsEndKeeps12dpClear() = runComposeUiTest {
        var room by mutableStateOf(600.dp)
        setContent {
            Box(Modifier.width(room).background(back)) {
                ConsolePairs(listOf(ConsolePair("ctx", "42%")), look, Modifier.testTag("pairs"), end = ConsolePair("", "3m"))
            }
        }
        val a = text("ctx 42%").width
        val e = text("3m").width
        room = a + 12.dp + e
        waitForIdle()
        near(text("ctx 42%").top, text("3m").top, 0.1.dp, "fits with exactly 12 dp clear: same line")
        near(text("ctx 42%").right + 12.dp, text("3m").left, 0.1.dp, "12 dp clear")
        room = a + 11.dp + e
        waitForIdle()
        near(text("ctx 42%").bottom + 2.dp, text("3m").top, 0.1.dp, "less than 12 dp clear: own line")
        near(room, text("3m").right, 0.1.dp)
    }

    @Test
    fun pairsWithoutEndUnchanged() = runComposeUiTest {
        show(392.dp) {
            Column {
                ConsolePairs(listOf(ConsolePair("ctx", "42%")), look, Modifier.testTag("p"))
                Box(Modifier.testTag("after").size(1.dp))
            }
        }
        // without end the row is only as wide as its pairs, as before
        near(text("ctx 42%").width, onNodeWithTag("p").box().width)
    }

    // ---- nothing cut off ----

    @Test
    fun everythingAt320WithLargeText() = runComposeUiTest {
        val big = look.copy(textScale = 1.3f)
        val long = "an-extraordinarily-long-unbroken-identifier-that-goes-on"
        show(320.dp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ConsoleBar(
                    big,
                    lead = { BasicText(AnnotatedString("hn:~$long"), style = big.strong) },
                    keys = (0 until 5).map { i -> @Composable { ConsoleKey("key$i", {}, big) { Box(Modifier.size(16.dp)) } } } +
                        listOf(@Composable { ConsoleKey("all", {}, big, wide = true) { t -> BasicText(AnnotatedString("● all"), style = big.body) } }),
                )
                ConsoleBar(
                    big, lead = { ConsoleKey("back", {}, big) { Box(Modifier.size(16.dp)) } },
                    keys = listOf(@Composable { ConsoleKey("files", {}, big) { Box(Modifier.size(16.dp)) } }),
                    leadIsKey = true,
                    middle = { Column { ConsoleTitle(long, big); ConsoleWhere(long, big, place = "vega", after = "c7") } },
                )
                ConsoleStatus(
                    big,
                    listOf(
                        { ConsoleTag("IDLE", big.idle, big) },
                        { ConsoleValue(ConsolePair("ctx", "42%"), big) },
                        { ConsoleValue(ConsolePair("mode", long), big) },
                        { ConsoleValue(ConsolePair("effort", "high"), big) },
                    ),
                    Modifier.testTag("status"),
                    onClick = {}, onClickLabel = "details",
                )
                ConsoleHeading(long, 2, big)
                ConsoleCard(big, onClick = {}, onClickLabel = "open", edge = big.ask) {
                    ConsoleStateLine("ASK", big.ask, long, big, end = "3 days ago")
                    Spacer(Modifier.height(6.dp))
                    ConsoleTitle(long, big)
                    ConsoleWhere(long, big, place = "vega", after = long)
                    Spacer(Modifier.height(4.dp))
                    ConsoleLine(long, big, mark = ">", after = long)
                    ConsoleCommand("git push --force-with-lease $long\n$long", big)
                    Spacer(Modifier.height(12.dp))
                    ConsoleAnswers(long, long, {}, {}, big)
                    Spacer(Modifier.height(8.dp))
                    ConsolePairs(listOf(ConsolePair("model", long), ConsolePair("effort", "xhigh"), ConsolePair("mode", "ask")), big)
                }
                ConsoleCard(big, onClick = {}, onClickLabel = "open") {
                    ConsoleTitleLine("RUN", big.live, long, big, place = long, end = "3 days ago", point = big.ask)
                    ConsolePairs(listOf(ConsolePair("", long), ConsolePair("ctx", "42%")), big, end = ConsolePair("", long))
                }
                ConsoleButton(long, {}, big.live, big, filled = true)
                ConsoleMessageBox(
                    big,
                    field = { BasicText(AnnotatedString("$long $long"), style = big.body) },
                    end = { Box(Modifier.size(24.dp)) },
                    start = { Box(Modifier.size(24.dp)) },
                    top = { BasicText(AnnotatedString(long), style = big.body) },
                )
                ConsoleTabs(listOf("sessions", long, "settings"), 0, {}, big, marks = mapOf(1 to "new"))
                ConsoleButton(long, {}, big.stop, big, onLongClick = {}, longClickLabel = long)
                ConsoleRow(long, big, detail = long, end = long, lead = { Box(Modifier.size(16.dp)) },
                    trail = { ConsoleSwitch(true, big) }, chosen = true, onClick = {}, onClickLabel = long)
                ConsoleRow(long, big, detail = long, chosen = false, onLongClick = {})
                ConsoleChoices(listOf("one", long, "three", "four"), 0, {}, big)
                ConsoleChoices(listOf("one", "two", "three", "four", "five"), 2, {}, big, tabs = true)
            }
        }
        assertNoTextOverflow()
        val d = density.density
        val targets = allNodes().filter { SemanticsActions.OnClick in it.config }.map { it.whole(d) }
        assertTrue(targets.size >= 15)
        targets.forEach {
            assertTrue(it.width >= 48.dp - 0.5.dp && it.height >= 48.dp - 0.5.dp, "target too small: $it")
            assertTrue(it.left >= (-0.5).dp && it.right <= 320.dp + 0.5.dp, "target off screen: $it")
        }
        for (i in targets.indices) for (j in i + 1 until targets.size) {
            val a = targets[i]
            val b = targets[j]
            assertTrue(!overlaps(a, b) || contains(a, b) || contains(b, a), "targets overlap: $a $b")
        }
        // The status band's line scrolls sideways (Change 4), so its words may run past the edge.
        val status = onNodeWithTag("status").fetchSemanticsNode().whole(d)
        val texts = allNodes().filter { SemanticsActions.GetTextLayoutResult in it.config }.map { it.whole(d) }
        texts.filterNot { it.top >= status.top - 0.5.dp && it.bottom <= status.bottom + 0.5.dp }
            .forEach { assertTrue(it.right <= 320.dp + 0.5.dp, "text past the edge: $it") }
        assertNotNull(texts.firstOrNull())
    }

    // ---- change 6: a line held to a few lines ----

    private fun ComposeUiTest.layoutOfTag(tag: String): TextLayoutResult {
        val n = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        n.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    private val thirteen = (1..13).joinToString("\n") { "step $it: run the build" }

    @Test
    fun lineHeldToTwoLinesIsCutWithAnEllipsisButReadInFull() = runComposeUiTest {
        show(392.dp) {
            Column {
                ConsoleLine(thirteen, look, Modifier.testTag("held"), mark = "$", after = "[13]", maxLines = 2)
                ConsoleLine("one line", look, Modifier.testTag("one"), maxLines = 2)
                ConsoleLine("one line", look, Modifier.testTag("free"))
            }
        }
        val whole = "$ $thirteen [13]"
        val r = layoutOfTag("held")
        assertEquals(2, r.lineCount)
        assertTrue(r.hasVisualOverflow || r.isLineEllipsized(1), "second line is visibly cut")
        assertTrue(r.isLineEllipsized(1) || r.didOverflowHeight, "ends with an ellipsis")
        near(34.dp, onNodeWithTag("held", useUnmergedTree = true).box().height, what = "two lines tall")
        // Screen readers hear the whole text: mark, text and after.
        val said = onNodeWithTag("held", useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString("") { it.text }
        assertEquals(whole, said)
        onNodeWithText(whole).assertExists()

        // A one-line text held to two lines is unchanged.
        val one = layoutOfTag("one")
        assertEquals(1, one.lineCount)
        assertFalse(one.hasVisualOverflow)
        onAllNodesWithText("one line", useUnmergedTree = true).assertCountEquals(2)
        near(onNodeWithTag("free").box().width, onNodeWithTag("one").box().width)
        near(onNodeWithTag("free").box().height, onNodeWithTag("one").box().height)
    }

    @Test
    fun lineByDefaultShowsEveryLine() = runComposeUiTest {
        show(392.dp) {
            ConsoleLine(thirteen, look, Modifier.testTag("all"), mark = "$", after = "[13]")
        }
        val r = layoutOfTag("all")
        assertEquals(13, r.lineCount)
        assertFalse(r.hasVisualOverflow)
        assertFalse((0 until r.lineCount).any { r.isLineEllipsized(it) })
        near(17.dp * 13, onNodeWithTag("all", useUnmergedTree = true).box().height, what = "thirteen lines tall")
        assertNoTextOverflow()
    }

    // ---- change 7: a smaller key, and a bar that keeps to one line ----

    @Test
    fun smallKeyTargetBoxAndStates() = runComposeUiTest {
        var taps = 0
        show(392.dp) {
            Column(Modifier.background(back)) {
                ConsoleKey("s", { taps++ }, look, small = true) { Box(Modifier.size(16.dp)) }
                ConsoleKey("sw", {}, look, wide = true, small = true) { Box(Modifier.size(60.dp, 16.dp)) }
                ConsoleKey("slit", {}, look, lit = look.live, small = true) { Box(Modifier.size(16.dp)) }
                ConsoleKey("sdot", {}, look, dot = look.ask, small = true) { Box(Modifier.size(16.dp)) }
                ConsoleKey("swdot", {}, look, dot = look.ask, wide = true, small = true) { Box(Modifier.size(60.dp, 16.dp)) }
                ConsoleKey("soff", { taps++ }, look, enabled = false, small = true) { Box(Modifier.size(16.dp)) }
            }
        }
        val key = onNodeWithContentDescription("s")
        near(44.dp, key.box().width, what = "small target width")
        near(44.dp, key.box().height, what = "small target height")
        val c = key.fetchSemanticsNode().config
        assertEquals(Role.Button, c[SemanticsProperties.Role])
        assertEquals("s", c[SemanticsActions.OnClick].label)
        key.performClick()
        assertEquals(1, taps)
        val six = px(6.dp)
        val box = px(32.dp)
        val img = key.captureToImage().toPixelMap()
        val mid = img.height / 2
        assertColour(look.line, img[six, mid], "box starts 6 in")
        assertColour(back, img[six - 1, mid], "target margin clear")
        assertColour(look.line, img[six + box - 1, mid], "box is 32 wide")
        assertColour(back, img[six + box, mid], "box ends at 32")
        assertColour(look.line, img[img.width / 2, six], "box top")
        assertColour(back, img[img.width / 2, six - 1], "box is 32 tall")
        assertColour(look.line, img[img.width / 2, six + box - 1], "box bottom")
        assertColour(back, img[img.width / 2, six + box], "box is 32 tall")
        assertColour(look.panel, img[img.width / 2, mid], "panel fill")

        // Wide: content plus 8 dp each side, target 6 dp past the box at each side.
        val wide = onNodeWithContentDescription("sw")
        near(60.dp + 16.dp + 12.dp, wide.box().width, what = "small wide target")
        near(44.dp, wide.box().height)
        val wimg = wide.captureToImage().toPixelMap()
        assertColour(look.line, wimg[six, wimg.height / 2], "wide box starts 6 in")
        assertColour(look.line, wimg[six + px(76.dp) - 1, wimg.height / 2], "wide box is content + 16")
        assertColour(back, wimg[six + px(76.dp), wimg.height / 2], "wide box ends")

        val lit = onNodeWithContentDescription("slit").captureToImage().toPixelMap()
        assertColour(look.live.copy(alpha = 0.6f).compositeOver(look.live.copy(alpha = 0.1f).compositeOver(look.panel)), lit[six, mid], "lit outline")
        assertColour(look.live.copy(alpha = 0.1f).compositeOver(look.panel), lit[lit.width / 2, mid], "lit fill")

        val dot = onNodeWithContentDescription("sdot").captureToImage().toPixelMap()
        assertColour(look.ask, dot[six + box + 1, six - 2], "dot outside top end corner")
        assertColour(look.ask, dot[six + box - 2, six + 1], "dot inside top end corner")
        val wdot = onNodeWithContentDescription("swdot").captureToImage().toPixelMap()
        assertColour(look.ask, wdot[six + px(76.dp) + 1, six - 2], "wide dot outside top end corner")
        assertColour(look.ask, wdot[six + px(76.dp) - 2, six + 1], "wide dot inside top end corner")

        val off = onNodeWithContentDescription("soff")
        off.assertIsNotEnabled()
        near(44.dp, off.box().width)
        off.performClick()
        assertEquals(1, taps)
    }

    @Composable
    private fun hostBar(look: ConsoleLook, place: String, oneLine: Boolean = true, small: Boolean = true) {
        ConsoleBar(
            look = look,
            lead = { Box(Modifier.size(40.dp, 20.dp).testTag("lead")) },
            keys = (0 until 5).map { i ->
                @Composable { ConsoleKey("k$i", {}, look, small = small) { Box(Modifier.size(16.dp)) } }
            } + listOf(@Composable {
                ConsoleKey("place", {}, look, wide = true, small = small) { t ->
                    BasicText(AnnotatedString(place), Modifier.testTag("placeText"), style = look.button.copy(color = t))
                }
            }),
            oneLine = oneLine,
        )
    }

    private val keyNames = (0 until 5).map { "k$it" } + "place"

    private fun ComposeUiTest.assertOneLine(width: Dp): List<DpRect> {
        val keys = keyNames.map { onNodeWithContentDescription(it).box() }
        val lead = onNodeWithTag("lead", useUnmergedTree = true).box()
        val middle = lead.top + lead.height / 2
        keys.forEach { near(middle, it.top + it.height / 2, what = "centred on the first line") }
        keys.dropLast(1).forEach { near(44.dp, it.width); near(44.dp, it.height) }
        assertTrue(keys.last().width >= 44.dp - 0.5.dp && keys.last().height >= 44.dp - 0.5.dp)
        keys.zipWithNext().forEach { (a, b) ->
            val gap = b.left - a.right
            assertTrue(gap >= (-0.5).dp && gap <= 6.dp + 0.5.dp, "gap between 0 and 6: $gap")
        }
        near(width - 12.dp + 6.dp, keys.last().right, what = "last target 6 past side")
        near(12.dp, lead.left, what = "lead on side")
        val all = keys + lead
        for (i in all.indices) for (j in i + 1 until all.size) assertFalse(overlaps(all[i], all[j]), "parts $i and $j overlap")
        assertNoTextOverflow()
        assertTrue(contains(keys.last(), text(onNodeWithTag("placeText", useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString("") { it.text })), "words inside the key")
        return keys
    }

    @Test
    fun oneLineBarAt378WithShortWords() = runComposeUiTest {
        show(378.dp) { Column { hostBar(look.copy(side = 12.dp), "mbp-work 12"); Spacer(Modifier.testTag("below")) } }
        val keys = assertOneLine(378.dp)
        near(44.dp, keys.last().height, what = "short words stay one line")
        near(44.dp, onNodeWithTag("below").box().top, what = "bar is one line tall")
    }

    @Test
    fun oneLineBarAt378WithALongWordWrapsTheLastKey() = runComposeUiTest {
        val place = "buildmachine-in-the-basement-rack 12"
        show(378.dp) { Column { hostBar(look.copy(side = 12.dp), place); Spacer(Modifier.testTag("below")) } }
        val keys = assertOneLine(378.dp)
        val words = text(place)
        assertTrue(words.height > 18.dp + 1.dp, "words wrap inside the box: ${words.height}")
        assertTrue(keys.last().height > 44.dp + 1.dp, "the key grew taller")
        assertTrue(onNodeWithTag("below").box().top >= keys.last().bottom - 0.5.dp, "the bar grew taller")
        // the other keys keep their widths
        keys.dropLast(1).forEach { near(44.dp, it.width) }
    }

    @Test
    fun oneLineBarAt420HasFullGaps() = runComposeUiTest {
        show(420.dp) { hostBar(look.copy(side = 12.dp), "mbp-work 12") }
        val keys = assertOneLine(420.dp)
        keys.zipWithNext().forEach { (a, b) -> near(6.dp, b.left - a.right, what = "full 6 dp gap") }
    }

    @Test
    fun barWithoutOneLineStillWraps() = runComposeUiTest {
        val place = "buildmachine-in-the-basement-rack 12"
        show(378.dp) { hostBar(look.copy(side = 12.dp), place, oneLine = false, small = false) }
        val keys = keyNames.map { onNodeWithContentDescription(it).box() }
        assertTrue(keys.last().top > keys.first().bottom - 0.5.dp, "the wide key went onto a second line")
        near(keys.first().bottom + 4.dp, keys.last().top, what = "4 dp between lines")
        near(378.dp - 6.dp, keys.last().right, what = "each line ends at the same place")
        keys.dropLast(1).forEach { near(48.dp, it.width); near(48.dp, it.height) }
        for (i in keys.indices) for (j in i + 1 until keys.size) assertFalse(overlaps(keys[i], keys[j]))
        assertNoTextOverflow()
    }

    // ---- Change 8: a heading that folds its group ----

    private fun ComposeUiTest.layoutOf(node: SemanticsNode): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        return out.single()
    }

    @Test
    fun headingWithoutFoldedIsUnchanged() = runComposeUiTest {
        var taps = 0
        show(392.dp) {
            Column {
                Box(Modifier.testTag("a")) { ConsoleHeading("needs you", 2, look) }
                Box(Modifier.testTag("b")) {
                    ConsoleHeading("needs you", 3, look, folded = null, onToggle = { taps++ }, foldedWords = "collapsed", openWords = "expanded")
                }
            }
        }
        val a = onNodeWithTag("a").box()
        val b = onNodeWithTag("b").box()
        near(a.height, b.height, 0.01.dp)
        near(20.dp + 22.dp + 8.dp, b.height)
        val ta = text("needs you 2")
        val tb = text("needs you 3")
        near(ta.left - a.left, tb.left - b.left, 0.01.dp)
        near(ta.top - a.top, tb.top - b.top, 0.01.dp)
        near(ta.width, tb.width, 0.01.dp)
        onAllNodes(hasTestTag(ConsoleHeadingMarkTag), useUnmergedTree = true).assertCountEquals(0)
        val config = onNodeWithText("needs you 3").fetchSemanticsNode().config
        assertTrue(SemanticsProperties.Heading in config)
        assertNull(config.getOrNull(SemanticsActions.OnClick))
        assertNull(config.getOrNull(SemanticsProperties.Role))
        assertNull(config.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(0, taps)
    }

    /** The [i]th folding heading's name, count or mark (by test tag, top to bottom). */
    private fun ComposeUiTest.part(tag: String, i: Int = 0): DpRect =
        onAllNodes(hasTestTag(tag), useUnmergedTree = true)[i].box()

    @Test
    fun headingMarkPointsAndWordsStay() = runComposeUiTest {
        show(392.dp) {
            Column {
                Box(Modifier.testTag("plain")) { ConsoleHeading("working", 4, look) }
                Box(Modifier.testTag("folded")) { ConsoleHeading("working", 5, look, folded = true) }
                Box(Modifier.testTag("open")) { ConsoleHeading("working", 6, look, folded = false) }
                Box(Modifier.testTag("bare")) { ConsoleHeading("idle", null, look, folded = true) }
            }
        }
        val plain = onNodeWithTag("plain").box()
        val p = text("working 4")
        val marks = onAllNodes(hasTestTag(ConsoleHeadingMarkTag), useUnmergedTree = true)
        marks.assertCountEquals(3)
        onAllNodes(hasTestTag(ConsoleHeadingNameTag), useUnmergedTree = true).assertCountEquals(3)
        onAllNodes(hasTestTag(ConsoleHeadingCountTag), useUnmergedTree = true).assertCountEquals(2)
        for ((i, which) in listOf("folded", "open").withIndex()) {
            val box = onNodeWithTag(which).box()
            val n = part(ConsoleHeadingNameTag, i)
            val c = part(ConsoleHeadingCountTag, i)
            val m = marks[i].box()
            near(plain.height, box.height, 0.01.dp, "$which height")
            // The name stays where the plain heading's words start.
            near(p.left - plain.left, n.left - box.left, 0.01.dp, "$which name's start")
            near(p.top - plain.top, n.top - box.top, 0.01.dp, "$which name's top")
            near(16.dp, n.left - box.left, 0.01.dp, "on side")
            // The count, a gap, the mark, against the end side margin.
            near(box.right - 16.dp, m.right, what = "$which mark at the end")
            near(8.dp, m.width, what = "mark width")
            near(c.right + 8.dp, m.left, what = "$which 8 dp after the count")
            near(n.top, c.top, 0.5.dp, "$which count on the name's line")
            near(n.top + 11.dp, (m.top + m.bottom) / 2, what = "$which mark level with the middle of the name's line")
            near(n.top + 11.dp, (c.top + c.bottom) / 2, what = "$which count level with the middle of the name's line")
            assertTrue(c.left > n.right + 100.dp, "$which room between the name and the count")
            assertFalse(overlaps(n, c)); assertFalse(overlaps(n, m)); assertFalse(overlaps(c, m))
        }
        // With no count the mark alone sits at the end.
        val bareBox = onNodeWithTag("bare").box()
        near(bareBox.right - 16.dp, marks[2].box().right)
        near(16.dp, part(ConsoleHeadingNameTag, 2).left - bareBox.left, 0.01.dp)

        // The count keeps its look: dim, normal weight (by pixels, its glyphs are dim).
        val countImg = onAllNodes(hasTestTag(ConsoleHeadingCountTag), useUnmergedTree = true)[0].captureToImage().toPixelMap()
        var dimSeen = false
        for (x in 0 until countImg.width) for (y in 0 until countImg.height) {
            val col = countImg[x, y]
            if (!sameColour(back, col, 0.08f)) {
                assertFalse(sameColour(look.ink, col, 0.05f) && !sameColour(look.dim, col, 0.05f), "count drawn in ink")
                if (sameColour(look.dim, col, 0.1f)) dimSeen = true
            }
        }
        assertTrue(dimSeen, "count drawn in dim")

        // Pixels: pointing to the end while folded, down while open.
        fun sample(i: Int): (Float, Float) -> Color {
            val img = marks[i].captureToImage().toPixelMap()
            return { fx, fy -> img[(fx * img.width).toInt().coerceIn(0, img.width - 1), (fy * img.height).toInt().coerceIn(0, img.height - 1)] }
        }
        val folded = sample(0)
        val open = sample(1)
        fun isDim(c: Color) = sameColour(look.dim, c, 0.08f)
        fun isBack(c: Color) = sameColour(back, c, 0.08f)
        // Lower start corner: inside an end-pointing triangle, outside a down-pointing one.
        assertTrue(isDim(folded(0.15f, 0.8f)), "folded lower start corner")
        assertTrue(isBack(open(0.15f, 0.8f)), "open lower start corner")
        // Upper end corner: inside a down-pointing triangle, outside an end-pointing one.
        assertTrue(isBack(folded(0.8f, 0.2f)), "folded upper end corner")
        assertTrue(isDim(open(0.8f, 0.2f)), "open upper end corner")
        // Both have their middle filled.
        assertTrue(isDim(folded(0.4f, 0.5f)))
        assertTrue(isDim(open(0.5f, 0.4f)))
    }

    @Test
    fun headingCountAndMarkAtTheEndBothDirections() = runComposeUiTest {
        var direction by mutableStateOf(LayoutDirection.Ltr)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(Modifier.width(392.dp).background(back)) {
                    Column {
                        Box(Modifier.testTag("folding")) { ConsoleHeading("working", 7, look, folded = true, onToggle = {}) }
                        Box(Modifier.testTag("plain")) { ConsoleHeading("working", 8, look) }
                    }
                }
            }
        }
        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            direction = dir
            waitForIdle()
            val box = onNodeWithTag("folding").box()
            val n = part(ConsoleHeadingNameTag)
            val c = part(ConsoleHeadingCountTag)
            val m = part(ConsoleHeadingMarkTag)
            if (dir == LayoutDirection.Ltr) {
                near(box.left + 16.dp, n.left, 0.5.dp, "ltr name at the start")
                assertTrue(m.right <= box.right - 16.dp + 0.5.dp && m.right >= box.right - 16.dp - 0.5.dp, "ltr mark's end edge within the side margin")
                near(c.right + 8.dp, m.left, what = "ltr count then mark")
                assertTrue(c.left > n.right, "ltr count after the name")
            } else {
                near(box.right - 16.dp, n.right, 0.5.dp, "rtl name at the start (right)")
                assertTrue(m.left >= box.left + 16.dp - 0.5.dp && m.left <= box.left + 16.dp + 0.5.dp, "rtl mark's end edge within the side margin")
                near(m.right + 8.dp, c.left, what = "rtl count then mark")
                assertTrue(c.right < n.left, "rtl count after the name")
            }
            // Without folded the count sits right after the name, in the one text, as before.
            val plain = onNodeWithTag("plain").box()
            val pt = onNodeWithText("working 8", useUnmergedTree = true)
            val pl = layoutOf(pt.fetchSemanticsNode())
            assertEquals(1, pl.lineCount)
            val words = pt.box()
            if (dir == LayoutDirection.Ltr) {
                near(plain.left + 16.dp, words.left, 0.5.dp)
                assertTrue(with(density) { pl.getLineRight(0).toDp() } < 392.dp / 2, "plain count right after the name")
            } else {
                near(plain.right - 16.dp, words.right, 0.5.dp)
                assertTrue(with(density) { (pl.size.width - pl.getLineLeft(0)).toDp() } < 392.dp / 2, "plain count right after the name")
            }
            onAllNodes(hasTestTag(ConsoleHeadingCountTag), useUnmergedTree = true).assertCountEquals(1)
        }
    }

    @Test
    fun headingWithoutToggleOnlyShowsTheMark() = runComposeUiTest {
        show(392.dp) { ConsoleHeading("working", 2, look, folded = true, foldedWords = "collapsed") }
        val config = onNodeWithText("working 2").fetchSemanticsNode().config
        assertTrue(SemanticsProperties.Heading in config)
        assertEquals("working 2", config[SemanticsProperties.Text].joinToString { it.text })
        assertNull(config.getOrNull(SemanticsActions.OnClick))
        assertNull(config.getOrNull(SemanticsProperties.Role))
        assertNull(config.getOrNull(SemanticsProperties.StateDescription))
        onNode(hasTestTag(ConsoleHeadingMarkTag), useUnmergedTree = true).assertExists()
    }

    @Test
    fun headingToggleTargetRoleAndState() = runComposeUiTest {
        var taps = 0
        show(392.dp) {
            var folded by remember { mutableStateOf(false) }
            Column {
                ConsoleHeading(
                    "needs input", 2, look, Modifier.testTag("h"),
                    folded = folded, onToggle = { taps++; folded = !folded },
                    foldedWords = "collapsed", openWords = "expanded",
                )
                ConsoleHeading(
                    "working", 3, look, Modifier.testTag("s"), said = "working, three sessions",
                    folded = true, onToggle = {}, foldedWords = "collapsed", openWords = "expanded",
                )
            }
        }
        val h = onNodeWithTag("h")
        var config = h.fetchSemanticsNode().config
        assertTrue(SemanticsProperties.Heading in config)
        assertEquals(Role.Button, config[SemanticsProperties.Role])
        assertEquals("needs input", config[SemanticsActions.OnClick].label)
        assertEquals("expanded", config[SemanticsProperties.StateDescription])
        assertEquals("needs input 2", config[SemanticsProperties.Text].joinToString { it.text })
        assertTrue(h.box().height >= 48.dp)
        near(392.dp, h.box().width, what = "the whole row")
        // The name is where the plain heading's words are.
        near(16.dp, part(ConsoleHeadingNameTag).left - h.box().left, 0.01.dp)
        near(20.dp, part(ConsoleHeadingNameTag).top - h.box().top, 0.01.dp)

        h.performClick()
        waitForIdle()
        assertEquals(1, taps)
        config = h.fetchSemanticsNode().config
        assertEquals("collapsed", config[SemanticsProperties.StateDescription])
        assertTrue(SemanticsProperties.Heading in config)

        // A tap near the top of the row (in the room above the words) also toggles.
        h.performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, 2f)) }
        waitForIdle()
        assertEquals(2, taps)
        assertEquals("expanded", h.fetchSemanticsNode().config[SemanticsProperties.StateDescription])

        val s = onNodeWithContentDescription("working, three sessions")
        val sc = s.fetchSemanticsNode().config
        assertTrue(SemanticsProperties.Heading in sc)
        assertEquals(Role.Button, sc[SemanticsProperties.Role])
        assertEquals("working, three sessions", sc[SemanticsActions.OnClick].label)
        assertEquals("collapsed", sc[SemanticsProperties.StateDescription])
        // Only the row is one target: the name, count and mark are not separate nodes to a reader.
        assertEquals(2, onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
    }

    @Test
    fun headingToggleTargetStays48WithSmallText() = runComposeUiTest {
        val tiny = look.copy(textScale = 0.5f)
        show(392.dp) { ConsoleHeading("w", 1, tiny, Modifier.testTag("h"), folded = false, onToggle = {}) }
        val h = onNodeWithTag("h").box()
        assertTrue(h.height >= 48.dp - 0.01.dp, "target ${h.height}")
        near(20.dp, part(ConsoleHeadingNameTag).top - h.top, 0.01.dp, "words don't move")
    }

    @Test
    fun headingFoldingLongNameWraps() = runComposeUiTest {
        val big = look.copy(textScale = 1.3f)
        val long = "sessions-waiting-for-an-answer-from-you-on-the-big-machine"
        show(320.dp) {
            Column {
                ConsoleHeading(long, 12, big, Modifier.testTag("h"), folded = true, onToggle = {}, foldedWords = "collapsed", openWords = "expanded")
                ConsoleHeading(long, null, big, Modifier.testTag("o"), folded = false)
            }
        }
        val lineH = big.heading.lineHeight.value.dp
        for ((i, tag) in listOf("h", "o").withIndex()) {
            val whole = onNodeWithTag(tag).box()
            val n = part(ConsoleHeadingNameTag, i)
            val m = part(ConsoleHeadingMarkTag, i)
            assertTrue(n.height > lineH * 1.5f, "$tag wraps")
            assertFalse(overlaps(n, m), "$tag mark clear of the words")
            assertTrue(m.left >= n.right - 0.5.dp, "$tag mark after the words")
            near(whole.right - 16.dp, m.right, what = "$tag mark at the end, inside side")
            near(n.top + lineH / 2, (m.top + m.bottom) / 2, what = "$tag mark on the first line")
            near(16.dp, n.left - whole.left, 0.01.dp)
            assertTrue(contains(whole, m) && contains(whole, n))
        }
        val c = part(ConsoleHeadingCountTag)
        val n = part(ConsoleHeadingNameTag)
        assertFalse(overlaps(n, c), "count clear of the name")
        assertTrue(c.left >= n.right - 0.5.dp, "count after the name")
        near(n.top, c.top, 0.5.dp, "count on the first line")
        near(c.right + 8.dp, part(ConsoleHeadingMarkTag).left)
        assertFalse(overlaps(onNodeWithTag("h").box(), onNodeWithTag("o").box()))
    }

    // ---- lines that keep to one line (Change 9) ----

    private fun layoutOfNode(node: SemanticsNode): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    /** Each text node with exactly [t], top to bottom: its bounds and its layout. */
    private fun ComposeUiTest.textsOf(t: String): List<Pair<DpRect, TextLayoutResult>> =
        onAllNodesWithText(t, useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.whole(density.density) to layoutOfNode(it) }
            .sortedBy { it.first.top }

    private val c9Name = "an-extraordinarily-long-session-name that goes on and on well past the edge"
    private val c9Full = "$c9Name@a-rather-long-computer-name"

    @Test
    fun titleLineHeldToOneLine() = runComposeUiTest {
        show(320.dp) {
            Column {
                ConsoleTitleLine("RUN", look.live, c9Name, look, Modifier.testTag("held"), place = "a-rather-long-computer-name",
                    end = "3m", point = look.stop, maxLines = 1)
                ConsoleTitleLine("RUN", look.live, c9Name, look, Modifier.testTag("free"), place = "a-rather-long-computer-name",
                    end = "3m", point = look.stop)
            }
        }
        val held = onNodeWithTag("held").box()
        val free = onNodeWithTag("free").box()
        val (heldName, heldR) = textsOf(c9Full)[0]
        val (freeName, freeR) = textsOf(c9Full)[1]
        // one line tall, and visibly cut
        assertEquals(1, heldR.lineCount)
        near(look.title.lineHeight.value.dp, heldName.height, what = "the name one line tall")
        near(look.title.lineHeight.value.dp, held.height, what = "the title line one line tall")
        assertTrue(heldR.hasVisualOverflow || heldR.isLineEllipsized(0), "the line ends visibly cut")
        assertTrue(heldR.isLineEllipsized(0) || heldR.didOverflowHeight, "ends with an ellipsis")
        // what a screen reader hears is whole
        assertEquals(listOf("RUN", c9Full, "3m"),
            onNodeWithTag("held").fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text })
        // the default wraps as before
        assertTrue(freeR.lineCount >= 2, "the default wraps: ${freeR.lineCount}")
        assertFalse(freeR.hasVisualOverflow)
        assertTrue(free.height > held.height + 10.dp)
        // the tag, the name's start and end don't move
        val tags = textsOf("RUN").map { it.first }
        val ends = textsOf("3m").map { it.first }
        near(tags[1].left, tags[0].left, 0.01.dp, "tag unmoved")
        near(tags[1].top - free.top, tags[0].top - held.top, 0.01.dp, "tag unmoved")
        near(ends[1].left, ends[0].left, 0.01.dp, "end unmoved")
        near(ends[1].top - free.top, ends[0].top - held.top, 0.01.dp, "end unmoved")
        near(320.dp, ends[0].right, what = "end at the end edge")
        near(freeName.left, heldName.left, 0.01.dp, "the name starts in the same place")
        near(freeName.top - free.top, heldName.top - held.top, 0.01.dp)
        assertTrue(heldName.right <= ends[0].left - 8.dp + 0.5.dp, "the cut name keeps clear of end")
        assertFalse(textsOf("3m")[0].second.hasVisualOverflow, "end is never cut")
        assertFalse(textsOf("RUN")[0].second.hasVisualOverflow, "the tag is never cut")
    }

    @Test
    fun titleLineHeldToOneLineFitsUnchanged() = runComposeUiTest {
        show(392.dp) {
            Column {
                ConsoleTitleLine("RUN", look.live, "Deploy", look, Modifier.testTag("held"), place = "vega", end = "3m", maxLines = 1)
                ConsoleTitleLine("RUN", look.live, "Deploy", look, Modifier.testTag("free"), place = "vega", end = "3m")
            }
        }
        val (a, ar) = textsOf("Deploy@vega")[0]
        val (b, _) = textsOf("Deploy@vega")[1]
        near(b.width, a.width, 0.01.dp)
        near(b.height, a.height, 0.01.dp)
        assertFalse(ar.hasVisualOverflow)
        assertFalse(ar.isLineEllipsized(0))
        near(onNodeWithTag("free").box().height, onNodeWithTag("held").box().height, 0.01.dp)
    }

    private val c9Long = ConsolePair("branch", "feature/an-extraordinarily-long-branch-name")
    private val c9Pairs = listOf(c9Long, ConsolePair("ctx", "42%"))
    private val c9End = ConsolePair("", "3m")

    @Test
    fun pairsOnOneLineAt200() = runComposeUiTest {
        show(200.dp) { ConsolePairs(c9Pairs, look, Modifier.testTag("pairs"), end = c9End, oneLine = true) }
        val pairs = onNodeWithTag("pairs").box()
        near(17.dp, pairs.height, what = "one line tall")
        near(200.dp, pairs.width, what = "as wide as the room")
        // end whole against the end edge
        val e = text("3m")
        val er = layoutOf("3m")
        near(200.dp, e.right, what = "end against the end edge")
        assertFalse(er.hasVisualOverflow, "end is whole")
        assertFalse(er.isLineEllipsized(0), "end is whole")
        near(er.multiParagraph.width.let { (it / density.density).dp }, e.width, 0.5.dp)
        // ctx whole, 12 dp clear of end; the first pair cut with "…", 12 dp before ctx
        val ctx = text("ctx 42%")
        val cr = layoutOf("ctx 42%")
        assertFalse(cr.hasVisualOverflow, "the second pair is whole")
        assertTrue(ctx.right <= e.left - 12.dp + 0.5.dp, "at least 12 dp clear before end")
        val first = text("branch feature/an-extraordinarily-long-branch-name")
        val fr = layoutOf("branch feature/an-extraordinarily-long-branch-name")
        near(0.dp, first.left, 0.01.dp, "the pairs start at the start")
        near(first.right + 12.dp, ctx.left, 0.5.dp, "12 dp between pairs")
        assertEquals(1, fr.lineCount, "never wrapped")
        assertTrue(fr.isLineEllipsized(0) || fr.hasVisualOverflow, "the first pair is visibly cut with an ellipsis")
        assertTrue(fr.getLineEnd(0, visibleEnd = true) < fr.layoutInput.text.length, "only its start is shown")
        assertEquals(TextOverflow.Ellipsis, fr.layoutInput.overflow, "cut with \"…\"")
        assertTrue(first.top >= pairs.top - 0.5.dp && first.bottom <= pairs.bottom + 0.5.dp)
        // every pair heard whole
        onNodeWithText("branch feature/an-extraordinarily-long-branch-name", useUnmergedTree = true).assertExists()
        onNodeWithText("ctx 42%", useUnmergedTree = true).assertExists()
        onNodeWithText("3m", useUnmergedTree = true).assertExists()
        val heard = allNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        assertEquals(listOf("branch feature/an-extraordinarily-long-branch-name", "ctx 42%", "3m"), heard)
    }

    @Test
    fun pairsOnOneLineFirstGivesWayToNothingThenTheNext() = runComposeUiTest {
        val second = ConsolePair("model", "opus-5.5-with-a-long-name")
        show(200.dp) {
            ConsolePairs(listOf(ConsolePair("ctx", "42%"), second, ConsolePair("mode", "ask")), look, Modifier.testTag("pairs"),
                end = c9End, oneLine = true)
        }
        near(17.dp, onNodeWithTag("pairs").box().height, what = "one line tall")
        val first = text("ctx 42%")
        near(0.dp, first.width, 0.5.dp, "the first pair gives way down to nothing")
        val mid = text("model opus-5.5-with-a-long-name")
        val mr = layoutOf("model opus-5.5-with-a-long-name")
        near(0.dp, mid.left, 0.5.dp, "then the next starts at the start, without the gap of the one gone")
        assertTrue(mr.isLineEllipsized(0) || mr.hasVisualOverflow, "the next is visibly cut with an ellipsis")
        assertTrue(mr.getLineEnd(0, visibleEnd = true) < mr.layoutInput.text.length)
        val last = text("mode ask")
        assertFalse(layoutOf("mode ask").hasVisualOverflow, "the last pair is whole")
        near(mid.right + 12.dp, last.left, 0.5.dp)
        val e = text("3m")
        near(200.dp, e.right)
        assertTrue(last.right <= e.left - 12.dp + 0.5.dp)
        onNodeWithText("ctx 42%", useUnmergedTree = true).assertExists()
    }

    /** The bounds of each named text, laid out by [content] at [width]. */
    private fun boundsOf(width: Dp, names: List<String>, content: @Composable () -> Unit): Map<String, DpRect> {
        var out: Map<String, DpRect> = emptyMap()
        runComposeUiTest {
            show(width) { Box(Modifier.testTag("all")) { content() } }
            out = names.associateWith { text(it) } + ("all" to onNodeWithTag("all").box())
        }
        return out
    }

    @Test
    fun pairsOnOneLineWithRoomToSpareAreAsWithout() {
        val names = listOf("branch main", "ctx 42%", "3m")
        val ps = listOf(ConsolePair("branch", "main"), ConsolePair("ctx", "42%"))
        val with = boundsOf(392.dp, names) { ConsolePairs(ps, look, end = c9End, oneLine = true) }
        val without = boundsOf(392.dp, names) { ConsolePairs(ps, look, end = c9End) }
        (names + "all").forEach { n ->
            val a = with.getValue(n); val b = without.getValue(n)
            near(b.left, a.left, 0.01.dp, n); near(b.top, a.top, 0.01.dp, n)
            near(b.right, a.right, 0.01.dp, n); near(b.bottom, a.bottom, 0.01.dp, n)
        }
        // and without an end
        val n2 = listOf("branch main", "ctx 42%")
        val with2 = boundsOf(392.dp, n2) { ConsolePairs(ps, look, oneLine = true) }
        val without2 = boundsOf(392.dp, n2) { ConsolePairs(ps, look) }
        (n2 + "all").forEach { n ->
            val a = with2.getValue(n); val b = without2.getValue(n)
            near(b.left, a.left, 0.01.dp, n); near(b.right, a.right, 0.01.dp, n); near(b.bottom, a.bottom, 0.01.dp, n)
        }
    }

    @Test
    fun pairsOneLineFalseChangesNothing() {
        val names = listOf("branch feature/an-extraordinarily-long-branch-name", "ctx 42%", "3m")
        val off = boundsOf(200.dp, names) { ConsolePairs(c9Pairs, look, end = c9End, oneLine = false) }
        val old = boundsOf(200.dp, names) { ConsolePairs(c9Pairs, look, end = c9End) }
        (names + "all").forEach { n ->
            val a = off.getValue(n); val b = old.getValue(n)
            near(b.left, a.left, 0.01.dp, n); near(b.top, a.top, 0.01.dp, n)
            near(b.right, a.right, 0.01.dp, n); near(b.bottom, a.bottom, 0.01.dp, n)
        }
        assertTrue(off.getValue("all").height > 17.dp + 1.dp, "it still wraps")
        runComposeUiTest {
            show(200.dp) { ConsolePairs(c9Pairs, look, end = c9End, oneLine = false) }
            assertNoTextOverflow()
        }
    }
}
