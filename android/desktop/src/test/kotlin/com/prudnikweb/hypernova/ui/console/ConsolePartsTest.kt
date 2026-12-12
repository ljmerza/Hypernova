package com.prudnikweb.hypernova.ui.console

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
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

/** Change 10: the press handed in, a held button, switch and tick rows, field, note, empty, fact, section. */
@OptIn(ExperimentalTestApi::class)
class ConsolePartsTest {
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

    // ---- helpers ----

    private fun ComposeUiTest.show(width: Dp, content: @Composable () -> Unit) {
        setContent { Box(Modifier.width(width).background(back)) { content() } }
    }

    private fun near(expected: Dp, actual: Dp, tolerance: Dp = 1.dp, what: String = "") =
        assertTrue(abs(expected.value - actual.value) <= tolerance.value, "$what: expected $expected got $actual")

    private fun SemanticsNodeInteraction.box(): DpRect = getUnclippedBoundsInRoot()

    private fun ComposeUiTest.text(t: String): DpRect = onNodeWithText(t, useUnmergedTree = true).box()

    private fun ComposeUiTest.tag(t: String): DpRect = onNodeWithTag(t, useUnmergedTree = true).box()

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

    private fun layoutOfNode(node: SemanticsNode): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    private fun ComposeUiTest.layoutOf(t: String): TextLayoutResult =
        layoutOfNode(onNodeWithText(t, useUnmergedTree = true).fetchSemanticsNode())

    private fun ComposeUiTest.colourOf(t: String): Color = layoutOf(t).layoutInput.style.color

    private fun ComposeUiTest.baseline(t: String): Dp = text(t).top + (layoutOf(t).firstBaseline / density.density).dp

    private fun ComposeUiTest.assertNoTextOverflow() {
        val texts = allNodes().filter { SemanticsActions.GetTextLayoutResult in it.config }
        assertTrue(texts.isNotEmpty())
        texts.forEach { node ->
            val r = layoutOfNode(node)
            assertFalse(r.hasVisualOverflow, "overflow in ${node.config.getOrNull(SemanticsProperties.Text)}")
        }
    }

    private fun SemanticsNode.whole(d: Float): DpRect {
        val r = Rect(positionInRoot, androidx.compose.ui.geometry.Size(size.width.toFloat(), size.height.toFloat()))
        return DpRect((r.left / d).dp, (r.top / d).dp, (r.right / d).dp, (r.bottom / d).dp)
    }

    private fun ComposeUiTest.pixel(tag: String, x: Dp, y: Dp? = null): Color {
        val img = onNodeWithTag(tag).captureToImage().toPixelMap()
        return img[px(x), if (y == null) img.height / 2 else px(y)]
    }

    private fun ComposeUiTest.press(source: MutableInteractionSource): PressInteraction.Press {
        val p = PressInteraction.Press(Offset(1f, 1f))
        runOnIdle { assertTrue(source.tryEmit(p)) }
        waitForIdle()
        return p
    }

    private fun ComposeUiTest.release(source: MutableInteractionSource, p: PressInteraction.Press) {
        runOnIdle { assertTrue(source.tryEmit(PressInteraction.Release(p))) }
        waitForIdle()
    }

    private fun texts(node: SemanticsNodeInteraction): List<String> =
        node.fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    // ---- 1. the press handed in ----

    @Test
    fun pressHandedInShowsThePressedLook() = runComposeUiTest {
        val button = MutableInteractionSource()
        val row = MutableInteractionSource()
        val card = MutableInteractionSource()
        val key = MutableInteractionSource()
        var taps = 0
        show(300.dp) {
            Column {
                ConsoleButton("go", { taps++ }, look.live, look, Modifier.testTag("button"), interactionSource = button)
                ConsoleRow("row", look, Modifier.testTag("row"), onClick = { taps++ }, interactionSource = row)
                ConsoleCard(look, Modifier.testTag("card"), onClick = { taps++ }, interactionSource = card) {
                    BasicText(AnnotatedString("card"), style = look.body)
                }
                ConsoleKey("key", { taps++ }, look, Modifier.testTag("key"), interactionSource = key) { Box(Modifier.size(1.dp)) }
            }
        }
        data class Case(val tag: String, val source: MutableInteractionSource, val x: Dp, val y: Dp?, val rest: Color)
        val cases = listOf(
            Case("button", button, 3.dp, 3.dp, back),
            Case("row", row, 4.dp, null, look.panel),
            Case("card", card, 4.dp, null, look.panel),
            Case("key", key, 10.dp, 24.dp, look.panel),
        )
        cases.forEach { c ->
            assertColour(c.rest, pixel(c.tag, c.x, c.y), "${c.tag} at rest")
            val p = press(c.source)
            assertColour(look.pressed, pixel(c.tag, c.x, c.y), "${c.tag} pressed by the host")
            release(c.source, p)
            assertColour(c.rest, pixel(c.tag, c.x, c.y), "${c.tag} released")
        }
        listOf("button", "row", "card", "key").forEach { onNodeWithTag(it).performClick() }
        assertEquals(4, taps, "a tap still clicks with a source handed in")
    }

