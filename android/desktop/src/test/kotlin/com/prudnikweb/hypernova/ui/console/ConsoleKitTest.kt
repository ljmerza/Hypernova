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
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
        mono = FontFamily.Monospace,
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
                assertEquals(FontFamily.Monospace, style.fontFamily)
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
                ConsoleWhere("hypernova", look, place = "z2", after = "c7")
                ConsoleWhere("infra", look)
                ConsoleLine("Edit: Widget.kt", look, mark = ">", after = "[3/7]")
                ConsoleCommand("npm test\n  --watch", look, Modifier.testTag("cmd"))
                ConsoleTitle("Deploy check", look)
            }
        }
        onNodeWithText("hypernova@z2 c7").assertExists()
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

    @Test
    fun statusWrapsWithoutRulesAtLineEnds() = runComposeUiTest {
        show(392.dp) {
            ConsoleStatus(look, listOf({ seg(0, 150.dp) }, { seg(1, 150.dp) }, { seg(2, 150.dp) }), Modifier.testTag("band"))
        }
        val s = (0 until 3).map { onNodeWithTag("s$it", useUnmergedTree = true).box() }
        near(16.dp, s[2].left, what = "wrapped segment on side")
        near(s[0].bottom + 4.dp, s[2].top, what = "4 dp between lines")
        near(s[0].top - 6.dp, onNodeWithTag("band").box().top, what = "6 above")
        val img = onNodeWithTag("band").captureToImage().toPixelMap()
        val y1 = px(s[1].top + 8.dp)
        for (x in px(s[1].right) until img.width) assertColour(look.panel, img[x, y1], "no rule at end of line, x=$x")
        val y2 = px(s[2].top + 8.dp)
        for (x in 0 until px(s[2].left)) assertColour(look.panel, img[x, y2], "no rule at start of line, x=$x")
        for (x in px(s[2].right) until img.width) assertColour(look.panel, img[x, y2], "no rule after last, x=$x")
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
                    middle = { Column { ConsoleTitle(long, big); ConsoleWhere(long, big, place = "z2", after = "c7") } },
                )
                ConsoleStatus(
                    big,
                    listOf(
                        { ConsoleTag("IDLE", big.idle, big) },
                        { ConsoleValue(ConsolePair("ctx", "42%"), big) },
                        { ConsoleValue(ConsolePair("mode", long), big) },
                        { ConsoleValue(ConsolePair("effort", "high"), big) },
                    ),
                    onClick = {}, onClickLabel = "details",
                )
                ConsoleHeading(long, 2, big)
                ConsoleCard(big, onClick = {}, onClickLabel = "open", edge = big.ask) {
                    ConsoleStateLine("ASK", big.ask, long, big, end = "3 days ago")
                    Spacer(Modifier.height(6.dp))
                    ConsoleTitle(long, big)
                    ConsoleWhere(long, big, place = "z2", after = long)
                    Spacer(Modifier.height(4.dp))
                    ConsoleLine(long, big, mark = ">", after = long)
                    ConsoleCommand("git push --force-with-lease $long\n$long", big)
                    Spacer(Modifier.height(12.dp))
                    ConsoleAnswers(long, long, {}, {}, big)
                    Spacer(Modifier.height(8.dp))
                    ConsolePairs(listOf(ConsolePair("model", long), ConsolePair("effort", "xhigh"), ConsolePair("mode", "ask")), big)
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
        val texts = allNodes().filter { SemanticsActions.GetTextLayoutResult in it.config }.map { it.whole(d) }
        texts.forEach { assertTrue(it.right <= 320.dp + 0.5.dp, "text past the edge: $it") }
        assertNotNull(texts.firstOrNull())
    }
}
