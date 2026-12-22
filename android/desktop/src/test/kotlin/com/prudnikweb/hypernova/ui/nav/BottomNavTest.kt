package com.prudnikweb.hypernova.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Rule
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.prudnikweb.hypernova.ui.TestFonts

class BottomNavTest {
    @get:Rule
    val rule = createComposeRule()

    private val labels = listOf("Home", "A much longer label", "Me")
    private fun look(reduced: Boolean = true) = NavLook(
        active = Color.Black,
        idle = Color.Gray,
        highlight = Color.Yellow,
        label = TextStyle(fontFamily = TestFonts.words, fontSize = 14.sp),
        reducedMotion = reduced,
    )

    private fun setNav(
        labels: List<String>,
        width: Dp = 360.dp,
        reduced: Boolean = true,
        onSelect: (Int) -> Unit = {},
        selected: () -> Int,
    ) {
        rule.setContent {
            Box(Modifier.width(width).testTag("host")) {
                BottomNav(labels, selected(), onSelect, look(reduced), Modifier.testTag("nav"))
            }
        }
    }

    private fun item(label: String) = rule.onNodeWithText(label)
    private fun text(label: String) = rule.onNode(hasText(label), useUnmergedTree = true)
    private fun highlight() = rule.onNodeWithTag(HighlightTag)
    private fun SemanticsNodeInteraction.bounds(): DpRect = getBoundsInRoot()

    private fun close(expected: Dp, actual: Dp, tol: Dp = 1.dp, what: String = "") =
        assertTrue(abs((expected - actual).value) <= tol.value, "$what expected $expected but was $actual")