    @Test
    fun withoutASourceNothingChanges() = runComposeUiTest {
        var taps = 0
        show(300.dp) {
            Column {
                ConsoleButton("go", { taps++ }, look.live, look, Modifier.testTag("button"))
                ConsoleRow("row", look, Modifier.testTag("row"), onClick = { taps++ })
                ConsoleCard(look, Modifier.testTag("card"), onClick = { taps++ }) { BasicText(AnnotatedString("c"), style = look.body) }
                ConsoleKey("key", { taps++ }, look, Modifier.testTag("key")) { Box(Modifier.size(1.dp)) }
            }
        }
        assertColour(back, pixel("button", 3.dp, 3.dp), "button")
        assertColour(look.panel, pixel("row", 4.dp), "row")
        assertColour(look.panel, pixel("card", 4.dp), "card")
        assertColour(look.panel, pixel("key", 10.dp, 24.dp), "key")
        near(48.dp, onNodeWithTag("key").box().width)
        near(48.dp, onNodeWithTag("button").box().height)
        listOf("button", "row", "card", "key").forEach { onNodeWithTag(it).performClick() }
        assertEquals(4, taps)
    }

    // ---- 2. a held button ----

    @Test
    fun heldButtonFillsOrDarkens() = runComposeUiTest {
        val open = MutableInteractionSource()
        val filled = MutableInteractionSource()
        val off = MutableInteractionSource()
        val offFilled = MutableInteractionSource()
        show(300.dp) {
            Column {
                ConsoleButton("open", {}, look.stop, look, Modifier.testTag("open"), interactionSource = open)
                ConsoleButton("filled", {}, look.live, look, Modifier.testTag("filled"), filled = true, interactionSource = filled)
                ConsoleButton("off", {}, look.stop, look, Modifier.testTag("off"), enabled = false, interactionSource = off)
                ConsoleButton("offf", {}, look.live, look, Modifier.testTag("offf"), filled = true, enabled = false, interactionSource = offFilled)
            }
        }
        val outline = look.stop.copy(alpha = 0.75f).compositeOver(back)
        press(open)
        assertColour(look.pressed, pixel("open", 3.dp, 3.dp), "outlined fills pressed")
        assertColour(look.stop.copy(alpha = 0.75f).compositeOver(look.pressed), pixel("open", 0.dp), "outline as it was")
        assertTrue(!sameColour(outline, pixel("open", 3.dp, 3.dp)))
        press(filled)
        val dark = look.live.copy(alpha = 0.75f).compositeOver(look.ground)
        assertColour(dark, pixel("filled", 3.dp, 3.dp), "filled darkens")
        assertFalse(sameColour(look.live, dark), "the darkened fill differs")
        // Disabled: never shows it.
        press(off)
        press(offFilled)
        assertColour(back, pixel("off", 3.dp, 3.dp), "disabled outlined unchanged")
        assertColour(look.live.copy(alpha = 0.4f).compositeOver(back), pixel("offf", 3.dp, 3.dp), "disabled filled unchanged")
    }

    // ---- 3. a row as a switch or a tick ----

    @Test
    fun rowAsASwitch() = runComposeUiTest {
        var taps = 0
        show(300.dp) {
            Column {
                ConsoleRow("on", look, Modifier.testTag("on"), end = "end", switched = true, onClick = { taps++ }, onClickLabel = "turn off")
                ConsoleRow("off", look, Modifier.testTag("off"), switched = false, onClick = { taps++ })
                ConsoleRow("dis", look, Modifier.testTag("dis"), switched = true, enabled = false, onClick = { taps++ })
            }
        }
        val on = onNodeWithTag("on").fetchSemanticsNode().config
        assertEquals(Role.Switch, on[SemanticsProperties.Role])
        assertEquals(ToggleableState.On, on[SemanticsProperties.ToggleableState])
        assertNull(on.getOrNull(SemanticsProperties.Selected))
        assertEquals("turn off", on[SemanticsActions.OnClick].label)
        val off = onNodeWithTag("off").fetchSemanticsNode().config
        assertEquals(Role.Switch, off[SemanticsProperties.Role])
        assertEquals(ToggleableState.Off, off[SemanticsProperties.ToggleableState])
        // The switch at the very end: 40 x 22 dp ending 12 dp from the row's end, centred on its height.
        val row = onNodeWithTag("on").box()
        near(48.dp, row.height)
        val knobOn = 300.dp - 12.dp - 4.dp - 7.dp
        val knobOff = 300.dp - 12.dp - 40.dp + 4.dp + 7.dp
        assertColour(look.live, pixel("on", knobOn), "on knob at the end")
        assertColour(look.live, pixel("on", 300.dp - 12.dp - 1.dp), "the switch's outline on the row's inner end")
        assertColour(look.panel, pixel("on", 300.dp - 12.dp + 2.dp), "nothing after it but the padding")
        assertColour(look.dim, pixel("off", knobOff), "off knob at the start")
        assertColour(look.live, pixel("on", knobOn, row.height / 2 - 6.dp), "centred on the row's height")
        assertTrue(text("end").right <= 300.dp - 12.dp - 40.dp - 10.dp + 0.5.dp, "10 dp after `end`")
        near(300.dp - 12.dp - 40.dp - 10.dp, text("end").right, 1.dp, "10 dp after `end`")
        // Disabled: the row at 40%, the switch with it.
        assertColour(look.live.copy(alpha = 0.4f).compositeOver(back), pixel("dis", knobOn), "disabled at 40%")
        onNodeWithTag("on").performClick()
        onNodeWithTag("off").performClick()
        assertEquals(2, taps, "a tap calls onClick")
    }

    @Test
    fun rowAsATickAndWhichWins() = runComposeUiTest {
        show(300.dp) {
            Column {
                ConsoleRow("ticked", look, Modifier.testTag("t"), ticked = true, onClick = {})
                ConsoleRow("unticked", look, Modifier.testTag("u"), ticked = false, onClick = {})
                ConsoleRow("both", look, Modifier.testTag("both"), switched = false, ticked = true, chosen = true, onClick = {})
                ConsoleRow("tickchosen", look, Modifier.testTag("tc"), ticked = false, chosen = true, onClick = {})
                ConsoleRow("neither", look, Modifier.testTag("n"), onClick = {})
                ConsoleRow("chosen", look, Modifier.testTag("c"), chosen = true, onClick = {})
            }
        }
        fun cfg(t: String) = onNodeWithTag(t).fetchSemanticsNode().config
        assertEquals(Role.Checkbox, cfg("t")[SemanticsProperties.Role])
        assertEquals(ToggleableState.On, cfg("t")[SemanticsProperties.ToggleableState])
        assertEquals(ToggleableState.Off, cfg("u")[SemanticsProperties.ToggleableState])
        // The check, 18 dp, at the end: ticked is filled live.
        assertColour(look.live, pixel("t", 300.dp - 12.dp - 2.dp), "ticked check at the end")
        assertColour(look.muted, pixel("u", 300.dp - 12.dp - 1.dp), "unticked outline")
        assertColour(look.panel, pixel("u", 300.dp - 12.dp - 9.dp), "unticked no fill")
        // Switched wins over ticked and chosen.
        assertEquals(Role.Switch, cfg("both")[SemanticsProperties.Role])
        assertEquals(ToggleableState.Off, cfg("both")[SemanticsProperties.ToggleableState])
        assertNull(cfg("both").getOrNull(SemanticsProperties.Selected))
        assertColour(look.panel, pixel("both", 4.dp), "chosen ignored: no live fill")
        assertColour(look.ink, colourOf("both"), "chosen ignored: title in tone")
        // Ticked wins over chosen.
        assertEquals(Role.Checkbox, cfg("tc")[SemanticsProperties.Role])
        assertNull(cfg("tc").getOrNull(SemanticsProperties.Selected))
        // Neither: as before.
        assertEquals(Role.Button, cfg("n")[SemanticsProperties.Role])
        assertNull(cfg("n").getOrNull(SemanticsProperties.ToggleableState))
        assertEquals(Role.RadioButton, cfg("c")[SemanticsProperties.Role])
        assertEquals(true, cfg("c")[SemanticsProperties.Selected])
        assertNull(cfg("c").getOrNull(SemanticsProperties.ToggleableState))
    }

    // ---- 4. the field ----

    private val oneLine: @Composable () -> Unit = { Box(Modifier.fillMaxWidth().height(17.dp).testTag("f")) }

    @Test
    fun fieldOneLineCentredAtLeast48() = runComposeUiTest {
        show(300.dp) { ConsoleField(look, oneLine, Modifier.testTag("whole")) }
        val box = onNodeWithTag("whole").box()
        val f = tag("f")
        near(300.dp, box.width)
        near(48.dp, box.height)
        near(box.top + (48.dp - 17.dp) / 2, f.top, what = "field centred")
        near(box.left + 12.dp, f.left, what = "12 from the start")
        near(box.right - 12.dp, f.right, what = "12 after it")
        assertColour(look.line, pixel("whole", 0.dp), "outline")
        assertColour(look.panel, pixel("whole", 1.dp), "1 dp outline, then panel")
        // A taller field grows the box.
        setContent {
            Box(Modifier.width(300.dp)) {
                ConsoleField(look, { Box(Modifier.fillMaxWidth().height(60.dp).testTag("g")) }, Modifier.testTag("w2"))
            }
        }
        near(60.dp, onNodeWithTag("w2").box().height)
    }

    @Test
    fun fieldLabelHelpAndError() = runComposeUiTest {
        show(300.dp) {
            Column {
                ConsoleField(look, oneLine, Modifier.testTag("a"), label = "Name", help = "Your name")
            }
        }
        val whole = onNodeWithTag("a").box()
        val label = text("Name")
        val f = tag("f")
        near(whole.top, label.top, what = "label first")
        assertEquals(look.muted, colourOf("Name"))
        assertEquals(look.strong.fontWeight, layoutOf("Name").layoutInput.style.fontWeight)
        val boxTop = label.bottom + 6.dp
        near(boxTop + 15.5.dp, f.top, what = "box 6 dp under the label")
        val help = text("Your name")
        near(boxTop + 48.dp + 4.dp, help.top, what = "help 4 dp under the box")
        assertEquals(look.dim, colourOf("Your name"))
        near(whole.bottom, help.bottom)
        assertColour(look.line, pixel("a", 0.dp, boxTop - whole.top + 24.dp), "outline line")
        assertColour(look.panel, pixel("a", 1.dp, boxTop - whole.top + 24.dp), "1 dp")
        assertTrue(allNodes().none { SemanticsProperties.Error in it.config })

        setContent {
            Box(Modifier.width(300.dp).background(back)) {
                ConsoleField(look, oneLine, Modifier.testTag("b"), label = "Name", help = "Your name", error = "Required", focused = true)
            }
        }
        onAllNodesWithText("Your name").assertCountEquals(0)
        val err = text("Required")
        val lab = text("Name")
        assertEquals(look.stop, colourOf("Required"))
        assertEquals(look.stop, colourOf("Name"))
        val top = lab.bottom + 6.dp
        near(top + 48.dp + 4.dp, err.top, what = "error where the help was")
        val y = top - onNodeWithTag("b").box().top + 24.dp
        assertColour(look.stop, pixel("b", 0.dp, y), "error outline")
        assertColour(look.stop, pixel("b", 1.dp, y), "2 dp wide")
        assertColour(look.panel, pixel("b", 2.dp, y), "then panel")
        val errNode = allNodes().single { SemanticsProperties.Error in it.config }
        assertEquals("Required", errNode.config[SemanticsProperties.Error])
        val en = errNode.whole(density.density)
        near(48.dp, en.height, what = "the error is on the box")
        near(top, en.top)
    }