    private fun textLayout(label: String): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        text(label).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        return out.single()
    }

    /** Skia doesn't report ellipsis per line, so detect truncation from the content that fits. */
    private fun truncated(layout: TextLayoutResult) =
        layout.multiParagraph.intrinsics.maxIntrinsicWidth > layout.size.width + 0.5f

    private fun DpRect.contains(other: DpRect, tol: Dp = 0.5.dp) =
        other.left >= left - tol && other.right <= right + tol && other.top >= top - tol && other.bottom <= bottom + tol

    @Test
    fun sharesAreEqualWhateverTheLabelLengths() {
        setNav(labels) { 0 }
        val nav = rule.onNodeWithTag("nav").bounds()
        close(360.dp, nav.right - nav.left, what = "row width")
        close(52.dp, nav.bottom - nav.top, what = "row height")
        var expectedLeft = nav.left
        labels.forEach {
            val b = item(it).bounds()
            close(120.dp, b.right - b.left, what = "$it width")
            close(52.dp, b.bottom - b.top, what = "$it height")
            close(expectedLeft, b.left, what = "$it left")
            expectedLeft = b.right
            // label centred in its share
            val t = text(it).bounds()
            close((b.left + b.right) / 2, (t.left + t.right) / 2, what = "$it text centre")
        }
    }

    @Test
    fun highlightPositionAndSizeForEachSelection() {
        var sel by mutableIntStateOf(0)
        setNav(labels) { sel }
        labels.indices.forEach { i ->
            sel = i
            rule.waitForIdle()
            val itemB = item(labels[i]).bounds()
            val textB = text(labels[i]).bounds()
            val h = highlight().bounds()
            close(40.dp, h.bottom - h.top, what = "height")
            close((itemB.top + itemB.bottom) / 2, (h.top + h.bottom) / 2, what = "vertical centre")
            close((itemB.left + itemB.right) / 2, (h.left + h.right) / 2, what = "horizontal centre $i")
            val expectedW = minOf(textB.right - textB.left + 40.dp, itemB.right - itemB.left)
            close(expectedW, h.right - h.left, what = "width $i")
            assertTrue(itemB.contains(h), "highlight within item $i")
        }
        rule.onAllNodesWithTag(HighlightTag).assertCountEquals(1)
    }

    @Test
    fun tappingCallsOnSelectIncludingTheSelectedItem() {
        val calls = mutableListOf<Int>()
        setNav(labels, selected = { 1 }, onSelect = { calls += it })
        item("Me").performClick()
        item("A much longer label").performClick()
        item("Home").performClick()
        item("A much longer label").performClick()
        rule.runOnIdle { assertEquals(listOf(2, 1, 0, 1), calls) }
    }

    @Test
    fun selectionIsControlledByTheCaller() {
        var sel by mutableIntStateOf(0)
        val calls = mutableListOf<Int>()
        setNav(labels, selected = { sel }, onSelect = { calls += it })
        val before = highlight().bounds()
        item("Me").performClick()
        rule.waitForIdle()
        assertEquals(listOf(2), calls)
        item("Home").assertIsSelected()
        item("Me").assertIsNotSelected()
        assertEquals(before, highlight().bounds())

        sel = 2
        rule.waitForIdle()
        item("Me").assertIsSelected()
        item("Home").assertIsNotSelected()
        val me = item("Me").bounds()
        assertTrue(me.contains(highlight().bounds()))
    }

    @Test
    fun outOfRangeSelectionDrawsNoHighlight() {
        var sel by mutableIntStateOf(7)
        setNav(labels) { sel }
        highlight().assertDoesNotExist()
        labels.forEach { item(it).assertIsNotSelected() }
        sel = -1
        rule.waitForIdle()
        highlight().assertDoesNotExist()
        sel = 1
        rule.waitForIdle()
        highlight().assertExists()
        item(labels[1]).assertIsSelected()
        sel = 3
        rule.waitForIdle()
        highlight().assertDoesNotExist()
    }

    @Test
    fun outOfRangeAfterListShrinksDoesNotCrash() {
        var list by mutableStateOf(labels)
        rule.setContent { BottomNav(list, 2, {}, look()) }
        rule.waitForIdle()
        highlight().assertExists()
        list = listOf("One")
        rule.waitForIdle()
        highlight().assertDoesNotExist()
        item("One").assertIsNotSelected()
    }

    @Test
    fun emptyListDrawsNothing() {
        setNav(emptyList()) { 0 }
        highlight().assertDoesNotExist()
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertCountEquals(0)
    }

    @Test
    fun wholeShareAndHeightIsTheTouchTarget() {
        val calls = mutableListOf<Int>()
        setNav(labels, selected = { 0 }, onSelect = { calls += it })
        val nav = rule.onNodeWithTag("nav")
        val px = with(rule.density) { 120.dp.toPx() }
        val h = with(rule.density) { 52.dp.toPx() }
        nav.performTouchInput { click(Offset(1f, 1f)) }                 // item 0, top-left corner
        nav.performTouchInput { click(Offset(px - 2f, h - 2f)) }        // item 0, bottom-right corner
        nav.performTouchInput { click(Offset(px + 2f, h - 2f)) }        // item 1, bottom-left corner
        nav.performTouchInput { click(Offset(2 * px - 2f, 1f)) }        // item 1, top-right corner
        nav.performTouchInput { click(Offset(3 * px - 2f, h - 2f)) }    // item 2, far corner
        rule.runOnIdle { assertEquals(listOf(0, 0, 1, 1, 2), calls) }
    }

    @Test
    fun tooLongLabelShrinksThenEllipsisesWithoutGrowing() {
        val long = "An extraordinarily long navigation label"
        val narrow = listOf("Home", long, "Me")
        // 270 dp gives 90 dp shares: room for 50 dp of text inside the highlight's padding.
        // With Plus Jakarta Sans at 14 sp, "Home" measures 41 dp and "Me" 21 dp, so both fit at full size.
        setNav(narrow, width = 270.dp, selected = { 1 })
        val nav = rule.onNodeWithTag("nav").bounds()
        close(52.dp, nav.bottom - nav.top, what = "row height")

        val layout = textLayout(long)
        assertEquals(14.sp * 0.8f, layout.layoutInput.style.fontSize)
        assertTrue(truncated(layout), "ellipsised")
        assertEquals(1, layout.lineCount)
        assertEquals(14.sp, textLayout("Home").layoutInput.style.fontSize)
        assertEquals(14.sp, textLayout("Me").layoutInput.style.fontSize)

        val itemB = item(long).bounds()
        close(90.dp, itemB.right - itemB.left)
        close(52.dp, itemB.bottom - itemB.top)
        assertTrue(itemB.contains(text(long).bounds()), "text inside item")
        assertTrue(itemB.contains(highlight().bounds()), "highlight inside item")
        // label text is kept exactly as given
        item(long).assertTextEquals(long)
    }

    @Test
    fun labelShrinksOnlyAsFarAsNeeded() {
        val label = "Notifications"
        // Find a width where the label doesn't fit at full size but fits at 80%.
        var width by mutableStateOf(400.dp)
        rule.setContent {
            Box(Modifier.width(width)) { BottomNav(listOf(label), 0, {}, look()) }
        }
        val fullWidth = text(label).bounds().let { it.right - it.left }
        assertEquals(14.sp, textLayout(label).layoutInput.style.fontSize)
        width = fullWidth * 0.92f + 40.dp
        rule.waitForIdle()
        val layout = textLayout(label)
        val size = layout.layoutInput.style.fontSize.value
        assertTrue(size < 14f && size >= 14f * 0.8f, "shrunk within range: $size")
        assertTrue(!truncated(layout), "not ellipsised")
    }

    @Test
    fun reducedMotionChangesAtOnce() {
        var sel by mutableIntStateOf(0)
        setNav(labels, reduced = true) { sel }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        sel = 2
        rule.mainClock.advanceTimeByFrame()
        val me = item("Me").bounds()
        val h = highlight().bounds()
        close((me.left + me.right) / 2, (h.left + h.right) / 2, what = "centre")
        assertTrue(me.contains(h))
        rule.mainClock.autoAdvance = true
    }

    @Test
    fun withMotionTheHighlightSlides() {
        var sel by mutableIntStateOf(0)
        setNav(labels, reduced = false) { sel }
        rule.waitForIdle()
        val start = highlight().bounds()
        val me = item("Me").bounds()
        rule.mainClock.autoAdvance = false
        sel = 2
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(100)
        val mid = highlight().bounds()
        val midCentre = (mid.left + mid.right) / 2
        assertTrue(midCentre > (start.left + start.right) / 2 + 1.dp, "has moved: $midCentre")
        assertTrue(midCentre < (me.left + me.right) / 2 - 1.dp, "not yet arrived: $midCentre")
        rule.mainClock.advanceTimeBy(400)
        val end = highlight().bounds()
        close((me.left + me.right) / 2, (end.left + end.right) / 2, what = "end centre")
        rule.mainClock.autoAdvance = true
    }

    @Test
    fun semantics() {
        setNav(labels) { 1 }
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)).assertExists()
        labels.forEachIndexed { i, l ->
            rule.onAllNodes(hasText(l)).assertCountEquals(1)
            val node = item(l)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                .assertTextEquals(l)
            if (i == 1) node.assertIsSelected() else node.assertIsNotSelected()
            assertTrue(node.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick) != null)
        }
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertCountEquals(3)
        // Tabs sit inside the selectable group
        val group = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)).fetchSemanticsNode()
        assertEquals(3, group.children.count { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab })
    }
}