    @Test
    fun fieldFocused() = runComposeUiTest {
        show(300.dp) {
            Column {
                ConsoleField(look, oneLine, Modifier.testTag("on"), focused = true)
                ConsoleField(look, { Box(Modifier.height(17.dp)) }, Modifier.testTag("off"))
            }
        }
        assertColour(look.live, pixel("on", 0.dp), "focused outline")
        assertColour(look.panel, pixel("on", 1.dp), "1 dp while focused")
        assertColour(look.line, pixel("off", 0.dp), "not focused")
    }

    @Test
    fun fieldLeadAndEnd() = runComposeUiTest {
        var tint: Color? = null
        show(300.dp) {
            ConsoleField(
                look, oneLine, Modifier.testTag("w"),
                lead = { t -> tint = t; Box(Modifier.size(16.dp).testTag("lead")) },
                end = { Box(Modifier.fillMaxSize().testTag("end")) },
            )
        }
        val box = onNodeWithTag("w").box()
        val lead = tag("lead")
        val end = tag("end")
        val f = tag("f")
        assertEquals(look.dim, tint)
        near(box.left + 12.dp + 2.dp, lead.left, what = "lead in a 20 dp slot 12 dp from the start")
        near(box.left + 12.dp + 20.dp + 8.dp, f.left, what = "field 8 dp after the slot")
        near(box.top + box.height / 2, lead.top + lead.height / 2, what = "lead centred")
        near(48.dp, end.width, what = "end area 48 wide")
        near(48.dp, end.height, what = "end area 48 tall")
        near(box.right, end.right, what = "end area at the box's end")
        near(box.top, end.top)
        near(end.left, f.right, what = "field up to the end area")
        assertFalse(overlaps(f, end))
        assertFalse(overlaps(f, lead))
    }

    @Test
    fun fieldMultiLineTopAlignedAndGrowing() = runComposeUiTest {
        show(300.dp) {
            ConsoleField(
                look, { Box(Modifier.fillMaxWidth().height(51.dp).testTag("f")) }, Modifier.testTag("w"),
                multiLine = true,
                lead = { Box(Modifier.size(16.dp).testTag("lead")) },
                end = { Box(Modifier.size(24.dp).testTag("end")) },
            )
        }
        val box = onNodeWithTag("w").box()
        val f = tag("f")
        near(box.top + 12.dp, f.top, what = "12 above")
        near(box.top + 12.dp + 51.dp + 12.dp, box.bottom, what = "12 below, growing")
        val firstLine = f.top + 17.dp / 2
        near(firstLine, tag("lead").top + 8.dp, 1.dp, "lead level with the first line")
        assertTrue(tag("end").bottom < box.top + 48.dp, "end at the top, not centred on the box")
        near(box.top + 24.dp, tag("end").top + 12.dp, 4.dp, "end level with the first line")
        // A short multi-line field still has a 48 dp box.
        setContent {
            Box(Modifier.width(300.dp)) {
                ConsoleField(look, { Box(Modifier.fillMaxWidth().height(17.dp).testTag("g")) }, Modifier.testTag("w2"), multiLine = true)
            }
        }
        near(48.dp, onNodeWithTag("w2").box().height)
        near(onNodeWithTag("w2").box().top + 12.dp, tag("g").top, what = "at the top")
    }

    @Test
    fun fieldDisabledAt40() = runComposeUiTest {
        show(300.dp) { ConsoleField(look, oneLine, Modifier.testTag("w"), enabled = false, label = "L") }
        val boxY = text("L").bottom + 6.dp + 24.dp - onNodeWithTag("w").box().top
        assertColour(look.panel.copy(alpha = 0.4f).compositeOver(back), pixel("w", 4.dp, boxY), "panel at 40%")
        assertColour(look.line.copy(alpha = 0.4f).compositeOver(back), pixel("w", 0.dp, boxY), "outline at 40%")
    }

    // ---- 5. the note ----

    @Composable
    private fun note(dismiss: Boolean = true, onAction: () -> Unit = {}, onDismiss: () -> Unit = {}, look: ConsoleLook = this.look, title: String = "Disk is almost full", body: String = "Free some room") {
        ConsoleNote(
            "WARN", look.ask, title, look, Modifier.testTag("note"),
            body = body,
            action = "Clean up", onAction = onAction,
            onDismiss = if (dismiss) onDismiss else null, dismissLabel = "Dismiss",
            dismissMark = { Box(Modifier.size(12.dp).testTag("x")) },
        )
    }

    @Test
    fun notePartsInPlace() = runComposeUiTest {
        var acts = 0
        var gone = 0
        show(320.dp) { note(onAction = { acts++ }, onDismiss = { gone++ }) }
        val box = onNodeWithTag("note").box()
        val tagWord = text("WARN")
        val title = text("Disk is almost full")
        val body = text("Free some room")
        val button = onNodeWithText("Clean up").box()
        // The tag starts 12 dp after the 3 dp bar inside the 1 dp outline; the title 8 dp after the tag.
        val tagLeft = box.left + 16.dp
        near(tagLeft + 40.dp + 8.dp, title.left, what = "title 8 dp after a 40 dp tag")
        near(box.top + 10.dp, title.top, 1.dp, "10 above")
        near(baseline("WARN"), baseline("Disk is almost full"), 1.dp, "tag level with the title's first line")
        near(title.left, body.left, what = "body starts where the title starts")
        near(title.bottom + 4.dp, body.top, 1.dp, "body 4 under")
        near(tagLeft, button.left, what = "button at the start")
        near(body.bottom + 10.dp, button.top, 1.dp, "button 10 under")
        near(button.bottom + 10.dp, box.bottom, 1.dp, "10 below")
        assertTrue(button.width < 200.dp, "as wide as its words")
        near(48.dp, button.height)
        // The bar and the outline.
        assertColour(look.ask.copy(alpha = 0.55f).compositeOver(look.panel), pixel("note", 0.dp), "outline at 55%")
        assertColour(look.ask, pixel("note", 1.dp), "bar")
        assertColour(look.ask, pixel("note", 3.dp), "bar 3 dp")
        assertColour(look.panel, pixel("note", 5.dp), "panel after the bar")
        assertColour(look.ask, pixel("note", 2.dp, 1.dp), "bar to the top")
        assertColour(look.ask, pixel("note", 2.dp, box.height - 2.dp), "bar to the bottom")
        // The dismiss target: 48 dp at the top end.
        val dismiss = onNodeWithContentDescription("Dismiss")
        val d = dismiss.box()
        near(48.dp, d.width)
        near(48.dp, d.height)
        near(box.right, d.right)
        near(box.top, d.top)
        val dc = dismiss.fetchSemanticsNode().config
        assertEquals(Role.Button, dc[SemanticsProperties.Role])
        val x = tag("x")
        near(d.left + 24.dp, x.left + 6.dp, what = "mark centred")
        near(d.top + 24.dp, x.top + 6.dp)
        listOf(title, body, tagWord, button).forEach { assertFalse(overlaps(it, d), "words clear of the target: $it") }
        // The tag, title and body read as one; the button and the dismiss are their own.
        val words = onNode(SemanticsMatcher("words") {
            it.config.getOrNull(SemanticsProperties.Text)?.map { t -> t.text } == listOf("WARN", "Disk is almost full", "Free some room")
        })
        words.assertExists()
        assertNull(words.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick))
        onNodeWithText("Clean up").performClick()
        assertEquals(1, acts)
        dismiss.performClick()
        assertEquals(1, gone)
    }

    @Test
    fun noteWordsKeepClearOfTheDismiss() = runComposeUiTest {
        show(320.dp) { note(title = "$long $long", body = "$long $long") }
        val d = onNodeWithContentDescription("Dismiss").box()
        allNodes().filter { SemanticsActions.GetTextLayoutResult in it.config }.map { it.whole(density.density) }.forEach {
            assertFalse(overlaps(it, d), "words clear of the dismiss: $it")
            assertTrue(it.right <= 320.dp + 0.5.dp)
        }
        assertNoTextOverflow()
        // Without onDismiss, the words take the room up to 12 dp from the end.
        setContent { Box(Modifier.width(320.dp)) { note(dismiss = false, title = "$long $long") } }
        val box = onNodeWithTag("note").box()
        assertTrue(allNodes().none { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("Dismiss") })
        val titleNode = allNodes().first { it.config.getOrNull(SemanticsProperties.Text)?.map { t -> t.text } == listOf("$long $long") && SemanticsActions.GetTextLayoutResult in it.config }
        assertTrue(titleNode.whole(density.density).right <= box.right - 12.dp + 0.5.dp)
    }

    // ---- 6. the empty state ----

    @Test
    fun emptyPartsInOrder() = runComposeUiTest {
        var acts = 0
        var tint: Color? = null
        show(320.dp) {
            ConsoleEmpty(
                "No sessions", look, Modifier.testTag("e"),
                body = "Start one from your computer",
                mark = { t -> tint = t; Box(Modifier.size(24.dp).testTag("m")) },
                action = "Refresh", onAction = { acts++ },
            )
        }
        val box = onNodeWithTag("e").box()
        val m = tag("m")
        val title = text("No sessions")
        val body = text("Start one from your computer")
        val button = onNodeWithText("Refresh").box()
        assertEquals(look.dim, tint)
        near(box.left + 16.dp, m.left)
        near(box.top + 16.dp, m.top)
        near(m.bottom + 10.dp, title.top, what = "title 10 under the mark")
        near(box.left + 16.dp, title.left)
        assertEquals(look.muted, colourOf("No sessions"))
        assertEquals(look.title.fontSize, layoutOf("No sessions").layoutInput.style.fontSize)
        near(title.bottom + 4.dp, body.top, what = "body 4 under")
        assertEquals(look.dim, colourOf("Start one from your computer"))
        near(body.bottom + 14.dp, button.top, what = "button 14 under")
        near(box.left + 16.dp, button.left)
        near(button.bottom + 16.dp, box.bottom, what = "16 below")
        assertTrue(button.width < 160.dp, "as wide as its words")
        assertColour(look.line, pixel("e", 0.dp), "outline")
        assertColour(look.panel, pixel("e", 4.dp), "panel")
        val words = onNode(SemanticsMatcher("words") {
            it.config.getOrNull(SemanticsProperties.Text)?.map { t -> t.text } == listOf("No sessions", "Start one from your computer")
        })
        words.assertExists()
        assertEquals(Role.Button, onNodeWithText("Refresh").fetchSemanticsNode().config[SemanticsProperties.Role])
        onNodeWithText("Refresh").performClick()
        assertEquals(1, acts)
        // Only a title: nothing else.
        setContent { Box(Modifier.width(320.dp)) { ConsoleEmpty("Nothing", look, Modifier.testTag("e2")) } }
        near(16.dp + 19.dp + 16.dp, onNodeWithTag("e2").box().height, 1.dp, "16 + title + 16")
    }

    // ---- 7. the fact ----

    @Test
    fun factKeyValueAndReading() = runComposeUiTest {
        show(300.dp) {
            Column {
                ConsoleFact("model", "Opus", look, Modifier.testTag("short"))
                ConsoleFact("a-very-long-key-that-would-take-the-row", "v", look, Modifier.testTag("longkey"))
                ConsoleFact("path", "/home/someone/projects/$long/src/main/kotlin", look, Modifier.testTag("longvalue"), tone = look.live)
            }
        }
        val short = onNodeWithTag("short").box()
        near(32.dp, short.height, what = "at least 32 tall")
        val key = text("model")
        val value = text("Opus")
        near(short.left, key.left)
        near(key.right + 16.dp, value.left, what = "16 between")
        near(key.top, value.top, what = "top aligned")
        assertEquals(look.dim, colourOf("model"))
        assertEquals(look.ink, colourOf("Opus"))
        assertEquals(listOf("model", "Opus"), texts(onNodeWithTag("short")), "read as one, key then value")
        assertNull(onNodeWithTag("short").fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick))
        val lk = text("a-very-long-key-that-would-take-the-row")
        assertTrue(lk.width <= 300.dp * 0.45f + 0.5.dp, "key at most 45%: ${lk.width}")
        assertTrue(lk.height > 17.dp, "the key wraps")
        near(lk.right + 16.dp, text("v").left)
        val lvRow = onNodeWithTag("longvalue").box()
        val lv = text("/home/someone/projects/$long/src/main/kotlin")
        assertTrue(lv.height >= 34.dp, "a long value wraps")
        assertTrue(lv.right <= lvRow.right + 0.5.dp)
        near(lvRow.top + 6.dp, lv.top, what = "6 above")
        near(lvRow.bottom - 6.dp, lv.bottom, what = "6 below")
        assertEquals(look.live, colourOf("/home/someone/projects/$long/src/main/kotlin"))
        assertNoTextOverflow()
    }

    @Test
    fun factAsATarget() = runComposeUiTest {
        var taps = 0
        var longs = 0
        show(300.dp) {
            ConsoleFact("branch", "main", look, Modifier.testTag("f"),
                onClick = { taps++ }, onClickLabel = "copy", onLongClick = { longs++ }, onLongClickLabel = "more")
        }
        val f = onNodeWithTag("f")
        val b = f.box()
        near(48.dp, b.height, what = "48 dp target")
        near(300.dp, b.width)
        val key = text("branch")
        near(b.top + b.height / 2, key.top + key.height / 2, what = "the words centred; room above and below")
        val c = f.fetchSemanticsNode().config
        assertEquals(Role.Button, c[SemanticsProperties.Role])
        assertEquals("copy", c[SemanticsActions.OnClick].label)
        assertEquals("more", c[SemanticsActions.OnLongClick].label)
        assertEquals(listOf("branch", "main"), texts(f))
        f.performClick()
        assertEquals(1, taps)
        f.performTouchInput { longClick() }
        assertEquals(1, longs)
    }

    // ---- 8. the section ----

    @Test
    fun sectionHeadingEndNoteAndChildren() = runComposeUiTest {
        show(300.dp) {
            ConsoleSection("Notifications", look, Modifier.testTag("s"), note = "What to tell you", end = "3 on") {
                Box(Modifier.fillMaxWidth().height(20.dp).testTag("c0"))
                Box(Modifier.fillMaxWidth().height(30.dp).testTag("c1"))
                Box(Modifier.fillMaxWidth().height(10.dp).testTag("c2"))
            }
        }
        val s = onNodeWithTag("s").box()
        val heading = text("Notifications")
        near(s.top, heading.top, what = "nothing above the heading")
        near(s.left, heading.left, what = "no side margin")
        val hn = onNodeWithText("Notifications", useUnmergedTree = true).fetchSemanticsNode().config
        assertTrue(SemanticsProperties.Heading in hn, "a heading for screen readers")
        assertEquals(look.ink, colourOf("Notifications"))
        assertEquals(look.title.fontSize, layoutOf("Notifications").layoutInput.style.fontSize)
        val end = text("3 on")
        near(s.right, end.right, what = "end at the end edge")
        near(baseline("Notifications"), baseline("3 on"), 1.dp, "end level with the heading's first line")
        assertEquals(look.dim, colourOf("3 on"))
        val note = text("What to tell you")
        near(heading.bottom + 2.dp, note.top, what = "note 2 below")
        assertEquals(look.muted, colourOf("What to tell you"))
        val c0 = tag("c0"); val c1 = tag("c1"); val c2 = tag("c2")
        near(note.bottom + 10.dp, c0.top, what = "10 then the content")
        near(c0.bottom + 8.dp, c1.top, what = "8 between children")
        near(c1.bottom + 8.dp, c2.top, what = "8 between children")
        near(s.bottom, c2.bottom, what = "nothing under the content")
        near(s.left, c0.left)
        near(s.right, c0.right)
    }

    @Test
    fun sectionWithoutNoteOrEnd() = runComposeUiTest {
        show(300.dp) {
            ConsoleSection("General", look, Modifier.testTag("s")) { Box(Modifier.fillMaxWidth().height(20.dp).testTag("c0")) }
        }
        near(text("General").bottom + 10.dp, tag("c0").top)
        // A long heading with an end wraps and stays clear of it.
        setContent {
            Box(Modifier.width(320.dp)) {
                ConsoleSection("$long $long", look.copy(textScale = 1.3f), end = "12 sessions") { }
            }
        }
        assertFalse(overlaps(text("$long $long"), text("12 sessions")))
        assertTrue(text("12 sessions").left >= text("$long $long").right + 10.dp - 0.5.dp)
        assertNoTextOverflow()
    }

    // ---- 9. every new piece at 320 dp with textScale 1.3 ----

    @Test
    fun newPiecesAt320WithLargeText() = runComposeUiTest {
        val big = look.copy(textScale = 1.3f)
        show(320.dp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ConsoleSection("$long $long", big, note = "$long $long", end = long) {
                    ConsoleField(
                        big,
                        { BasicText(AnnotatedString("$long $long"), Modifier.fillMaxWidth(), style = big.body) },
                        label = "$long $long", help = "$long $long",
                        lead = { Box(Modifier.size(16.dp)) },
                        end = { ConsoleKey("clear", {}, big) { Box(Modifier.size(16.dp)) } },
                    )
                    ConsoleField(
                        big,
                        { BasicText(AnnotatedString("$long $long $long"), Modifier.fillMaxWidth(), style = big.body) },
                        label = long, error = "$long $long", multiLine = true, focused = true,
                        end = { ConsoleKey("clear2", {}, big) { Box(Modifier.size(16.dp)) } },
                    )
                    ConsoleNote(
                        "WARN", big.ask, "$long $long", big, body = "$long $long",
                        action = long, onAction = {}, onDismiss = {}, dismissLabel = "Dismiss",
                        dismissMark = { Box(Modifier.size(16.dp)) },
                    )
                    ConsoleNote("ERR", big.stop, long, big, action = "Retry", onAction = {})
                    ConsoleEmpty("$long $long", big, body = "$long $long", mark = { Box(Modifier.size(24.dp)) }, action = long, onAction = {})
                    ConsoleCard(big) {
                        ConsoleFact(long, "$long/$long", big)
                        ConsoleFact("path", "$long/$long", big, onClick = {}, onClickLabel = "copy", onLongClick = {})
                        ConsoleFact("k", "v", big, onClick = {})
                    }
                    ConsoleRow(long, big, detail = long, end = long, switched = true, onClick = {}, onClickLabel = long)
                    ConsoleRow(long, big, detail = long, trail = { Box(Modifier.size(12.dp)) }, ticked = false, onClick = {})
                    ConsoleButton(long, {}, big.live, big, filled = true, interactionSource = MutableInteractionSource())
                }
            }
        }
        assertNoTextOverflow()
        val d = density.density
        val targets = allNodes().filter { SemanticsActions.OnClick in it.config }.map { it.whole(d) }
        assertTrue(targets.size >= 11, "targets: ${targets.size}")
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
        texts.forEach { assertTrue(it.left >= (-0.5).dp && it.right <= 320.dp + 0.5.dp, "text past the edge: $it") }
        for (i in texts.indices) for (j in i + 1 until texts.size) {
            assertFalse(overlaps(texts[i], texts[j]), "texts overlap: ${texts[i]} ${texts[j]}")
        }
        // No text under a target it isn't inside.
        texts.forEach { t -> targets.forEach { g -> assertTrue(!overlaps(t, g) || contains(g, t), "text $t under target $g") } }
    }

    // ---- Change 12: a key that does something else when held ----

    @Composable
    private fun heldKeys(taps: MutableMap<String, Int>, longs: MutableMap<String, Int>) {
        fun tap(t: String): () -> Unit = { taps[t] = (taps[t] ?: 0) + 1 }
        fun hold(t: String): () -> Unit = { longs[t] = (longs[t] ?: 0) + 1 }
        Column {
            ConsoleKey("Servers", tap("k"), look, Modifier.testTag("k"), clickLabel = "Open the server list", onLongClick = hold("k"), longClickLabel = "Next server") { Box(Modifier.size(16.dp)) }
            ConsoleKey("Servers", tap("own"), look, Modifier.testTag("own"), onLongClick = hold("own")) { Box(Modifier.size(16.dp)) }
            ConsoleKey("Servers", tap("off"), look, Modifier.testTag("off"), enabled = false, onLongClick = hold("off"), longClickLabel = "Next server") { Box(Modifier.size(16.dp)) }
            ConsoleKey("Servers", tap("plain"), look, Modifier.testTag("plain"), clickLabel = "Open the server list") { Box(Modifier.size(16.dp)) }
        }
    }

    @Test
    fun keyTapCallsOnlyOnClick() = runComposeUiTest {
        val taps = mutableMapOf<String, Int>()
        val longs = mutableMapOf<String, Int>()
        show(300.dp) { heldKeys(taps, longs) }
        onNodeWithTag("k").performClick()
        assertEquals(1, taps["k"])
        assertNull(longs["k"])
        onNodeWithTag("k").performTouchInput { down(center); advanceEventTime(50); up() }
        assertEquals(2, taps["k"])
        assertNull(longs["k"])
    }

    @Test
    fun keyHoldCallsOnLongClickOnceWhileDownAndNotOnClick() = runComposeUiTest {
        val taps = mutableMapOf<String, Int>()
        val longs = mutableMapOf<String, Int>()
        show(300.dp) { heldKeys(taps, longs) }
        var timeout = 0L
        onNodeWithTag("k").performTouchInput { timeout = viewConfiguration.longPressTimeoutMillis }
        assertTrue(timeout > 0)
        assertColour(look.panel, pixel("k", 10.dp, 24.dp), "key at rest")
        onNodeWithTag("k").performTouchInput { down(center) }
        mainClock.advanceTimeBy(timeout / 2)
        assertNull(longs["k"], "not yet held long enough")
        assertColour(look.pressed, pixel("k", 10.dp, 24.dp), "pressed while down")
        mainClock.advanceTimeBy(timeout)
        assertEquals(1, longs["k"], "called at the long-press time, finger still down")
        assertColour(look.pressed, pixel("k", 10.dp, 24.dp), "still pressed while held")
        mainClock.advanceTimeBy(timeout * 4)
        assertEquals(1, longs["k"], "never repeats")
        onNodeWithTag("k").performTouchInput { up() }
        waitForIdle()
        assertEquals(1, longs["k"])
        assertNull(taps["k"], "the lift after a hold doesn't click")
        assertColour(look.panel, pixel("k", 10.dp, 24.dp), "released")
        // The ready-made gesture too.
        onNodeWithTag("k").performTouchInput { longClick() }
        waitForIdle()
        assertEquals(2, longs["k"])
        assertNull(taps["k"])
        // Same size as a key without a hold.
        near(onNodeWithTag("plain").box().width, onNodeWithTag("k").box().width)
        near(onNodeWithTag("plain").box().height, onNodeWithTag("k").box().height)
    }

    @Test
    fun keyLongClickActionForScreenReaders() = runComposeUiTest {
        val taps = mutableMapOf<String, Int>()
        val longs = mutableMapOf<String, Int>()
        show(300.dp) { heldKeys(taps, longs) }
        val k = onNodeWithTag("k").fetchSemanticsNode().config
        assertEquals(Role.Button, k[SemanticsProperties.Role])
        assertEquals("Next server", k[SemanticsActions.OnLongClick].label)
        assertEquals("Open the server list", k[SemanticsActions.OnClick].label)
        assertEquals(listOf("Servers"), k[SemanticsProperties.ContentDescription])
        val own = onNodeWithTag("own").fetchSemanticsNode().config
        assertEquals("Servers", own[SemanticsActions.OnLongClick].label, "label stands in for a null longClickLabel")
        assertEquals("Servers", own[SemanticsActions.OnClick].label)
        runOnIdle { k[SemanticsActions.OnLongClick].action!!.invoke() }
        assertEquals(1, longs["k"])
        assertNull(taps["k"])
    }

    @Test
    fun disabledKeyNeitherTapsNorHolds() = runComposeUiTest {
        val taps = mutableMapOf<String, Int>()
        val longs = mutableMapOf<String, Int>()
        show(300.dp) { heldKeys(taps, longs) }
        val off = onNodeWithTag("off")
        off.performClick()
        off.performTouchInput { longClick() }
        waitForIdle()
        assertNull(taps["off"])
        assertNull(longs["off"])
    }

    @Test
    fun keyWithoutOnLongClickIsUnchanged() = runComposeUiTest {
        val taps = mutableMapOf<String, Int>()
        val longs = mutableMapOf<String, Int>()
        show(300.dp) { heldKeys(taps, longs) }
        val plain = onNodeWithTag("plain")
        val config = plain.fetchSemanticsNode().config
        assertNull(config.getOrNull(SemanticsActions.OnLongClick))
        assertEquals("Open the server list", config[SemanticsActions.OnClick].label)
        near(48.dp, plain.box().width)
        near(48.dp, plain.box().height)
        plain.performClick()
        assertEquals(1, taps["plain"])
        // A long press does what it always did on a plain clickable (a click on the lift), nothing new.
        plain.performTouchInput { longClick() }
        waitForIdle()
        assertEquals(2, taps["plain"])
        assertTrue(longs.isEmpty())
    }

    @Test
    fun keyHoldStillShowsAPressHandedIn() = runComposeUiTest {
        val source = MutableInteractionSource()
        var longs = 0
        show(300.dp) {
            ConsoleKey("key", {}, look, Modifier.testTag("key"), interactionSource = source, onLongClick = { longs++ }) { Box(Modifier.size(1.dp)) }
        }
        assertColour(look.panel, pixel("key", 10.dp, 24.dp), "at rest")
        val p = press(source)
        assertColour(look.pressed, pixel("key", 10.dp, 24.dp), "pressed by the host")
        release(source, p)
        assertColour(look.panel, pixel("key", 10.dp, 24.dp), "released")
        onNodeWithTag("key").performTouchInput { longClick() }
        assertEquals(1, longs)
    }
}
